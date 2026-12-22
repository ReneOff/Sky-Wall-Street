package com.skyflip.data;

import com.google.gson.Gson;
import com.skyflip.core.GameText;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Webhooks Discord du joueur : un par attente (forge, Bazaar, AH). Ranges par compte Minecraft dans webhooks.json, a part de
 * config.json (/sws config affiche les reglages dans le chat). Une adresse ne sort de l'ordinateur que vers Discord.
 */
public final class Discord {
    /** Une forge en cours : quand elle finit. */
    public static final class Job {
        public String item = "";
        public long end;
    }

    public static final class Account {
        public Map<String, String> urls = new HashMap<>();
        /** emplacement du menu -> forge en cours */
        public Map<Integer, Job> forge = new TreeMap<>();
    }

    /** Compte Minecraft (UUID) -> ses webhooks. Deux joueurs sur le meme ordinateur ne partagent rien. */
    public Map<String, Account> accounts = new HashMap<>();

    /** Dernier resultat d'envoi par type, affiche dans le menu. */
    public final transient Map<String, String> state = new ConcurrentHashMap<>();

    private static final Pattern URL = Pattern.compile("https://(?:ptb\\.|canary\\.)?discord(?:app)?\\.com/api/(?:v\\d+/)?webhooks/(\\d{15,22})/[\\w-]{50,100}");
    private static final Gson GSON = new Gson();

    public static boolean valid(String url) { return url != null && URL.matcher(url).matches(); }

    private static String hook(String url) { return URL.matcher(url).replaceAll("$1"); }

    private Account of(String player) { return accounts.computeIfAbsent(player, k -> new Account()); }

    public synchronized String url(String player, String kind) { return of(player).urls.getOrDefault(kind, ""); }

    /** Enregistre l'adresse collee ; retourne "" ou la raison du refus. Un webhook ne sert qu'a un joueur et a une categorie. */
    public synchronized String set(String player, String kind, String pasted) {
        String url = pasted == null ? "" : pasted.trim();
        if (!valid(url)) return "Ce n'est pas l'adresse d'un webhook Discord. Copie-la depuis Discord, puis recommence.";
        for (Map.Entry<String, Account> a : accounts.entrySet()) for (Map.Entry<String, String> u : a.getValue().urls.entrySet()) {
            if (!hook(u.getValue()).equals(hook(url)) || a.getKey().equals(player) && u.getKey().equals(kind)) continue;
            return a.getKey().equals(player) ? "Déjà utilisé pour une autre catégorie : crée un webhook par catégorie." : "Déjà utilisé par un autre compte Minecraft : chaque joueur crée le sien.";
        }
        of(player).urls.put(kind, url);
        state.remove(kind);
        return "";
    }

    public synchronized void remove(String player, String kind) { of(player).urls.remove(kind); state.remove(kind); }

    /**
     * Lecture du menu de la forge. running : emplacement -> forge en cours ; ready : emplacements ou l'item est pret.
     * Une forge finie mais pas encore annoncee est gardee. Vrai si quelque chose a change.
     */
    public synchronized boolean forge(String player, Map<Integer, Job> running, java.util.Set<Integer> ready, long now) {
        Map<Integer, Job> old = of(player).forge, next = new TreeMap<>(running);
        boolean change = !old.keySet().equals(running.keySet());
        for (Map.Entry<Integer, Job> e : old.entrySet()) {
            Job j = running.get(e.getKey());
            if (j != null) {
                if (j.item.equals(e.getValue().item) && Math.abs(j.end - e.getValue().end) < 60_000) next.put(e.getKey(), e.getValue()); else change = true;
            } else if (ready.contains(e.getKey())) { e.getValue().end = Math.min(e.getValue().end, now); next.put(e.getKey(), e.getValue()); }
        }
        of(player).forge = next;
        return change;
    }

    /** Forges qui viennent de finir ; elles ne sont annoncees qu'une fois. */
    public synchronized List<GameText.Done> finished(String player, long now) {
        List<GameText.Done> out = new ArrayList<>();
        of(player).forge.values().removeIf(j -> j.end <= now && out.add(new GameText.Done("forge", "Forge terminée", j.item)));
        return out;
    }

    // ---------------------------------------------------------------- envoi

    // aucune redirection suivie : l'adresse secrete ne part jamais ailleurs que chez Discord
    private static final class Net {
        static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).followRedirects(HttpClient.Redirect.NEVER).build();
        static final ExecutorService ONE = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "skyflip-discord"); t.setDaemon(true); t.setPriority(Thread.MIN_PRIORITY); return t; });
    }

    static String body(GameText.Done d) {
        return GSON.toJson(Map.of("username", "Sky Wall Street", "allowed_mentions", Map.of("parse", List.of()),
                "embeds", List.of(Map.of("title", d.title(), "description", d.body(), "color", d.kind().equals("forge") ? 0xE6C79C : d.kind().equals("bz") ? 0xB7D8C4 : 0xA6B7CE))));
    }

    /** Envoie en arriere-plan, un message a la fois. Sans webhook pour ce type : rien. */
    public void send(String player, GameText.Done d) {
        String url = url(player, d.kind());
        if (!valid(url)) return;
        Net.ONE.execute(() -> {
            String result = "Discord injoignable";
            for (int i = 0; i < 3; i++) {
                long wait = 5;
                try {
                    HttpResponse<Void> r = Net.HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(15)).header("Content-Type", "application/json")
                            .header("User-Agent", "SkyWallStreet/1").POST(HttpRequest.BodyPublishers.ofString(body(d))).build(), HttpResponse.BodyHandlers.discarding());
                    int st = r.statusCode();
                    if (st / 100 == 2) { result = "Dernier envoi réussi"; break; }
                    result = st == 401 || st == 404 ? "Webhook supprimé sur Discord : crées-en un autre" : "Refusé par Discord (code " + st + ")";
                    if (st != 429 && st < 500) break;
                    if (st == 429) wait = (long) Math.min(60, Math.ceil(Double.parseDouble(r.headers().firstValue("Retry-After").orElse("5"))));
                } catch (InterruptedException e) { return; }
                catch (Exception e) { result = "Discord injoignable"; }
                try { Thread.sleep(wait * 1000); } catch (InterruptedException e) { return; }
            }
            state.put(d.kind(), result);
        });
    }
}
