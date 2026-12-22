package com.skyflip.core;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class AdvisorTest {
    /** Prix au hasard : le gain annonce est recalcule a part, et aucun craft conseille ne perd d'argent. */
    @Test void jamaisDeCraftAPerte() {
        Random rnd = new Random(1);
        Recipe r = new Recipe("OUT", 1, Map.of("A", 160, "B", 2));
        Config cfg = new Config();
        cfg.bzTax = 0.01125;
        int crafts = 0, refus = 0;
        for (int i = 0; i < 2000; i++) {
            double a = 1 + rnd.nextInt(100), b = 1 + rnd.nextInt(5000), out = 1 + rnd.nextInt(30_000);
            PriceBook pb = new PriceBook();
            pb.putBz("A", new PriceBook.Bz(a * 1.1, a, 1e7, 1e7));
            pb.putBz("B", new PriceBook.Bz(b * 1.1, b, 1e7, 1e7));
            pb.putBz("OUT", new PriceBook.Bz(out * 1.1, out, 1e6, 1e6));
            long haveA = 1 + rnd.nextInt(20_000), haveB = rnd.nextInt(200);
            Advisor.Advice c = new Advisor(pb, cfg, List.of(r)).advise(Map.of("A", haveA, "B", haveB)).stream()
                    .filter(x -> x.kind() == Advisor.Kind.CRAFT).findFirst().orElse(null);
            if (c == null) { refus++; continue; }
            crafts++;
            long n = c.batches(), useA = Math.min(haveA, 160 * n), useB = Math.min(haveB, 2 * n);
            double gain = n * net(out) - useA * net(a) - useB * net(b) - (160 * n - useA) * (a + 0.1) - (2 * n - useB) * (b + 0.1);
            assertEquals(gain, c.profit(), 0.01);
            assertTrue(gain > 0);
        }
        assertTrue(crafts > 100 && refus > 100, crafts + " crafts, " + refus + " refus");
    }

    /** Offre de vente 0,1 sous la moins chere (si elle reste au-dessus de l'ordre d'achat), moins la taxe. */
    private static double net(double bid) {
        double list = Math.round((bid * 1.1 - 0.1) * 10) / 10.0;
        return (list <= bid ? bid * 1.1 : list) * (1 - 0.01125);
    }

    /** Chaines au hasard : somme des sorties <= sacks, chaque etape n'utilise que des sacks ou une etape precedente, gain exact et positif. */
    @Test void chainesDepuisLesSacksSeulement() {
        Random rnd = new Random(2);
        Config cfg = new Config();
        List<Recipe> rs = List.of(new Recipe("B", 1, Map.of("A", 8), "", 600), new Recipe("C", 3, Map.of("B", 2, "X", 1)),
                new Recipe("D", 1, Map.of("C", 4, "B", 1), "", 900), new Recipe("E", 1, Map.of("X", 9)), new Recipe("F", 1, Map.of("E", 2, "D", 1)));
        int chains = 0;
        for (int i = 0; i < 1500; i++) {
            PriceBook pb = new PriceBook();
            double p = 50;
            for (String x : List.of("A", "X", "B", "E", "C", "D", "F")) { p *= 1 + rnd.nextInt(8); pb.putBz(x, new PriceBook.Bz(p * 1.1, p, 1e6, 1e6)); }
            Map<String, Long> sack = Map.of("A", (long) rnd.nextInt(5000), "X", (long) rnd.nextInt(900), "B", (long) rnd.nextInt(30));
            Map<String, Long> out = new java.util.HashMap<>();
            for (Advisor.Advice a : new Advisor(pb, cfg, rs).advise(sack)) {
                if (a.kind() != Advisor.Kind.CRAFT || !a.missing().isEmpty()) continue;
                Map<String, Long> hand = new java.util.HashMap<>(a.usedFromSack());
                double gain = a.units() * pb.sell(a.item(), cfg).netPerUnit();
                for (var u : a.usedFromSack().entrySet()) { out.merge(u.getKey(), u.getValue(), Long::sum); gain -= u.getValue() * pb.sell(u.getKey(), cfg).netPerUnit(); }
                for (Advisor.Step s : a.steps()) {
                    s.inputs().forEach((k, q) -> assertTrue(hand.merge(k, -q, Long::sum) >= 0, () -> s + " sans " + k));
                    hand.merge(s.item(), s.qty(), Long::sum);
                }
                assertTrue(hand.get(a.item()) >= a.units());
                assertEquals(gain, a.profit(), 0.01);
                assertTrue(gain > 0);
                if (a.steps().size() > 1) chains++;
            }
            out.forEach((k, q) -> assertTrue(q <= sack.getOrDefault(k, 0L), k));
        }
        assertTrue(chains > 100, chains + " chaines");
    }
}
