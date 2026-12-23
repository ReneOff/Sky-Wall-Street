package com.skyflip.core;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.ToDoubleFunction;

/**
 * Instantane des prix. Convention Bazaar (doc Hypixel) :
 * buy_summary[0] = offre de vente la moins chere (lowestAsk), sell_summary[0] = ordre d'achat le plus haut (highestBid).
 */
public final class PriceBook {
    /** bids = carnet des ordres d'achat {prix, quantite}, du plus haut au plus bas (sert a l'insta-sell reel). */
    public record Bz(double lowestAsk, double highestBid, double instantBuysPerDay, double instantSellsPerDay, double[][] bids) {
        public Bz(double lowestAsk, double highestBid, double buys, double sells) {
            this(lowestAsk, highestBid, buys, sells, new double[][]{{highestBid, Double.MAX_VALUE}});
        }
    }

    /** net = coins encaisses (apres taxe) pour les `covered` unites que le carnet visible absorbe ; beyondBook = le reste n'est PAS compte (le jeu dit "pas assez d'ordres"). */
    public record Insta(double net, double covered, boolean beyondBook) {}

    /** netPerUnit = ce qu'on encaisse reellement apres taxes ; demandPerDay < 0 = inconnu. */
    public record Valuation(double listPrice, double netPerUnit, double demandPerDay, boolean bazaar, boolean volumeKnown) {}

    private final Map<String, Bz> bz = new HashMap<>();
    private final Map<String, Double> ahLowestBin = new HashMap<>();
    /** AH : les offres les moins cheres {prix a l'unite, quantite}, de la moins chere a la plus chere. */
    private final Map<String, double[][]> ahOffers = new HashMap<>();
    private ToDoubleFunction<String> usual = id -> Double.POSITIVE_INFINITY;
    private ToDoubleFunction<String> ahSalesPerDay = id -> -1;

    private volatile Map<String, Double> npc = Map.of();

    public void setNpc(Map<String, Double> prices) { npc = prices; }
    /** Prix d'un marchand (PNJ) pour une unite, 0 si aucun ne l'achete. */
    public double npc(String id) { return npc.getOrDefault(Ids.norm(id), 0.0); }
    /** Ce que vaut vraiment une unite possedee : le meilleur entre le marche et un marchand. Sert a ne jamais conseiller un craft a perte. */
    public double worth(String id, Config cfg) {
        Valuation v = sell(id, cfg);
        return Math.max(v == null ? 0 : v.netPerUnit(), npc(id));
    }

    public void putBz(String id, Bz b) { bz.put(Ids.norm(id), b); }
    public void putAhLowestBin(String id, double bin) { putAhOffers(id, new double[][]{{bin, Double.MAX_VALUE}}); }
    public void putAhOffers(String id, double[][] offers) { ahLowestBin.put(Ids.norm(id), offers[0][0]); ahOffers.put(Ids.norm(id), offers); }
    public double[][] ahOffers(String id) { return ahOffers.getOrDefault(Ids.norm(id), new double[0][]); }
    /** Prix habituel d'un item, NaN = pas encore connu. */
    public void setUsualSource(ToDoubleFunction<String> f) { usual = f; }
    public void setAhSalesSource(ToDoubleFunction<String> f) { this.ahSalesPerDay = f; }
    public boolean hasBz(String id) { return bz.containsKey(Ids.norm(id)); }
    public Bz bz(String id) { return bz.get(Ids.norm(id)); }
    public Double ahBin(String id) { return ahLowestBin.get(Ids.norm(id)); }
    public Set<String> bzIds() { return new HashSet<>(bz.keySet()); }
    public Set<String> ahIds() { return new HashSet<>(ahLowestBin.keySet()); }
    /** Ou l'item se vend, comme dans sell() : "bz", "ah", ou "" si aucun prix. */
    public String market(String id) {
        Bz b = bz(id);
        return b != null && (b.lowestAsk() > 0 || b.highestBid() > 0) ? "bz" : ahBin(id) != null ? "ah" : "";
    }
    public int bzSize() { return bz.size(); }
    public int ahSize() { return ahLowestBin.size(); }

    public static double ahNet(double price) { return ahNet(price, 1); }

    /** claimMult = 4 quand Derpy est maire : seule la taxe de collecte est multipliee, pas les frais de mise en vente. */
    public static double ahNet(double price, double claimMult) {
        double claim = price >= 1_000_000 ? Math.min(0.01 * claimMult * price, price - 1_000_000) / price : 0.0; // la taxe de collecte ne fait pas passer sous 1M
        double creation = price < 10_000_000 ? 0.01 : price < 100_000_000 ? 0.02 : 0.025;
        return price * (1 - claim - creation);
    }

    /** Valeur de vente en sell offer (BZ) ou BIN (AH). null = pas de marche connu. */
    public Valuation sell(String rawId, Config cfg) {
        String id = Ids.norm(rawId);
        Bz b = bz.get(id);
        if (b != null && b.lowestAsk() > 0) {
            double list = Math.round((b.lowestAsk() - cfg.undercut) * 10) / 10.0;   // pas de prix du Bazaar : 0.1
            if (list <= b.highestBid()) list = b.lowestAsk();
            double net = list * (1 - cfg.bzTaxNow());
            return new Valuation(list, net, b.instantBuysPerDay(), true, true);
        }
        if (b != null && b.highestBid() > 0)   // aucune offre de vente : seul le prix des acheteurs est sur
            return new Valuation(b.highestBid(), b.highestBid() * (1 - cfg.bzTaxNow()), b.instantBuysPerDay(), true, true);
        Double bin = ahLowestBin.get(id);
        if (bin != null && bin > 0) {
            double list = bin * (1 - cfg.ahUndercutPct);
            double sales = ahSalesPerDay.applyAsDouble(id);
            return new Valuation(list, ahNet(list, cfg.taxMult), sales, false, sales >= 0);
        }
        return null;
    }

    /** Au-dela de cet ecart, le prix du moment n'est pas celui auquel l'item se vend d'habitude. */
    private static final double MAX_OVER_USUAL = 1.05;

    /**
     * Prix de vente retenu pour un craft : celui du moment, ramene au prix habituel s'il est au-dessus. Une seule annonce trop chere
     * a l'AH (ou un prix gonfle) ferait sinon passer un mauvais craft pour le meilleur. Prix habituel inconnu a l'AH : vente pas sure.
     */
    public Valuation craftSale(String id, Config cfg) {
        Valuation v = sell(id, cfg);
        if (v == null) return null;
        double u = usual.applyAsDouble(Ids.norm(id));
        if (Double.isNaN(u)) return v.bazaar() ? v : new Valuation(v.listPrice(), v.netPerUnit(), v.demandPerDay(), false, false);
        if (v.listPrice() <= u * MAX_OVER_USUAL) return v;
        return new Valuation(u, v.bazaar() ? u * (1 - cfg.bzTaxNow()) : ahNet(u, cfg.taxMult), v.demandPerDay(), v.bazaar(), v.volumeKnown());
    }

    /** Insta-sell de qty unites : on mange le carnet d'ordres d'achat niveau par niveau, puis taxe Bazaar. null = impossible. */
    public Insta instaSell(String rawId, long qty, Config cfg) {
        Bz b = bz.get(Ids.norm(rawId));
        if (b == null || b.highestBid() <= 0 || qty <= 0) return null;
        double gross = 0, left = qty;
        for (double[] lv : b.bids()) {
            double take = Math.min(left, lv[1]);
            gross += take * lv[0];
            left -= take;
            if (left <= 0) break;
        }
        return new Insta(gross * (1 - cfg.bzTaxNow()), qty - left, left > 0);
    }

    /** Cout total de qty ingredients manquants : buy order au BZ, les BIN les moins chers a l'AH. NaN = introuvable, ou pas assez en vente. */
    public double buyCost(String rawId, long qty, Config cfg) {
        String id = Ids.norm(rawId);
        Bz b = bz.get(id);
        if (b != null) {
            if (b.highestBid() > 0) return qty * (b.highestBid() + cfg.undercut);
            if (b.lowestAsk() > 0) return qty * b.lowestAsk();
            return Double.NaN;
        }
        double cost = 0, left = qty;
        for (double[] o : ahOffers(id)) {
            double take = Math.min(left, o[1]);
            cost += take * o[0];
            left -= take;
            if (left <= 0) return cost;
        }
        return Double.NaN;
    }
}
