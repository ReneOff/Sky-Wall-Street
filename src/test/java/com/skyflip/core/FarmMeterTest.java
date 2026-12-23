package com.skyflip.core;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FarmMeterTest {
    private static List<FarmMeter.Gain> g(String id, long q, double v) { return List.of(new FarmMeter.Gain(id, q, v)); }

    @Test
    void coinsParHeureSansLesPauses() {
        FarmMeter m = new FarmMeter();
        long t = 1_000_000;
        m.add(g("COAL", 100, 10), t, 30);                         // 30 s couvertes par le premier message
        assertTrue(Double.isNaN(m.perHour()));
        for (int i = 1; i <= 7; i++) m.add(g("COAL", 100, 10), t + i * 30_000, 30);
        assertEquals(240_000, m.activeMs());
        assertEquals(8000, m.coins(), 1e-9);
        assertEquals(120_000, m.perHour(), 1e-6);
        m.add(g("COAL", -500, 10), t + 220_000, 30);              // vente : ne fait pas baisser le farm
        assertEquals(8000, m.coins(), 1e-9);
        m.add(g("COAL", 100, 10), t + 3_000_000, 30);             // apres une longue pause
        assertEquals(270_000, m.activeMs());
        m.add(List.of(new FarmMeter.Gain("COAL", -160, 10), new FarmMeter.Gain("ENCHANTED_COAL", 1, 2000)), t + 3_010_000, 10);
        assertEquals(9400, m.coins(), 1e-9);                      // super craft : + 2000 - 1600
        assertEquals("COAL", m.top(1).get(0).getKey());
        assertTrue(m.idle(t + 9_000_000));
    }
}
