package com.skyflip.core;

import java.util.HashMap;
import java.util.Map;

/**
 * Prix "normal" de chaque item : moyenne glissante (constante de temps 24 h) du prix d'offre.
 * Un prix qui s'envole bien au-dessus de cette moyenne est un signe de manipulation.
 * Sauvegarde sur disque : la moyenne survit aux redemarrages (mais le mod doit avoir tourne quelques heures).
 */
public final class PriceHistory {
    /** id -> {moyenne, premiere observation (ms), derniere observation (ms)} */
    public Map<String, double[]> d = new HashMap<>();

    private static final double TAU_MS = 24 * 3600 * 1000.0;

    public synchronized void observe(String id, double price, long now) {
        if (!(price > 0)) return;
        String k = Ids.norm(id);
        double[] e = d.get(k);
        if (e == null) { d.put(k, new double[]{price, now, now}); return; }
        double dt = Math.max(0, Math.min(now - e[2], TAU_MS));
        double alpha = 1 - Math.exp(-dt / TAU_MS);
        e[0] += (price - e[0]) * alpha;
        e[2] = now;
    }

    /** Moyenne recente, ou NaN s'il n'y a pas assez d'historique. */
    public synchronized double baseline(String id, long now, double minHours) {
        double[] e = d.get(Ids.norm(id));
        if (e == null || now - e[1] < minHours * 3600_000.0) return Double.NaN;
        return e[0];
    }

    public synchronized int size() { return d.size(); }

    /** Copie pour la sauvegarde (le serialiseur ne doit pas parcourir la table pendant qu'un autre thread l'ecrit). */
    public synchronized PriceHistory copy() {
        PriceHistory c = new PriceHistory();
        for (Map.Entry<String, double[]> e : d.entrySet()) c.d.put(e.getKey(), e.getValue().clone());
        return c;
    }
}
