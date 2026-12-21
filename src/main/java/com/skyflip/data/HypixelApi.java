package com.skyflip.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skyflip.core.AhVolume;
import com.skyflip.core.Ids;
import com.skyflip.core.NbtMini;
import com.skyflip.core.PriceBook;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Appels a l'API publique Hypixel (endpoints sans cle : bazaar, auctions, auctions_ended). */
public final class HypixelApi {
    private static final String BASE = "https://api.hypixel.net/v2/skyblock/";
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final Set<String> seenEnded = new HashSet<>();

    private JsonObject get(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20))
                .header("User-Agent", "SkyWallStreet/1").GET().build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) throw new IllegalStateException("HTTP " + res.statusCode() + " sur " + url);
        JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
        if (o.has("success") && !o.get("success").getAsBoolean()) throw new IllegalStateException("success=false sur " + url);
        return o;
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
     * Renvoie lastUpdated d'Hypixel (ms) : l'heure reelle des prix, pas celle de notre requete (0 si absent).
     */
    public long loadBazaar(PriceBook pb) throws Exception {
        JsonObject root = get(BASE + "bazaar");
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

    /** BIN le plus bas par item "propre" (toutes les pages ; a faire rarement). */
    public void loadLowestBins(PriceBook pb) throws Exception {
        JsonObject first = get(BASE + "auctions?page=0");
        int pages = first.get("totalPages").getAsInt();
        Map<String, Double> lowest = new HashMap<>();
        for (int page = 0; page < pages; page++) {
            JsonObject o = page == 0 ? first : get(BASE + "auctions?page=" + page);
            for (JsonElement el : o.getAsJsonArray("auctions")) {
                JsonObject a = el.getAsJsonObject();
                if (!a.has("bin") || !a.get("bin").getAsBoolean()) continue;
                if (a.has("claimed") && a.get("claimed").getAsBoolean()) continue;
                try {
                    var root = NbtMini.parseGzip(Base64.getDecoder().decode(a.get("item_bytes").getAsString()));
                    var extra = NbtMini.extraAttributes(root);
                    if (!NbtMini.isClean(extra)) continue;
                    String id = Ids.norm(NbtMini.skyblockId(extra));
                    lowest.merge(id, a.get("starting_bid").getAsDouble() / NbtMini.count(root), Math::min);
                } catch (Exception ignored) { }
            }
            Thread.sleep(150);
        }
        lowest.forEach(pb::putAhLowestBin);
    }

    /** true si le maire actuel a l'avantage QUAD TAXES (Derpy). */
    public boolean quadTaxes() throws Exception { return quadTaxes(get("https://api.hypixel.net/v2/resources/skyblock/election")); }

    static boolean quadTaxes(JsonObject root) {
        JsonObject mayor = root.getAsJsonObject("mayor");
        if (mayor == null || !mayor.has("perks")) return false;
        for (JsonElement p : mayor.getAsJsonArray("perks"))
            if (p.getAsJsonObject().get("name").getAsString().toUpperCase(java.util.Locale.ROOT).contains("QUAD TAXES")) return true;
        return false;
    }

    /** Ventes BIN terminees depuis le dernier appel (ID des items "propres"). Appel reseau : a faire SANS verrou. */
    public java.util.List<String> fetchEnded() throws Exception {
        JsonObject o = get(BASE + "auctions_ended");
        java.util.List<String> sold = new java.util.ArrayList<>();
        Set<String> batch = new HashSet<>();
        for (JsonElement el : o.getAsJsonArray("auctions")) {
            JsonObject a = el.getAsJsonObject();
            String aid = a.get("auction_id").getAsString();
            batch.add(aid);
            if (!seenEnded.add(aid)) continue;
            if (!a.has("bin") || !a.get("bin").getAsBoolean()) continue;
            try {
                var root = NbtMini.parseGzip(Base64.getDecoder().decode(a.get("item_bytes").getAsString()));
                var extra = NbtMini.extraAttributes(root);
                if (!NbtMini.isClean(extra)) continue;
                sold.add(NbtMini.skyblockId(extra));
            } catch (Exception ignored) { }
        }
        if (seenEnded.size() > 5000) seenEnded.retainAll(batch);   // on garde la derniere liste : sinon ses ventes seraient comptees deux fois
        return sold;
    }
}
