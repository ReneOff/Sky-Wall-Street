package com.skyflip.data;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skyflip.core.AhVolume;
import com.skyflip.core.Ids;
import com.skyflip.core.NbtMini;
import com.skyflip.core.PriceBook;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

/** Appels a l'API publique Hypixel (endpoints sans cle : bazaar, auctions, auctions_ended, election). */
public final class HypixelApi {
    private static final String BASE = "https://api.hypixel.net/v2/skyblock/";
    /** Un seul client pour tout le mod : les connexions sont reutilisees. */
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private static final Gson GSON = new Gson();
    private final Set<String> seenEnded = java.util.concurrent.ConcurrentHashMap.newKeySet();

    // ---------------------------------------------------------------- reseau

    /** Hypixel a demande d'attendre : aucune requete ne part avant cette date. */
    public static final class Paused extends java.io.IOException { Paused(String m) { super(m); } }

    private static long pauseUntil;
    private static int refusals;
    /** url -> date de la derniere reponse : "rien de neuf ?" ne coute alors que quelques octets. */
    private static final Map<String, String> SEEN = new java.util.concurrent.ConcurrentHashMap<>();

    /** Secondes a attendre apres un refus : ce que dit le serveur (1 h au plus), sinon 1 min, 2 min, 4 min... 30 min au plus. */
    static long pauseSec(String retryAfter, int refusals) {
        if (retryAfter != null && retryAfter.trim().matches("[1-9]\\d{0,8}")) return Math.min(3600, Long.parseLong(retryAfter.trim()));
        return Math.min(1800, 60L << Math.min(5, refusals - 1));
    }

    private static synchronized void refused(String retryAfter) {
        // un peu de hasard : apres une panne, tous les joueurs ne reviennent pas a la meme seconde
        pauseUntil = System.currentTimeMillis() + (long) (pauseSec(retryAfter, ++refusals) * 1000 * (1 + Math.random() / 2));
    }

    /** Secondes de pause restantes (0 = tout va bien). */
    public static synchronized long pausedSec() { return Math.max(0, (pauseUntil - System.currentTimeMillis() + 999) / 1000); }

    /** Reponse compressee, lue au fil de l'eau. ifNew : null si rien n'a change depuis le dernier appel. */
    static Reader open(String url, boolean ifNew) throws Exception {
        long wait = pausedSec();
        if (wait > 0) throw new Paused("pause de " + wait + " s demandee par Hypixel");
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", "SkyWallStreet/1").header("Accept-Encoding", "gzip");
        String since = ifNew ? SEEN.get(url) : null;
        if (since != null) req.header("If-Modified-Since", since);
        HttpResponse<byte[]> res = HTTP.send(req.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
        int st = res.statusCode();
        if (st == 304) return null;
        if (st == 429 || st == 403 || st >= 500) {
            refused(res.headers().firstValue("Retry-After").orElse(null));
            throw new Paused("HTTP " + st + " sur " + url);
        }
        if (st != 200) throw new IllegalStateException("HTTP " + st + " sur " + url);
        synchronized (HypixelApi.class) { refusals = 0; }
        res.headers().firstValue("Last-Modified").ifPresent(d -> SEEN.put(url, d));
        InputStream in = new ByteArrayInputStream(res.body());
        if (res.headers().firstValue("Content-Encoding").orElse("").equalsIgnoreCase("gzip")) in = new GZIPInputStream(in, 8192);
        return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    /** null = rien de neuf. */
    private static JsonObject get(String url) throws Exception {
        try (Reader r = open(url, true)) {
            if (r == null) return null;
            JsonObject o = JsonParser.parseReader(r).getAsJsonObject();
            if (o.has("success") && !o.get("success").getAsBoolean()) throw new IllegalStateException("success=false sur " + url);
            return o;
        }
    }

    private static double num(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e == null || e.isJsonNull() ? 0 : e.getAsDouble();
    }

    private static double[][] sortBook(double[][] a, boolean desc) {
        java.util.Arrays.sort(a, (x, y) -> desc ? Double.compare(y[0], x[0]) : Double.compare(x[0], y[0]));
        return a;
    }

    /** Lit un carnet {prix, quantite} et le trie (on ne se fie pas a l'ordre renvoye par l'API). */
    private static double[][] book(JsonArray arr, boolean desc) {
        if (arr == null) return new double[0][];
        double[][] out = new double[arr.size()][];
        for (int i = 0; i < out.length; i++) {
            JsonObject o = arr.get(i).getAsJsonObject();
            out[i] = new double[]{num(o, "pricePerUnit"), num(o, "amount")};
        }
        return sortBook(out, desc);
    }

    /**
     * buy_summary[0] = offre la moins chere, sell_summary[0] = ordre d'achat le plus haut.
     * Renvoie lastUpdated d'Hypixel (ms) : l'heure reelle des prix, pas celle de notre requete (0 si absent, -1 si rien de neuf).
     */
    public long loadBazaar(PriceBook pb) throws Exception {
        JsonObject root = get(BASE + "bazaar");
        if (root == null) return -1;
        long lastUpdated = root.has("lastUpdated") ? root.get("lastUpdated").getAsLong() : 0;
        JsonObject products = root.getAsJsonObject("products");
        for (Map.Entry<String, JsonElement> e : products.entrySet()) {
            JsonObject p = e.getValue().getAsJsonObject();
            JsonObject qs = p.getAsJsonObject("quick_status");
            double[][] bidBook = book(p.getAsJsonArray("sell_summary"), true);     // ordres d'achat, du plus haut au plus bas
            double[][] askBook = book(p.getAsJsonArray("buy_summary"), false);     // offres de vente, de la moins chere a la plus chere
            double ask = askBook.length > 0 ? askBook[0][0] : 0;
            double bid = bidBook.length > 0 ? bidBook[0][0] : 0;
            if (ask > 0 && bid > 0 && ask < bid) {                                  // convention inversee : on echange
                double[][] t = askBook; askBook = bidBook; bidBook = t;
                bidBook = sortBook(bidBook, true); askBook = sortBook(askBook, false);
                ask = askBook[0][0]; bid = bidBook[0][0];
            }
            if (ask <= 0 && qs != null) ask = num(qs, "buyPrice");
            if (bid <= 0 && qs != null) bid = num(qs, "sellPrice");
            if (bidBook.length == 0) bidBook = new double[][]{{bid, Double.MAX_VALUE}};
            double instantBuysDay = qs == null ? 0 : num(qs, "buyMovingWeek") / 7.0;
            double instantSellsDay = qs == null ? 0 : num(qs, "sellMovingWeek") / 7.0;
            pb.putBz(e.getKey(), new PriceBook.Bz(ask, bid, instantBuysDay, instantSellsDay, bidBook));
        }
        return lastUpdated;
    }

    // ---------------------------------------------------------------- Auction House

    /** Seuls ces champs sont lus : le reste (descriptions, encheres...) n'est jamais garde en memoire. */
    record Auction(String uuid, boolean bin, boolean claimed, double starting_bid, long end, long last_updated, String item_bytes) {}
    record AuctionPage(boolean success, int totalPages, long lastUpdated, List<Auction> auctions) {}
    private record Bin(String item, double price, int count, long end) {}
    /** Une vente : prix a l'unite. */
    public record Sale(String item, double price) {}
    /** Offres gardees par item : personne n'en achete plus d'un coup. */
    private static final int OFFERS = 20;

    /** Relecture complete (une cinquantaine de pages) : retire les annonces annulees, que rien d'autre ne signale. */
    private static final long FULL_MS = 60 * 60_000L;
    /** Encheres BIN en cours, par identifiant. */
    private volatile Map<String, Bin> bins = new java.util.concurrent.ConcurrentHashMap<>();
    private long fullAt, readTo;

    private static AuctionPage auctions(int page, boolean ifNew) throws Exception {
        try (Reader r = open(BASE + "auctions?page=" + page, ifNew)) {
            if (r == null) return null;
            AuctionPage p = GSON.fromJson(r, AuctionPage.class);
            if (p == null || !p.success() || p.auctions() == null) throw new IllegalStateException("page d'encheres illisible : " + page);
            return p;
        }
    }

    /**
     * Offres BIN les moins cheres par item "propre", ou null si rien n'a change. Hypixel range les encheres de la plus recente a la plus
     * ancienne : on s'arrete a la premiere deja lue, donc une seule page suffit presque toujours.
     */
    public Map<String, double[][]> lowestBins() throws Exception {
        long now = System.currentTimeMillis();
        boolean full = now - fullAt > FULL_MS;
        AuctionPage p = auctions(0, !full);
        if (p == null) return null;
        Map<String, Bin> into = full ? new java.util.concurrent.ConcurrentHashMap<>() : bins;
        long from = full ? 0 : readTo, stamp = p.lastUpdated();
        int pages = p.totalPages();
        for (int page = 0; add(p, into, from) && ++page < pages; ) {
            Thread.sleep(250);
            p = auctions(page, false);
        }
        readTo = stamp - 120_000;   // on repasse sur les 2 dernieres minutes : rien ne se perd entre deux versions
        if (full) { bins = into; fullAt = now; }
        return lowest(into, now);
    }

    private static final List<String> TIERS = List.of("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC");
    /** Experience du niveau 2 d'un pet legendaire. */
    private static final double LEVEL_2 = 660;

    /** Id de l'item vendu s'il est comme sorti du craft, sinon null. Un pet niveau 1 porte l'id de NEU : "AMMONITE;4" (4 = legendaire). */
    static String soldAs(Map<String, Object> extra) {
        if (NbtMini.isClean(extra)) return NbtMini.skyblockId(extra);
        if (extra == null || !"PET".equals(NbtMini.skyblockId(extra)) || !(extra.get("petInfo") instanceof String s)) return null;
        JsonObject p = JsonParser.parseString(s).getAsJsonObject();
        int tier = p.has("tier") ? TIERS.indexOf(p.get("tier").getAsString()) : -1;
        return tier < 0 || !p.has("type") || num(p, "exp") >= LEVEL_2 || num(p, "candyUsed") > 0 || p.has("heldItem") && !p.get("heldItem").isJsonNull()
                || p.has("skin") && !p.get("skin").isJsonNull() ? null : p.get("type").getAsString() + ";" + tier;
    }

    /** Range une page. Faux des qu'on arrive aux encheres deja lues. */
    private boolean add(AuctionPage p, Map<String, Bin> into, long from) {
        for (Auction a : p.auctions()) {
            if (a.last_updated() < from) return false;
            if (!a.bin() || into.containsKey(a.uuid())) continue;
            if (a.claimed() || seenEnded.contains(a.uuid())) continue;
            try {
                var root = NbtMini.parseGzip(Base64.getDecoder().decode(a.item_bytes()));
                var extra = NbtMini.extraAttributes(root);
                String id = soldAs(extra);
                if (id != null) into.put(a.uuid(), new Bin(Ids.norm(id), a.starting_bid() / NbtMini.count(root), NbtMini.count(root), a.end()));
            } catch (Exception ignored) { }
        }
        return true;
    }

    private Map<String, double[][]> lowest(Map<String, Bin> all, long now) {
        all.entrySet().removeIf(e -> e.getValue().end() < now || seenEnded.contains(e.getKey()));
        Map<String, List<Bin>> by = new HashMap<>();
        for (Bin b : all.values()) by.computeIfAbsent(b.item(), k -> new java.util.ArrayList<>()).add(b);
        Map<String, double[][]> low = new HashMap<>();
        by.forEach((k, l) -> low.put(k, l.stream().sorted(java.util.Comparator.comparingDouble(Bin::price)).limit(OFFERS)
                .map(b -> new double[]{b.price(), b.count()}).toArray(double[][]::new)));
        return low;
    }

    /** true si le maire actuel a l'avantage QUAD TAXES (Derpy) ; null = rien de neuf. */
    public Boolean quadTaxes() throws Exception {
        JsonObject root = get("https://api.hypixel.net/v2/resources/skyblock/election");
        return root == null ? null : quadTaxes(root);
    }

    static boolean quadTaxes(JsonObject root) {
        JsonObject mayor = root.getAsJsonObject("mayor");
        if (mayor == null || !mayor.has("perks")) return false;
        for (JsonElement p : mayor.getAsJsonArray("perks"))
            if (p.getAsJsonObject().get("name").getAsString().toUpperCase(java.util.Locale.ROOT).contains("QUAD TAXES")) return true;
        return false;
    }

    /** Ventes BIN terminees depuis le dernier appel (items "propres"). Appel reseau : a faire SANS verrou. */
    public List<Sale> fetchEnded() throws Exception {
        JsonObject o = get(BASE + "auctions_ended");
        if (o == null) return List.of();
        List<Sale> sold = new java.util.ArrayList<>();
        Set<String> batch = new HashSet<>();
        for (JsonElement el : o.getAsJsonArray("auctions")) {
            JsonObject a = el.getAsJsonObject();
            String aid = a.get("auction_id").getAsString();
            batch.add(aid);
            if (!seenEnded.add(aid)) continue;
            bins.remove(aid);   // vendue : elle ne fait plus le prix
            if (!a.has("bin") || !a.get("bin").getAsBoolean()) continue;
            try {
                var root = NbtMini.parseGzip(Base64.getDecoder().decode(a.get("item_bytes").getAsString()));
                var extra = NbtMini.extraAttributes(root);
                String id = soldAs(extra);
                if (id == null) continue;
                sold.add(new Sale(id, a.get("price").getAsDouble() / NbtMini.count(root)));
            } catch (Exception ignored) { }
        }
        if (seenEnded.size() > 5000) seenEnded.retainAll(batch);   // on garde la derniere liste : sinon ses ventes seraient comptees deux fois
        return sold;
    }
}
