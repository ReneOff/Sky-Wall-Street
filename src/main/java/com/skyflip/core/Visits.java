package com.skyflip.core;

import java.util.HashMap;
import java.util.Map;

/** Ce que le stock a gagne ou perdu en valeur depuis la derniere visite du menu. */
public final class Visits {
    /** Rouvrir le menu dans la demi-heure continue la meme visite : sinon la comparaison serait toujours "il y a 10 s". */
    static final long SAME_MS = 30 * 60_000L;

    public static final class Snap {
        public long ts;
        /** id -> {quantite, valeur a l'unite, taxe deduite} */
        public Map<String, double[]> items = new HashMap<>();
        public Snap() {}
        public Snap(long ts, Map<String, double[]> items) { this.ts = ts; this.items = items; }
    }

    /** base = la visite a laquelle on compare ; last = la derniere fermeture du menu. */
    public Snap base, last;

    /** since = date de la visite comparee ; prices = effet des prix, stock = effet de ce qui est entre ou sorti. */
    public record Change(long since, double prices, double stock) {
        public double total() { return prices + stock; }
    }

    public void open(long now) { if (last != null && now - last.ts > SAME_MS) base = last; }

    public void close(Snap s) { last = s; }

    /** null si aucune visite a comparer. Un item sans prix d'un des deux cotes ne compte pas : il fausserait le total. */
    public Change change(Map<String, double[]> now) {
        if (base == null) return null;
        double prices = 0, stock = 0;
        for (Map.Entry<String, double[]> e : now.entrySet()) {
            double[] n = e.getValue(), b = base.items.get(e.getKey());
            if (n[1] <= 0 || b != null && b[1] <= 0) continue;
            if (b != null) prices += b[0] * (n[1] - b[1]);
            stock += (n[0] - (b == null ? 0 : b[0])) * n[1];
        }
        for (Map.Entry<String, double[]> e : base.items.entrySet())
            if (!now.containsKey(e.getKey()) && e.getValue()[1] > 0) stock -= e.getValue()[0] * e.getValue()[1];
        return new Change(base.ts, prices, stock);
    }
}
