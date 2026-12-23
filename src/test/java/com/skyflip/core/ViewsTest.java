package com.skyflip.core;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Les affichages d'argent ne doivent jamais promettre plus que ce que le marche confirme. */
class ViewsTest {
    private final PriceBook pb = new PriceBook();
    private final Config cfg = new Config();
    private final Map<String, Long> sack = new LinkedHashMap<>();
    private final SackState state = new SackState();
    private final Portfolio pf = new Portfolio();

    private Map<String, Ui.Page> pages(Recipe... r) {
        return Views.buildAll(new Views.Ctx(cfg, pb, new Advisor(pb, cfg, List.of(r)), sack, state, pf, id -> id, 1_000_000L, ""));
    }

    private static Ui.Card card(Ui.Page p, String id) {
        return p.sections().stream().flatMap(s -> s.cards().stream()).filter(k -> k.id().equals(id)).findFirst().orElseThrow();
    }

    private static String line(List<Ui.Line> l, String label) {
        return l.stream().map(Ui.Line::text).filter(t -> t.startsWith(label + "\t")).findFirst().orElseThrow().split("\t")[1];
    }

    @Test void grosStockInvendable() {
        // 2,9M en stock, 1 157 achats par jour : le sell order prendrait des annees, le carnet n'absorbe que 700 000
        pb.putBz("GEM", new PriceBook.Bz(5.5, 2.4, 1157, 6e7, new double[][]{{2.4, 100_000}, {1, 600_000}}));
        sack.put("GEM", 2_900_000L);
        SackState.GuiInfo g = new SackState.GuiInfo();
        g.contents.put("GEM", 2_900_000L);
        state.guis.put("Gemstones Sack", g);
        double vrai = 840_000 * (1 - cfg.bzTax);
        Map<String, Ui.Page> m = pages();
        assertEquals(vrai, card(m.get("sell"), "GEM").value(), 0.01);
        assertEquals("INSTA-SELL", line(card(m.get("sell"), "GEM").tip(), "Conseil"));
        assertEquals(List.of("GEM"), m.get("sell").sections().get(0).cards().stream().map(Ui.Card::id).toList());
        assertEquals(vrai, card(m.get("sacks"), "Gemstones Sack").value(), 0.01);
    }

    @Test void marchandPlusCherQueLeMarche() {
        pb.setNpc(Map.of("GOLD", 480.0, "HAY", 22.0, "GEM", 6.0));
        pb.putBz("GOLD", new PriceBook.Bz(400, 390, 1e6, 1e6));
        pb.putBz("GEM", new PriceBook.Bz(4.8, 2.1, 1e8, 1e8));
        pb.putBz("OUT", new PriceBook.Bz(4000, 3990, 1e6, 1e6));
        sack.putAll(Map.of("GOLD", 1000L, "HAY", 3000L, "GEM", 7_000_000L));
        SackState.GuiInfo g = new SackState.GuiInfo();
        g.contents.putAll(sack);
        state.guis.put("Sack", g);
        Map<String, Ui.Page> m = pages(new Recipe("OUT", 1, Map.of("GOLD", 9)));
        assertEquals(480_000, card(m.get("sell"), "GOLD").value(), 0.01);
        assertEquals(66_000, card(m.get("sell"), "HAY").value(), 0.01);
        Ui.Card gem = card(m.get("sell"), "GEM");   // 3 039 inventaires a porter : le Bazaar reste le conseil
        assertFalse(line(gem.tip(), "Conseil").isEmpty());
        assertEquals(480_000 + 66_000 + gem.value(), card(m.get("sacks"), "Sack").value(), 0.01);
        assertTrue(m.get("craft").sections().stream().allMatch(s -> s.cards().isEmpty()), "9 x 480 au marchand > 4 000 : craft a perte");
    }

    @Test void sansOffreDeVenteLePrixEstCeluiDesAcheteurs() {
        pb.putBz("RARE", new PriceBook.Bz(0, 1000, 50, 0));
        sack.put("RARE", 2L);
        assertEquals(2000 * (1 - cfg.bzTax), card(pages().get("sell"), "RARE").value(), 0.01);
    }

    @Test void sellOrderRapideGardeSaValeur() {
        pb.putBz("OK", new PriceBook.Bz(110, 100, 1e6, 1e6));
        sack.put("OK", 1000L);
        Ui.Card k = card(pages().get("sell"), "OK");
        assertEquals("SELL ORDER", line(k.tip(), "Conseil"));
        assertEquals(List.of("OK"), pages().get("sell").sections().get(0).cards().stream().map(Ui.Card::id).toList());
        assertEquals(109_900 * (1 - cfg.bzTax), k.value(), 0.01);
    }

    @Test void ventesAhSurUneSemaine() {
        long h = 3_600_000L, now = 1_000 * h;
        AhVolume a = new AhVolume();
        for (int d = 6; d >= 1; d--) {   // 1 h de jeu par jour pendant 6 jours, 3 ventes par heure
            assertEquals(-1, a.salesPerDay("SHARD", now));
            long t = now - d * 24 * h;
            a.lastObserve = 0;
            for (int m = 0; m <= 60; m += 2) a.observe(t + m * 60_000L);
            for (int i = 0; i < 3; i++) a.recordSale("SHARD", 5e6, t + i);
        }
        assertEquals(72, a.salesPerDay("SHARD", now), 1e-6);
        pb.putAhLowestBin("SHARD", 5_000_000);
        sack.put("SHARD", 36L);
        assertEquals("pas encore connu", line(card(pages().get("sell"), "SHARD").detail(), "Temps pour tout vendre"));
        pb.setAhSalesSource(id -> a.salesPerDay(id, now));
        assertEquals("~1.0 j", line(card(pages().get("sell"), "SHARD").detail(), "Temps pour tout vendre"));   // 36 / (72 x 50 %)
        assertEquals(-1, a.salesPerDay("SHARD", now + 5 * 24 * h));   // les vieilles heures ne comptent plus
    }

    @Test void trisDeVendre() {
        pb.putBz("CHER", new PriceBook.Bz(1100, 1090, 1e6, 1e6));
        pb.putBz("GROS", new PriceBook.Bz(11, 10.9, 1e6, 1e6));
        pb.putBz("LENT", new PriceBook.Bz(550, 480, 1000, 1e6));
        sack.put("CHER", 100L); sack.put("GROS", 5000L); sack.put("LENT", 150L); cfg.maxDaysToSell = 100;
        List<Ui.Card> k = pages().get("sell").sections().get(0).cards();
        assertEquals(List.of("CHER", "LENT", "GROS"), ids(Ui.sort(k, "cher")));
        assertEquals(List.of("GROS", "LENT", "CHER"), ids(Ui.sort(k, "moins")));
        assertEquals(List.of("GROS", "LENT", "CHER"), ids(Ui.sort(k, "stock")));
        assertEquals(List.of("CHER", "GROS", "LENT"), ids(Ui.sort(k, "vite")));
        assertEquals(List.of("CHER", "GROS", "LENT"), ids(Ui.sort(k, "nom")));
        assertEquals(ids(Ui.sort(k, "cher")), ids(Ui.sort(k, null)));
    }

    @Test void trisParOnglet() {
        for (String p : new String[]{"sell", "craft", "farm", "alerts", "sacks"}) assertEquals(Ui.sorts(p)[0][0], Ui.sort(cfg, p)[0]);
        List<Ui.Row> r = java.util.stream.Stream.of(new Object[][]{{"[!] Zinc", "+50%", 5.0}, {"Bois", "-12.5%", 90.0}, {"Argile", "-", 1.0}})
                .map(o -> Ui.Row.of((String) o[0], "", "", (String) o[1], Ui.Tone.DIM, "", "", (Double) o[2])).toList();
        Ui.Page p = new Ui.Page("alerts", "", "", null, null, List.of(new Ui.Section("", "", false, false, r)), "");
        String[][] want = {{"hausse", "[!] Zinc", "Bois"}, {"baisse", "Bois", "Argile"}, {"cher", "Bois", "[!] Zinc"}, {"moins", "Argile", "[!] Zinc"}, {"nom", "Argile", "Bois"}};
        for (String[] w : want) {
            cfg.sorts.put("alerts", w[0]);
            assertEquals(List.of(w[1], w[2]), Ui.sorted(p, cfg).sections().get(0).rows().stream().map(Ui.Row::a).limit(2).toList());
        }
        Ui.Card un = new Ui.Card("item", "UN", "", "", "", Ui.Tone.DIM, false, 1, List.of(), List.of(new Ui.Part("X", "", false)));
        Ui.Card deux = new Ui.Card("item", "DEUX", "", "", "", Ui.Tone.DIM, false, 9, List.of(), List.of(new Ui.Part("X", "", false), new Ui.Part("Y", "", false)));
        assertEquals(List.of("UN", "DEUX"), ids(Ui.sort(List.of(deux, un), "manque")));
        assertEquals(List.of("DEUX", "UN"), ids(Ui.sort(List.of(un, deux), "items")));
    }

    @Test void blacklistDeVendre() {
        pb.putBz("A", new PriceBook.Bz(1100, 1090, 1e6, 1e6));
        pb.putBz("B", new PriceBook.Bz(1100, 1090, 1e6, 1e6));
        sack.put("A", 100L); sack.put("B", 100L);
        cfg.blacklist.add("sell|A");
        Ui.Page p = Ui.filter(pages().get("sell"), cfg);
        assertEquals(List.of("B"), ids(p.sections().get(0).cards()));
        Ui.Section bl = p.sections().get(p.sections().size() - 1);
        assertEquals("Masqués", bl.title());
        assertEquals(List.of("A"), ids(bl.cards()));
        assertEquals(0, p.hidden());
    }

    @Test void filtreBazaarOuAh() {
        pb.putBz("A", new PriceBook.Bz(1100, 1090, 1e6, 1e6));
        pb.putBz("VIDE", new PriceBook.Bz(0, 0, 0, 0));
        pb.putAhLowestBin("VIDE", 7_000_000);
        pb.putAhLowestBin("H", 5_000_000);
        sack.put("A", 100L); sack.put("H", 1L); sack.put("VIDE", 1L);
        for (String[] w : new String[][]{{"", "A,H,VIDE"}, {"bz", "A"}, {"ah", "H,VIDE"}}) {
            Ui.Page v = Ui.market(pages().get("sell"), w[0], pb), p = Ui.market(pages().get("alerts"), w[0], pb);
            assertEquals(w[1], String.join(",", v.sections().stream().flatMap(s -> s.cards().stream()).map(Ui.Card::id).sorted().toList()));
            assertEquals(w[1], String.join(",", p.sections().stream().filter(s -> s.title().startsWith("Tout")).flatMap(s -> s.rows().stream()).map(Ui.Row::id).sorted().toList()));
        }
    }

    private static List<String> ids(List<Ui.Card> k) { return k.stream().map(Ui.Card::id).toList(); }

    @Test void stockReelDansAFarmer() {
        pb.putBz("A", new PriceBook.Bz(11, 10, 1e6, 1e6));
        pb.putBz("B", new PriceBook.Bz(11, 10, 1e6, 1e6));
        pb.putBz("OUT", new PriceBook.Bz(110_000, 100_000, 1e4, 1e4));
        sack.put("A", 130L);
        cfg.farmCrafts = new java.util.HashMap<>(Map.of("OUT", 1L));
        Ui.Card k = card(pages(new Recipe("OUT", 1, Map.of("A", 4, "B", 2))).get("farm"), "OUT");
        Ui.Part a = k.parts().stream().filter(p -> p.id().equals("A")).findFirst().orElseThrow();
        assertEquals("4", a.label());
        assertEquals(130, a.stock());
    }

    private static List<String> section(Ui.Page p, String title) {
        return ids(p.sections().stream().filter(s -> s.title().equals(title)).findFirst().orElseThrow().cards());
    }

    /** Une ressource, trois crafts : le plus rentable d'abord, un simple pour debuter, le reste replie. Un prix suspect n'est jamais premier. */
    @Test void farmerDitQuelCraftChoisir() {
        pb.putBz("A", new PriceBook.Bz(110, 100, 1e6, 1e6));
        for (String x : List.of("B", "C")) pb.putBz(x, new PriceBook.Bz(11, 10, 1e6, 1e6));
        pb.putBz("GROS", new PriceBook.Bz(330_000, 300_000, 1e6, 1e6));
        pb.putBz("SIMPLE", new PriceBook.Bz(110_000, 100_000, 1e6, 1e6));
        pb.putBz("MOYEN", new PriceBook.Bz(220_000, 200_000, 1e6, 1e6));
        pb.putBz("LOUCHE", new PriceBook.Bz(9_000_000, 100_000, 1e6, 1e6));
        sack.put("A", 40L);
        cfg.maxCraftSpread = 1e9;
        Ui.Page p = pages(new Recipe("GROS", 1, Map.of("A", 4, "B", 2), "Requires: Wolf Slayer 5"), new Recipe("SIMPLE", 1, Map.of("A", 4, "B", 2), "Requires: Wheat II"),
                new Recipe("MOYEN", 1, Map.of("A", 4, "C", 2), "Requires: HotM 7"), new Recipe("LOUCHE", 1, Map.of("A", 4, "C", 2))).get("farm");
        assertEquals(List.of("GROS"), section(p, Views.TOP));
        assertEquals(List.of("SIMPLE"), section(p, Views.EASY));
        assertEquals(List.of("LOUCHE", "MOYEN"), section(p, Views.MORE));
        assertEquals("Avec tes A, GROS rapporte plus.", card(p, "SIMPLE").tip().get(0).text());
    }

    /** Ce qui manque se forge avec le stock : plus rien a farmer, l'item est dans Fabriquer et pas dans Farmer. */
    @Test void plusRienAFarmerVaDansFabriquer() {
        for (String x : List.of("A", "B")) pb.putBz(x, new PriceBook.Bz(110, 100, 1e6, 1e6));
        pb.putBz("PIECE", new PriceBook.Bz(800, 700, 1e6, 1e6));   // a perte seule : 10 A valent 1 000
        pb.putBz("OUT", new PriceBook.Bz(330_000, 300_000, 1e6, 1e6));
        sack.put("A", 10L); sack.put("B", 1L);
        Map<String, Ui.Page> m = pages(new Recipe("PIECE", 1, Map.of("A", 10), "", 60), new Recipe("OUT", 1, Map.of("PIECE", 1, "B", 1)));
        assertEquals(2, card(m.get("craft"), "OUT").steps().size());
        assertTrue(m.get("farm").sections().stream().allMatch(s -> s.cards().isEmpty()));
        sack.put("A", 9L);                                          // il en manque un : retour dans Farmer
        m = pages(new Recipe("PIECE", 1, Map.of("A", 10), "", 60), new Recipe("OUT", 1, Map.of("PIECE", 1, "B", 1)));
        assertEquals(0, m.get("craft").rowCount());
        assertEquals("OUT", card(m.get("farm"), "OUT").id());
    }

    /** Petit stock : le minimum de 5 000 coins baisse tout seul, sauf si le joueur en a choisi un. */
    @Test void debutantVoitDesCrafts() {
        pb.putBz("A", new PriceBook.Bz(2, 1, 1e6, 1e6));
        pb.putBz("OUT", new PriceBook.Bz(660, 600, 1e6, 1e6));
        sack.put("A", 200L);
        assertEquals(1, pages(new Recipe("OUT", 1, Map.of("A", 100))).get("craft").rowCount());
        cfg.minProfitCoins = 10_000;
        assertEquals(0, pages(new Recipe("OUT", 1, Map.of("A", 100))).get("craft").rowCount());
    }

    @Test void hausseSuspecteAPart() {
        pb.putBz("SUR", new PriceBook.Bz(1100, 1050, 1e6, 1e6));
        pb.putBz("LOUCHE", new PriceBook.Bz(1100, 10, 1e6, 1e6));
        pf.add("SUR", 1000, 500, 0);
        pf.add("LOUCHE", 1000, 500, 0);
        sack.put("SUR", 1000L); sack.put("LOUCHE", 1000L);
        List<Ui.Section> s = pages().get("alerts").sections();
        assertEquals(List.of("SUR"), s.get(1).rows().stream().map(Ui.Row::id).toList());
        assertTrue(s.get(2).title().startsWith("Tout le Bazaar"), "les autres listes ne sont plus la");
        sack.remove("SUR");
        assertEquals(0, pages().get("alerts").sections().get(1).size(), "verrouille ou vendu : plus propose");
    }

    @Test void forgesPartagentLesSlots() {
        for (String x : new String[]{"A", "B"}) { pb.putBz(x, new PriceBook.Bz(11, 10, 1e6, 1e6)); sack.put(x, 7L); }
        for (String x : new String[]{"FA", "FB"}) pb.putBz(x, new PriceBook.Bz(110_000, 100_000, 1e6, 1e6));
        Ui.Page p = pages(new Recipe("FA", 1, Map.of("A", 1), "", 3600), new Recipe("FB", 1, Map.of("B", 1), "", 7200)).get("craft");
        assertEquals("Faisable avec ce que tu as. Forges : ~3 h (7 slots)", p.summary());   // 7 x 1 h + 7 x 2 h sur 7 slots
    }

    /** Umber Plate : je n'ai que de l'Enchanted Umber, jamais presente comme du Refined Umber. */
    @Test void itemAFabriquerJamaisPresenteCommePossede() {
        pb.putBz("ENCHANTED_UMBER", new PriceBook.Bz(1100, 1000, 1e6, 1e6));
        pb.putBz("REFINED_UMBER", new PriceBook.Bz(220_000, 200_000, 1e6, 1e6));
        pb.putBz("UMBER_PLATE", new PriceBook.Bz(3_300_000, 3_000_000, 1e6, 1e6));
        sack.put("ENCHANTED_UMBER", 160L * 25);
        Recipe refined = new Recipe("REFINED_UMBER", 1, Map.of("ENCHANTED_UMBER", 160), "", 3600), plate = new Recipe("UMBER_PLATE", 1, Map.of("REFINED_UMBER", 4), "", 7200);
        Map<String, Ui.Page> m = pages(refined, plate);
        List<Advisor.Advice> ad = new Advisor(pb, cfg, List.of(refined, plate)).advise(sack).stream().filter(a -> a.kind() == Advisor.Kind.CRAFT).toList();
        Advisor.Advice p = ad.stream().filter(a -> a.item().equals("UMBER_PLATE")).findFirst().orElseThrow();
        assertEquals(Map.of("ENCHANTED_UMBER", 160L * 4 * p.batches()), p.usedFromSack());
        assertEquals(List.of("FORGE REFINED_UMBER", "FORGE UMBER_PLATE"), p.steps().stream().map(s -> s.kind() + " " + s.item()).toList());
        assertEquals(p.revenue() - p.usedFromSack().get("ENCHANTED_UMBER") * pb.sell("ENCHANTED_UMBER", cfg).netPerUnit(), p.profit(), 0.01);
        assertTrue(ad.stream().mapToLong(a -> a.usedFromSack().get("ENCHANTED_UMBER")).sum() <= 160L * 25);   // rien de compte deux fois
        Ui.Card k = card(m.get("craft"), "UMBER_PLATE");
        assertFalse(k.schema().get(0).have());
        assertTrue(k.detail().stream().noneMatch(l -> l.style().equals("KV") && l.icon().equals("REFINED_UMBER")));
        assertTrue(k.detail().stream().anyMatch(l -> l.style().equals("STEP") && l.text().contains("Forger") && l.text().contains("REFINED_UMBER")));
    }

    /** Prix sans ecart, qui se vend bien. */
    private void price(String id, double p) { pb.putBz(id, new PriceBook.Bz(p * 1.01, p, 1e7, 1e7)); }

    @Test void craftsAvecUnItem() {
        price("ORE", 10); price("ENCH", 2000); price("PLATE", 30_000); price("GEM", 100); price("BAD", 50);
        Recipe[] r = {new Recipe("ENCH", 1, Map.of("ORE", 160)), new Recipe("PLATE", 1, Map.of("ENCH", 10, "GEM", 5)), new Recipe("BAD", 1, Map.of("ORE", 20)),
                new Recipe("NOPRICE", 1, Map.of("ORE", 8)), new Recipe("OTHER", 1, Map.of("GEM", 1))};
        Views.Ctx c = new Views.Ctx(cfg, pb, new Advisor(pb, cfg, List.of(r)), sack, state, pf, id -> id, 1_000_000L, "");
        Ui.Page p = Views.uses(c, "ORE");
        assertEquals(List.of("PLATE", "ENCH"), ids(p, Views.GOOD_USES), "du plus gros profit au plus petit, pieces comprises");
        assertEquals(List.of("BAD"), ids(p, Views.LOSS));
        assertEquals(List.of("NOPRICE"), ids(p, Views.UNSURE));
        assertEquals("?", card(p, "NOPRICE").badge(), "aucun profit annonce sans prix de vente");
        assertTrue(card(p, "BAD").badge().startsWith("-"));
        Ui.Card plate = card(p, "PLATE");   // la piece se fabrique avec le minerai, elle ne s'achete pas
        assertTrue(plate.steps().stream().anyMatch(s -> s.item().equals("ENCH") && s.kind().equals("CRAFT")));
        long n = plate.steps().get(plate.steps().size() - 1).crafts();
        assertEquals(1600 * n, plate.stock());
        assertEquals(1, n, "il n'en a pas : un seul craft");
        sack.put("ORE", 5000L);
        assertEquals("3 crafts", card(Views.uses(c, "ORE"), "PLATE").sub(), "ce que son stock permet");
        sack.clear();
        double cost = 1600 * n * Math.max(pb.buyCost("ORE", 1, cfg), pb.worth("ORE", cfg)) + pb.buyCost("GEM", 5 * n, cfg);
        assertEquals(n * pb.craftSale("PLATE", cfg).netPerUnit() - cost, plate.value(), 0.01);
    }

    @Test void suiviDepuisUnComposant() {
        craftsAvecUnItem();
        Recipe[] r = {new Recipe("ENCH", 1, Map.of("ORE", 160)), new Recipe("PLATE", 1, Map.of("ENCH", 10, "GEM", 5))};
        Advisor ad = new Advisor(pb, cfg, List.of(r));
        Ui.Card k = card(Views.uses(new Views.Ctx(cfg, pb, ad, sack, state, pf, id -> id, 1L, ""), "ORE"), "PLATE");
        Track t = Track.of(k.steps(), id -> 0);
        t.via = "ORE";
        cfg.pins.add("farm|PLATE");
        t.steps.get(t.steps.size() - 1).crafts = 2;
        Ui.Page pins = Views.buildAll(new Views.Ctx(cfg, pb, ad, sack, state, pf, id -> id, 1L, "", null, null, List.of(t))).get("pins");
        assertEquals("2 crafts", card(pins, "PLATE").sub(), "le joueur n'a rien : la carte reste suivie");
        // tout est reuni : le craft passe dans Fabriquer, meme si un autre rapporte plus
        cfg.pins.set(0, "craft|PLATE");
        sack.putAll(Map.of("ORE", 3200L, "GEM", 10L));
        Ui.Page craft = Views.buildAll(new Views.Ctx(cfg, pb, ad, sack, state, pf, id -> id, 1L, "", null, null, List.of(t))).get("craft");
        assertEquals("item", card(craft, "PLATE").kind());
    }

    @Test void autresCraftsAvecConseil() {
        price("ORE", 10); price("A", 40_000); price("B", 20_000);
        sack.put("ORE", 1000L);
        Ui.Page p = pages(new Recipe("A", 1, Map.of("ORE", 1000)), new Recipe("B", 1, Map.of("ORE", 1000))).get("craft");
        assertEquals(List.of("A"), ids(p, "Crafts et forges"));
        assertEquals(List.of("B"), ids(p, Views.MORE));
        assertEquals("A", card(p, "B").tip().get(0).icon());
        assertEquals("Ces ressources rapportent plus avec A.", card(p, "B").tip().get(0).text());
    }

    @Test void suggestions() {
        Map<String, String> n = Map.of("MITHRIL_ORE", "Mithril", "ENCHANTED_MITHRIL", "Enchanted Mithril", "REFINED_MITHRIL", "Refined Mithril", "MITHRIL_PLATE", "Mithril Plate", "SMITH", "Blacksmith Hammer", "COAL", "Coal");
        assertEquals(List.of("MITHRIL_ORE", "MITHRIL_PLATE", "REFINED_MITHRIL", "ENCHANTED_MITHRIL", "SMITH"), Ui.suggest(n.keySet(), n::get, "Mit", 9));
        assertEquals(List.of(), Ui.suggest(n.keySet(), n::get, " ", 9), "rien tant qu'on n'ecrit pas");
    }

    private static List<String> ids(Ui.Page p, String title) {
        return ids(p.sections().stream().filter(s -> s.title().equals(title)).findFirst().orElseThrow().cards());
    }

    @Test void rechercheMatierePremiereOuItemFini() {
        price("ORE", 10); price("ENCH", 2000); price("SWORD", 30_000); price("ORE_STATUE", 50);
        Recipe[] r = {new Recipe("ENCH", 1, Map.of("ORE", 160)), new Recipe("SWORD", 1, Map.of("ENCH", 10)), new Recipe("ORE_STATUE", 1, Map.of("ENCH", 1)), new Recipe("ORE", 9, Map.of("BLOCK", 1)), new Recipe("LOST", 1, Map.of("ORE", 1))};
        Views.Ctx c = new Views.Ctx(cfg, pb, new Advisor(pb, cfg, List.of(r)), sack, state, pf, id -> id, 1_000_000L, "");
        Ui.Page raw = Views.find(c, "or");
        assertEquals(List.of("SWORD", "ENCH", "ORE"), ids(raw, Views.GOOD_USES), "matiere premiere : tout ce qu'on fait avec, meme sans son nom dedans");
        assertEquals(List.of("ORE_STATUE"), ids(raw, Views.LOSS));
        cfg.search = "or";
        assertEquals(List.of("SWORD", "ENCH", "ORE"), ids(Ui.filter(raw, cfg), Views.GOOD_USES), "la recherche n'est pas appliquee deux fois");
        Ui.Page done = Views.find(c, "swo");
        assertEquals(List.of("SWORD"), ids(done, Views.GOOD_USES), "item fini : son craft");
        assertEquals("1 craft", card(done, "SWORD").sub());
        assertEquals(List.of("LOST"), ids(Views.find(c, "lost"), Views.UNSURE), "sans prix : montre quand meme");
        Ui.Page ench = Views.uses(c, "ENCH");
        assertEquals(List.of("ENCH"), ids(ench, Views.SELF));
        assertTrue(ids(ench, Views.GOOD_USES).contains("SWORD"));
        assertTrue(Views.uses(c, "ORE").sections().stream().noneMatch(s -> s.title().equals(Views.SELF)), "une matiere premiere se farme");
    }

    @Test void fenetresDuHudSansChevauchement() {
        List<int[]> put = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) put.add(Ui.place(put, 10, 100, 130, 120, 3, 960, 540));
        for (int i = 0; i < 6; i++) for (int j = 0; j < i; j++) {
            int[] a = put.get(i), b = put.get(j);
            assertTrue(a[0] >= b[0] + b[2] || b[0] >= a[0] + a[2] || a[1] >= b[1] + b[3] || b[1] >= a[1] + a[3], i + " sur " + j);
            assertTrue(a[1] + a[3] <= 540, "reste a l'ecran");
        }
        assertEquals(223, put.get(1)[1], "a la suite");
        assertEquals(143, put.get(3)[0], "ecran plein : nouvelle colonne");
    }

    @Test void verrouiller() {
        SackState s = new SackState();
        s.set("MITHRIL_ORE", 500);
        s.set("COAL", 70);
        SackState.GuiInfo g = new SackState.GuiInfo();
        g.contents.put("MITHRIL_ORE", 500L);
        s.guis.put("Mining Sack", g);
        s.storage.put("Ender Chest 1", Map.of("MITHRIL_ORE", 40L), 1);
        s.storage.put("Ender Chest 2", Map.of("MITHRIL_ORE", 3L), 1);
        s.toggleLock("Ender Chest 1");
        assertEquals(503, s.all().get("MITHRIL_ORE"), "le reste du mithril compte toujours");
        s.toggleLock("Mining Sack");
        assertEquals(Map.of("MITHRIL_ORE", 3L, "COAL", 70L), s.copy().all());
        assertEquals(543, s.everything().get("MITHRIL_ORE"));
        s.guis.put("Large Mining Sack", s.guis.remove("Mining Sack"));
        assertTrue(s.locked("Large Mining Sack"), "sack agrandi : toujours verrouille");
        assertFalse(s.locked("Ender Chest 2"));
        s.toggleLock("Large Mining Sack");
        s.toggleLock("Ender Chest 1");
        assertEquals(543, s.all().get("MITHRIL_ORE"));
    }

    @Test void placesDuHudSauvegardees() {
        Config a = new Config();
        Config.Hud h = new Config.Hud();
        h.x = 0.5; h.alpha = 0.3;
        a.goalHud.put("PERFECT_PLATE", h);
        Config b = new com.google.gson.Gson().fromJson(new com.google.gson.Gson().toJson(a), Config.class);
        assertEquals(0.3, b.goalHud.get("PERFECT_PLATE").alpha);
        assertTrue(new com.google.gson.Gson().fromJson("{}", Config.class).goalHud.isEmpty(), "ancienne config");
    }
}
