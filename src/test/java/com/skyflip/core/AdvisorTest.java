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

    /** Une ressource rare va aux crafts qui en tirent le plus, pas au plus gros gain unitaire. Compare au meilleur partage, cherche a la main. */
    @Test void partageLeStockAuMieux() {
        Random rnd = new Random(3);
        Config cfg = new Config();
        double got = 0, max = 0;
        for (int i = 0; i < 200; i++) {
            PriceBook pb = new PriceBook();
            pb.putBz("A", new PriceBook.Bz(11_000, 10_000, 1e6, 1e6));
            pb.putBz("B", new PriceBook.Bz(1_100, 1_000, 1e6, 1e6));
            int[][] use = new int[3][];
            double[] gain = new double[3];
            long[] cap = new long[3];
            List<Recipe> rs = new java.util.ArrayList<>();
            for (int k = 0; k < 3; k++) {
                use[k] = new int[]{1 + rnd.nextInt(32), 1 + rnd.nextInt(32)};
                double price = (use[k][0] * 11_000 + use[k][1] * 1_100) * (1.1 + rnd.nextDouble() * 3);
                cap[k] = 1 + rnd.nextInt(20);
                pb.putBz("C" + k, new PriceBook.Bz(price, price * 0.9, cap[k] / cfg.maxDaysToSell / cfg.fillShare + 0.01, 1e6));
                rs.add(new Recipe("C" + k, 1, Map.of("A", use[k][0], "B", use[k][1])));
                gain[k] = pb.sell("C" + k, cfg).netPerUnit() - use[k][0] * pb.worth("A", cfg) - use[k][1] * pb.worth("B", cfg);
            }
            long a = 50 + rnd.nextInt(200), b = 50 + rnd.nextInt(200);
            double best = 0;
            for (int x = 0; x <= cap[0]; x++) for (int y = 0; y <= cap[1]; y++) for (int z = 0; z <= cap[2]; z++)
                if (x * use[0][0] + y * use[1][0] + z * use[2][0] <= a && x * use[0][1] + y * use[1][1] + z * use[2][1] <= b)
                    best = Math.max(best, x * gain[0] + y * gain[1] + z * gain[2]);
            for (Advisor.Advice c : new Advisor(pb, cfg, rs).advise(Map.of("A", a, "B", b)))
                if (c.kind() == Advisor.Kind.CRAFT && c.missing().isEmpty()) got += c.profit();
            max += best;
        }
        assertTrue(got <= max * 1.0001 && got > 0.95 * max, got / max + " du meilleur partage");
    }

    @Test void decraftsGardesSaufCeuxQuiCreentDesItems() {
        Recipe pack = new Recipe("BLOCK", 1, Map.of("COAL", 9)), undo = new Recipe("COAL", 9, Map.of("BLOCK", 1));
        Recipe free = new Recipe("DUST", 10, Map.of("LUMP", 1)), back = new Recipe("LUMP", 1, Map.of("DUST", 9)), self = new Recipe("WOOL", 2, Map.of("WOOL", 1));
        List<Recipe> kept = RecipeFilter.filter(List.of(pack, undo, free, back, self)).kept();
        assertTrue(kept.containsAll(List.of(pack, undo, back)), "1 bloc = 9 : un vrai craft");
        assertFalse(kept.contains(free), "9 -> 1 -> 10 donnerait des items gratuits");
        assertFalse(kept.contains(self));
    }

    /** Le meme item de l'AH dans deux pieces : la deuxieme prend l'offre suivante, plus chere. */
    @Test void offreDeLAhCompteeUneSeuleFois() {
        PriceBook pb = new PriceBook();
        Config cfg = new Config();
        pb.putAhOffers("CORE", new double[][]{{100, 1}, {500, 1}});
        pb.putBz("OUT", new PriceBook.Bz(1e6, 9e5, 1e6, 1e6));
        Advisor ad = new Advisor(pb, cfg, List.of(new Recipe("P1", 1, Map.of("CORE", 1)), new Recipe("P2", 1, Map.of("CORE", 1)), new Recipe("OUT", 1, Map.of("P1", 1, "P2", 1))));
        assertEquals(600, ad.uses("CORE").stream().filter(u -> u.a().item().equals("OUT")).findFirst().orElseThrow().plan().acquireCost(), 0.01);
    }
}
