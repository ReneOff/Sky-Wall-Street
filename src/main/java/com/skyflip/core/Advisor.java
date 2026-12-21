package com.skyflip.core;

import java.util.*;

/**
 * Moteur de decision. Regle d'or : un craft n'est conseille que si
 *   revenu net (apres taxes) - valeur de revente de ce qu'on possede - cout d'achat de ce qui manque
 * depasse une marge de securite. Sinon on conseille de vendre la matiere premiere en sell offer.
 */
public final class Advisor {
    public enum Kind { CRAFT, SELL_RAW, NO_MARKET }

    public record Missing(String item, long qty, double unitCost) {}

    public record Advice(Kind kind, String item, long units, long batches, double revenue, double opportunity,
                         double purchase, double profit, double daysToSell, boolean volumeKnown,
                         List<Missing> missing, Map<String, Long> usedFromSack, double listPrice,
                         Map<String, Long> viaCraft, int forgeSeconds, Recipe recipe) {
        Advice withVia(Map<String, Long> via) {
            return new Advice(kind, item, units, batches, revenue, opportunity, purchase, profit, daysToSell,
                    volumeKnown, missing, usedFromSack, listPrice, via, forgeSeconds, recipe);
        }
        /** Gain moyen par craft. */
        public double profitPerCraft() { return batches > 0 ? profit / batches : 0; }
        /** Prix de vente (liste) en dessous duquel le craft ne rapporte plus rien. */
        public double breakEvenPrice() { return revenue > 0 ? (opportunity + purchase) / revenue * listPrice : Double.NaN; }
        /** Nombre de crafts a partir duquel le gain atteint minCoins. */
        public long craftsForGain(double minCoins) {
            double pc = profitPerCraft();
            return pc <= 0 ? Long.MAX_VALUE : Math.max(1, (long) Math.ceil(minCoins / pc));
        }
        public boolean forge() { return forgeSeconds > 0; }
    }

    private final PriceBook pb;
    private final Config cfg;
    private final Map<String, List<Recipe>> byIngredient = new HashMap<>();
    private final Map<String, String> notes = new HashMap<>();
    private final Map<String, List<Recipe>> byOutput = new HashMap<>();

    public Advisor(PriceBook pb, Config cfg, List<Recipe> recipes) {
        this.pb = pb;
        this.cfg = cfg;
        for (Recipe r : recipes) {
            if (r.note() != null && !r.note().isEmpty()) notes.putIfAbsent(Ids.norm(r.output()), r.note());
        }
        for (Recipe r : recipes) byOutput.computeIfAbsent(Ids.norm(r.output()), k -> new ArrayList<>()).add(r);
        for (Recipe r : recipes)
            for (String ing : r.ingredients().keySet())
                byIngredient.computeIfAbsent(Ids.norm(ing), k -> new ArrayList<>()).add(r);
    }

    /** Prerequis de craft (ex. "Requires: Gemstone VII"), ou "". */
    public String note(String id) { return notes.getOrDefault(Ids.norm(id), ""); }

    /**
     * Pourquoi un item n'est pas propose en ce moment : la PREMIERE regle qui le bloque, avec les chiffres.
     * Vide si, a lui seul, il passerait (il est alors evince par un craft plus rentable qui prend les memes ingredients).
     */
    public List<String> whyNot(String item, Map<String, Long> sack, java.util.function.Function<String, String> name) {
        String id = Ids.norm(item);
        List<Recipe> rs = byOutput.getOrDefault(id, List.of());
        if (rs.isEmpty()) return List.of("Aucune recette connue pour cet item.");
        PriceBook.Valuation out = pb.sell(id, cfg);
        if (out == null) return List.of("Aucun prix de vente en ce moment (ni Bazaar, ni BIN a l'AH).");
        PriceBook.Bz bzo = pb.bz(id);
        if (bzo != null && bzo.highestBid() > 0 && bzo.lowestAsk() / bzo.highestBid() - 1 > cfg.maxCraftSpread)
            return List.of(String.format(java.util.Locale.ROOT, "Prix peu fiable : %.0f %% d'ecart entre offre et ordre d'achat (max %.0f %%).",
                    (bzo.lowestAsk() / bzo.highestBid() - 1) * 100, cfg.maxCraftSpread * 100));
        if (!out.volumeKnown() && !cfg.allowUnknownAhVolume) return List.of("Ventes a l'AH inconnues : le mod n'a pas encore vu assez de ventes de cet item.");
        if (!out.bazaar() && out.volumeKnown() && out.demandPerDay() < cfg.ahMinSalesPerDay)
            return List.of(String.format(java.util.Locale.ROOT, "Se vend trop peu a l'AH : %.1f par jour (minimum %.0f).", out.demandPerDay(), cfg.ahMinSalesPerDay));
        Map<String, Long> inv = new HashMap<>();
        sack.forEach((k, v) -> { if (v > 0) inv.merge(Ids.norm(k), v, Long::sum); });
        Advice best = null;
        List<String> none = new ArrayList<>();
        for (Recipe r : rs) {
            boolean owns = false;
            for (String ing : r.ingredients().keySet()) if (inv.getOrDefault(Ids.norm(ing), 0L) > 0) owns = true;
            if (!owns) { for (String ing : r.ingredients().keySet()) if (!Ids.norm(ing).equals(Ids.COIN)) none.add(name.apply(Ids.norm(ing))); continue; }
            for (String ing : r.ingredients().keySet()) {
                String iid = Ids.norm(ing);
                if (!iid.equals(Ids.COIN) && inv.getOrDefault(iid, 0L) < r.ingredients().get(ing) && Double.isNaN(pb.buyCost(iid, cfg)))
                    return List.of("Ingredient sans prix d'achat (a farmer toi-meme) : " + name.apply(iid) + ".");
            }
            if (liquidityCap(r, 0) < 1) return List.of("Le marche n'en achete pas assez pour le conseiller (vente estimee trop longue).");
            Advice a = bestPlan(r, inv, 0);
            if (a != null && (best == null || a.profit() > best.profit())) best = a;
        }
        if (best == null) return List.of("Tu n'as plus aucun de ses ingredients dans tes sacks (" + String.join(", ", new LinkedHashSet<>(none)) + ").");
        if (!passes(best))
            return List.of(best.profit() < 0
                    ? "Plus rentable aux prix actuels : " + best.batches() + " craft(s) = perte de " + Fmt.exact(Math.round(-best.profit())) + " coins."
                    : String.format(java.util.Locale.ROOT, "Pas assez rentable : %d craft(s) = gain %s coins (minimum %s, ou %.0f %% de la vente).",
                    best.batches(), Fmt.exact(Math.round(best.profit())), Fmt.exact(Math.round(cfg.minProfitCoins)), cfg.minProfitPct * 100));
        return List.of();
    }

    private static long ceilDiv(long a, long b) { return (a + b - 1) / b; }

    /** Evalue n crafts d'une recette avec l'inventaire donne. null si un prix manque. */
    Advice evaluate(Recipe r, long n, Map<String, Long> inv) {
        PriceBook.Valuation out = pb.sell(r.output(), cfg);
        if (out == null) return null;
        long units = n * r.outCount();
        double revenue = units * out.netPerUnit();
        double opp = 0, purchase = 0;
        List<Missing> missing = new ArrayList<>();
        Map<String, Long> used = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
            String id = Ids.norm(e.getKey());
            long total = e.getValue() * n;
            if (id.equals(Ids.COIN)) { purchase += total; continue; } // cout en coins (forge)
            long have = inv.getOrDefault(id, 0L);
            long useOwned = Math.min(have, total);
            if (useOwned > 0) {
                PriceBook.Valuation v = pb.sell(id, cfg);
                opp += useOwned * (v == null ? 0 : v.netPerUnit());
                used.put(id, useOwned);
            }
            long miss = total - useOwned;
            if (miss > 0) {
                double c = pb.buyCost(id, cfg);
                if (Double.isNaN(c)) return null;
                purchase += miss * c;
                missing.add(new Missing(id, miss, c));
            }
        }
        double days;
        if (!out.volumeKnown()) days = Double.NaN;
        else {
            double share = out.bazaar() ? cfg.fillShare : cfg.ahFillShare;
            double perDay = out.demandPerDay() * share;
            days = perDay <= 0 ? Double.POSITIVE_INFINITY : units / perDay;
        }
        return new Advice(Kind.CRAFT, Ids.norm(r.output()), units, n, revenue, opp, purchase,
                revenue - opp - purchase, days, out.volumeKnown(), missing, used, out.listPrice(), Map.of(), r.forgeSeconds(), r);
    }

    /** Nombre max de crafts qu'on peut ecouler dans maxDaysToSell ; 0 = ne pas conseiller. */
    private long liquidityCap(Recipe r, long alreadyUnits) {
        long cap = marketCap(r);
        if (cap <= 0) return 0;
        cap = Math.max(0, cap - alreadyUnits / Math.max(1, r.outCount()));
        if (r.forge()) {
            long forgeCap = Math.max(1, (long) Math.floor(cfg.forgeSlots * cfg.forgeMaxDays * 86400.0 / r.forgeSeconds()));
            cap = Math.min(cap, forgeCap);
        }
        return cap;
    }

    private long marketCap(Recipe r) {
        PriceBook.Valuation out = pb.sell(r.output(), cfg);
        if (out == null) return 0;
        PriceBook.Bz bzo = pb.bz(r.output());
        if (bzo != null && bzo.highestBid() > 0 && bzo.lowestAsk() / bzo.highestBid() - 1 > cfg.maxCraftSpread) return 0; // prix peu fiable
        if (!out.volumeKnown()) return cfg.allowUnknownAhVolume ? Long.MAX_VALUE / 4 : 0;
        if (!out.bazaar() && out.demandPerDay() < cfg.ahMinSalesPerDay) return 0;
        double share = out.bazaar() ? cfg.fillShare : cfg.ahFillShare;
        return (long) Math.floor(cfg.maxDaysToSell * out.demandPerDay() * share / r.outCount());
    }

    /** Meilleur nombre de crafts pour une recette (max de profit), borne par le contenu du sack et la liquidite. */
    Advice bestPlan(Recipe r, Map<String, Long> inv) { return bestPlan(r, inv, 0); }

    Advice bestPlan(Recipe r, Map<String, Long> inv, long alreadyUnits) {
        long upper = 0;
        for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
            long have = inv.getOrDefault(Ids.norm(e.getKey()), 0L);
            if (have > 0) upper = Math.max(upper, ceilDiv(have, e.getValue()));
        }
        if (upper <= 0) return null;
        long cap = Math.min(upper, liquidityCap(r, alreadyUnits));
        if (cap < 1) return null;
        TreeSet<Long> cands = new TreeSet<>();
        cands.add(1L);
        cands.add(cap);
        for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
            long have = inv.getOrDefault(Ids.norm(e.getKey()), 0L);
            if (have <= 0) continue;
            long f = have / e.getValue();
            for (long c : new long[]{f, f + 1}) if (c >= 1 && c <= cap) cands.add(c);
        }
        Advice best = null;
        for (long n : cands) {
            Advice a = evaluate(r, n, inv);
            if (a != null && (best == null || a.profit() > best.profit())) best = a;
        }
        return best;
    }

    /** Plan "avec ce qu'on a" : nombre max de crafts sans rien acheter, borne par la liquidite. null si impossible. */
    Advice bestOwned(Recipe r, Map<String, Long> inv, long alreadyUnits) {
        long n = Long.MAX_VALUE;
        for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
            if (Ids.norm(e.getKey()).equals(Ids.COIN)) continue;
            n = Math.min(n, inv.getOrDefault(Ids.norm(e.getKey()), 0L) / e.getValue());
        }
        if (n < 1) return null;
        n = Math.min(n, liquidityCap(r, alreadyUnits));
        return n < 1 ? null : evaluate(r, n, inv);
    }

    /**
     * Craft en chaine avec SEULEMENT ce qu'on a : un ou deux crafts intermediaires d'abord, meme s'ils ne sont pas rentables seuls
     * (ex. Sugar Cane -> Enchanted Sugar a perte, mais -> Enchanted Sugar Cane gagnant). Le gain compte la valeur de vente
     * de tout ce qui sort des sacks (matieres premieres comprises), donc il est exact pour la chaine entiere. Rien n'est achete.
     */
    Advice bestChain(Recipe r, Map<String, Long> inv, long alreadyUnits) {
        boolean worth = false;   // utile seulement si un ingredient manque pour un craft ET qu'il se crafte (gros gain de temps)
        for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
            String id = Ids.norm(e.getKey());
            if (!id.equals(Ids.COIN) && inv.getOrDefault(id, 0L) < e.getValue() && byOutput.containsKey(id)) { worth = true; break; }
        }
        if (!worth) return null;
        Map<String, Long> virt = new HashMap<>(inv);
        boolean any = false;
        for (String ing : r.ingredients().keySet()) {
            String id = Ids.norm(ing);
            if (!id.equals(Ids.COIN)) any |= makeMax(id, virt, 2, new HashSet<>());
        }
        if (!any) return null;
        long n = Long.MAX_VALUE;
        for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
            if (Ids.norm(e.getKey()).equals(Ids.COIN)) continue;
            n = Math.min(n, virt.getOrDefault(Ids.norm(e.getKey()), 0L) / e.getValue());
        }
        n = Math.min(n, liquidityCap(r, alreadyUnits));
        if (n < 1) return null;
        // on rejoue la chaine pour EXACTEMENT n crafts, en notant ce qui sort vraiment des sacks
        Map<String, Long> left = new HashMap<>(inv), used = new LinkedHashMap<>();
        double coins = 0;
        for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
            String id = Ids.norm(e.getKey());
            long need = (long) e.getValue() * n;
            if (id.equals(Ids.COIN)) { coins += need; continue; }
            if (!take(id, need, left, used, 2, new HashSet<>())) return null;
        }
        boolean chained = false;
        for (String id : used.keySet()) if (!r.ingredients().containsKey(id)) chained = true;
        if (!chained) return null;   // sans etape intermediaire : c'est bestOwned qui s'en charge
        PriceBook.Valuation out = pb.sell(r.output(), cfg);
        if (out == null) return null;
        long units = n * r.outCount();
        double revenue = units * out.netPerUnit(), opp = 0;
        for (Map.Entry<String, Long> u : used.entrySet()) {
            PriceBook.Valuation v = pb.sell(u.getKey(), cfg);
            opp += u.getValue() * (v == null ? 0 : v.netPerUnit());
        }
        double days = Double.NaN;
        if (out.volumeKnown()) {
            double perDay = out.demandPerDay() * (out.bazaar() ? cfg.fillShare : cfg.ahFillShare);
            days = perDay <= 0 ? Double.POSITIVE_INFINITY : units / perDay;
        }
        return new Advice(Kind.CRAFT, Ids.norm(r.output()), units, n, revenue, opp, coins, revenue - opp - coins,
                days, out.volumeKnown(), List.of(), used, out.listPrice(), Map.of(), r.forgeSeconds(), r);
    }

    /** Fabrique (virtuellement) le plus possible de id a partir de ce qu'on a ; true si au moins un craft. Pas de forge (trop long). */
    private boolean makeMax(String id, Map<String, Long> v, int depth, Set<String> path) {
        if (depth <= 0 || !path.add(id)) return false;
        boolean any = false;
        for (Recipe rr : byOutput.getOrDefault(id, List.of())) {
            if (rr.forge() || rr.ingredients().containsKey(Ids.COIN)) continue;
            for (String ing : rr.ingredients().keySet()) any |= makeMax(Ids.norm(ing), v, depth - 1, path);
            long k = Long.MAX_VALUE;
            for (Map.Entry<String, Integer> e : rr.ingredients().entrySet()) k = Math.min(k, v.getOrDefault(Ids.norm(e.getKey()), 0L) / e.getValue());
            if (k < 1) continue;
            for (Map.Entry<String, Integer> e : rr.ingredients().entrySet()) v.merge(Ids.norm(e.getKey()), -k * e.getValue(), Long::sum);
            v.merge(id, k * rr.outCount(), Long::sum);
            any = true;
        }
        path.remove(id);
        return any;
    }

    /** Sort need de id des sacks (left), en craftant ce qui manque ; used = ce qui sort reellement des sacks. */
    private boolean take(String id, long need, Map<String, Long> left, Map<String, Long> used, int depth, Set<String> path) {
        long have = Math.min(left.getOrDefault(id, 0L), need);
        if (have > 0) { left.merge(id, -have, Long::sum); used.merge(id, have, Long::sum); }
        long rem = need - have;
        if (rem <= 0) return true;
        if (depth <= 0 || !path.add(id)) return false;
        for (Recipe rr : byOutput.getOrDefault(id, List.of())) {
            if (rr.forge() || rr.ingredients().containsKey(Ids.COIN)) continue;
            long crafts = (rem + rr.outCount() - 1) / rr.outCount();
            Map<String, Long> l2 = new HashMap<>(left), u2 = new LinkedHashMap<>(used);
            boolean ok = true;
            for (Map.Entry<String, Integer> e : rr.ingredients().entrySet())
                if (!take(Ids.norm(e.getKey()), crafts * e.getValue(), l2, u2, depth - 1, path)) { ok = false; break; }
            if (!ok) continue;
            long extra = crafts * rr.outCount() - rem;   // surplus d'un craft qui donne plusieurs items : il reste dans les sacks
            if (extra > 0) l2.merge(id, extra, Long::sum);
            left.clear(); left.putAll(l2); used.clear(); used.putAll(u2);
            path.remove(id);
            return true;
        }
        path.remove(id);
        return false;
    }

    boolean passes(Advice a) {
        return a != null && a.profit() >= Math.max(cfg.minProfitCoins, cfg.minProfitPct * a.revenue());
    }

    /** Conseils complets pour le contenu des sacks : crafts rentables (glouton) puis ventes brutes. */
    public List<Advice> advise(Map<String, Long> sack) {
        Map<String, Long> inv = new HashMap<>();
        sack.forEach((k, v) -> { if (v > 0) inv.merge(Ids.norm(k), v, Long::sum); });
        List<Advice> out = new ArrayList<>();
        Map<String, Long> virt = new HashMap<>(); // items qu'on n'a pas encore mais qu'un craft precedent produit
        Set<Recipe> done = new HashSet<>();        // une recette n'apparait qu'UNE fois : le reste part en vente brute
        Map<String, Long> planned = new HashMap<>(); // unites deja prevues par sortie (le marche n'absorbe pas plus)
        Set<Recipe> chainOk = new HashSet<>();       // chaines rentables au 1er tour : les seules re-testees ensuite (les sacks ne font que diminuer)
        // Phase 0 : tout ce qu'on peut crafter MAINTENANT avec ce qu'on a (chaines comprises) -> onglet Crafts.
        // Phase 1 : crafts rentables mais incomplets (il manque des ingredients) -> onglet A farmer.
        for (int phase = 0; phase < 2; phase++)
        for (int round = 0; round < 80; round++) {
            Set<Recipe> pool = new LinkedHashSet<>();
            for (Map.Entry<String, Long> e : inv.entrySet())
                if (e.getValue() > 0) pool.addAll(byIngredient.getOrDefault(e.getKey(), List.of()));
            if (phase == 0)   // + recettes dont un ingredient se crafte a partir de ce qu'on a (2 niveaux, comme bestChain)
                for (int lvl = 0; lvl < 2; lvl++)
                    for (Recipe r : new ArrayList<>(pool)) if (!r.forge()) pool.addAll(byIngredient.getOrDefault(Ids.norm(r.output()), List.of()));
            Advice best = null;
            Recipe bestR = null;
            for (Recipe r : pool) {
                if (done.contains(r)) continue;
                long already = planned.getOrDefault(Ids.norm(r.output()), 0L);
                Advice a = phase == 0 ? bestOwned(r, inv, already) : bestPlan(r, inv, already);
                if (passes(a) && (best == null || a.profit() > best.profit())) { best = a; bestR = r; }
                if (phase == 0 && (round == 0 || chainOk.contains(r))) {   // meme recette, en craftant d'abord ses ingredients avec ce qu'on a
                    Advice ch = bestChain(r, inv, already);
                    if (round == 0 && passes(ch)) chainOk.add(r);
                    if (passes(ch) && (best == null || ch.profit() > best.profit())) { best = ch; bestR = r; }
                }
            }
            if (best == null) break;
            done.add(bestR);
            planned.merge(Ids.norm(bestR.output()), best.units(), Long::sum);
            Map<String, Long> via = new LinkedHashMap<>();
            for (Map.Entry<String, Long> u : best.usedFromSack().entrySet()) {
                long take = Math.min(virt.getOrDefault(u.getKey(), 0L), u.getValue());
                if (take > 0) { via.put(u.getKey(), take); virt.merge(u.getKey(), -take, Long::sum); }
            }
            out.add(best.withVia(via));
            best.usedFromSack().forEach((k, v) -> inv.merge(k, -v, Long::sum));
            String outId = Ids.norm(best.item());
            inv.merge(outId, best.units(), Long::sum);   // le produit peut servir a un craft suivant
            virt.merge(outId, best.units(), Long::sum);
        }
        List<Advice> raw = new ArrayList<>();
        for (Map.Entry<String, Long> e : inv.entrySet()) {
            long q = e.getValue() - virt.getOrDefault(e.getKey(), 0L); // on ne liste pas ce qui sera crafte
            if (q <= 0) continue;
            PriceBook.Valuation v = pb.sell(e.getKey(), cfg);
            if (v == null) {
                raw.add(new Advice(Kind.NO_MARKET, e.getKey(), q, 0, 0, 0, 0, 0, Double.NaN, false, List.of(), Map.of(), 0, Map.of(), 0, null));
                continue;
            }
            double days = Double.NaN;
            if (v.volumeKnown()) {
                double share = v.bazaar() ? cfg.fillShare : cfg.ahFillShare;
                double perDay = v.demandPerDay() * share;
                days = perDay <= 0 ? Double.POSITIVE_INFINITY : q / perDay;
            }
            raw.add(new Advice(Kind.SELL_RAW, e.getKey(), q, 0, q * v.netPerUnit(), 0, 0, q * v.netPerUnit(),
                    days, v.volumeKnown(), List.of(), Map.of(), v.listPrice(), Map.of(), 0, null));
        }
        raw.sort(Comparator.comparingDouble(Advice::profit).reversed());
        out.addAll(raw);
        return out;
    }

    /** "Si je farm qty de item, quels crafts deviennent rentables ?" */
    public List<Advice> goal(String item, long qty, Map<String, Long> sack) {
        String id = Ids.norm(item);
        Map<String, Long> inv = new HashMap<>();
        sack.forEach((k, v) -> { if (v > 0) inv.merge(Ids.norm(k), v, Long::sum); });
        inv.merge(id, qty, Long::sum);
        List<Advice> res = new ArrayList<>();
        for (Recipe r : byIngredient.getOrDefault(id, List.of())) {
            Advice a = bestPlan(r, inv);
            if (passes(a)) res.add(a);
        }
        res.sort(Comparator.comparingDouble(Advice::profit).reversed());
        return res;
    }

    // ------------------------------------------------------------------ plan detaille ("derouler" un craft)

    /** kind : HAVE (tu l'as), BUY (acheter ou farmer), FARM (pas de prix de marche : a farmer), CRAFT, FORGE, COINS. */
    public record Step(String kind, String item, long qty, double unitCost, double totalCost, long seconds, int depth, long crafts, int perSeconds) {}

    /**
     * steps : dans l'ordre ou il faut les faire ; acquireCost : coins pour tout ce qu'il faut acheter (meilleure route :
     * acheter OU crafter l'intermediaire) ; craftSteps/forgeSeconds : longueur de la chaine.
     */
    public record Plan(List<Step> steps, double acquireCost, int craftSteps, long forgeSeconds, boolean unpriced) {
        /** Chaine longue : beaucoup de crafts/forges d'affilee ou forge de plus de 12 h. */
        public boolean longChain() { return craftSteps >= 4 || forgeSeconds >= 12 * 3600; }
    }

    private static final int MAX_DEPTH = 4;
    private static final int MAX_STEPS = 60;

    private static final class Acc {
        double cost; int crafts; long forge; boolean unpriced;
    }

    /** Deroule un craft : pour chaque ingredient, ce que tu as, ce qu'il faut acheter/farmer, ce qu'il faut crafter ou forger avant. */
    public Plan plan(Advice a, Map<String, Long> sack) {
        Map<String, Long> inv = new HashMap<>();
        sack.forEach((k, v) -> { if (v > 0) inv.merge(Ids.norm(k), v, Long::sum); });
        List<Step> steps = new ArrayList<>();
        Acc acc = new Acc();
        Recipe r = a.recipe();
        if (r == null) return new Plan(steps, 0, 0, 0, false);
        for (Map.Entry<String, Integer> e : r.ingredients().entrySet())
            acquire(Ids.norm(e.getKey()), (long) e.getValue() * a.batches(), inv, 0, new ArrayDeque<>(), steps, acc);
        long secs = r.forge() ? (long) r.forgeSeconds() * a.batches() : 0;
        steps.add(new Step(r.forge() ? "FORGE" : "CRAFT", Ids.norm(r.output()), a.units(), 0, 0, secs, 0, a.batches(), r.forgeSeconds()));
        acc.crafts++;
        acc.forge += secs;
        return new Plan(steps, acc.cost, acc.crafts, acc.forge, acc.unpriced);
    }

    private void acquire(String item, long need, Map<String, Long> inv, int depth, Deque<String> path, List<Step> out, Acc acc) {
        if (need <= 0 || out.size() > MAX_STEPS) return;
        if (item.equals(Ids.COIN)) { out.add(new Step("COINS", item, need, 1, need, 0, depth, 0, 0)); acc.cost += need; return; }
        long have = Math.min(inv.getOrDefault(item, 0L), need);
        if (have > 0) { inv.merge(item, -have, Long::sum); out.add(new Step("HAVE", item, have, 0, 0, 0, depth, 0, 0)); }
        long rem = need - have;
        if (rem <= 0) return;
        double buy = pb.buyCost(item, cfg);
        // route "crafter l'intermediaire" : on la compare a l'achat
        Recipe bestR = null; List<Step> bestSteps = null; Map<String, Long> bestInv = null; Acc bestAcc = null;
        if (depth < MAX_DEPTH && !path.contains(item)) {
            path.push(item);
            for (Recipe rr : byOutput.getOrDefault(item, List.of())) {
                long crafts = ceilDiv(rem, rr.outCount());
                Map<String, Long> inv2 = new HashMap<>(inv);
                List<Step> sub = new ArrayList<>();
                Acc sa = new Acc();
                for (Map.Entry<String, Integer> e : rr.ingredients().entrySet())
                    acquire(Ids.norm(e.getKey()), (long) e.getValue() * crafts, inv2, depth + 1, path, sub, sa);
                if (sa.unpriced) continue;
                if (bestR == null || sa.cost < bestAcc.cost) { bestR = rr; bestSteps = sub; bestInv = inv2; bestAcc = sa; }
            }
            path.pop();
        }
        boolean craftWins = bestR != null && (Double.isNaN(buy) || bestAcc.cost < buy * rem * 0.97);
        if (craftWins) {
            inv.clear(); inv.putAll(bestInv);
            out.addAll(bestSteps);
            long crafts = ceilDiv(rem, bestR.outCount());
            long secs = bestR.forge() ? (long) bestR.forgeSeconds() * crafts : 0;
            out.add(new Step(bestR.forge() ? "FORGE" : "CRAFT", item, crafts * bestR.outCount(), 0, 0, secs, depth, crafts, bestR.forgeSeconds()));
            acc.cost += bestAcc.cost; acc.crafts += bestAcc.crafts + 1; acc.forge += bestAcc.forge + secs;
            return;
        }
        if (!Double.isNaN(buy)) {
            out.add(new Step("BUY", item, rem, buy, buy * rem, 0, depth, 0, 0));
            acc.cost += buy * rem;
        } else {
            out.add(new Step("FARM", item, rem, 0, 0, 0, depth, 0, 0));
            acc.unpriced = true;
        }
    }

    /** Crafts rentables mais incomplets : il manque des ingredients a acheter. */
    public static List<Advice> onlyMissing(List<Advice> all) {
        List<Advice> r = new ArrayList<>();
        for (Advice a : all) if (a.kind() == Kind.CRAFT && !a.missing().isEmpty()) r.add(a);
        return r;
    }
}
