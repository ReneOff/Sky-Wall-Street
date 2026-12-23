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

    public static final String[][] PIN_PAGES = {{"sell", "Vendre"}, {"craft", "Fabriquer"}, {"farm", "Farmer"}, {"alerts", "Prix"}};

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
                Track tr = track(c, id);
                Card found = pp[0].equals("farm") && tr != null && !tr.via.isEmpty() && c.advisor() != null ? useCard(c, c.advisor().use(tr), tr.via, tr.steps.get(tr.steps.size() - 1).crafts) : null;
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
                if (found == null && pp[0].equals("farm") && tr != null && c.advisor() != null)   // trouve par la recherche : il n'est pas dans la liste de Farmer
                    found = useCard(c, c.advisor().use(tr), "", tr.steps.get(tr.steps.size() - 1).crafts);
                if (found == null)   // passe dans un autre onglet ? Ex. objectif A farmer complete : tout est dans les sacks -> Crafts
                    for (String[] other : PIN_PAGES) {
                        if (found != null || other[0].equals(pp[0]) || other[0].equals("alerts") || m.get(other[0]) == null) continue;
                        for (Section sec : m.get(other[0]).sections())
                            for (Card k : sec.cards())
                                if (found == null && k.kind().equals("item") && Ids.norm(k.id()).equals(id)) {
                                    List<Line> tip = new ArrayList<>();
                                    tip.add(Line.of(pp[0].equals("farm") && other[0].equals("craft")
                                            ? "Tu as tout. Va dans Fabriquer pour le fabriquer."
                                            : "Il est maintenant dans l'onglet " + other[1] + ".", Tone.GOOD));
                                    tip.addAll(k.tip());
                                    found = new Card(k.kind(), k.id(), k.title(), k.badge(), "prêt : " + other[1], Tone.GOOD, k.warn(), k.value(), tip, k.parts())
                                            .withDetail(k.detail(), k.schema(), k.max()).withSteps(k.steps());
                                }
                    }
                if (found == null) {
                    List<Line> why = new ArrayList<>();
                    if (tr != null) why.add(Line.of("En cours. Suis les étapes.", Tone.NORMAL));
                    if (why.isEmpty() && pp[0].equals("farm") && c.cfg().farmBlacklist != null && c.cfg().farmBlacklist.contains(id))
                        why.add(Line.of("Tu l'as masqué dans Farmer.", Tone.WARN));
                    if (why.isEmpty() && c.advisor() != null && (pp[0].equals("farm") || pp[0].equals("craft")))
                        for (String w : c.advisor().whyNot(id, c.sack(), x -> nm(c, x))) why.add(Line.of(w, Tone.WARN));
                    if (why.isEmpty()) why.add(Line.of("Ses ingrédients servent à un craft plus rentable.", Tone.WARN));
                    why.add(Line.of("Il revient ici tout seul quand il redevient disponible.", Tone.DIM));
                    found = new Card("plain", id, nm(c, id), "-", tr != null ? "en cours" : "indisponible", Tone.DIM, false, 0, why, List.of());
                }
                cards.add(found);
            }
            if (!cards.isEmpty()) secs.add(Section.ofCards(pp[1], "", false, false, cards));
        }
        return new Page("pins", "Suivis", pinned.isEmpty() ? "" : pinned.size() + (pinned.size() > 1 ? " items suivis" : " item suivi"), new String[]{}, new int[]{}, secs,
                "Aucun item suivi.", "", 0);
    }

    /** Suivi en cours de cet item, ou null. */
    private static Track track(Ctx c, String id) {
        for (Track t : c.tracks()) if (t.finishedAt == 0 && !t.steps.isEmpty() && t.steps.get(t.steps.size() - 1).item.equals(id)) return t;
        return null;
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
            double unit = c.pb() == null ? Double.NaN : c.pb().buyCost(id, 1, c.cfg());
            boolean priced = unit > 0;
            out.add(item(c, id, Fmt.exact(miss), "Tu as " + Fmt.exact(own) + " sur " + Fmt.exact(n), Tone.WARN, false, priced ? miss * unit : 0, List.of(
                    Line.of("Il en manque " + Fmt.exact(miss) + ".", Tone.WARN),
                    Line.of(priced ? "Les acheter : environ " + Fmt.coinsExact(miss * unit) + " (" + Fmt.unit(unit) + " l'unité" + (c.pb().hasBz(id) ? ", en buy order)." : ", au BIN le plus bas).") : "Pas de prix connu : à farmer.", Tone.NORMAL),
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

    private static final String AH_WAIT = "Le mod compte les ventes de l'AH quand tu joues. Il lui faut 6 h de jeu sur 7 jours.";

    /** Temps de vente approximatif en texte (jamais vide : l'info doit toujours etre la). */
    static String sellTime(double days, boolean known) {
        if (!known || Double.isNaN(days)) return "pas encore connu";
        if (Double.isInfinite(days)) return "très lent (presque personne n'achète)";
        String d = Fmt.days(days);
        return d.startsWith("<") || d.startsWith(">") ? d : "~" + d;
    }

    /** Temps pour vendre ce que le joueur a (ou un seul), au prix habituel. */
    private static Line saleTime(Ctx c, String id, PriceBook.Valuation v) {
        long n = Math.max(1, c.sack().getOrDefault(id, 0L));
        double perDay = v.demandPerDay() * (v.bazaar() ? c.cfg().fillShare : c.cfg().ahFillShare);
        double usual = c.pb().craftSale(id, c.cfg()).listPrice();   // plus cher que d'habitude : le temps connu ne vaut qu'au prix habituel
        return Line.kv(usual < v.listPrice() ? "Temps pour en vendre " + Fmt.exact(n) + " à " + Fmt.unit(usual) : "Temps pour en vendre " + Fmt.exact(n), sellTime(perDay > 0 ? n / perDay : Double.POSITIVE_INFINITY, v.volumeKnown()), Tone.NORMAL);
    }

    /** Le prix du moment est au-dessus du prix habituel : les calculs de craft gardent le prix habituel, et la fiche le dit. */
    private static void addUsual(Ctx c, List<Line> det, String id) {
        PriceBook.Valuation now = c.pb().sell(id, c.cfg()), safe = c.pb().craftSale(id, c.cfg());
        if (now != null && safe.listPrice() < now.listPrice()) det.add(Line.kv("Prix en ce moment", Fmt.unit(now.listPrice()) + ", plus haut que d'habitude", Tone.WARN));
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
        if (bad) tip.add(Line.of("Quelqu'un a peut-être gonflé ce prix.", Tone.DIM));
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
                det.add(Line.of("Vends-le à un PNJ. " + (market <= 0 ? "Personne n'en achète ailleurs." : "Il paie plus que " + ( !v.bazaar() ? "l'Auction House." : sp != null && sp.insta() ? "l'insta-sell." : "le Bazaar.")), Tone.GOOD));
                det.add(Line.h("Prix"));
                det.add(Line.kv("PNJ, par unité", Fmt.unit(c.pb().npc(id)) + " coins", Tone.NORMAL));
                det.add(Line.kv("PNJ, total", Fmt.coinsExact(npc), Tone.NORMAL));
                if (market > 0) {
                    det.add(Line.kv((v.bazaar() ? "Bazaar" : "Auction House") + ", taxe déduite", Fmt.coinsExact(market), Tone.NORMAL));
                    det.add(Line.kv("De plus chez le PNJ", "+" + Fmt.coinsExact(npc - market), Tone.GOOD));
                }
                det.add(Line.of("Les PNJ ont une limite d'achat par jour.", Tone.DIM));
                if (use != null) {
                    tip.add(Line.of("Mieux : " + (use.forge() ? "forger " : "crafter ") + nm(c, use.item()), Tone.GOOD, use.item()));
                    det.add(Line.h("Mieux : un craft"));
                    det.add(Line.of((use.forge() ? "Forger " : "Crafter ") + nm(c, use.item()) + " rapporte " + Fmt.coinsExact(use.profit()) + " de plus (onglet Fabriquer)", Tone.GOOD, use.item()));
                }
                tip.add(Line.of("Clique pour le détail", Tone.DIM));
                (npc < cfg.minRowCoins ? other : sell).add(item(c, id, Fmt.coins(npc), shortQ(qty) + " PNJ", Tone.NORMAL, false, npc, tip).withDetail(det, List.of(), 0).withSale(qty, 0));
            } else if (sp != null) {
                PriceBook.Insta is = sp.is();
                double instTot = is.net(), offer = sp.offer(), premium = sp.premium(), days = sp.days();
                List<Risk.Reason> reasons = sp.reasons();
                boolean trap = sp.trap(), instRec = sp.insta(), slow = days > cfg.maxDaysToSell;
                String why;
                if (is.beyondBook() && instRec) why = "Vends tout de suite au Bazaar. Tu as un acheteur pour " + Fmt.exact((long) is.covered()) + " unités, pas plus.";
                else if (is.beyondBook()) why = "Mets un sell order au Bazaar. Trop peu d'acheteurs pour tout vendre d'un coup. Compte " + Fmt.days(days) + ".";
                else if (trap) why = "Vends tout de suite au Bazaar. Un sell order afficherait " + Fmt.pct(premium).replace("+", "") + " de plus, mais ce prix n'est pas sûr.";
                else if (premium > cfg.instantMaxPremium && days > cfg.maxDaysToSell) why = "Vends tout de suite au Bazaar. Un sell order prendrait " + Fmt.days(days) + ".";
                else if (instRec) why = "Vends tout de suite au Bazaar. Un sell order ne rapporte que " + Fmt.pct(premium).replace("+", "") + " de plus.";
                else why = "Mets un sell order au Bazaar. Tu gagnes " + Fmt.pct(premium).replace("+", "") + " de plus, compte " + Fmt.days(days) + ".";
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
                else if (!cfg.bzTaxDetected) det.add(Line.of("Taxe comptée : " + String.format(Locale.ROOT, "%.3f", cfg.bzTaxNow() * 100).replace('.', ',') + "%. Change-la avec /sws tax.", Tone.WARN));
                det.add(Line.h("Insta-sell"));
                det.add(Line.kv("Total, taxe déduite", Fmt.coinsExact(instTot), Tone.NORMAL));
                det.add(Line.kv("Par unité, en moyenne", Fmt.unit(instTot / is.covered()) + " coins", Tone.NORMAL));
                if (is.beyondBook()) det.add(Line.of("Seulement " + Fmt.exact((long) is.covered()) + " de tes " + Fmt.exact(qty) + " unités ont un acheteur. Le total ne compte qu'elles.", Tone.WARN));
                det.add(Line.h("Sell order"));
                det.add(Line.kv("Total, taxe déduite", Fmt.coinsExact(offer), Tone.NORMAL));
                det.add(Line.kv("Par unité", Fmt.unit(v.netPerUnit()) + " coins", Tone.NORMAL));
                det.add(Line.kv("De plus qu'en insta-sell", (offer >= instTot ? "+" : "") + Fmt.coinsExact(offer - instTot), offer >= instTot ? Tone.GOOD : Tone.BAD));
                det.add(Line.kv("Temps pour tout vendre", Fmt.days(days), slow ? Tone.WARN : Tone.NORMAL));
                if (npcAll > market) {
                    det.add(Line.h("Chez un PNJ"));
                    det.add(Line.kv("Total", Fmt.coinsExact(npcAll), Tone.NORMAL));
                    det.add(Line.of("Il paie " + Fmt.unit(c.pb().npc(id)) + " coins l'unité, plus que le Bazaar. Mais ça fait " + Fmt.exact(ceilDiv(qty, BAG)) + " inventaires à porter.", Tone.DIM));
                }
                if (use != null) {
                    String l1 = (use.forge() ? "Forger " : "Crafter ") + nm(c, use.item()) + " rapporte " + Fmt.coinsExact(use.profit()) + " de plus";
                    tip.add(Line.of("Mieux : " + (use.forge() ? "forger " : "crafter ") + nm(c, use.item()), Tone.GOOD, use.item()));
                    det.add(Line.h("Mieux : un craft"));
                    det.add(Line.of(l1 + " (onglet Fabriquer)", Tone.GOOD, use.item()));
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
                String how = v.bazaar() ? "Sell order au Bazaar (aucun acheteur en insta-sell)" : "Auction House, en BIN";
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
                    det.add(Line.of((use.forge() ? "Forger " : "Crafter ") + nm(c, use.item()) + " rapporte " + Fmt.coinsExact(use.profit()) + " de plus (onglet Fabriquer)", Tone.GOOD, use.item()));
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
                c.sack().isEmpty() ? "Aucun item connu. Tape /sacks et ouvre chaque sack une fois." : "Rien à afficher avec ce filtre.", "sell", 0);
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
        tip.add(Line.kv("Profit net", Fmt.coinsExact(a.profit()) + " (" + pctOf(a) + ")", Tone.GOOD));
        tip.add(Line.kv("Vente estimée", sellTime(a.daysToSell(), a.volumeKnown()), Tone.NORMAL));
        if (a.forgeWork() > 0) tip.add(Line.kv("Durée de forge", Fmt.duration(a.forgeElapsed(c.cfg().forgeSlots)) + " (" + c.cfg().forgeSlots + " slots libres)", Tone.NORMAL));
        if (a.forgeWork() > 0) tip.add(Line.kv("Gain par heure et par slot", Fmt.coinsExact(a.profit() / (a.forgeWork() / 3600.0)), Tone.GOOD));
        if (a.steps().size() > 1) tip.add(Line.kv("Étapes", String.valueOf(a.steps().size()), Tone.NORMAL));
        tip.add(Line.kv("Profit par craft", Fmt.coinsExact(a.profitPerCraft()), Tone.GOOD));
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
        addUsual(c, tip, a.item());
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
            r.add(new Risk.Reason("Profit trop élevé pour être sûr", false));
        return r;
    }

    private static Page craft(Ctx c, Analysis an) {
        List<Card> cards = new ArrayList<>();
        long forgeSecs = 0;
        int forges = 0;
        for (Advice a : an.advice)
            if (a.kind() == Advisor.Kind.CRAFT && a.missing().isEmpty() && a.forgeWork() > 0) { forges++; forgeSecs += a.forgeWork(); }
        long allForges = forges > 1 ? forgeSecs / c.cfg().forgeSlots : 0;   // chaque fiche suppose les slots libres : on annonce aussi le total
        List<Advice> chosen = an.advice.stream().filter(a -> a.kind() == Advisor.Kind.CRAFT && a.missing().isEmpty()).toList();
        for (Advice a : chosen) cards.add(craftCard(c, a, allForges, null));
        // le reste de ce qu'il peut fabriquer : ses crafts suivis, puis ceux dont les ressources servent mieux ailleurs
        List<Card> more = new ArrayList<>();
        Set<String> shown = new HashSet<>();
        for (Advice a : chosen) shown.add(a.item());
        if (c.advisor() != null) {
            for (Track t : c.tracks()) {
                Advice a = t.finishedAt > 0 ? null : c.advisor().ready(t, c.sack());
                if (a != null && c.cfg().pins.contains("craft|" + a.item()) && shown.add(a.item())) more.add(craftCard(c, a, 0, better(c, a, chosen)));
            }
            for (Advice a : c.advisor().others(c.sack(), chosen)) if (shown.add(a.item())) more.add(craftCard(c, a, 0, better(c, a, chosen)));
        }
        Comparator<Card> byValue = Comparator.comparingDouble(Card::value).reversed();
        cards.sort(byValue);
        more.sort(byValue);
        String empty = c.advisor() == null ? "Données en chargement (" + c.status() + ")."
                : "Aucun craft rentable avec ce que tu as. Regarde Farmer ou Vendre.";
        return new Page("craft", "Fabriquer", "Faisable avec ce que tu as." + (allForges > 0 ? " Forges : ~" + Fmt.duration(allForges) + " (" + c.cfg().forgeSlots + " slots)" : ""),
                new String[]{}, new int[]{},
                List.of(Section.ofCards("Crafts et forges", "", false, false, cards), Section.ofCards(MORE, "", true, false, more)),
                empty, "craft", 0);
    }

    /** Le conseille qui prend les memes ressources que a, ou null. */
    private static Line better(Ctx c, Advice a, List<Advice> chosen) {
        List<Advice> same = chosen.stream().filter(b -> !Collections.disjoint(b.usedFromSack().keySet(), a.usedFromSack().keySet())).toList();
        if (same.stream().mapToDouble(Advice::profit).sum() <= a.profit()) return null;
        Advice top = Collections.max(same, Comparator.comparingDouble(Advice::profit));
        return new Line("Ces ressources rapportent plus avec " + nm(c, top.item()) + (same.size() > 2 ? " et " + (same.size() - 1) + " autres." : same.size() == 2 ? " et 1 autre." : "."), Tone.GOOD, top.item(), "RANK");
    }

    /** better = un craft plus rentable avec les memes ressources, ou null. */
    private static Card craftCard(Ctx c, Advice a, long allForges, Line better) {
        List<Line> det = planTip(c, a, allForges);
        List<Risk.Reason> reasons = planRisk(c, a);
        addRisk(det, reasons);
        double cost = a.opportunity() + a.purchase();
        List<Line> tip = craftShort(c, a);
        if (better != null) tip.add(0, better);
        return item(c, a.item(), gain(a.profit()), cost > 0 ? Fmt.pct(a.profit() / cost) : (a.forge() ? "forge" : "craft"),
                    a.profit() <= 0 ? Tone.BAD : better == null ? Tone.GOOD : Tone.NORMAL, Risk.suspect(reasons), a.profit(), tip).withDetail(det, craftSchema(c, a), 0).withSale(0, a.volumeKnown() ? a.daysToSell() : Double.NaN).withSteps(a.steps());
    }

    private static String gain(double v) { return (v < 0 ? "" : "+") + Fmt.coins(v); }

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

    private static FarmEval evalFarm(Ctx c, Advice a0, long n) { return evalFarm(c, a0, n, null); }

    /** via : voir Advisor.plan. */
    private static FarmEval evalFarm(Ctx c, Advice a0, long n, String via) {
        Recipe r = a0.recipe();
        long perBatchUnits = Math.max(1, a0.units() / a0.batches());
        Advice a = new Advice(a0.kind(), a0.item(), perBatchUnits * n, n, a0.revenue() * n / a0.batches(), 0, 0, 0,
                a0.daysToSell() * n / a0.batches(), a0.volumeKnown(), a0.missing(), a0.usedFromSack(), a0.listPrice(), a0.steps(), a0.forgeSeconds(), r);
        Advisor.Plan plan = c.advisor().plan(a, c.sack(), via == null || via.isEmpty() ? null : via);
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

    /** Craft candidat : auto = quantite conseillee, best = quantite affichee, res = la ressource du joueur qui y compte le plus. */
    private record Farm(FarmEval auto, FarmEval best, long limit, boolean custom, String res, List<Risk.Reason> reasons, boolean easy) {}

    /**
     * Quantite conseillee : le plus de crafts possible tant que ce qui manque ne vaut pas plus que ce que le joueur a deja.
     * Si ca ne suffit pas pour le gain minimum : le plus petit nombre de crafts qui l'atteint.
     * Avec via : ce que son stock de cet item permet, sinon un seul craft. "" : un craft cherche par son nom, un seul si le joueur n'a rien.
     */
    private static FarmEval autoFarm(Ctx c, Advice a0, FarmEval one, long limit, String via) {
        FarmEval best = one;
        for (long lo = 1, hi = limit; lo < hi; ) {
            long mid = (lo + hi + 1) >>> 1;
            FarmEval e = evalFarm(c, a0, mid, via);
            if (!e.have().isEmpty() && (via == null || !e.buy().containsKey(via)) && 2 * e.plan().acquireCost() <= e.base()) { lo = mid; best = e; } else hi = mid - 1;
        }
        double min = c.advisor().minGain();
        if (via == null && best.gain() < min) {
            FarmEval all = evalFarm(c, a0, limit, via);
            if (all.gain() >= min) {
                long lo = 1, hi = limit;
                while (lo < hi) {
                    long mid = (lo + hi) >>> 1;
                    if (evalFarm(c, a0, mid, via).gain() >= min) hi = mid; else lo = mid + 1;
                }
                best = evalFarm(c, a0, hi, via);
            }
        }
        return best.gain() < one.gain() ? one : best;
    }

    /** A la portee d'un debutant : un seul craft, sans forge, et rien de plus qu'une collection de bas niveau. */
    static boolean easy(Advisor.Plan plan, String req) {
        return plan.craftSteps() == 1 && plan.forgeSeconds() == 0 && (req.isEmpty() || req.matches("Il faut : (?!.*(Slayer|HotM|Catacombs|Mythologi|&)).* (I|II|III|IV|V)"));
    }

    public static final String TOP = "Le plus rentable avec chaque ressource", EASY = "Facile pour débuter", MORE = "Autres crafts possibles";

    /**
     * Farmer : les crafts rentables qui utilisent deja une ressource du joueur et a qui il en manque. Pour chaque ressource, le plus rentable
     * d'abord ; si ce n'est pas un craft simple, le meilleur craft simple aussi. Le reste est replie. Un prix suspect n'est jamais premier.
     */
    private static Page farm(Ctx c, Analysis an) {
        Config cfg = c.cfg();
        Set<String> bl = cfg.farmBlacklist == null ? Set.of() : cfg.farmBlacklist;
        Map<String, List<Farm>> byRes = new LinkedHashMap<>();
        if (c.advisor() != null) {
            for (Advice a0 : an.advice) {
                if (a0.kind() != Advisor.Kind.CRAFT || a0.missing().isEmpty() || a0.recipe() == null || a0.batches() <= 0) continue;
                if (bl.contains(Ids.norm(a0.item()))) continue;
                Recipe r = a0.recipe();
                long nSack = 0;
                for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
                    long have = c.sack().getOrDefault(Ids.norm(e.getKey()), 0L);
                    if (have > 0) nSack = Math.max(nSack, Math.max(1, have / e.getValue()));   // jamais un craft de plus que ce que cette ressource couvre
                }
                if (nSack <= 0) continue;                      // rien dans le sac pour cet item
                long limit = Math.min(nSack, a0.batches());
                FarmEval one = evalFarm(c, a0, 1);
                if (one.have().isEmpty() || one.gain() <= 0) continue;
                FarmEval auto = autoFarm(c, a0, one, limit, null);
                long chosen = cfg.farmCrafts == null ? 0 : cfg.farmCrafts.getOrDefault(Ids.norm(a0.item()), 0L);
                if (auto.buy().isEmpty()) continue;            // plus rien a farmer : sa place est dans Fabriquer
                FarmEval best = chosen > 0 ? evalFarm(c, a0, Math.max(1, Math.min(chosen, limit))) : auto;
                if (best.buy().isEmpty() || best.gain() <= 0) best = auto;   // quantite choisie sans rien a farmer, ou a perte
                String res = Collections.max(auto.have().entrySet(), Comparator.comparingDouble(e -> e.getValue() * sellUnit(c, e.getKey()))).getKey();
                byRes.computeIfAbsent(res, k -> new ArrayList<>()).add(new Farm(auto, best, limit, best != auto, res, risk(c, a0.item()), easy(one.plan(), c.advisor().note(a0.item()))));
            }
        }
        List<Card> top = new ArrayList<>(), easy = new ArrayList<>(), more = new ArrayList<>();
        for (List<Farm> all : byRes.values()) {
            all.sort(Comparator.comparing((Farm f) -> Risk.suspect(f.reasons())).thenComparing(f -> -f.auto().gain()));
            Farm first = all.get(0);
            boolean sure = !Risk.suspect(first.reasons()), simple = sure && first.easy();
            for (Farm f : all) {
                boolean bad = Risk.suspect(f.reasons());
                String res = nm(c, f.res());
                Line rank = all.size() < 2 || !sure || bad ? null : new Line(f == first ? "Le plus rentable avec tes " + res + "." : "Avec tes " + res + ", " + nm(c, first.auto().a().item()) + " rapporte plus.",
                        f == first ? Tone.GOOD : Tone.NORMAL, "", "RANK");
                List<Card> to = f == first && sure ? top : !simple && !bad && f.easy() ? easy : more;
                if (to == easy) simple = true;
                to.add(farmCard(c, f, rank));
            }
        }
        Comparator<Card> byValue = Comparator.comparingDouble(Card::value).reversed();
        top.sort(byValue); easy.sort(byValue); more.sort(byValue);
        List<Card> blCards = new ArrayList<>();
        for (String id : bl) blCards.add(masked(c, id));
        return new Page("farm", "Farmer", "", new String[]{}, new int[]{},
                List.of(Section.ofCards(TOP, "", true, false, top),
                        Section.ofCards(EASY, "", true, false, easy),
                        Section.ofCards(MORE, "", true, true, more),
                        Section.ofCards("Masqués", "", true, false, blCards)),
                c.advisor() == null ? "Données en chargement (" + c.status() + ")." : "Rien à proposer. Tes filtres cachent peut-être des items.", "farm", 0);
    }

    public static final String GOOD_USES = "Crafts rentables", SELF = "Comment le fabriquer", LOSS = "À perte", UNSURE = "Pas sûrs";

    /** L'item choisi : comment le fabriquer si c'est un item fini, puis tout ce qu'on peut fabriquer avec, meme sans en avoir. */
    public static Page uses(Ctx c, String rawId) {
        String id = Ids.norm(rawId);
        Page p = ranked(c, "uses", c.advisor() == null ? List.of() : c.advisor().uses(id), x -> id, "Aucun craft avec cet item.");
        if (c.advisor() == null || c.advisor().raw(id)) return p;
        List<Section> secs = new ArrayList<>(p.sections());
        secs.add(0, Section.ofCards(SELF, "", false, false, c.advisor().crafts(id::equals).stream().map(u -> useCard(c, u, "", 0)).toList()));
        return new Page(p.id(), p.title(), p.summary(), p.headers(), p.widths(), secs, p.empty(), p.filterKey(), p.hidden());
    }

    /** Matiere premiere que le joueur est en train de taper (« mith » : Mithril), "" sinon. */
    public static String raw(Advisor a, java.util.function.Function<String, String> name, String query) {
        String id = a == null ? "" : Ui.suggest(a.items(), name, query, 1).stream().findFirst().orElse("");
        return !id.isEmpty() && a.raw(id) && Ui.matches(query, name.apply(id)) ? id : "";
    }

    /** Recherche dans Farmer, parmi tous les crafts du jeu : ceux qui portent ce nom, et ceux faits avec la matiere premiere tapee. */
    public static Page find(Ctx c, String query) {
        Map<String, Advisor.Use> all = new LinkedHashMap<>();
        Set<String> with = new HashSet<>();
        String raw = raw(c.advisor(), id -> nm(c, id), query);
        if (!raw.isEmpty()) for (Advisor.Use u : c.advisor().uses(raw)) { all.put(u.a().item(), u); with.add(u.a().item()); }
        if (c.advisor() != null) for (Advisor.Use u : c.advisor().crafts(id -> !with.contains(id) && Ui.matches(query, nm(c, id), id))) all.put(u.a().item(), u);
        return ranked(c, "find", all.values(), id -> with.contains(id) ? raw : "", "Aucun craft à ce nom.");
    }

    /** Du plus gros profit au plus petit ; prix suspects, ventes pas sures et pertes a part. */
    private static Page ranked(Ctx c, String page, java.util.Collection<Advisor.Use> crafts, java.util.function.Function<String, String> via, String empty) {
        List<Card> good = new ArrayList<>(), loss = new ArrayList<>(), unsure = new ArrayList<>(), masked = new ArrayList<>();
        for (Advisor.Use u : crafts) {
            if (c.cfg().farmBlacklist != null && c.cfg().farmBlacklist.contains(u.a().item())) { if (page.equals("find")) masked.add(masked(c, u.a().item())); continue; }
            Card k = useCard(c, u, via.apply(u.a().item()), 0);
            (k.value() < 0 ? loss : !u.issue().isEmpty() || k.warn() ? unsure : k.value() > 0 ? good : loss).add(k);
        }
        Comparator<Card> byValue = Comparator.comparingDouble(Card::value).reversed();
        good.sort(byValue); loss.sort(byValue); unsure.sort(byValue);
        boolean fold = page.equals("uses") && !good.isEmpty();   // une recherche montre tout de suite ce qu'elle trouve
        return new Page(page, "Farmer", "", new String[]{}, new int[]{},
                List.of(Section.ofCards(GOOD_USES, "", true, false, good), Section.ofCards(UNSURE, "", true, fold, unsure), Section.ofCards(LOSS, "", true, fold, loss),
                        Section.ofCards("Masqués", "", true, false, masked)),
                empty, "farm", 0);
    }

    private static Card masked(Ctx c, String id) {
        return new Card("item", id, nm(c, id), "", "retirer", Tone.DIM, false, 0, List.of(Line.of("Masqué : cet item n'est plus proposé dans Farmer.", Tone.WARN)), List.of());
    }

    /** Carte de Farmer pour un craft qui utilise via : quantite choisie par le joueur, sinon celle deja suivie, sinon celle qu'on conseille. */
    private static Card useCard(Ctx c, Advisor.Use u, String via, long tracked) {
        if (u == null) return null;
        Advice a0 = u.a();
        long limit = c.advisor().sellable(a0.recipe()), chosen = c.cfg().farmCrafts == null ? tracked : c.cfg().farmCrafts.getOrDefault(a0.item(), tracked);
        FarmEval one = evalFarm(c, a0, 1, via), auto = one.gain() <= 0 ? one : autoFarm(c, a0, one, limit, via);
        FarmEval best = chosen > 0 ? evalFarm(c, a0, Math.min(chosen, limit), via) : auto;
        long uses = auto.have().getOrDefault(via, 0L) + auto.buy().getOrDefault(via, 0L);
        Card k = farmCard(c, new Farm(auto, best, limit, best != auto, via, risk(c, a0.item()), false), u.issue().isEmpty() ? null : new Line(u.issue(), Tone.WARN, "", "RANK"));
        return k.withSale(uses, k.days());
    }

    private static Card farmCard(Ctx c, Farm f, Line rank) {
        FarmEval best = f.best();
        boolean custom = f.custom();
        Advice a = best.a();
        Recipe r = a.recipe();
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
        List<Risk.Reason> reasons = f.reasons();
        // ---- survol : l'essentiel
        List<Line> tip = new ArrayList<>();
        if (rank != null) tip.add(rank);
        tip.add(Line.kv(a.forge() ? "Forge" : "Craft", crafts, Tone.NORMAL));
        if (!best.buy().isEmpty()) tip.add(Line.of("Il te manque :", Tone.WARN));
        int shown = 0;
        for (Map.Entry<String, Long> e : best.buy().entrySet()) {
            if (shown++ >= 4) break;
            tip.add(Line.of(Fmt.exact(e.getValue()) + " " + nm(c, e.getKey()), Tone.NORMAL, e.getKey()));
        }
        if (best.buy().size() > 4) tip.add(Line.of("+ " + (best.buy().size() - 4) + " autres items", Tone.DIM));
        boolean priced = a.listPrice() > 0;
        if (priced) tip.add(Line.kv("Profit total", Fmt.coinsExact(best.gain()), best.gain() > 0 ? Tone.GOOD : Tone.WARN));
        tip.add(Line.kv("Vente estimée", sellTime(a.daysToSell(), a.volumeKnown()), Tone.NORMAL));
        if (plan.craftSteps() > 1) tip.add(Line.kv("Étapes", plan.craftSteps() + " crafts ou forges à la suite", Tone.NORMAL));
        String req = c.advisor().note(a.item());   // ex. "Requires: Wolf Slayer 5" : sans ca, le craft est impossible
        if (!req.isEmpty()) tip.add(Line.of(req, Tone.WARN));
        tip.add(Line.of("Clique : détail + choisir le nombre de crafts", Tone.DIM));
        // ---- clic : tout
        List<Line> det = new ArrayList<>();
        det.add(Line.h("Résultat"));
        det.add(Line.kv(a.forge() ? "Forges" : "Crafts", crafts + (custom ? " (choisi)" : " (conseillé)"), Tone.NORMAL));
        det.add(Line.kv("Tu obtiens", Fmt.exact(a.units()) + " " + name, Tone.NORMAL));
        if (priced) {
            det.add(Line.kv("Profit par craft", Fmt.coinsExact(best.gain() / n), best.gain() > 0 ? Tone.GOOD : Tone.WARN));
            det.add(Line.kv("Profit total", Fmt.coinsExact(best.gain()), best.gain() > 0 ? Tone.GOOD : Tone.WARN));
            det.add(Line.kv("Rendement", Fmt.pct(best.base() > 0 ? best.gain() / best.base() : 0), best.gain() > 0 ? Tone.GOOD : Tone.WARN));
            det.add(Line.kv(onBz ? "Sell order à" : "BIN à", Fmt.unit(a.listPrice()) + " l'unité", Tone.NORMAL));
            addUsual(c, det, a.item());
            det.add(Line.kv("Temps de vente estimé", sellTime(a.daysToSell(), a.volumeKnown()), Tone.NORMAL));
        }
        det.add(Line.kv("Coût de ce qui manque", Fmt.coinsExact(plan.acquireCost()) + (plan.unpriced() ? " + farm" : ""), Tone.NORMAL));
        if (!best.have().isEmpty()) det.add(Line.h("Tu as déjà"));
        for (Map.Entry<String, Long> e : best.have().entrySet()) {
            long stock = c.sack().getOrDefault(e.getKey(), 0L);
            det.add(Line.kv(nm(c, e.getKey()), Fmt.exact(stock) + (stock > e.getValue() ? " (" + Fmt.exact(e.getValue()) + " utilisés)" : ""), Tone.GOOD, e.getKey()));
        }
        if (!best.buy().isEmpty()) det.add(Line.h("Il te manque"));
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
        return new Card("item", a.item(), name, priced ? gain(best.gain()) : "?", crafts, !priced ? Tone.DIM : best.gain() > 0 ? rank != null && rank.tone() == Tone.WARN ? Tone.NORMAL : Tone.GOOD : Tone.BAD,
                Risk.suspect(reasons), priced ? f.auto().gain() : 0, tip, parts).withDetail(det, parts, f.limit()).withSale(0, a.volumeKnown() ? a.daysToSell() : Double.NaN).withSteps(plan.steps());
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
                "Vert : ça monte. Rouge : ça baisse. Clique un item pour sa courbe.",
                new String[]{"Item", "Quantité", "Avant -> après", "Évol."}, new int[]{33, 20, 32, 15},
                List.of(new Section(ASKED, "", true, false, asked),
                        new Section("En hausse : bon moment pour vendre", "", false, false, up),
                        new Section("Hausses suspectes : ne vends pas à l'aveugle", "L'insta-sell peut rapporter bien moins.", true, false, upRisky),
                        new Section("Mouvements récents du marché", "", true, false, moves),
                        new Section("Autres items suivis", "", true, true, other),
                        new Section("Tout le Bazaar (" + market.size() + " items)", "Il y a 1 h -> maintenant.", true, false, market),
                        new Section("Toute l'Auction House (" + ah.size() + " items)", "BIN le plus bas.", true, false, ah),
                        new Section("Masqués", "", true, false, hidden)),
                "Rien ici. Ouvre /sacks ou farme quelques items.", "alerts", 0);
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
                    if (v.volumeKnown()) det.add(saleTime(c, id, v));
                    if (!v.volumeKnown()) det.add(Line.of(AH_WAIT, Tone.DIM));
                }
                det.add(Line.h("À savoir"));
                det.add(Line.of("Les courbes existent seulement pour les items du Bazaar.", Tone.DIM));
                addRisk(det, risk(c, id));
            }
            return new Card("price", id, name, bin == null ? "" : Fmt.coins(bin), "", Tone.DIM, false, 0, List.of(), List.of()).withDetail(det, List.of(), 0);
        }
        det.add(Line.h("Prix maintenant"));
        det.add(Line.kv("Insta-buy", Fmt.unit(b.lowestAsk()) + " coins", Tone.NORMAL));
        det.add(Line.kv("Insta-sell", Fmt.unit(b.highestBid()) + " coins", Tone.NORMAL));
        if (b.highestBid() > 0 && b.lowestAsk() > 0) det.add(Line.kv("Écart entre les deux", Fmt.pct(b.lowestAsk() / b.highestBid() - 1), Tone.NORMAL));
        det.add(Line.kv("Insta-buy par jour", Fmt.exact(Math.round(b.instantBuysPerDay())), Tone.NORMAL));
        det.add(Line.kv("Insta-sell par jour", Fmt.exact(Math.round(b.instantSellsPerDay())), Tone.NORMAL));
        PriceBook.Valuation v = c.pb().sell(id, cfg);
        if (v != null) det.add(saleTime(c, id, v));
        det.add(Line.h("Variation du prix"));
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
        if (v != null && v.bazaar() && b.highestBid() > 0) {
            double buyOrder = b.highestBid() + cfg.undercut;
            double margin = v.netPerUnit() - buyOrder;
            det.add(Line.h("Acheter puis revendre (taxe " + String.format(Locale.ROOT, "%.3f", cfg.bzTaxNow() * 100) + " %)"));
            det.add(Line.kv("Buy order à", Fmt.unit(buyOrder) + " coins", Tone.NORMAL));
            det.add(Line.kv("Sell order à", Fmt.unit(v.listPrice()) + " (net " + Fmt.unit(v.netPerUnit()) + ")", Tone.NORMAL));
            det.add(Line.kv("Marge par unité", Fmt.unit(margin) + " coins (" + Fmt.pct(buyOrder > 0 ? margin / buyOrder : 0) + ")", margin > 0 ? Tone.GOOD : Tone.BAD));
            det.add(Line.of("Seulement si tes deux ordres partent à ces prix.", Tone.DIM));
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
                    List.of(Line.of("Ce sack n'est pas lu en entier. Il manque des items dans tes totaux.", Tone.WARN),
                            Line.of("Ouvre-le une fois dans /sacks, page par page. Ensuite, il se met à jour tout seul.", Tone.DIM)), List.of()));
        for (String nm : st.storage.owned) if (!st.storage.boxes.containsKey(nm))
            todo.add(new Card("plain", nm, nm, "?", "à ouvrir", Tone.WARN, false, 0,
                    List.of(Line.of("Le mod n'a pas encore vu ce qu'il contient.", Tone.WARN),
                            Line.of("Ouvre-le une fois depuis /storage. Le mod le relit à chaque ouverture.", Tone.DIM)), List.of()));
        if (st.storage.owned.isEmpty())
            todo.add(new Card("plain", "Storage", "Ender Chest et backpacks", "?", "à ouvrir", Tone.WARN, false, 0,
                    List.of(Line.of("Compte aussi les items qui ne vont pas dans un sack.", Tone.NORMAL),
                            Line.of("Tape /storage, puis ouvre chaque page et chaque backpack une fois.", Tone.DIM)), List.of()));
        for (Map.Entry<String, Long> e : st.unknown.entrySet())
            unk.add(new Card("plain", e.getKey(), e.getKey(), "?", shortQ(e.getValue()), Tone.WARN, false, 0,
                    List.of(Line.of("Quantité : " + Fmt.exact(e.getValue()), Tone.NORMAL),
                            Line.of("Le mod ne sait pas à quel item SkyBlock ça correspond.", Tone.WARN),
                            Line.of("Ouvre le sack qui le contient : l'item sera reconnu.", Tone.DIM)), List.of()));
        for (String id : st.approx)
            apx.add(item(c, id, "\u2248" + shortQ(st.get(id)), "approx", Tone.WARN, false, 0,
                    List.of(Line.of("Quantité abrégée par Hypixel (" + Fmt.exact(st.get(id)) + ").", Tone.NORMAL),
                            Line.of("Elle s'affine quand tu ajoutes/retires des items.", Tone.DIM))));
        List<Section> secs = new ArrayList<>();
        secs.add(Section.ofCards("Sacks lus", "", false, false, guis));
        if (!todo.isEmpty()) secs.add(Section.ofCards("À ouvrir", "", false, false, todo));
        if (!boxes.isEmpty()) secs.add(Section.ofCards(STORAGE, "", false, false, boxes));
        if (!unk.isEmpty()) secs.add(Section.ofCards("Items non reconnus", "", false, false, unk));
        if (!apx.isEmpty()) secs.add(Section.ofCards("Quantités approximatives", "", true, true, apx));
        return new Page("sacks", "Sacks", guis.size() + (guis.size() > 1 ? " sacks" : " sack") + (boxes.isEmpty() ? "" : ", " + boxes.size() + (boxes.size() > 1 ? " rangements" : " rangement")) + (todo.isEmpty() ? ", tout est lu" : ", " + todo.size() + " à ouvrir"),
                new String[]{}, new int[]{}, secs,
                "Aucun sack lu. Tape /sacks, puis ouvre chaque sack une fois.", "", 0);
    }

    // ------------------------------------------------------------------ COMMANDES

    /** Commandes ; une ligne seule est le titre du groupe qui suit. */
    public static final String[][] COMMANDS = {
            {"Vendre"},
            {"Sell order", "Ton prix. Tu gagnes plus, mais il faut attendre un acheteur."},
            {"Insta-sell", "Vendu tout de suite, un peu moins cher."},
            {"Acheter"},
            {"Buy order", "Ton prix. Tu paies moins, mais il faut attendre un vendeur."},
            {"Insta-buy", "Acheté tout de suite, un peu plus cher."},
            {"Signes"},
            {"Losange orange", "Prix suspect. Vérifie en jeu avant de vendre."},
            {"Prix à surveiller", "Peu de ventes : le prix peut vite changer."},
            {"Flèche", "Le prix monte (verte) ou baisse (rouge) depuis 1 h."},
            {"Raccourcis"},
            {"Clic droit", "Suivre, masquer, voir les crafts possibles, ouvrir au Bazaar, créer une alerte."},
            {"Tab", "Onglet suivant"},
            {"Flèches", "Item suivant ou précédent"},
            {"Lettres", "Rechercher"},
            {"Commandes"},
            {"/sws", "Ouvrir le mod"},
            {"/sws hud", "Régler l'affichage à l'écran"},
            {"/sws icons", "Images Hypixel ou Minecraft"},
            {"/sws dump", "Enregistre les 3 prochains sacks ouverts, pour signaler un bug"}
    };

    public static final String REPO = "https://github.com/ReneOff/Sky-Wall-Street";

    /** Credits ; meme format que COMMANDS. Une ligne avec une adresse s'ouvre d'un clic. */
    static final String[][] CREDITS = {
            {"Le mod"},
            {"Développeurs", "ReneOff et Nixtyyy"},
            {"Code du mod", "github.com/ReneOff/Sky-Wall-Street", REPO},
            {"Données"},
            {"Prix et items", "API publique Hypixel"},
            {"Recettes et noms", "NotEnoughUpdates-REPO, licence MIT", "https://github.com/NotEnoughUpdates/NotEnoughUpdates-REPO"},
            {"Courbes et ventes AH", "Mesurées par le mod pendant que tu joues"},
            {"Outils"},
            {"Fabric", "Fabric Loader et Fabric API", "https://fabricmc.net"},
            {"Space Grotesk", "The Space Grotesk Project Authors, licence SIL Open Font", "https://github.com/floriankarsten/space-grotesk"},
            {"Mentions"},
            {"Sky Wall Street", "Tous droits réservés. Ni affilié à Hypixel, ni approuvé par Hypixel."},
            {"Minecraft", "Produit non officiel, ni approuvé par Mojang ou Microsoft, ni associé à eux."}
    };

    private static Page cmds() {
        return new Page("cmds", "Guide", "", new String[]{"", ""}, new int[]{30, 70}, groups(COMMANDS), "");
    }

    private static Page credits() {
        return new Page("credits", "Crédits", "", new String[]{"", ""}, new int[]{24, 76}, groups(CREDITS), "");
    }

    private static List<Section> groups(String[][] lines) {
        List<Section> secs = new ArrayList<>();
        List<Row> rows = null;
        for (String[] c : lines) {
            if (c.length == 1) secs.add(new Section(c[0], "", false, false, rows = new ArrayList<>()));
            else rows.add(Row.of(c[0], c[1], "", "", Tone.NORMAL, c.length > 2 ? c[2] : ""));
        }
        return secs;
    }
}
