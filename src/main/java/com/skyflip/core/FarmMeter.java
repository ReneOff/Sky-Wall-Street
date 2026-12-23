package com.skyflip.core;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Compteur de farm : ce qui entre dans les sacks pendant la partie, en coins par heure de farm (pauses non comptees). */
public final class FarmMeter {
    /** Un trou plus long que ca entre deux messages est une pause. */
    static final long PAUSE_MS = 120_000;

    private final Map<String, Long> qty = new HashMap<>();
    private double coins;
    private long activeMs, last;

    public record Gain(String id, long qty, double value) {}

    /**
     * Un message [Sacks]. Un message qui ne fait que retirer (vente, retrait) est ignore ; un super craft compte pour ce qu'il
     * ajoute moins ce qu'il consomme.
     */
    public synchronized void add(List<Gain> message, long now, int windowSec) {
        if (message.stream().noneMatch(g -> g.qty() > 0)) return;
        activeMs += last == 0 || now - last > PAUSE_MS ? windowSec * 1000L : now - last;
        last = now;
        for (Gain g : message) { coins += g.qty() * g.value(); qty.merge(g.id(), g.qty(), Long::sum); }
    }

    public synchronized void reset() { qty.clear(); coins = 0; activeMs = last = 0; }

    public synchronized double coins() { return coins; }

    public synchronized long activeMs() { return activeMs; }

    /** Coins par heure ; NaN avant deux minutes de farm : le chiffre ne voudrait rien dire. */
    public synchronized double perHour() { return activeMs < 120_000 ? Double.NaN : coins * 3_600_000 / activeMs; }

    /** Rien n'est entre depuis dix minutes : le joueur fait autre chose. */
    public synchronized boolean idle(long now) { return last == 0 || now - last > 600_000; }

    /** Les n items les plus ramasses. */
    public synchronized List<Map.Entry<String, Long>> top(int n) {
        return qty.entrySet().stream().filter(e -> e.getValue() > 0).sorted(Map.Entry.<String, Long>comparingByValue().reversed()).limit(n).map(e -> Map.entry(e.getKey(), e.getValue())).toList();
    }
}
