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
                      PriceHistory hist, Curves curves) {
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
        return m;
    }

    // ------------------------------------------------------------------ EPINGLES

    public static final String[][] PIN_PAGES = {{"sell", "Vendre"}, {"craft", "Crafts"}, {"farm", "A farmer"}, {"alerts", "Prix"}};

    /** Page des items epingles, regroupes par onglet d'origine. Un item qui n'est plus propose reste visible (grise) pour pouvoir le desepingler. */
    private static Page pins(Ctx c, Map<String, Page> m) {
        List<Section> secs = new ArrayList<>();
        List<String> pinned = c.cfg().pins == null ? List.of() : c.cfg().pins;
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
                                            ? "Objectif atteint : tu as tout dans tes sacks, il est pret a crafter (onglet Crafts)."
                                            : "Il est maintenant dans l'onglet " + other[1] + ".", Tone.GOOD));
                                    tip.addAll(k.tip());
                                    found = new Card(k.kind(), k.id(), k.title(), k.badge(), "pret : " + other[1], Tone.GOOD, k.warn(), k.value(), tip, k.parts())
                                            .withDetail(k.detail(), k.schema(), k.max());
                                }
                    }
                if (found == null) {
                    List<Line> why = new ArrayList<>();
                    if (why.isEmpty() && pp[0].equals("farm") && c.cfg().farmBlacklist != null && c.cfg().farmBlacklist.contains(id))
                        why.add(Line.of("Il est dans ta black list A farmer.", Tone.WARN));
                    if (why.isEmpty() && c.advisor() != null && (pp[0].equals("farm") || pp[0].equals("craft")))
                        for (String w : c.advisor().whyNot(id, c.sack(), x -> nm(c, x))) why.add(Line.of(w, Tone.WARN));
                    if (why.isEmpty()) why.add(Line.of("Ses ingredients partent dans un craft plus rentable en ce moment.", Tone.WARN));
                    why.add(Line.of("Il revient ici tout seul quand il redevient disponible.", Tone.DIM));
                    why.add(Line.of("Clique pour le desepingler.", Tone.DIM));
                    found = new Card("plain", id, nm(c, id), "-", "indisponible", Tone.DIM, false, 0, why, List.of());
                }
                cards.add(found);
            }
            if (!cards.isEmpty()) secs.add(Section.ofCards(pp[1], "", false, false, cards));
        }
        return new Page("pins", "Epingles", pinned.size() + " item(s) epingle(s)", new String[]{}, new int[]{}, secs,
                "Rien d'epingle. Ouvre un item (clic) dans Vendre, Crafts, A farmer ou Prix, puis \"Epingler\".", "", 0);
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

    /** Temps de vente approximatif en texte (jamais vide : l'info doit toujours etre la). */
    static String sellTime(double days, boolean known) {
        if (!known || Double.isNaN(days)) return "inconnu (volume pas encore observe)";
        if (Double.isInfinite(days)) return "tres lent (presque personne n'achete)";
        String d = Fmt.days(days);
        return d.startsWith("<") ? d : "~" + d;
    }

    private static String ago(long now, long ts) {
        long min = Math.max(0, (now - ts) / 60000);
        if (min < 1) return "a l'instant";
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
    private static List<String> risk(Ctx c, String id) {
        return Risk.assess(id, c.pb(), c.hist(), c.cfg(), c.now());
    }

    private static void addRisk(List<Line> tip, List<String> reasons) {
        if (reasons.isEmpty()) return;
        tip.add(Line.h("Attention : prix suspect"));
        tip.add(Line.of("Manipulation possible, a tes risques :", Tone.WARN));
        for (String r : reasons) tip.add(Line.of("- " + r, Tone.WARN));
    }

    // ------------------------------------------------------------------ VENDRE

    private static String qtyL(Ctx c, String id, long qty) {
        return (c.state() != null && c.state().approx.contains(Ids.norm(id)) ? "(quantite abregee par Hypixel) " : "") + Fmt.exact(qty);
    }

    /** Conseil de vente au Bazaar pour qty unites. shown = la valeur a annoncer : jamais celle d'un sell order trop lent ou non confirme. */
    private record SellPlan(PriceBook.Insta is, double offer, double premium, double days, List<String> reasons, boolean trap, boolean insta) {
        double shown() { return insta ? is.net() : offer; }
    }

    /** null = pas d'insta-sell possible (AH, ou aucun ordre d'achat). */
    private static SellPlan sellPlan(Ctx c, String id, long qty, PriceBook.Valuation v) {
        Config cfg = c.cfg();
        PriceBook.Insta is = v == null ? null : c.pb().instaSell(id, qty, cfg);
        if (is == null || is.covered() <= 0) return null;
        double premium = v.netPerUnit() / (is.net() / is.covered()) - 1;
        double days = v.volumeKnown() && v.demandPerDay() > 0 ? qty / (v.demandPerDay() * cfg.fillShare) : Double.POSITIVE_INFINITY;
        List<String> reasons = risk(c, id);
        boolean trap = !reasons.isEmpty() && premium > cfg.riskSpread; // sell order mirobolant = suspect : l'insta-sell est le prix reel
        boolean insta = trap || days > cfg.maxDaysToSell || (!is.beyondBook() && premium <= cfg.instantMaxPremium);
        return new SellPlan(is, qty * v.netPerUnit(), premium, days, reasons, trap, insta);
    }

    private static Page sell(Ctx c, Analysis an) {
        Config cfg = c.cfg();
        List<Card> inst = new ArrayList<>(), ah = new ArrayList<>(), other = new ArrayList<>();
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
            tip.add(Line.kv("Quantite", qtyL(c, id, qty), Tone.NORMAL));
            det.add(Line.h("Ton stock"));
            det.add(Line.kv("Quantite dans tes sacks", qtyL(c, id, qty), Tone.NORMAL));
            SellPlan sp = sellPlan(c, id, qty, v);
            if (sp != null) {
                PriceBook.Insta is = sp.is();
                double instTot = is.net(), offer = sp.offer(), premium = sp.premium(), days = sp.days();
                List<String> reasons = sp.reasons();
                boolean trap = sp.trap(), instRec = sp.insta(), slow = days > cfg.maxDaysToSell;
                String why;
                if (is.beyondBook() && instRec) why = "INSTA-SELL pour " + Fmt.exact((long) is.covered()) + " unites : le carnet n'en absorbe pas plus. Tout mettre en sell order "
                        + (slow ? "serait trop lent (" + Fmt.days(days) + ")." : "n'est pas sur : ce prix n'est pas confirme par des acheteurs.");
                else if (is.beyondBook()) why = "SELL ORDER. Trop de quantite pour l'insta-sell : le carnet d'ordres d'achat ne l'absorbe pas en une fois.";
                else if (trap) why = "INSTA-SELL. Le sell order promet " + Fmt.pct(premium) + " mais ce prix n'est pas confirme par des acheteurs.";
                else if (premium > cfg.instantMaxPremium && days > cfg.maxDaysToSell) why = "INSTA-SELL. Le sell order est trop lent (" + Fmt.days(days) + " pour tout vendre).";
                else if (instRec) why = "INSTA-SELL. Le sell order ne rapporte que " + Fmt.pct(premium) + " de plus.";
                else why = "SELL ORDER. " + Fmt.pct(premium) + " de mieux que l'insta-sell, mais " + Fmt.days(days) + " pour tout vendre.";
                String adv = instRec ? "INSTA-SELL" : "SELL ORDER";
                tip.add(Line.kv("Insta-sell", Fmt.coinsExact(instTot), Tone.NORMAL));
                tip.add(Line.kv("Sell order", Fmt.coinsExact(offer) + " (" + Fmt.pct(premium) + ")", Tone.NORMAL));
                tip.add(Line.kv("Conseil", adv, instRec ? Tone.GOOD : Tone.INFO));
                tip.add(Line.kv("Vente estimee", !instRec ? sellTime(days, v.volumeKnown())
                        : is.beyondBook() ? "instantanee (" + shortQ((long) is.covered()) + " sur " + shortQ(qty) + ")" : "instantanee", Tone.NORMAL));
                if (slow) tip.add(Line.kv("Sell order : duree", sellTime(days, v.volumeKnown()), Tone.WARN));
                det.add(Line.h("Prix"));
                det.add(Line.kv("Insta-sell : total", Fmt.coinsExact(instTot), Tone.NORMAL));
                det.add(Line.kv("Insta-sell : par unite", Fmt.unit(instTot / is.covered()) + " coins (moyenne)", Tone.NORMAL));
                det.add(Line.kv("Taxe Bazaar utilisee", String.format(Locale.ROOT, "%.3f%%", cfg.bzTaxNow() * 100) + (cfg.taxMult > 1 ? " (x4 : Derpy est maire)" : cfg.bzTaxDetected ? " (lue dans ton jeu)" : " (par defaut : /sws tax)"), Tone.NORMAL));
                if (is.beyondBook()) det.add(Line.of("Seulement " + Fmt.exact((long) is.covered()) + " de tes " + Fmt.exact(qty) + " unites passent en insta-sell (pas assez d'ordres d'achat). Le total ne compte que celles-la.", Tone.WARN));
                det.add(Line.kv("Sell order : total", Fmt.coinsExact(offer), Tone.NORMAL));
                det.add(Line.kv("Sell order : par unite", Fmt.unit(v.netPerUnit()) + " coins", Tone.NORMAL));
                det.add(Line.kv("Sell order vs insta-sell", Fmt.pct(premium) + " (" + (offer >= instTot ? "+" : "") + Fmt.coinsExact(offer - instTot) + ")", offer >= instTot ? Tone.GOOD : Tone.BAD));
                det.add(Line.kv("Ecoulement estime (sell order)", Fmt.days(days), Tone.NORMAL));
                det.add(Line.h("Conseil"));
                det.add(Line.of(why, instRec ? Tone.GOOD : Tone.INFO));
                if (use != null) {
                    String l1 = (use.forge() ? "Forger " : "Crafter ") + nm(c, use.item()) + " rapporte " + Fmt.coinsExact(use.profit());
                    tip.add(Line.of("Mieux : " + (use.forge() ? "forger " : "crafter ") + nm(c, use.item()), Tone.GOOD, use.item()));
                    det.add(Line.h("Mieux : un craft"));
                    det.add(Line.of(l1 + " (onglet Crafts)", Tone.GOOD, use.item()));
                }
                if (!reasons.isEmpty()) { tip.add(Line.of("! Prix suspect (clique pour la raison)", Tone.WARN)); addRisk(det, reasons); }
                tip.add(Line.of("Clique pour le detail", Tone.DIM));
                double shown = sp.shown();
                Card k = item(c, id, Fmt.coins(shown), shortQ(qty) + (use != null ? " +craft" : ""), instRec ? Tone.GOOD : Tone.INFO, !reasons.isEmpty(), shown, tip).withDetail(det, List.of(), 0);
                totalInstant += instTot;
                if (is.beyondBook()) partial++;
                if (instTot >= cfg.minRowCoins) inst.add(k);
                else other.add(item(c, id, Fmt.coins(shown), shortQ(qty), Tone.DIM, !reasons.isEmpty(), shown, tip).withDetail(det, List.of(), 0));
            } else if (v != null) {
                double total = qty * v.netPerUnit();
                double days = v.volumeKnown() ? (v.demandPerDay() > 0 ? qty / (v.demandPerDay() * (v.bazaar() ? cfg.fillShare : cfg.ahFillShare)) : Double.POSITIVE_INFINITY) : Double.NaN;
                String how = v.bazaar() ? "Sell order (pas d'ordre d'achat : pas d'insta-sell)" : "AH : BIN";
                tip.add(Line.kv("Vente", v.bazaar() ? "sell order" : "BIN", Tone.INFO));
                tip.add(Line.kv("Net apres taxes", Fmt.coinsExact(total), Tone.NORMAL));
                tip.add(Line.kv("Vente estimee", sellTime(days, v.volumeKnown()), Tone.NORMAL));
                det.add(Line.h("Prix"));
                det.add(Line.kv("Mode de vente", how, Tone.INFO));
                if (!v.bazaar()) det.add(Line.kv("BIN le plus bas", Fmt.unit(v.listPrice() / (1 - cfg.ahUndercutPct)) + " coins", Tone.NORMAL));
                det.add(Line.kv("Tu listes a", Fmt.unit(v.listPrice()) + " coins l'unite", Tone.NORMAL));
                det.add(Line.kv("Net apres taxes (total)", Fmt.coinsExact(total), Tone.NORMAL));
                det.add(Line.kv("Ecoulement estime", v.volumeKnown() ? Fmt.days(days) : "inconnu (le mod observe l'AH)", Tone.NORMAL));
                if (use != null) {
                    tip.add(Line.of("Mieux : " + (use.forge() ? "forger " : "crafter ") + nm(c, use.item()), Tone.GOOD, use.item()));
                    det.add(Line.h("Mieux : un craft"));
                    det.add(Line.of((use.forge() ? "Forger " : "Crafter ") + nm(c, use.item()) + " rapporte " + Fmt.coinsExact(use.profit()) + " (onglet Crafts)", Tone.GOOD, use.item()));
                }
                List<String> reasons = risk(c, id);
                if (!reasons.isEmpty()) { tip.add(Line.of("! Prix suspect (clique pour la raison)", Tone.WARN)); addRisk(det, reasons); }
                tip.add(Line.of("Clique pour le detail", Tone.DIM));
                Card k = item(c, id, Fmt.coins(total), shortQ(qty) + (v.bazaar() ? " offer" : " AH"), v.bazaar() ? Tone.INFO : Tone.NORMAL, !reasons.isEmpty(), total, tip).withDetail(det, List.of(), 0);
                (total >= cfg.minRowCoins && v.volumeKnown() ? ah : other).add(k);
            } else {
                tip.add(Line.of("Aucun prix de marche connu (ni Bazaar ni AH).", Tone.DIM));
                other.add(item(c, id, "?", shortQ(qty), Tone.DIM, false, 0, tip));
            }
        }
        if (c.state() != null)
            for (Map.Entry<String, Long> u : c.state().unknown.entrySet())
                other.add(new Card("plain", u.getKey(), u.getKey(), "?", shortQ(u.getValue()), Tone.WARN, false, 0,
                        List.of(Line.of("Quantite : " + Fmt.exact(u.getValue()), Tone.NORMAL),
                                Line.of("Item non reconnu par le mod.", Tone.WARN),
                                Line.of("Tape /sws dump, ouvre ce sack, et envoie le fichier.", Tone.DIM)), List.of()));
        Comparator<Card> byValue = Comparator.comparingDouble(Card::value).reversed();
        inst.sort(byValue); ah.sort(byValue); other.sort(byValue);
        List<Section> secs = new ArrayList<>();
        secs.add(Section.ofCards("Vente instantanee (Bazaar)", "Survole pour l'essentiel, clique pour tout le detail.", false, false, inst));
        secs.add(Section.ofCards("Vente a l'AH", "Items sans Bazaar : BIN le plus bas, ecoulement estime.", false, false, ah));
        secs.add(Section.ofCards("Autres items", "Petites quantites, sans prix ou non reconnus.", true, true, other));
        return new Page("sell", "Vendre", "",
                new String[]{}, new int[]{}, secs,
                c.sack().isEmpty() ? "Aucun item connu : ouvre /sacks et chaque sack pour que le mod les lise." : "Rien a afficher avec ce filtre.", "sell", 0);
    }

    // ------------------------------------------------------------------ CRAFTS

    /** Nombre maximum de slots de forge (affichage de la duree). */
    static final int FORGE_SLOTS = 7;

    private static String pctOf(Advice a) {
        double cost = a.opportunity() + a.purchase();
        return Fmt.pct(cost > 0 ? a.profit() / cost : 0);
    }

    /** L'essentiel d'un craft (survol). */
    private static List<Line> craftShort(Ctx c, Advice a, boolean risky) {
        List<Line> tip = new ArrayList<>();
        tip.add(Line.kv(a.forge() ? "Forge" : "Craft", Fmt.exact(a.batches()) + " (" + Fmt.exact(a.units()) + " " + nm(c, a.item()) + ")", Tone.NORMAL));
        tip.add(Line.kv("Gain net", Fmt.coinsExact(a.profit()) + " (" + pctOf(a) + ")", Tone.GOOD));
        tip.add(Line.kv("Gain par craft", Fmt.coinsExact(a.profitPerCraft()), Tone.INFO));
        tip.add(Line.kv("Vente estimee", sellTime(a.daysToSell(), a.volumeKnown()), Tone.NORMAL));
        if (a.forge()) {
            long rounds = (a.batches() + FORGE_SLOTS - 1) / FORGE_SLOTS;
            tip.add(Line.kv("Duree", Fmt.duration(a.forgeSeconds()) + (a.batches() > 1 ? " (" + FORGE_SLOTS + " slots libres : " + Fmt.duration(rounds * a.forgeSeconds()) + ")" : ""), Tone.NORMAL));
        }
        if (risky) tip.add(Line.of("! Prix suspect (clique pour la raison)", Tone.WARN));
        tip.add(Line.of("Clique pour le detail", Tone.DIM));
        return tip;
    }

    /** Tout le detail d'un craft (vue ouverte au clic). */
    private static List<Line> planTip(Ctx c, Advice a, long allForges) {
        Config cfg = c.cfg();
        List<Line> tip = new ArrayList<>();
        String out = nm(c, a.item());
        tip.add(Line.h("Resultat"));
        tip.add(Line.kv(a.forge() ? "Forges" : "Crafts", Fmt.exact(a.batches()) + " pour obtenir " + Fmt.exact(a.units()) + " " + out, Tone.NORMAL));
        tip.add(Line.kv("Gain net", Fmt.coinsExact(a.profit()) + " (" + pctOf(a) + ")", Tone.GOOD));
        tip.add(Line.kv("Gain par craft", Fmt.coinsExact(a.profitPerCraft()), Tone.INFO));
        long n = a.craftsForGain(cfg.minProfitCoins);
        tip.add(Line.kv("Rentable a partir de", n <= 1 ? "1 craft" : Fmt.exact(n) + " crafts", Tone.NORMAL));
        double be = a.breakEvenPrice();
        if (!Double.isNaN(be) && a.listPrice() > 0) {
            tip.add(Line.kv("Prix plancher", Fmt.unit(be) + " coins l'unite", Tone.NORMAL));
            tip.add(Line.kv("Prix actuel de vente", Fmt.unit(a.listPrice()) + " coins (marge " + String.format(Locale.ROOT, "%.1f%%", (1 - be / a.listPrice()) * 100) + ")", Tone.NORMAL));
        }
        tip.add(Line.kv("Vente estimee de tout", sellTime(a.daysToSell(), a.volumeKnown()), Tone.NORMAL));
        if (a.forge()) {
            long rounds = (a.batches() + FORGE_SLOTS - 1) / FORGE_SLOTS;   // chaque slot forge un item a la fois
            tip.add(Line.h("Forge"));
            tip.add(Line.kv("Duree par item", Fmt.duration(a.forgeSeconds()), Tone.NORMAL));
            if (a.batches() > 1) tip.add(Line.kv("Cet item, " + FORGE_SLOTS + " slots libres", Fmt.duration(rounds * a.forgeSeconds()), Tone.NORMAL));
            if (allForges > 0) tip.add(Line.kv("Toutes les forges conseillees", "~" + Fmt.duration(allForges) + " (" + FORGE_SLOTS + " slots partages)", Tone.WARN));
            tip.add(Line.kv("Gain par heure et par slot", Fmt.coinsExact(a.profitPerCraft() / (a.forgeSeconds() / 3600.0)), Tone.NORMAL));
        }
        tip.add(Line.h("Ce que tu utilises"));
        for (Map.Entry<String, Long> u : a.usedFromSack().entrySet())
            tip.add(Line.kv(nm(c, u.getKey()), Fmt.exact(u.getValue()), Tone.NORMAL, u.getKey()));
        boolean chain = a.recipe() != null && a.usedFromSack().keySet().stream().anyMatch(k -> !a.recipe().ingredients().containsKey(k));
        if (chain && c.advisor() != null) {   // craft en chaine : les crafts intermediaires a faire d'abord
            tip.add(Line.h("Etapes"));
            tip.addAll(stepLines(c, c.advisor().plan(a, c.sack()), FORGE_SLOTS));
        }
        String note = c.advisor() == null ? "" : c.advisor().note(a.item());
        if (!a.viaCraft().isEmpty() || !note.isEmpty()) tip.add(Line.h("A savoir"));
        if (!a.viaCraft().isEmpty()) tip.add(Line.of("Utilise un item fabrique a une etape precedente : fais les crafts dans l'ordre de la liste.", Tone.NORMAL));
        if (!note.isEmpty()) tip.add(Line.of(note, Tone.WARN));
        return tip;
    }

    private static List<Part> craftSchema(Advice a) {
        List<Part> out = new ArrayList<>();
        if (a.recipe() == null) return out;
        for (Map.Entry<String, Integer> e : a.recipe().ingredients().entrySet())
            {
            long need = (long) e.getValue() * a.batches();
            // craft en chaine : un ingredient a crafter d'abord n'est pas encore dans les sacks
            out.add(new Part(e.getKey(), Fmt.exact(need), Ids.norm(e.getKey()).equals(Ids.COIN) || a.usedFromSack().getOrDefault(Ids.norm(e.getKey()), 0L) >= need));
        }
        return out;
    }

    private static List<String> planRisk(Ctx c, Advice a) {
        List<String> r = new ArrayList<>(risk(c, a.item()));
        double cost = a.opportunity() + a.purchase();
        if (cost > 0 && a.profit() / cost > c.cfg().riskProfitPct)
            r.add("Gain de " + Fmt.pct(a.profit() / cost) + " : tres inhabituel, verifie le prix de vente avant de crafter");
        return r;
    }

    private static Page craft(Ctx c, Analysis an) {
        List<Card> cards = new ArrayList<>();
        long forgeSecs = 0;
        int forges = 0;
        for (Advice a : an.advice)
            if (a.kind() == Advisor.Kind.CRAFT && a.missing().isEmpty() && a.forge()) { forges++; forgeSecs += a.batches() * a.forgeSeconds(); }
        long allForges = forges > 1 ? forgeSecs / FORGE_SLOTS : 0;   // chaque fiche suppose les slots libres : on annonce aussi le total
        double total = 0;
        for (Advice a : an.advice) {
            if (a.kind() != Advisor.Kind.CRAFT || !a.missing().isEmpty()) continue;
            List<Line> det = planTip(c, a, allForges);
            List<String> reasons = planRisk(c, a);
            addRisk(det, reasons);
            double cost = a.opportunity() + a.purchase();
            cards.add(item(c, a.item(), "+" + Fmt.coins(a.profit()), cost > 0 ? Fmt.pct(a.profit() / cost) : (a.forge() ? "forge" : "craft"),
                    Tone.GOOD, !reasons.isEmpty(), a.profit(), craftShort(c, a, !reasons.isEmpty())).withDetail(det, craftSchema(a), 0));
            total += a.profit();
        }
        cards.sort(Comparator.comparingDouble(Card::value).reversed());
        String empty = c.advisor() == null ? "Donnees en chargement (" + c.status() + ")."
                : "Rien de rentable a crafter avec ce que tu as. Regarde \"A farmer\" ou \"Vendre\".";
        return new Page("craft", "Crafts", allForges > 0 ? "Toutes les forges : ~" + Fmt.duration(allForges) + " avec " + FORGE_SLOTS + " slots" : "",
                new String[]{}, new int[]{},
                List.of(Section.ofCards("Crafts et forges rentables avec ce que tu as", "", false, false, cards)),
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
    private static List<Line> stepLines(Ctx c, Advisor.Plan plan, int slots) {
        List<Line> out = new ArrayList<>();
        int n = 0;
        for (Advisor.Step s : plan.steps()) {
            if (s.kind().equals("HAVE")) continue;
            String name = nm(c, s.item());
            String t = switch (s.kind()) {
                case "BUY" -> "Farmer/Acheter " + Fmt.exact(s.qty()) + " " + name + " (" + Fmt.coinsExact(s.totalCost()) + ")";
                case "FARM" -> "Farmer " + Fmt.exact(s.qty()) + " " + name;
                case "COINS" -> "Prevoir " + Fmt.coinsExact(s.totalCost());
                case "FORGE" -> "Forger " + Fmt.exact(s.qty()) + " " + name + (s.perSeconds() > 0 ? " : " + Fmt.duration(s.perSeconds()) + " par item"
                        + (s.crafts() > 1 ? ", " + slots + " slots : " + Fmt.duration(((s.crafts() + slots - 1) / slots) * s.perSeconds()) : "") : "");
                default -> "Crafter " + Fmt.exact(s.qty()) + " " + name;
            };
            if (n > 0) out.add(Line.arrow());
            out.add(Line.step((++n) + ". " + t, s.kind().equals("BUY") || s.kind().equals("FARM") || s.kind().equals("COINS") ? Tone.WARN : Tone.NORMAL,
                    s.kind().equals("COINS") ? "" : s.item()));
        }
        return out;
    }

    private static long ceilDiv(long a, long b) { return (a + b - 1) / Math.max(1, b); }

    private static double sellUnit(Ctx c, String id) {
        PriceBook.Valuation v = c.pb() == null ? null : c.pb().sell(id, c.cfg());
        return v == null ? 0 : v.netPerUnit();
    }

    /** Resultat du calcul "A farmer" pour n crafts d'une recette. */
    private record FarmEval(Advice a, Advisor.Plan plan, double gain, double base, Map<String, Long> have,
                            Map<String, Long> buy, Map<String, Double> buyCost, Set<String> farmOnly) {}

    private static FarmEval evalFarm(Ctx c, Advice a0, long n) {
        Recipe r = a0.recipe();
        long perBatchUnits = Math.max(1, a0.units() / a0.batches());
        Advice a = new Advice(a0.kind(), a0.item(), perBatchUnits * n, n, a0.revenue() * n / a0.batches(), 0, 0, 0,
                a0.daysToSell() * n / a0.batches(), a0.volumeKnown(), a0.missing(), a0.usedFromSack(), a0.listPrice(), a0.viaCraft(), a0.forgeSeconds(), r);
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

    /**
     * A farmer : UNE tuile par item final. On ne propose que des items dont le sac contient deja un ingredient.
     * Quantite : le plus PETIT nombre de crafts qui atteint le gain minimum (jamais plus que ce que le sac / le marche permet),
     * pour ne jamais afficher des quantites a farmer demesurees quand un ingredient est abondant.
     */
    private static Page farm(Ctx c, Analysis an) {
        Config cfg = c.cfg();
        Set<String> bl = cfg.farmBlacklist == null ? Set.of() : cfg.farmBlacklist;
        List<Card> simple = new ArrayList<>(), longC = new ArrayList<>();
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
                List<String> reasons = risk(c, a.item());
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
                if (best.buy().isEmpty()) tip.add(Line.of("rien : il reste des crafts a faire", Tone.NORMAL));
                tip.add(Line.kv("Gain total", Fmt.coinsExact(best.gain()), best.gain() > 0 ? Tone.GOOD : Tone.WARN));
                tip.add(Line.kv("Vente estimee", sellTime(a.daysToSell(), a.volumeKnown()), Tone.NORMAL));
                String req = c.advisor().note(a.item());   // ex. "Requires: Wolf Slayer 5" : sans ca, le craft est impossible
                if (!req.isEmpty()) tip.add(Line.of(req, Tone.WARN));
                if (!reasons.isEmpty()) tip.add(Line.of("! Prix suspect (clique pour la raison)", Tone.WARN));
                tip.add(Line.of("Clique : detail + choisir le nombre de crafts", Tone.DIM));
                // ---- clic : tout
                List<Line> det = new ArrayList<>();
                det.add(Line.h("Resultat"));
                det.add(Line.kv(a.forge() ? "Forges" : "Crafts", crafts + (custom ? " (choisi)" : " (auto)"), Tone.NORMAL));
                det.add(Line.kv("Tu obtiens", Fmt.exact(a.units()) + " " + name, Tone.NORMAL));
                det.add(Line.kv("Gain par craft", Fmt.coinsExact(one.gain()), Tone.INFO));
                if (!custom && reaches) det.add(Line.kv("Rentable a partir de", crafts, Tone.NORMAL));
                det.add(Line.kv("Potentiel gain total", Fmt.coinsExact(best.gain()), best.gain() > 0 ? Tone.GOOD : Tone.WARN));
                det.add(Line.kv("Rendement", Fmt.pct(best.base() > 0 ? best.gain() / best.base() : 0), best.gain() > 0 ? Tone.GOOD : Tone.WARN));
                det.add(Line.kv(onBz ? "Vente en sell order" : "Vente en BIN", Fmt.unit(a.listPrice()) + " l'unite", Tone.NORMAL));
                det.add(Line.kv("Temps de vente estime", sellTime(a.daysToSell(), a.volumeKnown()), Tone.NORMAL));
                det.add(Line.kv("Cout de ce qui manque", Fmt.coinsExact(plan.acquireCost()) + (plan.unpriced() ? " + farm" : ""), Tone.NORMAL));
                det.add(Line.h("Tu as deja (dans ton sac)"));
                for (Map.Entry<String, Long> e : best.have().entrySet()) {
                    long stock = c.sack().getOrDefault(e.getKey(), 0L);
                    det.add(Line.kv(nm(c, e.getKey()), Fmt.exact(stock) + (stock > e.getValue() ? " (" + Fmt.exact(e.getValue()) + " utilises)" : ""), Tone.GOOD, e.getKey()));
                }
                det.add(Line.h("Il te manque"));
                if (best.buy().isEmpty()) det.add(Line.of("Rien a acheter : il reste seulement des crafts a faire.", Tone.NORMAL));
                for (Map.Entry<String, Long> e : best.buy().entrySet()) {
                    boolean far = best.farmOnly().contains(e.getKey());
                    det.add(Line.kv(Fmt.exact(e.getValue()) + " " + nm(c, e.getKey()),
                            far ? "a farmer (pas de prix)" : Fmt.coinsExact(best.buyCost().get(e.getKey())), far ? Tone.WARN : Tone.NORMAL, e.getKey()));
                }
                if (!req.isEmpty()) { det.add(Line.h("Prerequis")); det.add(Line.of(req, Tone.WARN)); }
                det.add(Line.h("Etapes"));
                det.addAll(stepLines(c, plan, FORGE_SLOTS));
                if (plan.longChain()) {
                    det.add(Line.h("Chaine longue"));
                    det.add(Line.of(plan.craftSteps() + " crafts/forges d'affilee" + (plan.forgeSeconds() > 0 ? ", forge cumulee : " + Fmt.duration(plan.forgeSeconds()) : "") + ".", Tone.WARN));
                }
                addRisk(det, reasons);
                Card k = new Card("item", a.item(), name, "+" + Fmt.coins(best.gain()), crafts, plan.longChain() ? Tone.WARN : Tone.INFO,
                        !reasons.isEmpty(), best.gain(), tip, parts).withDetail(det, parts, limit);
                (plan.longChain() ? longC : simple).add(k);
            }
        }
        Comparator<Card> byValue = Comparator.comparingDouble(Card::value).reversed();
        simple.sort(byValue); longC.sort(byValue);
        List<Card> blCards = new ArrayList<>();
        for (String id : bl)
            blCards.add(new Card("item", id, nm(c, id), "", "retirer", Tone.DIM, false, 0,
                    List.of(Line.of("En black list : cet item n'est plus propose dans A farmer.", Tone.WARN),
                            Line.of("Clique sur la tuile puis \"Retirer de la black list\" pour le remettre.", Tone.DIM)), List.of()));
        return new Page("farm", "A farmer", "",
                new String[]{}, new int[]{},
                List.of(Section.ofCards("Items a atteindre", "", false, false, simple),
                        Section.ofCards("Chaines longues (plusieurs crafts/forges d'affilee)", "Rentables mais longs : les etapes et les durees sont dans le popup.", true, true, longC),
                        Section.ofCards("Black list", "Items que tu as masques. Clique une tuile pour la retirer.", true, false, blCards)),
                c.advisor() == null ? "Donnees en chargement (" + c.status() + ")." : "Rien a proposer avec ce que tu as dans le sac (ou tout est cache par ton filtre / ta black list).", "farm", 0);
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
            List<String> reasons = risk(c, id);
            String hint = reasons.isEmpty() ? "" : "Prix suspect (manipulation possible) : " + String.join(" ; ", reasons);
            Row r = Row.of((reasons.isEmpty() ? "" : "[!] ") + nm(c, id), Fmt.qty(qty), Fmt.coins(basis) + " -> " + Fmt.coins(v.netPerUnit()),
                    String.format(Locale.ROOT, "%+.0f%%", rise * 100), t, hint, Ids.norm(id), v.netPerUnit());
            tmp.add(new Object[]{rise, r, rise >= cfg.alertRisePct && gain >= cfg.alertMinGainCoins, !reasons.isEmpty()});
        }
        tmp.sort((x, y) -> Double.compare((Double) y[0], (Double) x[0]));
        for (Object[] t : tmp) (!(Boolean) t[2] ? other : (Boolean) t[3] ? upRisky : up).add((Row) t[1]);
        List<Row> moves = new ArrayList<>();
        for (PriceWatch.Move m : c.watch().recent()) {
            if (bl.contains(Ids.norm(m.item()))) continue;
            List<String> reasons = risk(c, m.item());
            moves.add(Row.of((reasons.isEmpty() ? "" : "[!] ") + nm(c, m.item()), ago(c.now(), m.ts()), Fmt.coins(m.from()) + " -> " + Fmt.coins(m.to()),
                    String.format(Locale.ROOT, "%+.1f%%", m.pct() * 100), m.pct() > 0 ? Tone.GOOD : Tone.BAD,
                    reasons.isEmpty() ? "" : "Prix suspect (manipulation possible) : " + String.join(" ; ", reasons), Ids.norm(m.item()), m.to()));
        }
        List<Row> market = marketRows(c, bl);
        List<Row> hidden = new ArrayList<>();
        for (String id : bl) hidden.add(Row.of(nm(c, id), "", "", "", Tone.DIM, "", id, 0));
        return new Page("alerts", "Prix",
                "Tes items (prix net apres taxes) et tout le Bazaar. Vert = ca a monte, rouge = ca a baisse. Clique un item : courbes. Le bouton x masque un item.",
                new String[]{"Item", "Quantite / quand", "Prix avant -> prix maintenant", "Evolution"}, new int[]{34, 16, 32, 18},
                List.of(new Section("En hausse : c'est le moment de vendre", "Prix d'obtention -> prix actuel, au-dessus de ton seuil de hausse et avec un gain suffisant.", false, false, up),
                        new Section("Hausses suspectes : ne vends pas a l'aveugle", "Prix affiche non confirme (survole pour la raison) : l'insta-sell peut rapporter bien moins.", true, false, upRisky),
                        new Section("Mouvements recents du marche", "Variations entre deux mises a jour (items de tes sacks).", true, false, moves),
                        new Section("Autres items suivis", "", true, true, other),
                        new Section("Tout le Bazaar (" + market.size() + " items)", "Prix d'achat instantane il y a ~1 h -> maintenant, tries par variation. Clique un item : details et courbes.", true, false, market),
                        new Section("Black list (items masques)", "Clique sur + pour les remettre.", true, false, hidden)),
                "Rien de suivi pour l'instant : ouvre /sacks ou farme quelques items.", "alerts", 0);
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
            List<String> reasons = risk(c, id);
            Tone t = then == null ? Tone.DIM : chg > 0.005 ? Tone.GOOD : chg < -0.005 ? Tone.BAD : Tone.NORMAL;
            Row r = Row.of((reasons.isEmpty() ? "" : "[!] ") + nm(c, id), then == null ? "" : "depuis " + since(then[1]),
                    then == null ? Fmt.coins(b.lowestAsk()) : Fmt.coins(then[0]) + " -> " + Fmt.coins(b.lowestAsk()),
                    then == null ? "-" : String.format(Locale.ROOT, "%+.1f%%", chg * 100), t,
                    reasons.isEmpty() ? "" : "Prix suspect (manipulation possible) : " + String.join(" ; ", reasons), id, b.lowestAsk());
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

    /** Fiche d'un item du Bazaar (clic sur une ligne de Prix) : chiffres ; les courbes sont dessinees par l'ecran. */
    public static Card priceCard(Ctx c, String rawId) {
        String id = Ids.norm(rawId);
        Config cfg = c.cfg();
        PriceBook.Bz b = c.pb() == null ? null : c.pb().bz(id);
        List<Line> det = new ArrayList<>();
        String name = nm(c, id);
        if (b == null) {
            det.add(Line.of("Cet item n'est pas (ou plus) au Bazaar.", Tone.WARN));
            return new Card("price", id, name, "", "", Tone.DIM, false, 0, List.of(), List.of()).withDetail(det, List.of(), 0);
        }
        det.add(Line.h("Prix maintenant"));
        det.add(Line.kv("Achat instantane", Fmt.unit(b.lowestAsk()) + " coins", Tone.NORMAL));
        det.add(Line.kv("Vente instantanee", Fmt.unit(b.highestBid()) + " coins", Tone.NORMAL));
        if (b.highestBid() > 0 && b.lowestAsk() > 0) det.add(Line.kv("Ecart entre les deux", Fmt.pct(b.lowestAsk() / b.highestBid() - 1), Tone.NORMAL));
        det.add(Line.kv("Achats instantanes par jour", Fmt.exact(Math.round(b.instantBuysPerDay())), Tone.NORMAL));
        det.add(Line.kv("Ventes instantanees par jour", Fmt.exact(Math.round(b.instantSellsPerDay())), Tone.NORMAL));
        det.add(Line.h("Variation de l'achat instantane"));
        String[] labs = {"1 h", "24 h", "7 jours", "30 jours"};
        long[] wins = {3600_000L, 86_400_000L, 7 * 86_400_000L, 30 * 86_400_000L};
        for (int i = 0; i < 4; i++) {
            double[] then = c.curves() == null ? null : c.curves().askThen(id, wins[i], c.now());
            if (then == null) det.add(Line.kv(labs[i], "pas encore de donnees", Tone.DIM));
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
            det.add(Line.h("Marge ordre a ordre (apres taxe " + String.format(Locale.ROOT, "%.3f", cfg.bzTaxNow() * 100) + " %)"));
            det.add(Line.kv("Tu achetes en ordre a", Fmt.unit(buyOrder) + " coins", Tone.NORMAL));
            det.add(Line.kv("Tu vends en ordre a", Fmt.unit(v.listPrice()) + " (net " + Fmt.unit(v.netPerUnit()) + ")", Tone.NORMAL));
            det.add(Line.kv("Marge par unite", Fmt.unit(margin) + " coins (" + Fmt.pct(buyOrder > 0 ? margin / buyOrder : 0) + ")", margin > 0 ? Tone.GOOD : Tone.BAD));
            det.add(Line.of("Theorique : suppose que tes deux ordres se remplissent a ces prix.", Tone.DIM));
        }
        List<String> reasons = risk(c, id);
        addRisk(det, reasons);
        String badge = Fmt.coins(b.lowestAsk());
        return new Card("price", id, name, badge, "", reasons.isEmpty() ? Tone.INFO : Tone.WARN, !reasons.isEmpty(), b.lowestAsk(), List.of(), List.of()).withDetail(det, List.of(), 0);
    }

    // ------------------------------------------------------------------ SACKS

    private static Page sacks(Ctx c) {
        SackState st = c.state();
        List<Card> guis = new ArrayList<>(), unk = new ArrayList<>(), todo = new ArrayList<>(), apx = new ArrayList<>();
        for (Map.Entry<String, SackState.GuiInfo> e : st.guis.entrySet()) {
            SackState.GuiInfo g = e.getValue();
            String owned = st.ownedName(e.getKey());
            String title = owned != null ? owned : e.getKey();
            record Entry(String name, long qty, double value, boolean approx) {}
            List<Entry> items = new ArrayList<>();
            double total = 0;
            for (Map.Entry<String, Long> it : g.contents.entrySet()) {
                String key = it.getKey();
                if (key.startsWith("?")) { items.add(new Entry(key.substring(1), it.getValue(), 0, false)); continue; }
                PriceBook.Valuation v = c.pb() == null ? null : c.pb().sell(key, c.cfg());
                SellPlan sp = sellPlan(c, key, it.getValue(), v);
                double val = sp != null ? sp.shown() : v == null ? 0 : v.netPerUnit() * it.getValue();
                total += val;
                items.add(new Entry(nm(c, key), it.getValue(), val, st.approx.contains(Ids.norm(key))));
            }
            items.sort((x, y) -> Double.compare(y.value(), x.value()));
            List<Line> tip = new ArrayList<>();
            tip.add(Line.of(items.size() + " items - valeur " + Fmt.coinsExact(total), Tone.INFO));
            if (!g.complete()) tip.add(Line.of("Page(s) a ouvrir : " + g.pagesSeen.size() + "/" + g.pagesTotal + " lues", Tone.WARN));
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
            det.add(Line.kv("Derniere lecture", ago(c.now(), g.ts), Tone.DIM));
            if (!g.complete()) det.add(Line.kv("Pages lues", g.pagesSeen.size() + "/" + g.pagesTotal + " : ouvre les autres", Tone.WARN));
            det.add(Line.h("Contenu complet"));
            for (Entry en : items)
                det.add(Line.kv(en.name(), (en.approx() ? "\u2248" : "") + Fmt.exact(en.qty()) + (en.value() > 0 ? "  " + Fmt.coins(en.value()) : ""), en.value() > 0 ? Tone.NORMAL : Tone.DIM));
            guis.add(new Card("sack", e.getKey(), title, Fmt.coins(total), items.size() + " items" + (g.complete() ? "" : " (incomplet)"),
                    g.complete() ? Tone.GOOD : Tone.WARN, !g.complete(), total, tip, List.of()).withDetail(det, List.of(), 0));
        }
        for (String nm : st.toOpen())
            todo.add(new Card("plain", nm, nm, "?", "a ouvrir", Tone.WARN, false, 0,
                    List.of(Line.of("Ce sack n'est pas (entierement) lu : son contenu manque dans tes totaux.", Tone.WARN),
                            Line.of("Ouvre-le dans /sacks (et chaque page). Une seule fois suffit : ensuite tout se met a jour tout seul.", Tone.DIM)), List.of()));
        for (Map.Entry<String, Long> e : st.unknown.entrySet())
            unk.add(new Card("plain", e.getKey(), e.getKey(), "?", shortQ(e.getValue()), Tone.WARN, false, 0,
                    List.of(Line.of("Quantite : " + Fmt.exact(e.getValue()), Tone.NORMAL),
                            Line.of("Le mod ne sait pas a quel item SkyBlock ca correspond.", Tone.WARN),
                            Line.of("Ouvre le sack qui le contient : l'item sera reconnu.", Tone.DIM)), List.of()));
        for (String id : st.approx)
            apx.add(item(c, id, "\u2248" + shortQ(st.get(id)), "approx", Tone.WARN, false, 0,
                    List.of(Line.of("Quantite abregee par Hypixel (" + Fmt.exact(st.get(id)) + ").", Tone.NORMAL),
                            Line.of("Elle s'affine quand tu ajoutes/retires des items.", Tone.DIM))));
        String sync = st.lastGuiSync == 0 ? "jamais synchronise : ouvre /sacks" : "derniere lecture " + ago(c.now(), st.lastGuiSync);
        List<Section> secs = new ArrayList<>();
        secs.add(Section.ofCards("Sacks lus", "Survole pour l'essentiel, clique pour tout le contenu.", false, false, guis));
        if (!todo.isEmpty()) secs.add(Section.ofCards("Sacks a ouvrir", "Une seule fois : ensuite le mod suit tout seul.", false, false, todo));
        if (!unk.isEmpty()) secs.add(Section.ofCards("Items non reconnus", "Rien n'est cache.", false, false, unk));
        if (!apx.isEmpty()) secs.add(Section.ofCards("Quantites approximatives", "", true, true, apx));
        return new Page("sacks", "Sacks", guis.size() + " sacks lus, " + todo.size() + " a ouvrir, " + st.items.size() + " items | " + sync,
                new String[]{}, new int[]{}, secs,
                "Aucun sack lu pour l'instant : tape /sacks, ouvre \"Sack of Sacks\" puis chaque sack.", "", 0);
    }

    // ------------------------------------------------------------------ COMMANDES

    public static final String[][] COMMANDS = {
            {"/sws", "Ouvre le menu principal"},
            {"/sws sell", "Quoi vendre (insta-sell / sell order), le reste en liste cachee"},
            {"/sws craft", "Crafts et forges rentables avec ce que tu as"},
            {"/sws farm", "Quoi farmer pour rendre un craft rentable"},
            {"/sws prix", "Evolution du prix de tes items depuis l'obtention"},
            {"/sws pins", "Tes items epingles (aussi : bouton Epingler dans une fiche)"},
            {"/sws tax [pct]", "Voir ou fixer ta taxe Bazaar"},
            {"/sws check", "Compare le mod au menu Sell Sacks Now du jeu (ecrit check.txt)"},
            {"/sws search <texte>", "Filtre les listes (vide = tout)"},
            {"/sws notifs / hud", "Choisir les notifications / placer et agrandir les popups"},
            {"/sws sacks", "Tes sacks en tuiles (survole pour voir le contenu)"},
            {"/sws cmds", "Cette liste de commandes"},
            {"/sws chat <page>", "Affiche une page dans le chat au lieu de l'interface (ex: /sws chat sell)"},
            {"/sws price <item>", "Prix BZ / AH d'un item (ex: /sws price enchanted coal)"},
            {"/sws dump", "Arme l'ecriture des 3 prochains sacks ouverts dans un fichier (pour corriger la lecture)"},
            {"/sws refresh", "Force la mise a jour des prix"},
            {"/sws icons", "Active/desactive les icones du resource pack Hypixel (sinon icones Minecraft classiques)"},
            {"/sws config [cle valeur]", "Voir ou changer un reglage (ex: /sws config bzTax 0.01)"},
            {"/sws debug", "Active les messages de diagnostic"}
    };

    static final String[][] SOURCES = {
            {"Prix Bazaar / AH en direct", "API publique Hypixel (api.hypixel.net)"},
            {"Historique 24 h / Semaine / Mois", "Prix fournis par SkyCofl (sky.coflnet.com)"},
            {"Recettes craft et forge", "NotEnoughUpdates-REPO (github.com/NotEnoughUpdates)"},
            {"Recente", "Tes propres mesures pendant ta session de jeu"},
            {"Hypixel", "Sky Wall Street n'est ni affilie ni approuve par Hypixel."},
    };

    private static Page cmds() {
        List<Row> rows = new ArrayList<>();
        for (String[] c : COMMANDS) rows.add(Row.of(c[0], c[1], "", "", Tone.NORMAL, ""));
        // provisoire : en attendant une rubrique Credits dediee. La mention SkyCofl est une condition de leur API.
        List<Row> src = new ArrayList<>();
        for (String[] c : SOURCES) src.add(Row.of(c[0], c[1], "", "", Tone.NORMAL, ""));
        return new Page("cmds", "Commandes", "Tout se fait aussi depuis le chat. Chaque commande ouvre la page correspondante.",
                new String[]{"Commande", "Ce que ca fait"}, new int[]{30, 70},
                List.of(new Section("Commandes chat", "", false, false, rows), new Section("Sources des donnees", "", false, false, src)), "");
    }

    // ------------------------------------------------------------------ CHAT

    /** Version texte (codes couleur Minecraft) d'une page, limitee a max lignes. */
    public static List<String> toChat(Page p, int max) {
        List<String> out = new ArrayList<>();
        out.add("§6§l" + p.title() + " §7- " + p.summary());
        int n = 0;
        for (Section s : p.sections()) {
            if (s.size() == 0) continue;
            if (!s.title().isEmpty()) out.add("§e" + s.title() + (s.startCollapsed() ? " §8(liste cachee dans l'interface)" : ""));
            for (Row r : s.rows()) {
                if (n++ >= max) { out.add("§7... (utilise /sws " + p.id() + " pour tout voir dans l'interface)"); return out; }
                String color = color(r.tone());
                StringBuilder b = new StringBuilder(color).append("  ".repeat(r.indent())).append(r.a());
                for (String x : new String[]{r.b(), r.c(), r.d()}) if (x != null && !x.isEmpty()) b.append(" §7| ").append(color).append(x);
                out.add(b.toString());
            }
            for (Card k : s.cards()) {
                if (n++ >= max) { out.add("§7... (utilise /sws " + p.id() + " pour tout voir dans l'interface)"); return out; }
                StringBuilder b = new StringBuilder(color(k.tone())).append(k.warn() ? "§6[!] " + color(k.tone()) : "").append(k.title());
                if (k.badge() != null && !k.badge().isEmpty()) b.append(" §7| ").append(color(k.tone())).append(k.badge());
                if (k.sub() != null && !k.sub().isEmpty()) b.append(" §7| §8").append(k.sub());
                out.add(b.toString());
            }
        }
        if (p.hidden() > 0) out.add("§8" + p.hidden() + " tuile(s) cachee(s) par ton filtre de prix.");
        if (n == 0) out.add("§7" + p.empty());
        return out;
    }

    private static String color(Tone t) {
        return switch (t) { case GOOD -> "§a"; case INFO -> "§b"; case WARN -> "§6"; case BAD -> "§c"; case DIM -> "§8"; default -> "§f"; };
    }
}
