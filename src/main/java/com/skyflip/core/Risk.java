package com.skyflip.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Detection de prix suspects (manipulation, pic ponctuel, marche vide).
 * Ce sont des signaux, pas des preuves : l'item reste affiche, a risque du joueur. Deux niveaux : suspect (badge) quand le prix
 * ressemble a une manipulation, a surveiller (simple note) quand le marche est seulement calme ; sinon presque tout aurait le badge.
 */
public final class Risk {
    private Risk() {}

    /** Une raison ; strong = suffit a rendre le prix suspect. */
    public record Reason(String text, boolean strong) {}

    /** Une raison forte, ou deux faibles ensemble (ex. grand ecart sur un marche vide). */
    public static boolean suspect(List<Reason> r) { return r.size() > 1 || r.stream().anyMatch(Reason::strong); }

    public static String text(List<Reason> r) { return String.join(". ", r.stream().map(Reason::text).toList()) + (r.isEmpty() ? "" : "."); }

    /** Raisons (texte court) pour lesquelles le prix de vente de cet item est peu fiable ; liste vide = RAS. */
    public static List<Reason> assess(String rawId, PriceBook pb, PriceHistory hist, Config cfg, long now) {
        List<Reason> r = new ArrayList<>();
        if (pb == null) return r;
        String id = Ids.norm(rawId);
        PriceBook.Bz b = pb.bz(id);
        if (b != null && b.lowestAsk() > 0) {
            if (b.highestBid() <= 0) {
                r.add(new Reason("Aucun ordre d'achat : rien ne prouve que quelqu'un paierait ce prix", true));
            } else {
                double spread = b.lowestAsk() / b.highestBid() - 1;
                if (spread > cfg.riskSpread)
                    r.add(new Reason("Vendu " + Fmt.coins(b.lowestAsk()) + " mais les acheteurs n'offrent que " + Fmt.coins(b.highestBid()), spread > 1));
            }
            if (b.instantBuysPerDay() < cfg.riskMinBzVolume)
                r.add(new Reason("Peu d'achats : " + Math.round(b.instantBuysPerDay()) + " par jour", false));
            spike(r, id, b.lowestAsk(), hist, cfg, now);
        } else {
            Double bin = pb.ahBin(id);
            if (bin != null && bin > 0) {
                PriceBook.Valuation v = pb.sell(id, cfg);
                if (v != null && v.volumeKnown() && v.demandPerDay() < cfg.riskMinAhSales)
                    r.add(new Reason("Moins de " + Math.round(cfg.riskMinAhSales) + " ventes par jour à l'AH : le prix peut bouger", false));
                spike(r, id, bin, hist, cfg, now);
            }
        }
        return r;
    }

    private static void spike(List<Reason> r, String id, double price, PriceHistory hist, Config cfg, long now) {
        if (hist == null) return;
        double base = hist.baseline(id, now, cfg.riskMinHistoryHours);
        if (Double.isNaN(base) || base <= 0) return;
        double up = price / base - 1;
        if (up > cfg.riskSpikePct)
            r.add(new Reason("Prix monté de " + Math.round(up * 100) + "% au-dessus de sa moyenne récente (" + Fmt.coins(base) + ") : il peut retomber", true));
    }
}
