package com.skyflip.core;

import java.util.*;

/** Ventes AH par jour, comptees pendant que le jeu tourne (le temps observe est compte aussi). */
public final class AhVolume {
    private static final long HOUR = 3_600_000L;
    private static final long MIN_OBSERVED = 6 * HOUR;
    /** Une semaine : quelqu'un qui joue 1 h par jour atteint les 6 h. */
    private static final long WINDOW_H = 7 * 24;

    public Map<String, Map<Long, Integer>> sales = new HashMap<>();
    public Map<Long, Long> observedMs = new HashMap<>();
    public long lastObserve = 0;
    /** Derniers prix vraiment payes, a l'unite (le plus recent a la fin). */
    public Map<String, List<Double>> paid = new HashMap<>();
    private static final int PAID = 15;

    public void observe(long now) {
        if (lastObserve > 0) {
            long gap = Math.min(now - lastObserve, 150_000L);
            if (gap > 0) observedMs.merge(now / HOUR, gap, Long::sum);
        }
        lastObserve = now;
        prune(now);
    }

    public void recordSale(String id, double price, long ts) {
        List<Double> p = paid.computeIfAbsent(Ids.norm(id), k -> new ArrayList<>());
        p.add(price);
        if (p.size() > PAID) p.remove(0);
        sales.computeIfAbsent(Ids.norm(id), k -> new HashMap<>()).merge(ts / HOUR, 1, Integer::sum);
    }

    private void prune(long now) {
        long minHour = now / HOUR - WINDOW_H;
        observedMs.keySet().removeIf(h -> h < minHour);
        sales.values().forEach(m -> m.keySet().removeIf(h -> h < minHour));
        sales.values().removeIf(Map::isEmpty);
        paid.keySet().retainAll(sales.keySet());
    }

    /** Prix paye d'habitude (mediane des dernieres ventes) ; NaN sous 3 ventes. */
    public double usualPaid(String id) {
        List<Double> p = paid.getOrDefault(Ids.norm(id), List.of());
        return p.size() < 3 ? Double.NaN : p.stream().sorted().toList().get((p.size() - 1) / 2);
    }

    /** Ventes/jour (fenetre glissante de 7 jours) ; -1 tant que moins de 6 h d'observation. */
    public double salesPerDay(String id, long now) {
        long fromHour = now / HOUR - WINDOW_H + 1;
        long obs = 0;
        for (Map.Entry<Long, Long> e : observedMs.entrySet()) if (e.getKey() >= fromHour) obs += e.getValue();
        if (obs < MIN_OBSERVED) return -1;
        long count = 0;
        Map<Long, Integer> m = sales.get(Ids.norm(id));
        if (m != null) for (Map.Entry<Long, Integer> e : m.entrySet()) if (e.getKey() >= fromHour) count += e.getValue();
        return count * (24.0 * HOUR) / obs;
    }

}
