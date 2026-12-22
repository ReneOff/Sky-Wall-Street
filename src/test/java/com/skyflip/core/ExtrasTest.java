package com.skyflip.core;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ExtrasTest {
    @Test void prixTapes() {
        assertEquals(1500, Fmt.parse("1 500"));
        assertEquals(1_200_000, Fmt.parse("1,2m"), 1e-6);
        assertEquals(2.5e9, Fmt.parse("2.5b"), 1e-3);
        for (String bad : List.of("", "k", "abc", "1m2", "-5", "1,2,3")) assertEquals(0, Fmt.parse(bad), bad);
    }

    @Test void messagesDuJeu() {
        GameText.Done d = GameText.sale("§6[Bazaar] §7Your §aSell Offer §7for §a1,280§7x §fEnchanted Coal §7was filled!");
        assertEquals("bz", d.kind());
        assertEquals("1 280 x Enchanted Coal", d.body());
        assertEquals("Achat Bazaar terminé", GameText.sale("[Bazaar] Your Buy Order for 64x Coal was filled! [Go To Orders]").title());
        d = GameText.sale("[Auction] SomePlayer bought Aspect of the End for 95,000 coins CLICK");
        assertEquals("Aspect of the End pour 95 000 coins", d.body());
        // un joueur qui ecrit la meme chose dans le chat ne declenche rien
        assertNull(GameText.sale("[MVP+] Troll: [Bazaar] Your Sell Offer for 64x Coal was filled!"));
        assertNull(GameText.sale("[Bazaar] Claiming order..."));
        assertEquals((3 * 3600 + 20 * 60 + 59) * 1000L, GameText.forgeMs("Time Remaining: 3h 20m"));
        assertEquals(65_000, GameText.forgeMs("§7Time Remaining: §a1m 5s"));
        assertEquals(-1, GameText.forgeMs("Completed!"));
        assertTrue(GameText.fight(" ⏣ The Catacombs (F7)"));
        assertTrue(GameText.fight("Slay the boss!"));
        assertFalse(GameText.fight(" ⏣ Village"));
    }

    @Test void derniereVisite() {
        Visits v = new Visits();
        v.open(0);
        assertNull(v.change(Map.of()));
        v.close(new Visits.Snap(1000, new HashMap<>(Map.of("COAL", new double[]{100, 2}, "GONE", new double[]{10, 5}, "NOPRICE", new double[]{3, 0}))));
        v.open(1000 + Visits.SAME_MS);
        assertNull(v.base, "rouvrir aussitot continue la visite");
        v.open(1001 + Visits.SAME_MS);
        Visits.Change c = v.change(Map.of("COAL", new double[]{150, 3}, "NEW", new double[]{2, 10}, "NOPRICE", new double[]{3, 1e9}));
        assertEquals(100, c.prices(), 1e-9);                  // 100 charbons, +1 chacun
        assertEquals(50 * 3 + 20 - 50, c.stock(), 1e-9);      // +50 charbons, 2 nouveaux, 10 partis
    }

    @Test void listeDeCourses() {
        PriceBook pb = new PriceBook();
        pb.putBz("COAL", new PriceBook.Bz(3, 1.9, 1e6, 1e6));
        Advisor.Step a = new Advisor.Step("CRAFT", "A", 1, 0, 0, 0, 0, 1, 0, Map.of("COAL", 100L)), b = new Advisor.Step("CRAFT", "B", 1, 0, 0, 0, 0, 1, 0, Map.of("COAL", 80L));
        Map<String, Long> stock = Map.of("COAL", 100L);       // assez pour chacun, pas pour les deux
        Track ta = Track.of(List.of(a), k -> stock.getOrDefault(k, 0L)), tb = Track.of(List.of(b), k -> stock.getOrDefault(k, 0L));
        ta.update(k -> stock.getOrDefault(k, 0L), 1);
        tb.update(k -> stock.getOrDefault(k, 0L), 1);
        List<Ui.Card> l = Views.shopping(new Views.Ctx(new Config(), pb, null, stock, new SackState(), new Portfolio(), new PriceWatch(), id -> id, 1, "", null, null, List.of(ta, tb)));
        assertEquals(1, l.size());
        assertEquals("80", l.get(0).badge());
        assertEquals(80 * 2.0, l.get(0).value(), 1e-9);
    }

    @Test void gainParHeure() {
        Advisor.Step f = new Advisor.Step("FORGE", "X", 2, 0, 0, 7200, 0, 2, 3600, Map.of());
        Ui.Card k = new Ui.Card("item", "X", "X", "", "", Ui.Tone.GOOD, false, 500, List.of(), List.of());
        assertEquals(-1, k.perHour());
        assertEquals(250, k.withSteps(List.of(f)).perHour(), 1e-9);
    }

    @Test void prixChoisi() {
        assertTrue(new Config.Target(1500, true).hit(1500));
        assertFalse(new Config.Target(1500, true).hit(1499));
        assertTrue(new Config.Target(1500, false).hit(1400));
        assertFalse(new Config.Target(1500, false).hit(0), "prix inconnu");
    }
}
