package com.skyflip.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skyflip.core.Curves;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Historique Bazaar externe (SkyCofl, sky.coflnet.com), charge a l'ouverture de la fiche d'un item.
 * "Recente" n'en utilise jamais : c'est uniquement ce que le mod a mesure pendant ta session.
 *
 * Ce que renvoie l'API (verifie le 18/12/2026) :
 *  - /history/day  : ~5 min entre deux points sur 24 h (quelques doublons a 20 s d'ecart)
 *  - /history/week : 2 h entre deux points sur 7 jours
 *  - /history?start&end : ~24 points max par requete, du plus recent au plus ancien
 *    (2 jours demandes = 2 h entre points ; 30 jours d'un coup = 1 point par jour, trop grossier).
 * Le mois est donc reconstruit a 2 h : la semaine, puis des tranches de 2 jours en remontant le temps.
 * Conditions SkyCofl : mention de la source obligatoire ; usage commercial = abonnement Premium+ chez eux.
 * Limite : ~1 requete par seconde (toutes les requetes passent par un seul fil, a la suite).
 */
public final class History {
    private static final String BASE = "https://sky.coflnet.com/api/bazaar/";
    private static final long DAY = 86_400_000L;
    /** Rafraichissement : 24 h toutes les 5 min, semaine toutes les 30 min, mois toutes les 2 h. */
    private static final long[] REFRESH_MS = {0, 5 * 60_000L, 30 * 60_000L, 2 * 3600_000L};
    private static final int MAX_MONTH_REQUESTS = 16;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NORMAL).build();
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(r, "SWS-history"); t.setDaemon(true); return t; });
    private final Map<String, long[]> fetchedAt = new ConcurrentHashMap<>();   // id -> date du dernier chargement par echelle
    /** id -> {ventes par jour a l'AH, date de la reponse}. */
    private final Map<String, double[]> sales = new ConcurrentHashMap<>();
    private volatile String wanted = "";
    private long lastRequest = 0;

    public record Series(long[] ms, double[] ask, double[] bid) {}

    /** A appeler a l'ouverture d'une fiche Prix. Abandonne le chargement d'un autre item encore en cours. onUpdate = redessiner. */
    public void request(Curves curves, String id, double liveAsk, double liveBid, Runnable onUpdate) {
        wanted = id;
        worker.execute(() -> load(curves, id, liveAsk, liveBid, onUpdate));
    }

    /** Ventes AH d'un item, relues au plus toutes les 2 h. */
    public void requestSales(String id, Runnable onUpdate) {
        wanted = "";                                          // l'historique d'un autre item peut attendre
        worker.execute(() -> {
            double[] s = sales.get(id);
            if (s != null && System.currentTimeMillis() - s[1] < 2 * 3600_000L) return;
            String body = body("https://sky.coflnet.com/api/item/price/" + java.net.URLEncoder.encode(id, java.nio.charset.StandardCharsets.UTF_8));
            double v = body == null ? -1 : salesPerDay(body);
            if (v >= 0) { sales.put(id, new double[]{v, System.currentTimeMillis()}); onUpdate.run(); }
        });
    }

    /** -1 = pas encore demande ou source muette. */
    public double salesPerDay(String id, long now) {
        double[] s = sales.get(id);
        return s == null || now - s[1] > DAY ? -1 : s[0];
    }

    /** "volume" = nombre de ventes des 2 derniers jours. -1 si illisible. */
    static double salesPerDay(String json) {
        try { return Math.max(-1, JsonParser.parseString(json).getAsJsonObject().get("volume").getAsDouble() / 2); }
        catch (RuntimeException e) { return -1; }
    }

    private void load(Curves curves, String id, double liveAsk, double liveBid, Runnable onUpdate) {
        if (!id.equals(wanted)) return;
        long now = System.currentTimeMillis();
        long[] at = fetchedAt.computeIfAbsent(id, k -> new long[4]);
        TreeMap<Long, double[]> month = new TreeMap<>();
        // 24 h
        if (now - at[1] >= REFRESH_MS[1]) {
            Series s = get(BASE + id + "/history/day", 0, liveAsk, liveBid);
            if (s != null && s.ms().length > 1) { curves.setExternal(id, 1, s.ms(), s.ask(), s.bid()); at[1] = now; onUpdate.run(); }
        }
        // semaine (sert aussi de debut au mois)
        if (now - at[2] >= REFRESH_MS[2] || now - at[3] >= REFRESH_MS[3]) {
            if (!id.equals(wanted)) return;
            Series s = get(BASE + id + "/history/week", 0, liveAsk, liveBid);
            if (s != null && s.ms().length > 1) {
                curves.setExternal(id, 2, s.ms(), s.ask(), s.bid()); at[2] = now; onUpdate.run();
                for (int i = 0; i < s.ms().length; i++) month.put(s.ms()[i], new double[]{s.ask()[i], s.bid()[i]});
            }
        }
        // mois : tranches de 2 jours en remontant jusqu'a -30 j ; la courbe se remplit au fur et a mesure
        if (now - at[3] >= REFRESH_MS[3] && !month.isEmpty()) {
            long oldest = month.firstKey(), limit = now - 30 * DAY;
            for (int r = 0; r < MAX_MONTH_REQUESTS && oldest > limit; r++) {
                if (!id.equals(wanted)) return;   // le joueur a ouvert un autre item : on s'arrete (rien n'est enregistre a moitie)
                long start = Math.max(limit, oldest - 2 * DAY);
                Series s = get(BASE + id + "/history?start=" + Instant.ofEpochMilli(start) + "&end=" + Instant.ofEpochMilli(oldest), 0, liveAsk, liveBid);
                if (s == null || s.ms().length == 0 || s.ms()[0] >= oldest) break;   // plus rien ou pas de progression
                for (int i = 0; i < s.ms().length; i++) month.putIfAbsent(s.ms()[i], new double[]{s.ask()[i], s.bid()[i]});
                oldest = month.firstKey();
                publishMonth(curves, id, month);
                onUpdate.run();
            }
            publishMonth(curves, id, month);
            at[3] = now;
            onUpdate.run();
        }
    }

    private static void publishMonth(Curves curves, String id, TreeMap<Long, double[]> month) {
        int n = month.size(), i = 0;
        long[] ms = new long[n];
        double[] a = new double[n], b = new double[n];
        for (Map.Entry<Long, double[]> e : month.entrySet()) { ms[i] = e.getKey(); a[i] = e.getValue()[0]; b[i] = e.getValue()[1]; i++; }
        curves.setExternal(id, 3, ms, a, b);
    }

    /** Une requete, espacee d'au moins 1,1 s de la precedente ; null si la source ne repond pas (la courbe reste celle du mod). */
    private Series get(String url, long bucketMs, double liveAsk, double liveBid) {
        String body = body(url);
        try { return body == null ? null : parse(body, bucketMs, liveAsk, liveBid); } catch (RuntimeException e) { return null; }
    }

    private String body(String url) {
        try {
            long wait = lastRequest + 1100 - System.currentTimeMillis();
            if (wait > 0) Thread.sleep(wait);
            lastRequest = System.currentTimeMillis();
            HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(25)).header("User-Agent", "SkyWallStreet/1").GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() == 429) { Thread.sleep(10_000); return null; }   // trop de requetes : on se calme
            if (res.statusCode() != 200 || res.body().length() > 12_000_000) return null;
            return res.body();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Champs lus : timestamp (ISO 8601, UTC), buy, sell. Points tries du plus ancien au plus recent, doublons a moins de 60 s retires.
     * Achat/vente sont recales sur les prix en direct si la source les inverse.
     */
    public static Series parse(String json, long bucketMs, double liveAsk, double liveBid) {
        JsonArray arr = JsonParser.parseString(json).getAsJsonArray();
        TreeMap<Long, double[]> pts = new TreeMap<>();
        for (JsonElement el : arr) {
            JsonObject o = el.getAsJsonObject();
            if (!o.has("timestamp") || !o.has("buy") || !o.has("sell")) continue;
            long ms;
            try {
                String ts = o.get("timestamp").getAsString();
                ms = Instant.parse(ts.endsWith("Z") ? ts : ts + "Z").toEpochMilli();
            } catch (Exception e) { continue; }
            double buy = o.get("buy").getAsDouble(), sell = o.get("sell").getAsDouble();
            if (!(buy > 0) && !(sell > 0)) continue;
            pts.put(ms, new double[]{buy, sell});
        }
        long dedup = Math.max(60_000L, bucketMs);
        long[] ms = new long[pts.size()];
        double[] a = new double[pts.size()], b = new double[pts.size()];
        int n = 0;
        for (Map.Entry<Long, double[]> e : pts.entrySet()) {
            if (n > 0 && e.getKey() - ms[n - 1] < dedup) continue;
            ms[n] = e.getKey(); a[n] = e.getValue()[0]; b[n] = e.getValue()[1]; n++;
        }
        ms = java.util.Arrays.copyOf(ms, n); a = java.util.Arrays.copyOf(a, n); b = java.util.Arrays.copyOf(b, n);
        if (n > 0 && liveAsk > 0 && liveBid > 0) {   // meme sens que le Bazaar en direct ? sinon on inverse
            double straight = Math.abs(a[n - 1] - liveAsk) + Math.abs(b[n - 1] - liveBid), swapped = Math.abs(b[n - 1] - liveAsk) + Math.abs(a[n - 1] - liveBid);
            if (swapped < straight) { double[] x = a; a = b; b = x; }
        }
        return new Series(ms, a, b);
    }
}
