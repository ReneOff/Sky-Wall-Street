package com.skyflip.core;

import com.skyflip.core.Advisor.Advice;
import com.skyflip.core.Ui.Card;
import com.skyflip.core.Ui.Line;
import com.skyflip.core.Ui.Page;
import com.skyflip.core.Ui.Part;
import com.skyflip.core.Ui.Row;
import com.skyflip.core.Ui.Section;
import com.skyflip.core.Ui.Tone;

import java.util.*;
import java.util.function.Function;

/** Construit les pages de l'interface (et leur version texte pour le chat) a partir des donnees. */
public final class Views {
    private Views() {}

    public record Ctx(Config cfg, PriceBook pb, Advisor advisor, Map<String, Long> sack, SackState state,
                      Portfolio pf, PriceWatch watch, Function<String, String> name, long now, String status,
                      PriceHistory hist, Curves curves, List<Track> tracks) {
        public Ctx(Config cfg, PriceBook pb, Advisor advisor, Map<String, Long> sack, SackState state,
                   Portfolio pf, PriceWatch watch, Function<String, String> name, long now, String status, PriceHistory hist, Curves curves) {
            this(cfg, pb, advisor, sack, state, pf, watch, name, now, status, hist, curves, List.of());
        }
        public Ctx(Config cfg, PriceBook pb, Advisor advisor, Map<String, Long> sack, SackState state,
                   Portfolio pf, PriceWatch watch, Function<String, String> name, long now, String status) {
            this(cfg, pb, advisor, sack, state, pf, watch, name, now, status, null, null);
        }
        public Ctx(Config cfg, PriceBook pb, Advisor advisor, Map<String, Long> sack, SackState state,
                   Portfolio pf, PriceWatch watch, Function<String, String> name, long now, String status, PriceHistory hist) {
            this(cfg, pb, advisor, sack, state, pf, watch, name, now, status, hist, null);
        }
    }

    private static final class Analysis {
        List<Advice> advice = List.of();
        final Map<String, Double> craftProfit = new HashMap<>();
        /** item du sack -> meilleur craft/forge qui l'utilise */
        final Map<String, Advice> bestUse = new HashMap<>();
    }

    private static Analysis analyze(Ctx c) {
        Analysis a = new Analysis();
        if (c.advisor() != null) a.advice = c.advisor().advise(c.sack());
        for (Advice ad : a.advice)
            if (ad.kind() == Advisor.Kind.CRAFT && ad.missing().isEmpty())
                for (String used : ad.usedFromSack().keySet()) {
                    a.craftProfit.merge(used, ad.profit(), Double::sum);
                    Advice old = a.bestUse.get(used);
                    if (old == null || ad.profit() > old.profit()) a.bestUse.put(used, ad);
                }
        return a;
    }

    public static Map<String, Page> buildAll(Ctx c) {
        Analysis an = analyze(c);
        Map<String, Page> m = new LinkedHashMap<>();
        m.put("sell", sell(c, an));
        m.put("craft", craft(c, an));
        m.put("farm", farm(c, an));
        m.put("alerts", alerts(c));
        m.put("pins", pins(c, m));
        m.put("sacks", sacks(c));
        m.put("cmds", cmds());
        m.put("credits", credits());
        return m;
    }

    // ------------------------------------------------------------------ EPINGLES

    public static final String[][] PIN_PAGES = {{"sell", "Vendre"}, {"craft", "Crafts"}, {"farm", "À farmer"}, {"alerts", "Prix"}};

    /** Page des items epingles, regroupes par onglet d'origine. Un item qui n'est plus propose reste visible (grise) pour pouvoir le desepingler. */
    private static Page pins(Ctx c, Map<String, Page> m) {
        List<Section> secs = new ArrayList<>();
        List<String> pinned = c.cfg().pins == null ? List.of() : c.cfg().pins;
        List<Card> buy = shopping(c);
        double cost = buy.stream().mapToDouble(Card::value).sum();
        if (!buy.isEmpty()) secs.add(Section.ofCards(SHOPPING, "Pour tes crafts suivis" + (cost > 0 ? ". Tout acheter : environ " + Fmt.coins(cost) + "." : "."), true, false, buy));
        for (String[] pp : PIN_PAGES) {
            List<Card> cards = new ArrayList<>();
            for (String key : pinned) {
                if (!key.startsWith(pp[0] + "|")) continue;
                String id = key.substring(pp[0].length() + 1);
                Card found = null;
                if (pp[0].equals("alerts")) {
                    Card pc = priceCard(c, id);
                    List<Line> tip = new ArrayList<>();
                    for (Line l : pc.detail()) { if (tip.size() >= 4) break; if (!"H".equals(l.style())) tip.add(l); }
                    tip.add(Line.of("Clique : courbe de prix", Tone.DIM));
                    found = new Card(pc.kind(), pc.id(), pc.title(), pc.badge(), "", pc.tone(), pc.warn(), pc.value(), tip, List.of()).withDetail(pc.detail(), List.of(), 0);
                } else if (m.get(pp[0]) != null) {
                    for (Section sec : m.get(pp[0]).sections())
                        for (Card k : sec.cards()) if (found == null && k.kind().equals("item") && Ids.norm(k.id()).equals(id)) found = k;
                }
                if (found == null)   // passe dans un autre onglet ? Ex. objectif A farmer complete : tout est dans les sacks -> Crafts
                    for (String[] other : PIN_PAGES) {
                        if (found != null || other[0].equals(pp[0]) || other[0].equals("alerts") || m.get(other[0]) == null) continue;
                        for (Section sec : m.get(other[0]).sections())
                            for (Card k : sec.cards())
                                if (found == null && k.kind().equals("item") && Ids.norm(k.id()).equals(id)) {
                                    List<Line> tip = new ArrayList<>();
                                    tip.add(Line.of(pp[0].equals("farm") && other[0].equals("craft")
                                            ? "Tu as toutes les ressources : il ne reste qu'à fabriquer (onglet Crafts)."
                                            : "Il est maintenant dans l'onglet " + other[1] + ".", Tone.GOOD));
                                    tip.addAll(k.tip());
                                    found = new Card(k.kind(), k.id(), k.title(), k.badge(), "prêt : " + other[1], Tone.GOOD, k.warn(), k.value(), tip, k.parts())
                                            .withDetail(k.detail(), k.schema(), k.max()).withSteps(k.steps());
                                }
                    }
                if (found == null) {
                    List<Line> why = new ArrayList<>();
                    if (why.isEmpty() && pp[0].equals("farm") && c.cfg().farmBlacklist != null && c.cfg().farmBlacklist.contains(id))
                        why.add(Line.of("Il est dans ta black list À farmer.", Tone.WARN));
                    if (why.isEmpty() && c.advisor() != null && (pp[0].equals("farm") || pp[0].equals("craft")))
                        for (String w : c.advisor().whyNot(id, c.sack(), x -> nm(c, x))) why.add(Line.of(w, Tone.WARN));
                    if (why.isEmpty()) why.add(Line.of("Ses ingrédients partent dans un craft plus rentable en ce moment.", Tone.WARN));
                    why.add(Line.of("Il revient ici tout seul quand il redevient disponible.", Tone.DIM));
                    found = new Card("plain", id, nm(c, id), "-", "indisponible", Tone.DIM, false, 0, why, List.of());
                }
                cards.add(found);
            }
            if (!cards.isEmpty()) secs.add(Section.ofCards(pp[1], "", false, false, cards));
        }
        return new Page("pins", "Épingles", pinned.isEmpty() ? "" : pinned.size() + (pinned.size() > 1 ? " items suivis." : " item suivi."), new String[]{}, new int[]{}, secs,
                "Rien d'épinglé. Ouvre un item (clic) dans Vendre, Crafts, À farmer ou Prix, puis \"Épingler\".", "", 0);
    }

    public static final String ASKED = "Tes alertes de prix";
    public static final String SHOPPING = "Liste de courses";

    /** Ressources qui manquent pour tous les crafts suivis, regroupees : un item utile a deux crafts n'a qu'une ligne. */
    static List<Card> shopping(Ctx c) {
        Map<String, Long> need = new LinkedHashMap<>();
        Map<String, Set<String>> why = new HashMap<>();
        for (Track t : c.tracks()) {
            if (t.steps.isEmpty() || t.finishedAt > 0) continue;
            for (Track.Step s : t.gets()) {
                long n = t.need(s);
                if (n <= 0 || s.done && c.sack().getOrDefault(s.item, 0L) < n) continue;   // deja reuni puis utilise : la piece est en forge
                need.merge(s.item, n, Long::sum);
                why.computeIfAbsent(s.item, k -> new LinkedHashSet<>()).add(nm(c, t.steps.get(t.steps.size() - 1).item));
            }
        }
        List<Card> out = new ArrayList<>();
        need.forEach((id, n) -> {
            long own = c.sack().getOrDefault(id, 0L), miss = n - own;
            if (miss <= 0) return;
            double unit = c.pb() == null ? Double.NaN : c.pb().buyCost(id, c.cfg());
            boolean priced = unit > 0;
            out.add(item(c, id, Fmt.exact(miss), "Tu as " + Fmt.exact(own) + " sur " + Fmt.exact(n), Tone.WARN, false, priced ? miss * unit : 0, List.of(
                    Line.of("Il en manque " + Fmt.exact(miss) + ".", Tone.WARN),
                    Line.of(priced ? "Les acheter : environ " + Fmt.coinsExact(miss * unit) + " (" + Fmt.unit(unit) + " l'unité" + (c.pb().hasBz(id) ? ", en ordre d'achat)." : ", au BIN le plus bas).") : "Pas de prix connu : à farmer.", Tone.NORMAL),
                    Line.of("Pour : " + String.join(", ", why.get(id)) + ".", Tone.DIM))));
        });
        out.sort(Comparator.comparingDouble(Card::value).reversed());
        return out;
    }

    // ------------------------------------------------------------------ outils

    private static String nm(Ctx c, String id) {
        String n = c.name().apply(id);
        return n == null || n.isEmpty() ? id : n;
    }

    private static String q(Ctx c, String id, long qty) {
        return (c.state() != null && c.state().approx.contains(Ids.norm(id)) ? "\u2248" : "") + Fmt.exact(qty);
    }

    /** Quantite courte pour une tuile : 1.2k, 3.4M. */
    private static String shortQ(long n) {
        if (n >= 1_000_000) return String.format(Locale.ROOT, "%.1fM", n / 1e6);
        if (n >= 10_000) return String.format(Locale.ROOT, "%.0fk", n / 1e3);
        if (n >= 1_000) return String.format(Locale.ROOT, "%.1fk", n / 1e3);
        return Long.toString(n);
    }

    private static final String AH_WAIT = "Le mod compte les ventes de l'AH pendant que tu joues. Il lui faut 6 h de jeu en tout sur 7 jours.";

    /** Temps de vente approximatif en texte (jamais vide : l'info doit toujours etre la). */
    static String sellTime(double days, boolean known) {
        if (!known || Double.isNaN(days)) return "pas encore connu";
        if (Double.isInfinite(days)) return "très lent (presque personne n'achète)";
        String d = Fmt.days(days);
        return d.startsWith("<") || d.startsWith(">") ? d : "~" + d;
    }

    private static String ago(long now, long ts) {
        long min = Math.max(0, (now - ts) / 60000);
        if (min < 1) return "à l'instant";
        if (min < 60) return "il y a " + min + " min";
        if (min < 1440) return "il y a " + (min / 60) + " h";
        return "il y a " + (min / 1440) + " j";
    }

    private static String dur(int seconds) {
        if (seconds >= 3600) {
            double h = seconds / 3600.0;
            return h == Math.floor(h) ? (long) h + " h" : String.format(Locale.ROOT, "%.1f h", h);
        }
        return Math.max(1, seconds / 60) + " min";
    }

    private static String pct(double v) { return String.format(Locale.ROOT, "%+.0f%%", v * 100); }

    private static Card item(Ctx c, String id, String badge, String sub, Tone tone, boolean warn, double value, List<Line> tip) {
        return new Card("item", id, nm(c, id), badge, sub, tone, warn, value, tip, List.of());
    }

    /** Raisons pour lesquelles le prix est peu fiable (vide = RAS). */
    private static List<Risk.Reason> risk(Ctx c, String id) {
        return Risk.assess(id, c.pb(), c.hist(), c.cfg(), c.now());
    }

    private static void addRisk(List<Line> tip, List<Risk.Reason> reasons) {
        if (reasons.isEmpty()) return;
        boolean bad = Risk.suspect(reasons);
        tip.add(Line.h(bad ? "Prix suspect" : "Prix à surveiller"));
        for (Risk.Reason r : reasons) tip.add(Line.risk(r.text(), bad ? Tone.WARN : Tone.NORMAL));
        if (bad) tip.add(Line.of("Vérifie dans le jeu avant de vendre : quelqu'un peut avoir gonflé ce prix.", Tone.DIM));
    }

    /** Debut du nom d'une ligne de prix : marque des prix suspects. */
    private static String mark(List<Risk.Reason> reasons) { return Risk.suspect(reasons) ? "[!] " : ""; }

    // ------------------------------------------------------------------ VENDRE

    private static String qtyL(Ctx c, String id, long qty) {
        return (c.state() != null && c.state().approx.contains(Ids.norm(id)) ? "(quantité abrégée par Hypixel) " : "") + Fmt.exact(qty);
    }

    /** Conseil de vente au Bazaar pour qty unites. shown = la valeur a annoncer : jamais celle d'un sell order trop lent ou non confirme. */
    private record SellPlan(PriceBook.Insta is, double offer, double premium, double days, List<Risk.Reason> reasons, boolean trap, boolean insta) {
        double shown() { return insta ? is.net() : offer; }
    }

    /** null = pas d'insta-sell possible (AH, ou aucun ordre d'achat). */
    /** Ce que rapporte tout le stock au Bazaar ou a l'AH, taxe deduite (0 = pas de prix). */
    private static double marketTotal(SellPlan sp, PriceBook.Valuation v, long qty) { return sp != null ? sp.shown() : v == null ? 0 : v.netPerUnit() * qty; }

    /** Un inventaire plein. Au-dela de 5 allers-retours, vendre a un marchand n'est plus un conseil serieux. */
    private static final int BAG = 36 * 64;

    /** Total chez un marchand (PNJ) s'il faut y aller plutot qu'au marche, sinon 0. */
    private static double npcTotal(Ctx c, String id, long qty, double market) {
        double npc = c.pb() == null ? 0 : c.pb().npc(id) * qty;
        return npc > market && (market <= 0 || qty <= 5 * BAG) ? npc : 0;
    }

    private static SellPlan sellPlan(Ctx c, String id, long qty, PriceBook.Valuation v) {
        Config cfg = c.cfg();
        PriceBook.Insta is = v == null ? null : c.pb().instaSell(id, qty, cfg);
        if (is == null || is.covered() <= 0) return null;
        double premium = v.netPerUnit() / (is.net() / is.covered()) - 1;
        double days = v.volumeKnown() && v.demandPerDay() > 0 ? qty / (v.demandPerDay() * cfg.fillShare) : Double.POSITIVE_INFINITY;
        List<Risk.Reason> reasons = risk(c, id);
        boolean trap = !reasons.isEmpty() && premium > cfg.riskSpread; // sell order mirobolant = suspect : l'insta-sell est le prix reel
        boolean insta = trap || days > cfg.maxDaysToSell || (!is.beyondBook() && premium <= cfg.instantMaxPremium);
        return new SellPlan(is, qty * v.netPerUnit(), premium, days, reasons, trap, insta);
    }

    /** Ou se trouve un item : "Dans tes sacks", "Ender Chest 2"... avec la quantite. */
    private static List<Line> places(Ctx c, String id) {
        List<Line> out = new ArrayList<>();
        if (c.state() == null) return out;
        long s = c.state().get(id);
        if (s > 0) out.add(Line.kv("Dans tes sacks", Fmt.exact(s), Tone.NORMAL));
        c.state().storage.boxes.forEach((name, b) -> {
            long n = b.items.getOrDefault(Ids.norm(id), 0L);
            if (n > 0) out.add(Line.kv(name, Fmt.exact(n), Tone.NORMAL));
        });
        return out;
    }

    private static Page sell(Ctx c, Analysis an) {
        Config cfg = c.cfg();
        List<Card> sell = new ArrayList<>(), unsure = new ArrayList<>(), other = new ArrayList<>();
        double totalInstant = 0;
        int partial = 0;
        for (Map.Entry<String, Long> e : c.sack().entrySet()) {
            String id = e.getKey();
            long qty = e.getValue();
            if (qty <= 0) continue;
            PriceBook.Bz b = c.pb().bz(id);
            PriceBook.Valuation v = c.pb().sell(id, cfg);
            Advice use = an.bestUse.get(id);
            List<Line> tip = new ArrayList<>(), det = new ArrayList<>();
            tip.add(Line.kv("Quantité", qtyL(c, id, qty), Tone.NORMAL));
            List<Line> at = places(c, id);
            if (at.size() > 1 || at.size() == 1 && !at.get(0).text().startsWith("Dans tes sacks")) tip.add(Line.kv("Rangé", at.size() == 1 ? at.get(0).text().split("\t")[0]
                    : String.join(", ", at.stream().map(l -> l.text().replace("Dans tes sacks", "Sacks").replaceFirst("\t(.*)", " ($1)")).toList()), Tone.NORMAL));
            SellPlan sp = sellPlan(c, id, qty, v);
            double market = marketTotal(sp, v, qty), npc = npcTotal(c, id, qty, market), npcAll = c.pb().npc(id) * qty;
            if (npc > 0) {
                tip.add(Line.kv("Vente", "PNJ", Tone.INFO));
                tip.add(Line.kv("Net après taxes", Fmt.coinsExact(npc), Tone.NORMAL));
                det.add(Line.h("Ce qu'il faut faire"));
                det.add(Line.of("Vends-le à un marchand (PNJ) : il paie plus que " + (market <= 0 ? "le marché, où personne n'en achète." : !v.bazaar() ? "l'Auction House." : sp != null && sp.insta() ? "la vente directe au Bazaar." : "le Bazaar."), Tone.GOOD));
                det.add(Line.h("Prix"));
                det.add(Line.kv("Marchand, par unité", Fmt.unit(c.pb().npc(id)) + " coins", Tone.NORMAL));
                det.add(Line.kv("Marchand, total", Fmt.coinsExact(npc), Tone.NORMAL));
                if (market > 0) {
                    det.add(Line.kv((v.bazaar() ? "Bazaar" : "Auction House") + ", taxe déduite", Fmt.coinsExact(market), Tone.NORMAL));
                    det.add(Line.kv("De plus chez le marchand", "+" + Fmt.coinsExact(npc - market), Tone.GOOD));
                }
                det.add(Line.of("Hypixel limite ce que les marchands achètent par jour.", Tone.DIM));
                if (use != null) {
                    tip.add(Line.of("Mieux : " + (use.forge() ? "forger " : "crafter ") + nm(c, use.item()), Tone.GOOD, use.item()));
                    det.add(Line.h("Mieux : un craft"));
                    det.add(Line.of((use.forge() ? "Forger " : "Crafter ") + nm(c, use.item()) + " rapporte " + Fmt.coinsExact(use.profit()) + " de plus (onglet Crafts)", Tone.GOOD, use.item()));
                }
                tip.add(Line.of("Clique pour le détail", Tone.DIM));
                (npc < cfg.minRowCoins ? other : sell).add(item(c, id, Fmt.coins(npc), shortQ(qty) + " PNJ", Tone.NORMAL, false, npc, tip).withDetail(det, List.of(), 0).withSale(qty, 0));
            } else if (sp != null) {
                PriceBook.Insta is = sp.is();
                double instTot = is.net(), offer = sp.offer(), premium = sp.premium(), days = sp.days();
                List<Risk.Reason> reasons = sp.reasons();
                boolean trap = sp.trap(), instRec = sp.insta(), slow = days > cfg.maxDaysToSell;
                String why;
                if (is.beyondBook() && instRec) why = "Vends tout de suite au Bazaar : tu peux en vendre " + Fmt.exact((long) is.covered()) + ", personne n'achète le reste pour l'instant. Un ordre pour le tout "
                        + (slow ? "serait trop long (" + Fmt.days(days) + ")." : "n'est pas sûr : aucun acheteur ne confirme ce prix.");
                else if (is.beyondBook()) why = "Crée un ordre de vente au Bazaar : il n'y a pas assez d'acheteurs pour tout prendre tout de suite. Compte " + Fmt.days(days) + ".";
                else if (trap) why = "Vends tout de suite au Bazaar. L'ordre de vente promet " + Fmt.pct(premium).replace("+", "") + " de plus, mais aucun acheteur ne confirme ce prix.";
                else if (premium > cfg.instantMaxPremium && days > cfg.maxDaysToSell) why = "Vends tout de suite au Bazaar. L'ordre de vente serait trop long (" + Fmt.days(days) + " pour tout vendre).";
                else if (instRec) why = "Vends tout de suite au Bazaar. L'ordre de vente ne rapporte que " + Fmt.pct(premium).replace("+", "") + " de plus.";
                else why = "Crée un ordre de vente au Bazaar : tu gagnes " + Fmt.pct(premium).replace("+", "") + " de plus qu'en vendant tout de suite, mais compte " + Fmt.days(days) + ".";
                String adv = instRec ? "INSTA-SELL" : "SELL ORDER";
                tip.add(Line.kv("Insta-sell", Fmt.coinsExact(instTot), Tone.NORMAL));
                tip.add(Line.kv("Sell order", Fmt.coinsExact(offer) + " (" + Fmt.pct(premium) + ")", Tone.NORMAL));
                tip.add(Line.kv("Conseil", adv, instRec ? Tone.GOOD : Tone.INFO));
                tip.add(Line.kv("Vente estimée", !instRec ? sellTime(days, v.volumeKnown())
                        : is.beyondBook() ? "instantanée (" + shortQ((long) is.covered()) + " sur " + shortQ(qty) + ")" : "instantanée", Tone.NORMAL));
                if (slow) tip.add(Line.kv("Sell order : durée", sellTime(days, v.volumeKnown()), Tone.WARN));
                det.add(Line.h("Ce qu'il faut faire"));
                det.add(Line.of(why, Tone.GOOD));
                // la taxe est deja deduite partout : on n'en parle que si elle sort de l'ordinaire
                if (cfg.taxMult > 1) det.add(Line.of("Derpy est maire : taxe Bazaar x4, déjà déduite.", Tone.WARN));
                else if (!cfg.bzTaxDetected) det.add(Line.of("Calculé avec une taxe de " + String.format(Locale.ROOT, "%.3f", cfg.bzTaxNow() * 100).replace('.', ',') + "%. Si la tienne est différente : /sws tax.", Tone.WARN));
                det.add(Line.h("Vendre tout de suite (Sell Instantly)"));
                det.add(Line.kv("Total, taxe déduite", Fmt.coinsExact(instTot), Tone.NORMAL));
                det.add(Line.kv("Par unité, en moyenne", Fmt.unit(instTot / is.covered()) + " coins", Tone.NORMAL));
                if (is.beyondBook()) det.add(Line.of("Seulement " + Fmt.exact((long) is.covered()) + " de tes " + Fmt.exact(qty) + " unités trouvent un acheteur tout de suite. Le total ne compte que celles-là.", Tone.WARN));
                det.add(Line.h("Ordre de vente (Create Sell Offer)"));
                det.add(Line.kv("Total, taxe déduite", Fmt.coinsExact(offer), Tone.NORMAL));
                det.add(Line.kv("Par unité", Fmt.unit(v.netPerUnit()) + " coins", Tone.NORMAL));
                det.add(Line.kv("De plus qu'en direct", (offer >= instTot ? "+" : "") + Fmt.coinsExact(offer - instTot), offer >= instTot ? Tone.GOOD : Tone.BAD));
                det.add(Line.kv("Temps pour tout vendre", Fmt.days(days), slow ? Tone.WARN : Tone.NORMAL));
                if (npcAll > market) {
                    det.add(Line.h("Chez un marchand (PNJ)"));
                    det.add(Line.kv("Total", Fmt.coinsExact(npcAll), Tone.NORMAL));
                    det.add(Line.of("Il paie " + Fmt.unit(c.pb().npc(id)) + " coins l'unité, plus que le Bazaar, mais il faut porter " + Fmt.exact(ceilDiv(qty, BAG)) + " inventaires pleins.", Tone.DIM));
                }
                if (use != null) {
                    String l1 = (use.forge() ? "Forger " : "Crafter ") + nm(c, use.item()) + " rapporte " + Fmt.coinsExact(use.profit()) + " de plus";
                    tip.add(Line.of("Mieux : " + (use.forge() ? "forger " : "crafter ") + nm(c, use.item()), Tone.GOOD, use.item()));
                    det.add(Line.h("Mieux : un craft"));
                    det.add(Line.of(l1 + " (onglet Crafts)", Tone.GOOD, use.item()));
                }
                addRisk(det, reasons);
                tip.add(Line.of("Clique pour le détail", Tone.DIM));
                double shown = sp.shown();
                Card k = item(c, id, Fmt.coins(shown), shortQ(qty) + (use != null ? " \u2692" : ""), instRec ? Tone.GOOD : Tone.INFO, Risk.suspect(reasons), shown, tip).withDetail(det, List.of(), 0).withSale(qty, instRec ? 0 : days);
                totalInstant += instTot;
                if (is.beyondBook()) partial++;
                if (instTot >= cfg.minRowCoins) sell.add(k);
                else other.add(item(c, id, Fmt.coins(shown), shortQ(qty), Tone.DIM, Risk.suspect(reasons), shown, tip).withDetail(det, List.of(), 0).withSale(qty, instRec ? 0 : days));
            } else if (v != null) {
                double total = qty * v.netPerUnit();
                double days = !v.volumeKnown() ? Double.NaN : v.demandPerDay() > 0 ? qty / (v.demandPerDay() * (v.bazaar() ? cfg.fillShare : cfg.ahFillShare)) : Double.POSITIVE_INFINITY;
                String how = v.bazaar() ? "Ordre de vente au Bazaar (personne n'achète tout de suite)" : "Auction House, en BIN";
                tip.add(Line.kv("Vente", v.bazaar() ? "SELL ORDER" : "BIN", Tone.INFO));
                tip.add(Line.kv("Net après taxes", Fmt.coinsExact(total), Tone.NORMAL));
                tip.add(Line.kv("Vente estimée", sellTime(days, true), Tone.NORMAL));
                det.add(Line.h("Prix"));
                det.add(Line.kv("Mode de vente", how, Tone.INFO));
                if (!v.bazaar()) det.add(Line.kv("BIN le plus bas", Fmt.unit(v.listPrice() / (1 - cfg.ahUndercutPct)) + " coins", Tone.NORMAL));
                det.add(Line.kv("Mets-le en vente à", Fmt.unit(v.listPrice()) + " coins l'unité", Tone.NORMAL));
                det.add(Line.kv("Tu reçois, taxe déduite", Fmt.coinsExact(total), Tone.NORMAL));
                det.add(Line.kv("Temps pour tout vendre", sellTime(days, true), Tone.NORMAL));
                if (!v.bazaar() && v.volumeKnown()) det.add(Line.kv("Ventes par jour", Fmt.unit(v.demandPerDay()), Tone.NORMAL));
                if (!v.volumeKnown()) det.add(Line.of(AH_WAIT, Tone.DIM));
                if (use != null) {
                    tip.add(Line.of("Mieux : " + (use.forge() ? "forger " : "crafter ") + nm(c, use.item()), Tone.GOOD, use.item()));
                    det.add(Line.h("Mieux : un craft"));
                    det.add(Line.of((use.forge() ? "Forger " : "Crafter ") + nm(c, use.item()) + " rapporte " + Fmt.coinsExact(use.profit()) + " de plus (onglet Crafts)", Tone.GOOD, use.item()));
                }
                List<Risk.Reason> reasons = risk(c, id);
                addRisk(det, reasons);
                tip.add(Line.of("Clique pour le détail", Tone.DIM));
                Card k = item(c, id, Fmt.coins(total), shortQ(qty) + (v.bazaar() ? " offer" : " AH"), v.bazaar() ? Tone.INFO : Tone.NORMAL, Risk.suspect(reasons), total, tip).withDetail(det, List.of(), 0).withSale(qty, days);
                (total < cfg.minRowCoins ? other : v.volumeKnown() ? sell : unsure).add(k);
            } else {
                tip.add(Line.of("Aucun prix de marché connu (ni Bazaar ni AH).", Tone.DIM));
                other.add(item(c, id, "?", shortQ(qty), Tone.DIM, false, 0, tip).withSale(qty, Double.NaN));
            }
        }
        if (c.state() != null)
            for (Map.Entry<String, Long> u : c.state().unknown.entrySet())
                other.add(new Card("plain", u.getKey(), u.getKey(), "?", shortQ(u.getValue()), Tone.WARN, false, 0,
                        List.of(Line.of("Quantité : " + Fmt.exact(u.getValue()), Tone.NORMAL),
                                Line.of("Item non reconnu par le mod.", Tone.WARN),
                                Line.of("Tape /sws dump, ouvre ce sack, et envoie le fichier.", Tone.DIM)), List.of()));
        Comparator<Card> byValue = Comparator.comparingDouble(Card::value).reversed();
        sell.sort(byValue); unsure.sort(byValue); other.sort(byValue);
        List<Section> secs = new ArrayList<>();
        secs.add(Section.ofCards("À vendre", "", false, false, sell));
        secs.add(Section.ofCards("Vente incertaine (AH)", AH_WAIT, true, true, unsure));
        secs.add(Section.ofCards("Petits montants et items sans prix", "", true, true, other));
        return new Page("sell", "Vendre", "Tes items, du plus gros montant au plus petit.",
                new String[]{}, new int[]{}, secs,
                c.sack().isEmpty() ? "Aucun item connu : ouvre /sacks et chaque sack pour que le mod les lise." : "Rien à afficher avec ce filtre.", "sell", 0);
    }

    // ------------------------------------------------------------------ CRAFTS


    private static String pctOf(Advice a) {
        double cost = a.opportunity() + a.purchase();
        return Fmt.pct(cost > 0 ? a.profit() / cost : 0);
    }

    /** L'essentiel d'un craft (survol). */
    private static List<Line> craftShort(Ctx c, Advice a) {
        List<Line> tip = new ArrayList<>();
        tip.add(Line.kv(a.forge() ? "Forge" : "Craft", Fmt.exact(a.batches()) + " (" + Fmt.exact(a.units()) + " " + nm(c, a.item()) + ")", Tone.NORMAL));
        tip.add(Line.kv("Gain net", Fmt.coinsExact(a.profit()) + " (" + pctOf(a) + ")", Tone.GOOD));
        tip.add(Line.kv("Vente estimée", sellTime(a.daysToSell(), a.volumeKnown()), Tone.NORMAL));
        if (a.forgeWork() > 0) tip.add(Line.kv("Durée de forge", Fmt.duration(a.forgeElapsed(c.cfg().forgeSlots)) + " (" + c.cfg().forgeSlots + " slots libres)", Tone.NORMAL));
        if (a.forgeWork() > 0) tip.add(Line.kv("Gain par heure et par slot", Fmt.coinsExact(a.profit() / (a.forgeWork() / 3600.0)), Tone.GOOD));
        if (a.steps().size() > 1) tip.add(Line.kv("Étapes", String.valueOf(a.steps().size()), Tone.NORMAL));
        tip.add(Line.kv("Gain par craft", Fmt.coinsExact(a.profitPerCraft()), Tone.GOOD));
        tip.add(Line.of("Clique pour le détail", Tone.DIM));
        return tip;
    }

    /** Tout le detail d'un craft (vue ouverte au clic). */
    private static List<Line> planTip(Ctx c, Advice a, long allForges) {
        List<Line> tip = new ArrayList<>();
        tip.add(Line.h("Résultat"));
        tip.add(Line.kv("Tu obtiens", Fmt.exact(a.units()) + " " + nm(c, a.item()), Tone.NORMAL, a.item()));
        tip.add(Line.kv("Gain en plus", Fmt.coinsExact(a.profit()) + " (" + pctOf(a) + ")", Tone.GOOD));
        tip.add(Line.kv("Gain par " + (a.forge() ? "forge" : "craft"), Fmt.coinsExact(a.profitPerCraft()), Tone.GOOD));
        tip.add(Line.h("Le calcul"));
        tip.add(Line.kv("Vente, taxe déduite", Fmt.coinsExact(a.revenue()), Tone.NORMAL));
        tip.add(Line.kv("Tes ressources, si tu les vendais", "-" + Fmt.coinsExact(a.opportunity()), Tone.NORMAL));
        if (a.purchase() > 0) tip.add(Line.kv("Coins demandés par la recette", "-" + Fmt.coinsExact(a.purchase()), Tone.NORMAL));
        tip.add(Line.h("Ce que tu utilises"));
        for (Map.Entry<String, Long> u : a.usedFromSack().entrySet())
            tip.add(Line.kv(nm(c, u.getKey()), Fmt.exact(u.getValue()) + " sur " + Fmt.exact(c.sack().getOrDefault(u.getKey(), 0L)), Tone.NORMAL, u.getKey()));
        tip.add(Line.h(a.steps().size() > 1 ? "Étapes, dans l'ordre" : "À faire"));
        tip.addAll(stepLines(c, a.steps(), c.cfg().forgeSlots));
        tip.add(Line.h("Vente"));
        double be = a.breakEvenPrice();
        if (a.listPrice() > 0) tip.add(Line.kv("Prix de vente", Fmt.unit(a.listPrice()) + " l'unité", Tone.NORMAL));
        if (!Double.isNaN(be) && a.listPrice() > 0)
            tip.add(Line.kv("Ne vends pas sous", Fmt.unit(be) + " l'unité", Tone.WARN));
        tip.add(Line.kv("Temps pour tout vendre", sellTime(a.daysToSell(), a.volumeKnown()), Tone.NORMAL));
        if (a.forgeWork() > 0) {
            tip.add(Line.h("Forge"));
            tip.add(Line.kv("Durée avec " + c.cfg().forgeSlots + " slots libres", Fmt.duration(a.forgeElapsed(c.cfg().forgeSlots)), Tone.NORMAL));
            if (allForges > 0) tip.add(Line.kv("Toutes les forges conseillées", "~" + Fmt.duration(allForges), Tone.WARN));
            tip.add(Line.kv("Gain par heure et par slot", Fmt.coinsExact(a.profit() / (a.forgeWork() / 3600.0)), Tone.NORMAL));
        }
        String note = c.advisor() == null ? "" : c.advisor().note(a.item());
        if (!note.isEmpty()) { tip.add(Line.h("À savoir")); tip.add(Line.of(note, Tone.WARN)); }
        return tip;
    }

    /** have = pris tel quel dans les sacks ; sinon l'ingredient est fabrique par une etape precedente. */
    private static List<Part> craftSchema(Ctx c, Advice a) {
        List<Part> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : a.recipe().ingredients().entrySet()) {
            String id = Ids.norm(e.getKey());
            boolean made = a.steps().stream().anyMatch(s -> s.item().equals(id));
            out.add(new Part(e.getKey(), Fmt.exact(e.getValue() * a.batches()), !made, c.sack().getOrDefault(id, 0L)));
        }
        return out;
    }

    private static List<Risk.Reason> planRisk(Ctx c, Advice a) {
        List<Risk.Reason> r = new ArrayList<>(risk(c, a.item()));
        double cost = a.opportunity() + a.purchase();
        if (cost > 0 && a.profit() / cost > c.cfg().riskProfitPct)
            r.add(new Risk.Reason("Gain de " + Fmt.pct(a.profit() / cost) + " : trop beau pour être sûr", true));
        return r;
    }

    private static Page craft(Ctx c, Analysis an) {
        List<Card> cards = new ArrayList<>();
        long forgeSecs = 0;
        int forges = 0;
        for (Advice a : an.advice)
            if (a.kind() == Advisor.Kind.CRAFT && a.missing().isEmpty() && a.forgeWork() > 0) { forges++; forgeSecs += a.forgeWork(); }
        long allForges = forges > 1 ? forgeSecs / c.cfg().forgeSlots : 0;   // chaque fiche suppose les slots libres : on annonce aussi le total
        for (Advice a : an.advice) {
            if (a.kind() != Advisor.Kind.CRAFT || !a.missing().isEmpty()) continue;
            List<Line> det = planTip(c, a, allForges);
            List<Risk.Reason> reasons = planRisk(c, a);
            addRisk(det, reasons);
            double cost = a.opportunity() + a.purchase();
            cards.add(item(c, a.item(), "+" + Fmt.coins(a.profit()), cost > 0 ? Fmt.pct(a.profit() / cost) : (a.forge() ? "forge" : "craft"),
                    Tone.GOOD, Risk.suspect(reasons), a.profit(), craftShort(c, a)).withDetail(det, craftSchema(c, a), 0).withSale(0, a.volumeKnown() ? a.daysToSell() : Double.NaN).withSteps(a.steps()));
        }
        cards.sort(Comparator.comparingDouble(Card::value).reversed());
        String empty = c.advisor() == null ? "Données en chargement (" + c.status() + ")."
                : "Rien de rentable à crafter avec ce que tu as. Regarde \"À farmer\" ou \"Vendre\".";
        return new Page("craft", "Crafts", "Faisable avec ce que tu as." + (allForges > 0 ? " Forges : ~" + Fmt.duration(allForges) + " (" + c.cfg().forgeSlots + " slots)" : ""),
                new String[]{}, new int[]{},
                List.of(Section.ofCards("Crafts et forges", "", false, false, cards)),
                empty, "craft", 0);
    }

    // ------------------------------------------------------------------ A FARMER

    private static Tone stepTone(String kind) {
        return switch (kind) {
            case "HAVE" -> Tone.GOOD;
            case "BUY" -> Tone.INFO;
            case "FARM", "COINS" -> Tone.WARN;
            default -> Tone.NORMAL;
        };
    }

    /** Etapes a faire, dans l'ordre, reliees par des fleches (ce que tu as deja n'est pas une etape). */
    private static List<Line> stepLines(Ctx c, List<Advisor.Step> steps, int slots) {
        List<Line> out = new ArrayList<>();
        int n = 0;
        for (Advisor.Step s : steps) {
            if (s.kind().equals("HAVE")) continue;
            String name = nm(c, s.item());
            String t = switch (s.kind()) {
                case "BUY" -> "Farmer/Acheter " + Fmt.exact(s.qty()) + " " + name + " (" + Fmt.coinsExact(s.totalCost()) + ")";
                case "FARM" -> "Farmer " + Fmt.exact(s.qty()) + " " + name;
                case "COINS" -> "Prévoir " + Fmt.coinsExact(s.totalCost());
                case "FORGE" -> "Forger " + Fmt.exact(s.qty()) + " " + name + (s.perSeconds() > 0 ? " : " + Fmt.duration(s.perSeconds()) + " par item"
                        + (s.crafts() > 1 ? ", " + slots + " slots : " + Fmt.duration(((s.crafts() + slots - 1) / slots) * s.perSeconds()) : "") : "");
                default -> "Crafter " + Fmt.exact(s.qty()) + " " + name;
            };
            if (n > 0) out.add(Line.arrow());
            out.add(Line.step((++n) + ". " + t, s.kind().equals("BUY") || s.kind().equals("FARM") || s.kind().equals("COINS") ? Tone.WARN : Tone.NORMAL,
                    s.kind().equals("COINS") ? "" : s.item()));
            if (!s.inputs().isEmpty()) {
                List<String> in = new ArrayList<>();
                s.inputs().forEach((k, q) -> in.add(Fmt.exact(q) + " " + (k.equals(Ids.COIN) ? "coins" : nm(c, k))));
                out.add(Line.of("avec " + String.join(" + ", in), Tone.DIM, "--"));
            }
        }
        return out;
    }

    private static long ceilDiv(long a, long b) { return (a + b - 1) / Math.max(1, b); }

    private static double sellUnit(Ctx c, String id) {
        return c.pb() == null ? 0 : c.pb().worth(id, c.cfg());
    }

    /** Resultat du calcul "A farmer" pour n crafts d'une recette. */
    private record FarmEval(Advice a, Advisor.Plan plan, double gain, double base, Map<String, Long> have,
                            Map<String, Long> buy, Map<String, Double> buyCost, Set<String> farmOnly) {}

    private static FarmEval evalFarm(Ctx c, Advice a0, long n) {
        Recipe r = a0.recipe();
        long perBatchUnits = Math.max(1, a0.units() / a0.batches());
        Advice a = new Advice(a0.kind(), a0.item(), perBatchUnits * n, n, a0.revenue() * n / a0.batches(), 0, 0, 0,
                a0.daysToSell() * n / a0.batches(), a0.volumeKnown(), a0.missing(), a0.usedFromSack(), a0.listPrice(), a0.steps(), a0.forgeSeconds(), r);
        Advisor.Plan plan = c.advisor().plan(a, c.sack());
        double opp = 0;
        Map<String, Long> have = new LinkedHashMap<>(), buy = new LinkedHashMap<>();
        Map<String, Double> buyCost = new HashMap<>();
        Set<String> farmOnly = new HashSet<>();
        for (Advisor.Step s : plan.steps()) {
            switch (s.kind()) {
                case "HAVE" -> { have.merge(s.item(), s.qty(), Long::sum); opp += s.qty() * sellUnit(c, s.item()); }
                case "BUY", "FARM" -> {
                    buy.merge(s.item(), s.qty(), Long::sum);
                    buyCost.merge(s.item(), s.totalCost(), Double::sum);
                    if (s.kind().equals("FARM")) farmOnly.add(s.item());
                }
                default -> { }
            }
        }
        double base = opp + plan.acquireCost();
        return new FarmEval(a, plan, a.revenue() - base, base, have, buy, buyCost, farmOnly);
    }

    public static final String NEAR = "Presque prêt";

    /**
     * A farmer : UNE tuile par item final. On ne propose que des items dont le sac contient deja un ingredient.
     * Quantite : le plus PETIT nombre de crafts qui atteint le gain minimum (jamais plus que ce que le sac / le marche permet),
     * pour ne jamais afficher des quantites a farmer demesurees quand un ingredient est abondant.
     */
    private static Page farm(Ctx c, Analysis an) {
        Config cfg = c.cfg();
        Set<String> bl = cfg.farmBlacklist == null ? Set.of() : cfg.farmBlacklist;
        List<Card> simple = new ArrayList<>(), longC = new ArrayList<>(), near = new ArrayList<>();
        if (c.advisor() != null) {
            for (Advice a0 : an.advice) {
                if (a0.kind() != Advisor.Kind.CRAFT || a0.missing().isEmpty() || a0.recipe() == null || a0.batches() <= 0) continue;
                if (bl.contains(Ids.norm(a0.item()))) continue;
                Recipe r = a0.recipe();
                long nSack = 0;
                for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
                    long have = c.sack().getOrDefault(Ids.norm(e.getKey()), 0L);
                    if (have > 0) nSack = Math.max(nSack, ceilDiv(have, e.getValue()));
                }
                if (nSack <= 0) continue;                      // rien dans le sac pour cet item
                long limit = Math.min(nSack, a0.batches());
                FarmEval one = evalFarm(c, a0, 1);
                if (one.have().isEmpty()) continue;            // le sac n'est pas utilise
                if (one.gain() <= 0 && !one.plan().unpriced()) continue;
                long chosen = cfg.farmCrafts == null ? 0 : cfg.farmCrafts.getOrDefault(Ids.norm(a0.item()), 0L);
                boolean custom = chosen > 0;
                FarmEval best;
                if (custom) {
                    best = evalFarm(c, a0, Math.max(1, Math.min(chosen, limit)));    // nombre de crafts choisi par le joueur
                } else {
                    // automatique : plus petit n dont le gain atteint le minimum (recherche dichotomique, gain croissant avec n)
                    long lo = 1, hi = limit;
                    best = evalFarm(c, a0, hi);
                    if (best.gain() >= cfg.minProfitCoins && hi > 1) {
                        while (lo < hi) {
                            long mid = (lo + hi) >>> 1;
                            if (evalFarm(c, a0, mid).gain() >= cfg.minProfitCoins) hi = mid; else lo = mid + 1;
                        }
                        best = evalFarm(c, a0, hi);
                    }
                    if (best.gain() <= 0 && !best.plan().unpriced()) best = one;
                }
                boolean reaches = best.gain() >= cfg.minProfitCoins;
                Advice a = best.a();
                long n = a.batches();
                Advisor.Plan plan = best.plan();
                String name = nm(c, a.item());
                List<Part> parts = new ArrayList<>();
                for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
                    long need = (long) e.getValue() * n;
                    long stock = c.sack().getOrDefault(Ids.norm(e.getKey()), 0L), h = Math.min(need, stock);
                    if (h > 0) parts.add(new Part(e.getKey(), Fmt.exact(h), true, stock));
                    if (need - h > 0) parts.add(new Part(e.getKey(), Fmt.exact(need - h), false, stock));
                }
                String crafts = Fmt.exact(n) + (n > 1 ? " crafts" : " craft");
                String pctS = " (" + Fmt.pct(best.base() > 0 ? best.gain() / best.base() : 0) + ")";
                boolean onBz = c.pb() != null && c.pb().bz(a.item()) != null;
                List<Risk.Reason> reasons = risk(c, a.item());
                // ---- survol : l'essentiel
                List<Line> tip = new ArrayList<>();
                tip.add(Line.kv(a.forge() ? "Forge" : "Craft", crafts, Tone.NORMAL));
                tip.add(Line.of("Il te manque :", Tone.WARN));
                int shown = 0;
                for (Map.Entry<String, Long> e : best.buy().entrySet()) {
                    if (shown++ >= 4) break;
                    tip.add(Line.of(Fmt.exact(e.getValue()) + " " + nm(c, e.getKey()), Tone.NORMAL, e.getKey()));
                }
                if (best.buy().size() > 4) tip.add(Line.of("+ " + (best.buy().size() - 4) + " autres items", Tone.DIM));
                if (best.buy().isEmpty()) tip.add(Line.of("rien : il reste des crafts à faire", Tone.NORMAL));
                tip.add(Line.kv("Gain total", Fmt.coinsExact(best.gain()), best.gain() > 0 ? Tone.GOOD : Tone.WARN));
                tip.add(Line.kv("Vente estimée", sellTime(a.daysToSell(), a.volumeKnown()), Tone.NORMAL));
                if (plan.craftSteps() > 1) tip.add(Line.kv("Étapes", plan.craftSteps() + " crafts ou forges à la suite", Tone.NORMAL));
                String req = c.advisor().note(a.item());   // ex. "Requires: Wolf Slayer 5" : sans ca, le craft est impossible
                if (!req.isEmpty()) tip.add(Line.of(req, Tone.WARN));
                tip.add(Line.of("Clique : détail + choisir le nombre de crafts", Tone.DIM));
                // ---- clic : tout
                List<Line> det = new ArrayList<>();
                det.add(Line.h("Résultat"));
                det.add(Line.kv(a.forge() ? "Forges" : "Crafts", crafts + (custom ? " (choisi)" : " (auto)"), Tone.NORMAL));
                det.add(Line.kv("Tu obtiens", Fmt.exact(a.units()) + " " + name, Tone.NORMAL));
                det.add(Line.kv("Gain par craft", Fmt.coinsExact(one.gain()), Tone.GOOD));
                if (!custom && reaches) det.add(Line.kv("Rentable à partir de", crafts, Tone.NORMAL));
                det.add(Line.kv("Gain total", Fmt.coinsExact(best.gain()), best.gain() > 0 ? Tone.GOOD : Tone.WARN));
                det.add(Line.kv("Rendement", Fmt.pct(best.base() > 0 ? best.gain() / best.base() : 0), best.gain() > 0 ? Tone.GOOD : Tone.WARN));
                det.add(Line.kv(onBz ? "Ordre de vente à" : "BIN à", Fmt.unit(a.listPrice()) + " l'unité", Tone.NORMAL));
                det.add(Line.kv("Temps de vente estimé", sellTime(a.daysToSell(), a.volumeKnown()), Tone.NORMAL));
                det.add(Line.kv("Coût de ce qui manque", Fmt.coinsExact(plan.acquireCost()) + (plan.unpriced() ? " + farm" : ""), Tone.NORMAL));
                det.add(Line.h("Tu as déjà"));
                for (Map.Entry<String, Long> e : best.have().entrySet()) {
                    long stock = c.sack().getOrDefault(e.getKey(), 0L);
                    det.add(Line.kv(nm(c, e.getKey()), Fmt.exact(stock) + (stock > e.getValue() ? " (" + Fmt.exact(e.getValue()) + " utilisés)" : ""), Tone.GOOD, e.getKey()));
                }
                det.add(Line.h("Il te manque"));
                if (best.buy().isEmpty()) det.add(Line.of("Rien à acheter : il reste seulement des crafts à faire.", Tone.NORMAL));
                for (Map.Entry<String, Long> e : best.buy().entrySet()) {
                    boolean far = best.farmOnly().contains(e.getKey());
                    det.add(Line.kv(Fmt.exact(e.getValue()) + " " + nm(c, e.getKey()),
                            far ? "à farmer (pas de prix)" : Fmt.coinsExact(best.buyCost().get(e.getKey())), far ? Tone.WARN : Tone.NORMAL, e.getKey()));
                }
                if (!req.isEmpty()) { det.add(Line.h("Prérequis")); det.add(Line.of(req, Tone.WARN)); }
                det.add(Line.h("Étapes"));
                det.addAll(stepLines(c, plan.steps(), c.cfg().forgeSlots));
                if (plan.longChain()) {
                    det.add(Line.h("Chaîne longue"));
                    det.add(Line.of(plan.craftSteps() + " crafts/forges d'affilée" + (plan.forgeSeconds() > 0 ? ", forge cumulée : " + Fmt.duration(plan.forgeSeconds()) : "") + ".", Tone.WARN));
                }
                addRisk(det, reasons);
                Card k = new Card("item", a.item(), name, "+" + Fmt.coins(best.gain()), crafts, best.gain() > 0 ? Tone.GOOD : Tone.WARN,
                        Risk.suspect(reasons), best.gain(), tip, parts).withDetail(det, parts, limit).withSale(0, a.volumeKnown() ? a.daysToSell() : Double.NaN).withSteps(plan.steps());
                (k.missing() == 1 ? near : one.plan().longChain() ? longC : simple).add(k);   // juge sur 1 craft : l'item ne change pas de place avec la quantite
            }
        }
        Comparator<Card> byValue = Comparator.comparingDouble(Card::value).reversed();
        near.sort(byValue); simple.sort(byValue); longC.sort(byValue);
        List<Card> blCards = new ArrayList<>();
        for (String id : bl)
            blCards.add(new Card("item", id, nm(c, id), "", "retirer", Tone.DIM, false, 0,
                    List.of(Line.of("Blacklisté : cet item n'est plus proposé dans À farmer.", Tone.WARN)), List.of()));
        return new Page("farm", "À farmer", "Rentable, mais il te manque des ingrédients.",
                new String[]{}, new int[]{},
                List.of(Section.ofCards(NEAR, "Il ne te manque qu'un seul ingrédient.", true, false, near),
                        Section.ofCards("Items à atteindre", "", false, false, simple),
                        Section.ofCards("Chaînes longues", "Plusieurs crafts d'affilée.", true, true, longC),
                        Section.ofCards("Black list", "Choisis un item puis Remettre pour le revoir.", true, false, blCards)),
                c.advisor() == null ? "Données en chargement (" + c.status() + ")." : "Rien à proposer avec ce que tu as (ou tes filtres et ta black list cachent tout).", "farm", 0);
    }

    // ------------------------------------------------------------------ PRIX (liste, comme avant)

    private static Page alerts(Ctx c) {
        Config cfg = c.cfg();
        Set<String> bl = cfg.priceBlacklist == null ? Set.of() : cfg.priceBlacklist;
        List<Row> up = new ArrayList<>(), upRisky = new ArrayList<>(), other = new ArrayList<>();
        List<Object[]> tmp = new ArrayList<>();
        for (String id : new ArrayList<>(c.pf().lots.keySet())) {
            if (bl.contains(Ids.norm(id))) continue;
            long qty = c.pf().tracked(id);
            double basis = c.pf().avgBasis(id);
            PriceBook.Valuation v = c.pb().sell(id, cfg);
            if (qty <= 0 || basis <= 0 || v == null) continue;
            double rise = v.netPerUnit() / basis - 1;
            double gain = (v.netPerUnit() - basis) * qty;
            Tone t = rise >= cfg.alertRisePct ? Tone.GOOD : rise <= -cfg.alertRisePct ? Tone.BAD : Tone.NORMAL;
            List<Risk.Reason> reasons = risk(c, id);
            String hint = Risk.text(reasons);
            Row r = Row.of(mark(reasons) + nm(c, id), Fmt.exact(qty), Fmt.coins(basis) + " -> " + Fmt.coins(v.netPerUnit()),
                    String.format(Locale.ROOT, "%+.0f%%", rise * 100), t, hint, Ids.norm(id), v.netPerUnit());
            tmp.add(new Object[]{rise, r, rise >= cfg.alertRisePct && gain >= cfg.alertMinGainCoins, Risk.suspect(reasons)});
        }
        tmp.sort((x, y) -> Double.compare((Double) y[0], (Double) x[0]));
        for (Object[] t : tmp) (!(Boolean) t[2] ? other : (Boolean) t[3] ? upRisky : up).add((Row) t[1]);
        List<Row> moves = new ArrayList<>();
        for (PriceWatch.Move m : c.watch().recent()) {
            if (bl.contains(Ids.norm(m.item()))) continue;
            List<Risk.Reason> reasons = risk(c, m.item());
            moves.add(Row.of(mark(reasons) + nm(c, m.item()), ago(c.now(), m.ts()), Fmt.coins(m.from()) + " -> " + Fmt.coins(m.to()),
                    String.format(Locale.ROOT, "%+.1f%%", m.pct() * 100), m.pct() > 0 ? Tone.GOOD : Tone.BAD,
                    Risk.text(reasons), Ids.norm(m.item()), m.to()));
        }
        List<Row> market = marketRows(c, bl), ah = ahRows(c, bl), asked = new ArrayList<>();
        for (Map.Entry<String, Config.Target> e : new ArrayList<>(cfg.targets.entrySet())) {
            double now = priceNow(c.pb(), e.getKey());
            asked.add(Row.of(nm(c, e.getKey()), "", "Si le prix " + e.getValue().text(), now > 0 ? Fmt.coins(now) : "-", Tone.NORMAL, "", e.getKey(), now));
        }
        List<Row> hidden = new ArrayList<>();
        for (String id : bl) hidden.add(Row.of(nm(c, id), "", "", "", Tone.DIM, "", id, 0));
        return new Page("alerts", "Prix",
                "Vert = monte, rouge = baisse. Clique un item : ses courbes.",
                new String[]{"Item", "Quantité", "Avant -> après", "Évol."}, new int[]{33, 20, 32, 15},
                List.of(new Section(ASKED, "Tu es prévenu une fois, puis l'alerte s'efface. À droite : le prix actuel.", true, false, asked),
                        new Section("En hausse : c'est le moment de vendre", "Prix d'obtention -> prix net actuel (taxe déduite).", false, false, up),
                        new Section("Hausses suspectes : ne vends pas à l'aveugle", "Prix non confirmé : l'insta-sell peut rapporter bien moins.", true, false, upRisky),
                        new Section("Mouvements récents du marché", "Variations entre deux mises à jour (items de tes sacks).", true, false, moves),
                        new Section("Autres items suivis", "", true, true, other),
                        new Section("Tout le Bazaar (" + market.size() + " items)", "Prix d'achat instantané il y a ~1 h -> maintenant, triés par variation. Clique un item : détails et courbes.", true, false, market),
                        new Section("Toute l'Auction House (" + ah.size() + " items)", "Prix BIN le plus bas en ce moment. Pas de variation : elle n'est suivie que pour le Bazaar.", true, false, ah),
                        new Section("Black list (items masqués)", "Clique sur + pour les remettre.", true, false, hidden)),
                "Rien de suivi pour l'instant : ouvre /sacks ou farme quelques items.", "alerts", 0);
    }


    /** Prix affiche dans l'onglet Prix : achat instantane au Bazaar, sinon BIN le plus bas ; 0 si inconnu. */
    public static double priceNow(PriceBook pb, String id) {
        if (pb == null) return 0;
        PriceBook.Bz b = pb.bz(id);
        Double bin = b == null ? pb.ahBin(id) : Double.valueOf(b.lowestAsk());
        return bin == null ? 0 : bin;
    }

    private static String since(double ms) {
        long min = Math.round(ms / 60000);
        return min < 90 ? min + " min" : min < 2880 ? Math.round(min / 60.0) + " h" : Math.round(min / 1440.0) + " j";
    }

    /** Tout le Bazaar : prix d'achat instantane (offre la moins chere) il y a ~1 h -> maintenant. */
    private static List<Row> marketRows(Ctx c, Set<String> bl) {
        List<Object[]> tmp = new ArrayList<>();
        if (c.pb() == null) return List.of();
        for (String id : c.pb().bzIds()) {
            if (bl.contains(id)) continue;
            PriceBook.Bz b = c.pb().bz(id);
            if (b == null || b.lowestAsk() <= 0) continue;
            double[] then = c.curves() == null ? null : c.curves().askThen(id, 3600_000L, c.now());
            double chg = then == null ? 0 : b.lowestAsk() / then[0] - 1;
            List<Risk.Reason> reasons = risk(c, id);
            Tone t = then == null ? Tone.DIM : chg > 0.005 ? Tone.GOOD : chg < -0.005 ? Tone.BAD : Tone.NORMAL;
            Row r = Row.of(mark(reasons) + nm(c, id), then == null ? "" : "depuis " + since(then[1]),
                    then == null ? Fmt.coins(b.lowestAsk()) : Fmt.coins(then[0]) + " -> " + Fmt.coins(b.lowestAsk()),
                    then == null ? "-" : String.format(Locale.ROOT, "%+.1f%%", chg * 100), t,
                    Risk.text(reasons), id, b.lowestAsk());
            tmp.add(new Object[]{then == null ? -1.0 : Math.abs(chg), b.instantBuysPerDay(), r});
        }
        tmp.sort((x, y) -> {
            int k = Double.compare((Double) y[0], (Double) x[0]);
            return k != 0 ? k : Double.compare((Double) y[1], (Double) x[1]);
        });
        List<Row> out = new ArrayList<>();
        for (Object[] t : tmp) out.add((Row) t[2]);
        return out;
    }

    /** Toute l'AH : BIN le plus bas de chaque item, du plus cher au moins cher. */
    private static List<Row> ahRows(Ctx c, Set<String> bl) {
        if (c.pb() == null) return List.of();
        List<Row> out = new ArrayList<>();
        for (String id : c.pb().ahIds()) {
            if (bl.contains(id) || !c.pb().market(id).equals("ah")) continue;
            double bin = c.pb().ahBin(id);
            List<Risk.Reason> reasons = risk(c, id);
            out.add(Row.of(mark(reasons) + nm(c, id), "", Fmt.coins(bin), "-", Tone.DIM,
                    Risk.text(reasons), id, bin));
        }
        out.sort(java.util.Comparator.comparingDouble(Row::value).reversed());
        return out;
    }

    /** Fiche d'un item du Bazaar (clic sur une ligne de Prix) : chiffres ; les courbes sont dessinees par l'ecran. */
    public static Card priceCard(Ctx c, String rawId) {
        String id = Ids.norm(rawId);
        Config cfg = c.cfg();
        PriceBook.Bz b = c.pb() == null ? null : c.pb().bz(id);
        List<Line> det = new ArrayList<>();
        String name = nm(c, id);
        if (b == null) {
            Double bin = c.pb() == null ? null : c.pb().ahBin(id);
            if (bin == null) det.add(Line.of("Aucun prix en ce moment, ni au Bazaar ni à l'Auction House.", Tone.WARN));
            else {
                PriceBook.Valuation v = c.pb().sell(id, cfg);
                det.add(Line.h("Prix à l'Auction House"));
                det.add(Line.kv("BIN le plus bas", Fmt.unit(bin) + " coins", Tone.NORMAL));
                if (v != null) {
                    det.add(Line.kv("Mets-le en vente à", Fmt.unit(v.listPrice()) + " coins", Tone.NORMAL));
                    det.add(Line.kv("Tu reçois, taxe déduite", Fmt.unit(v.netPerUnit()) + " coins", Tone.GOOD));
                    det.add(Line.kv("Ventes par jour", v.volumeKnown() ? Fmt.unit(v.demandPerDay()) : "pas encore connu", Tone.NORMAL));
                    if (!v.volumeKnown()) det.add(Line.of(AH_WAIT, Tone.DIM));
                }
                det.add(Line.h("À savoir"));
                det.add(Line.of("Les courbes existent seulement pour les items du Bazaar.", Tone.DIM));
                addRisk(det, risk(c, id));
            }
            return new Card("price", id, name, bin == null ? "" : Fmt.coins(bin), "", Tone.DIM, false, 0, List.of(), List.of()).withDetail(det, List.of(), 0);
        }
        det.add(Line.h("Prix maintenant"));
        det.add(Line.kv("Achat instantané", Fmt.unit(b.lowestAsk()) + " coins", Tone.NORMAL));
        det.add(Line.kv("Vente instantanée", Fmt.unit(b.highestBid()) + " coins", Tone.NORMAL));
        if (b.highestBid() > 0 && b.lowestAsk() > 0) det.add(Line.kv("Écart entre les deux", Fmt.pct(b.lowestAsk() / b.highestBid() - 1), Tone.NORMAL));
        det.add(Line.kv("Achats instantanés par jour", Fmt.exact(Math.round(b.instantBuysPerDay())), Tone.NORMAL));
        det.add(Line.kv("Ventes instantanées par jour", Fmt.exact(Math.round(b.instantSellsPerDay())), Tone.NORMAL));
        det.add(Line.h("Variation de l'achat instantané"));
        String[] labs = {"1 h", "24 h", "7 jours", "30 jours"};
        long[] wins = {3600_000L, 86_400_000L, 7 * 86_400_000L, 30 * 86_400_000L};
        for (int i = 0; i < 4; i++) {
            double[] then = c.curves() == null ? null : c.curves().askThen(id, wins[i], c.now());
            if (then == null) det.add(Line.kv(labs[i], "pas encore de données", Tone.DIM));
            else {
                double chg = b.lowestAsk() / then[0] - 1;
                String span = then[1] < wins[i] * 0.9 ? " (depuis " + since(then[1]) + ")" : "";
                det.add(Line.kv(labs[i] + span, Fmt.pct(chg) + "  " + Fmt.coins(then[0]) + " -> " + Fmt.coins(b.lowestAsk()), chg > 0.005 ? Tone.GOOD : chg < -0.005 ? Tone.BAD : Tone.NORMAL));
            }
        }
        PriceBook.Valuation v = c.pb().sell(id, cfg);
        if (v != null && v.bazaar() && b.highestBid() > 0) {
            double buyOrder = b.highestBid() + cfg.undercut;
            double margin = v.netPerUnit() - buyOrder;
            det.add(Line.h("Marge ordre à ordre (après taxe " + String.format(Locale.ROOT, "%.3f", cfg.bzTaxNow() * 100) + " %)"));
            det.add(Line.kv("Tu achètes en ordre à", Fmt.unit(buyOrder) + " coins", Tone.NORMAL));
            det.add(Line.kv("Tu vends en ordre à", Fmt.unit(v.listPrice()) + " (net " + Fmt.unit(v.netPerUnit()) + ")", Tone.NORMAL));
            det.add(Line.kv("Marge par unité", Fmt.unit(margin) + " coins (" + Fmt.pct(buyOrder > 0 ? margin / buyOrder : 0) + ")", margin > 0 ? Tone.GOOD : Tone.BAD));
            det.add(Line.of("Théorique : suppose que tes deux ordres se remplissent à ces prix.", Tone.DIM));
        }
        List<Risk.Reason> reasons = risk(c, id);
        addRisk(det, reasons);
        String badge = Fmt.coins(b.lowestAsk());
        return new Card("price", id, name, badge, "", Risk.suspect(reasons) ? Tone.WARN : Tone.INFO, Risk.suspect(reasons), b.lowestAsk(), List.of(), List.of()).withDetail(det, List.of(), 0);
    }

    // ------------------------------------------------------------------ SACKS

    /** Section des rangements hors sacks, dans l'onglet Sacks. */
    public static final String STORAGE = "Ender Chest, backpacks et inventaire";

    private static Page sacks(Ctx c) {
        SackState st = c.state();
        List<Card> guis = new ArrayList<>(), unk = new ArrayList<>(), todo = new ArrayList<>(), apx = new ArrayList<>(), boxes = new ArrayList<>();
        Map<String, SackState.GuiInfo> all = new LinkedHashMap<>(st.guis);
        st.storage.boxes.forEach((name, b) -> {
            SackState.GuiInfo g = new SackState.GuiInfo();
            g.ts = b.ts; g.contents.putAll(b.items);
            all.put(name, g);
        });
        for (Map.Entry<String, SackState.GuiInfo> e : all.entrySet()) {
            SackState.GuiInfo g = e.getValue();
            boolean box = st.storage.boxes.containsKey(e.getKey());
            String owned = box ? null : st.ownedName(e.getKey());
            String title = owned != null ? owned : e.getKey();
            record Entry(String name, long qty, double value, boolean approx, String id) {}
            List<Entry> items = new ArrayList<>();
            double total = 0, unsure = 0;
            for (Map.Entry<String, Long> it : g.contents.entrySet()) {
                String key = it.getKey();
                if (key.startsWith("?")) { items.add(new Entry(key.substring(1), it.getValue(), 0, false, "")); continue; }
                PriceBook.Valuation v = c.pb() == null ? null : c.pb().sell(key, c.cfg());
                SellPlan sp = sellPlan(c, key, it.getValue(), v);
                double market = marketTotal(sp, v, it.getValue()), val = Math.max(market, npcTotal(c, key, it.getValue(), market));
                if (val == market && sp == null && v != null && !v.volumeKnown()) unsure += val; else total += val;   // comme Vendre : une vente jamais vue ne gonfle pas le total
                items.add(new Entry(nm(c, key), it.getValue(), val, st.approx.contains(Ids.norm(key)), key));
            }
            items.sort((x, y) -> Double.compare(y.value(), x.value()));
            List<Line> tip = new ArrayList<>();
            tip.add(Line.of(items.size() + " items - valeur " + Fmt.coinsExact(total), Tone.INFO));
            if (!g.complete()) tip.add(Line.of("Page(s) à ouvrir : " + g.pagesSeen.size() + "/" + g.pagesTotal + " lues", Tone.WARN));
            int n = 0;
            for (Entry en : items) {
                if (n++ >= 8) { tip.add(Line.of("+ " + (items.size() - 8) + " autres : clique pour tout voir", Tone.DIM)); break; }
                tip.add(Line.of((en.approx() ? "\u2248" : "") + Fmt.exact(en.qty()) + " x " + en.name() + (en.value() > 0 ? "  (" + Fmt.coins(en.value()) + ")" : ""),
                        en.value() > 0 ? Tone.NORMAL : Tone.DIM));
            }
            tip.add(Line.of("Lu " + ago(c.now(), g.ts), Tone.DIM));
            // clic : TOUT le contenu, sans abreviation
            List<Line> det = new ArrayList<>();
            det.add(Line.h("Valeur de ce sack"));
            det.add(Line.kv("Items", Fmt.exact(items.size()), Tone.NORMAL));
            det.add(Line.kv("Valeur nette (comme Vendre)", Fmt.coinsExact(total), Tone.GOOD));
            if (unsure > 0) det.add(Line.kv("Vente incertaine, non comptée", Fmt.coinsExact(unsure), Tone.WARN));
            det.add(Line.kv("Dernière lecture", ago(c.now(), g.ts), Tone.DIM));
            if (!g.complete()) det.add(Line.kv("Pages lues", g.pagesSeen.size() + "/" + g.pagesTotal + " : ouvre les autres", Tone.WARN));
            det.add(Line.h("Contenu complet"));
            for (Entry en : items)
                det.add(Line.kv(en.name(), (en.approx() ? "\u2248" : "") + Fmt.exact(en.qty()) + (en.value() > 0 ? "  " + Fmt.coins(en.value()) : ""), en.value() > 0 ? Tone.NORMAL : Tone.DIM, en.id()));
            (box ? boxes : guis).add(new Card("sack", e.getKey(), title, Fmt.coins(total), items.size() + " items" + (g.complete() ? "" : " (incomplet)"),
                    g.complete() ? Tone.GOOD : Tone.WARN, !g.complete(), total, tip, g.contents.entrySet().stream().map(x -> new Part(Ids.norm(x.getKey()), "", true, x.getValue())).toList()).withDetail(det, List.of(), 0));
        }
        for (String nm : st.toOpen())
            todo.add(new Card("plain", nm, nm, "?", "à ouvrir", Tone.WARN, false, 0,
                    List.of(Line.of("Ce sack n'est pas (entièrement) lu : son contenu manque dans tes totaux.", Tone.WARN),
                            Line.of("Ouvre-le dans /sacks (et chaque page). Une seule fois suffit : ensuite tout se met à jour tout seul.", Tone.DIM)), List.of()));
        for (String nm : st.storage.owned) if (!st.storage.boxes.containsKey(nm))
            todo.add(new Card("plain", nm, nm, "?", "à ouvrir", Tone.WARN, false, 0,
                    List.of(Line.of("Le mod n'a pas encore vu ce qu'il contient.", Tone.WARN),
                            Line.of("Ouvre-le une fois depuis /storage. S'il change, le mod le relit à chaque ouverture.", Tone.DIM)), List.of()));
        if (st.storage.owned.isEmpty())
            todo.add(new Card("plain", "Storage", "Ender Chest et backpacks", "?", "à ouvrir", Tone.WARN, false, 0,
                    List.of(Line.of("Les items qui ne vont pas dans un sack peuvent aussi être comptés dans Vendre, Crafts et À farmer.", Tone.NORMAL),
                            Line.of("Tape /storage : le mod voit ce que tu possèdes. Ouvre ensuite chaque page et chaque backpack une fois.", Tone.DIM)), List.of()));
        for (Map.Entry<String, Long> e : st.unknown.entrySet())
            unk.add(new Card("plain", e.getKey(), e.getKey(), "?", shortQ(e.getValue()), Tone.WARN, false, 0,
                    List.of(Line.of("Quantité : " + Fmt.exact(e.getValue()), Tone.NORMAL),
                            Line.of("Le mod ne sait pas à quel item SkyBlock ça correspond.", Tone.WARN),
                            Line.of("Ouvre le sack qui le contient : l'item sera reconnu.", Tone.DIM)), List.of()));
        for (String id : st.approx)
            apx.add(item(c, id, "\u2248" + shortQ(st.get(id)), "approx", Tone.WARN, false, 0,
                    List.of(Line.of("Quantité abrégée par Hypixel (" + Fmt.exact(st.get(id)) + ").", Tone.NORMAL),
                            Line.of("Elle s'affine quand tu ajoutes/retires des items.", Tone.DIM))));
        String sync = st.lastGuiSync == 0 ? ": aucune, ouvre /sacks" : ago(c.now(), st.lastGuiSync);
        List<Section> secs = new ArrayList<>();
        secs.add(Section.ofCards("Sacks lus", "Clique un sack pour voir ce qu'il contient.", false, false, guis));
        if (!todo.isEmpty()) secs.add(Section.ofCards("À ouvrir", "Une fois : le mod lit ce qu'il y a dedans.", false, false, todo));
        if (!boxes.isEmpty()) secs.add(Section.ofCards(STORAGE, "Inventaire suivi en direct. Ender Chest et backpacks : relus à chaque ouverture.", false, false, boxes));
        if (!unk.isEmpty()) secs.add(Section.ofCards("Items non reconnus", "Rien n'est caché.", false, false, unk));
        if (!apx.isEmpty()) secs.add(Section.ofCards("Quantités approximatives", "", true, true, apx));
        return new Page("sacks", "Sacks", guis.size() + (guis.size() > 1 ? " sacks" : " sack") + (boxes.isEmpty() ? "" : ", " + boxes.size() + (boxes.size() > 1 ? " rangements" : " rangement")) + (todo.isEmpty() ? ", tout est lu" : ", " + todo.size() + " à ouvrir") + ". Dernière lecture " + sync,
                new String[]{}, new int[]{}, secs,
                "Aucun sack lu pour l'instant : tape /sacks, ouvre \"Sack of Sacks\" puis chaque sack.", "", 0);
    }

    // ------------------------------------------------------------------ COMMANDES

    /** Commandes ; une ligne seule est le titre du groupe qui suit. */
    public static final String[][] COMMANDS = {
            {"Les mots du marché"},
            {"BZ, le Bazaar", "Le marché des ressources. Tout le monde y achète et vend au même endroit, en quantité."},
            {"AH, l'Auction House", "La salle des ventes. Chaque joueur y met son objet au prix qu'il veut."},
            {"BIN", "Prix fixe à l'AH : tu paies, l'objet est à toi. Le mod regarde toujours le moins cher."},
            {"Vente directe", "Insta-sell : vendu tout de suite, au prix offert par les acheteurs."},
            {"Ordre de vente", "Sell order : tu choisis ton prix et tu attends un acheteur. Tu gagnes plus, mais il faut patienter."},
            {"Marchand (PNJ)", "Un personnage du jeu. Son prix ne change pas."},
            {"Taxe", "La part gardée par le Bazaar ou l'AH à chaque vente. Tous les montants du mod l'ont déjà retirée."},
            {"Les signes du mod"},
            {"Losange", "Prix suspect : quelqu'un a pu le gonfler. Lis la raison avant de vendre ou de fabriquer."},
            {"À surveiller", "Rien d'anormal, mais peu de ventes ou un grand écart entre acheteurs et vendeurs."},
            {"Flèche verte ou rouge", "Le prix monte ou baisse depuis une heure."},
            {"Plus vite"},
            {"Une lettre", "Cherche tout de suite, sans cliquer."},
            {"Tab", "Onglet suivant. Maj et Tab : onglet précédent."},
            {"Flèches", "Item précédent ou suivant dans Crafts et dans un détail."},
            {"Clic droit", "Épingler, blacklister, copier le prix, ouvrir au Bazaar, créer une alerte."},
            {"Échap", "Ferme le menu. Il rouvre au même endroit."},
            {"Commandes"},
            {"/sws", "Ouvre le mod, comme sa touche de raccourci."},
            {"/sws tax [pct]", "Ta taxe Bazaar, par exemple /sws tax 1,125"},
            {"/sws icons", "Images du pack Hypixel ou de Minecraft"},
            {"/sws config", "Voir ou changer un réglage avancé"},
            {"/sws dump", "En cas de souci : enregistre les 3 prochains sacks que tu ouvres"}
    };

    /** Credits ; meme format que COMMANDS. */
    static final String[][] CREDITS = {
            {"Le mod"},
            {"Sky Wall Street", "Créé par ReneOff. Tous droits réservés."},
            {"Code du mod", "github.com/ReneOff/Sky-Wall-Street"},
            {"Sources des données"},
            {"API publique Hypixel", "Prix du Bazaar et de l'Auction House, items officiels (api.hypixel.net)"},
            {"Tes parties", "Courbes de prix et ventes de l'AH : mesurées par le mod pendant que tu joues"},
            {"NotEnoughUpdates", "Recettes de craft et de forge, noms des items (NotEnoughUpdates-REPO, licence MIT)"},
            {"Outils"},
            {"Fabric", "Fabric Loader et Fabric API (fabricmc.net)"},
            {"Space Grotesk", "Police d'écriture, par The Space Grotesk Project Authors (licence SIL Open Font)"},
            {"Mentions"},
            {"Hypixel", "Sky Wall Street n'est ni affilié à Hypixel, ni approuvé par Hypixel."},
            {"Minecraft", "Produit non officiel, ni approuvé par Mojang ou Microsoft, ni associé à eux."}
    };

    private static Page cmds() {
        return new Page("cmds", "Guide", "Les mots du marché, les signes du mod, les raccourcis et les commandes.",
                new String[]{"Commande", "Ce que ça fait"}, new int[]{30, 70}, groups(COMMANDS), "");
    }

    private static Page credits() {
        return new Page("credits", "Crédits", "Qui a fait le mod et d'où viennent les données.", new String[]{"", ""}, new int[]{24, 76}, groups(CREDITS), "");
    }

    private static List<Section> groups(String[][] lines) {
        List<Section> secs = new ArrayList<>();
        List<Row> rows = null;
        for (String[] c : lines) {
            if (c.length == 1) secs.add(new Section(c[0], "", false, false, rows = new ArrayList<>()));
            else rows.add(Row.of(c[0], c[1], "", "", Tone.NORMAL, ""));
        }
        return secs;
    }
}
