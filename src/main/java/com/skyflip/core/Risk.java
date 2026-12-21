package com.skyflip.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Detection de prix suspects (manipulation, pic ponctuel, marche vide).
 * Ce sont des signaux, pas des preuves : l'item reste affiche avec un badge attention, a risque du joueur.
 */
public final class Risk {
    private Risk() {}

    /** Raisons (texte court) pour lesquelles le prix de vente de cet item est peu fiable ; liste vide = RAS. */
    public static List<String> assess(String rawId, PriceBook pb, PriceHistory hist, Config cfg, long now) {
        List<String> r = new ArrayList<>();
        if (pb == null) return r;
        String id = Ids.norm(rawId);
        PriceBook.Bz b = pb.bz(id);
        if (b != null && b.lowestAsk() > 0) {
            if (b.highestBid() <= 0) {
                r.add("Aucun ordre d'achat : personne n'a prouve qu'il paierait ce prix");
            } else {
                double spread = b.lowestAsk() / b.highestBid() - 1;
                if (spread > cfg.riskSpread)
                    r.add("Ecart de +" + Math.round(spread * 100) + "% entre l'offre de vente (" + Fmt.coins(b.lowestAsk())
                            + ") et l'ordre d'achat (" + Fmt.coins(b.highestBid()) + ") : le prix affiche n'est pas confirme");
            }
            if (b.instantBuysPerDay() < cfg.riskMinBzVolume)
                r.add("Tres peu d'achats par jour (" + Math.round(b.instantBuysPerDay()) + ") : marche facile a manipuler");
            spike(r, id, b.lowestAsk(), hist, cfg, now);
        } else {
            Double bin = pb.ahBin(id);
            if (bin != null && bin > 0) {
                PriceBook.Valuation v = pb.sell(id, cfg);
                if (v != null && v.volumeKnown() && v.demandPerDay() < cfg.riskMinAhSales)
                    r.add("Moins de " + Math.round(cfg.riskMinAhSales) + " ventes par jour a l'AH : le prix BIN n'est pas fiable");
                spike(r, id, bin, hist, cfg, now);
            }
        }
        return r;
    }

    private static void spike(List<String> r, String id, double price, PriceHistory hist, Config cfg, long now) {
        if (hist == null) return;
        double base = hist.baseline(id, now, cfg.riskMinHistoryHours);
        if (Double.isNaN(base) || base <= 0) return;
        double up = price / base - 1;
        if (up > cfg.riskSpikePct)
            r.add("Prix +" + Math.round(up * 100) + "% au-dessus de sa moyenne recente (" + Fmt.coins(base) + ") : pic, peut retomber");
    }
}
