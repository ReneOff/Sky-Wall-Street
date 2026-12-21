package com.skyflip.core;

import java.util.*;

/** Ventes AH par jour, comptees pendant que le jeu tourne (le temps observe est compte aussi). */
public final class AhVolume {
    private static final long HOUR = 3_600_000L;
    private static final long MIN_OBSERVED = 6 * HOUR;

    public Map<String, Map<Long, Integer>> sales = new HashMap<>();
    public Map<Long, Long> observedMs = new HashMap<>();
    public long lastObserve = 0;

    public void observe(long now) {
        if (lastObserve > 0) {
            long gap = Math.min(now - lastObserve, 150_000L);
            if (gap > 0) observedMs.merge(now / HOUR, gap, Long::sum);
        }
        lastObserve = now;
        prune(now);
    }

    public void recordSale(String id, long ts) {
        sales.computeIfAbsent(Ids.norm(id), k -> new HashMap<>()).merge(ts / HOUR, 1, Integer::sum);
    }

    private void prune(long now) {
        long minHour = now / HOUR - 48;
        observedMs.keySet().removeIf(h -> h < minHour);
        sales.values().forEach(m -> m.keySet().removeIf(h -> h < minHour));
        sales.values().removeIf(Map::isEmpty);
    }

    /** Ventes/jour (fenetre glissante 24h) ; -1 tant que moins de 6h d'observation. */
    public double salesPerDay(String id, long now) {
        long fromHour = now / HOUR - 23;
        long obs = 0;
        for (Map.Entry<Long, Long> e : observedMs.entrySet()) if (e.getKey() >= fromHour) obs += e.getValue();
        if (obs < MIN_OBSERVED) return -1;
        long count = 0;
        Map<Long, Integer> m = sales.get(Ids.norm(id));
        if (m != null) for (Map.Entry<Long, Integer> e : m.entrySet()) if (e.getKey() >= fromHour) count += e.getValue();
        return count * (24.0 * HOUR) / obs;
    }

    public long observedHours(long now) {
        long fromHour = now / HOUR - 23, obs = 0;
        for (Map.Entry<Long, Long> e : observedMs.entrySet()) if (e.getKey() >= fromHour) obs += e.getValue();
        return obs / HOUR;
    }
}
