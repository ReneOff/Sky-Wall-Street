package com.skyflip.core;

import java.util.*;

/** Suivi du prix a l'obtention (lots FIFO) pour les alertes de hausse. */
public final class Portfolio {
    public static final class Lot {
        public long qty;
        public double unitValue;
        public long ts;
        public boolean estimated;

        public Lot() {}
        public Lot(long qty, double unitValue, long ts, boolean estimated) {
            this.qty = qty; this.unitValue = unitValue; this.ts = ts; this.estimated = estimated;
        }
    }

    public record Alert(String item, long qty, double basis, double current, double risePct, double gain) {}

    public Map<String, List<Lot>> lots = new HashMap<>();
    public Map<String, Double> lastAlertRise = new HashMap<>();

    /** Date du plus vieux lot suivi (0 si rien). */
    public long oldestTs(String item) {
        List<Lot> l = lots.get(Ids.norm(item));
        if (l == null || l.isEmpty()) return 0;
        long t = Long.MAX_VALUE;
        for (Lot x : l) t = Math.min(t, x.ts);
        return t;
    }

    /** true si une partie du prix d'obtention est estimee (item deja present avant que le mod le voie). */
    public boolean hasEstimated(String item) {
        List<Lot> l = lots.get(Ids.norm(item));
        if (l == null) return false;
        for (Lot x : l) if (x.estimated) return true;
        return false;
    }

    /** Copie independante (pour calculer sans bloquer le jeu). */
    public Portfolio copy() {
        Portfolio c = new Portfolio();
        for (Map.Entry<String, List<Lot>> e : lots.entrySet()) {
            List<Lot> l = new ArrayList<>();
            for (Lot x : e.getValue()) l.add(new Lot(x.qty, x.unitValue, x.ts, x.estimated));
            c.lots.put(e.getKey(), l);
        }
        c.lastAlertRise.putAll(lastAlertRise);
        return c;
    }

    public void add(String item, long qty, double unitValue, long ts) {
        if (qty <= 0) return;
        lots.computeIfAbsent(Ids.norm(item), k -> new ArrayList<>()).add(new Lot(qty, unitValue, ts, false));
    }

    /** Retire qty (FIFO : les plus vieux lots partent en premier). */
    public void remove(String item, long qty) {
        List<Lot> l = lots.get(Ids.norm(item));
        if (l == null) return;
        long left = qty;
        Iterator<Lot> it = l.iterator();
        while (it.hasNext() && left > 0) {
            Lot lot = it.next();
            long take = Math.min(lot.qty, left);
            lot.qty -= take;
            left -= take;
            if (lot.qty <= 0) it.remove();
        }
        if (l.isEmpty()) { lots.remove(Ids.norm(item)); lastAlertRise.remove(Ids.norm(item)); }
    }

    public long tracked(String item) {
        List<Lot> l = lots.get(Ids.norm(item));
        if (l == null) return 0;
        long s = 0;
        for (Lot x : l) s += x.qty;
        return s;
    }

    /** Recalage sur la quantite reelle lue dans le GUI : corrige toute derive. */
    public void sync(String item, long actualQty, double currentUnitValue, long ts) {
        long t = tracked(item);
        if (actualQty > t) {
            if (currentUnitValue > 0)
                lots.computeIfAbsent(Ids.norm(item), k -> new ArrayList<>())
                        .add(new Lot(actualQty - t, currentUnitValue, ts, true));
        } else if (actualQty < t) {
            remove(item, t - actualQty);
        }
    }

    public double avgBasis(String item) {
        List<Lot> l = lots.get(Ids.norm(item));
        if (l == null) return 0;
        double v = 0; long q = 0;
        for (Lot x : l) { v += x.unitValue * x.qty; q += x.qty; }
        return q == 0 ? 0 : v / q;
    }

    public Alert check(String item, double currentUnitValue, Config cfg) {
        String id = Ids.norm(item);
        long q = tracked(id);
        double basis = avgBasis(id);
        if (q <= 0 || basis <= 0 || currentUnitValue <= 0) return null;
        double rise = currentUnitValue / basis - 1;
        double gain = (currentUnitValue - basis) * q;
        Double last = lastAlertRise.get(id);
        if (rise < cfg.alertRisePct / 2) lastAlertRise.remove(id);
        if (rise >= cfg.alertRisePct && gain >= cfg.alertMinGainCoins
                && (last == null || rise >= last + cfg.alertStepPct)) {
            lastAlertRise.put(id, rise);
            return new Alert(id, q, basis, currentUnitValue, rise, gain);
        }
        return null;
    }
}
