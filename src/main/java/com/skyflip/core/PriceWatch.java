package com.skyflip.core;

import java.util.*;

/** Detecte les changements de prix des items de tes sacks entre deux mises a jour du marche. */
public final class PriceWatch {
    public record Move(String item, double from, double to, double pct, long ts) {}

    private final Map<String, Double> last = new HashMap<>();
    private final Deque<Move> moves = new ArrayDeque<>();

    /** unitValues : valeur nette par unite maintenant. Renvoie les nouveaux mouvements >= minPct. */
    public synchronized List<Move> update(Map<String, Double> unitValues, long now, double minPct) {
        List<Move> fresh = new ArrayList<>();
        for (Map.Entry<String, Double> e : unitValues.entrySet()) {
            double v = e.getValue();
            Double old = last.put(e.getKey(), v);
            if (old == null || old <= 0 || v <= 0) continue;
            double pct = v / old - 1;
            if (Math.abs(pct) >= minPct) fresh.add(new Move(e.getKey(), old, v, pct, now));
        }
        last.keySet().retainAll(unitValues.keySet());
        for (Move m : fresh) {
            moves.addFirst(m);
            while (moves.size() > 60) moves.removeLast();
        }
        return fresh;
    }

    public synchronized List<Move> recent() { return new ArrayList<>(moves); }
}
