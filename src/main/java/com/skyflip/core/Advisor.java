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
                         List<Step> steps, int forgeSeconds, Recipe recipe) {
        /** Duree de toutes les forges de la chaine, l'une apres l'autre, avec slots emplacements. */
        public long forgeElapsed(int slots) {
            long t = 0;
            for (Step s : steps) if (s.kind().equals("FORGE")) t += ceilDiv(s.crafts(), slots) * s.perSeconds();
            return t;
        }
        /** Temps de forge cumule (secondes x emplacements). */
        public long forgeWork() {
            long t = 0;
            for (Step s : steps) t += s.seconds();
            return t;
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
    /** Gain a partir duquel un craft est montre. */
    private double minGain;
    private final Map<String, List<Recipe>> byIngredient = new HashMap<>();
    private final Map<String, String> notes = new HashMap<>();
    private final Map<String, List<Recipe>> byOutput = new HashMap<>();
    /** Recettes sans forge ni coins : celles qui peuvent servir d'etape intermediaire. */
    private final Map<String, List<Recipe>> simple = new HashMap<>();

    public Advisor(PriceBook pb, Config cfg, List<Recipe> recipes) {
        this.pb = pb;
        this.cfg = cfg;
        this.minGain = cfg.minProfitCoins;
        for (Recipe r : recipes) {
            if (r.note() != null && !r.note().isEmpty()) notes.putIfAbsent(Ids.norm(r.output()), r.note());
        }
        for (Recipe r : recipes) {
            byOutput.computeIfAbsent(Ids.norm(r.output()), k -> new ArrayList<>()).add(r);
            if (!r.forge() && !r.ingredients().containsKey(Ids.COIN)) simple.computeIfAbsent(Ids.norm(r.output()), k -> new ArrayList<>()).add(r);
        }
        for (Recipe r : recipes)
            for (String ing : r.ingredients().keySet())
                byIngredient.computeIfAbsent(Ids.norm(ing), k -> new ArrayList<>()).add(r);
    }

    /** Prerequis de craft (ex. "Requires: Gemstone VII"), ou "". */
    public String note(String id) { return notes.getOrDefault(Ids.norm(id), "").replaceFirst("^Requires: ?", "Il faut : "); }

    /**
     * Pourquoi un item n'est pas propose en ce moment : la PREMIERE regle qui le bloque, avec les chiffres.
     * Vide si, a lui seul, il passerait (il est alors evince par un craft plus rentable qui prend les memes ingredients).
     */
    public List<String> whyNot(String item, Map<String, Long> sack, java.util.function.Function<String, String> name) {
        String id = Ids.norm(item);
        List<Recipe> rs = byOutput.getOrDefault(id, List.of());
        if (rs.isEmpty()) return List.of("Aucune recette connue pour cet item.");
        String issue = saleIssue(id);
        if (!issue.isEmpty()) return List.of(issue);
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
                if (!iid.equals(Ids.COIN) && inv.getOrDefault(iid, 0L) < r.ingredients().get(ing) && Double.isNaN(pb.buyCost(iid, r.ingredients().get(ing) - inv.getOrDefault(iid, 0L), cfg)))
                    return List.of("Ingrédient sans prix d'achat (à farmer toi-même) : " + name.apply(iid) + ".");
            }
            if (liquidityCap(r, 0) < 1) return List.of("Trop long à vendre pour le conseiller.");
            Advice a = bestPlan(r, inv, 0);
            if (a != null && (best == null || a.profit() > best.profit())) best = a;
        }
        if (best == null) return List.of("Tu n'as plus aucun de ses ingrédients dans tes sacks (" + String.join(", ", new LinkedHashSet<>(none)) + ").");
        if (!passes(best))
            return List.of(best.profit() < 0
                    ? "Plus rentable. Tu perdrais " + Fmt.exact(Math.round(-best.profit())) + " coins."
                    : String.format(java.util.Locale.ROOT, "Pas assez rentable. Il rapporte %s coins, ton minimum est %s ou %.0f %% de la vente.",
                    Fmt.exact(Math.round(best.profit())), Fmt.exact(Math.round(minGain)), cfg.minProfitPct * 100));
        return List.of();
    }

    /** Pourquoi la vente de cet item n'est pas sure, ou "" s'il se vend bien. */
    private String saleIssue(String id) {
        PriceBook.Valuation out = pb.craftSale(id, cfg);
        if (out == null) return "Aucun prix de vente en ce moment.";
        PriceBook.Bz bzo = pb.bz(id);
        if (bzo != null && bzo.highestBid() > 0 && bzo.lowestAsk() <= 0) return "Personne n'en vend au Bazaar. Son prix n'est pas sûr.";
        if (bzo != null && bzo.highestBid() > 0 && bzo.lowestAsk() / bzo.highestBid() - 1 > cfg.maxCraftSpread)
            return String.format(java.util.Locale.ROOT, "Prix pas sûr. Acheteurs et vendeurs ont %.0f %% d'écart (maximum %.0f %%).",
                    (bzo.lowestAsk() / bzo.highestBid() - 1) * 100, cfg.maxCraftSpread * 100);
        if (!out.volumeKnown() && !cfg.allowUnknownAhVolume) return "Le mod n'a pas encore vu assez de ventes de cet item.";
        if (!out.bazaar() && out.volumeKnown() && out.demandPerDay() < cfg.ahMinSalesPerDay)
            return String.format(java.util.Locale.ROOT, "Se vend trop peu à l'AH : %.1f par jour (minimum %.0f).", out.demandPerDay(), cfg.ahMinSalesPerDay);
        return "";
    }

    private static long ceilDiv(long a, long b) { return (a + b - 1) / b; }

    /** Evalue n crafts d'une recette avec l'inventaire donne. null si un prix manque. */
    Advice evaluate(Recipe r, long n, Map<String, Long> inv) {
        PriceBook.Valuation out = pb.craftSale(r.output(), cfg);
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
                opp += useOwned * pb.worth(id, cfg);
                used.put(id, useOwned);
            }
            long miss = total - useOwned;
            if (miss > 0) {
                double c = pb.buyCost(id, miss, cfg);
                if (Double.isNaN(c)) return null;
                purchase += c;
                missing.add(new Missing(id, miss, c / miss));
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
                revenue - opp - purchase, days, out.volumeKnown(), missing, used, out.listPrice(), List.of(), r.forgeSeconds(), r);
    }

    /** Nombre max de crafts qu'on peut ecouler dans maxDaysToSell ; 0 = ne pas conseiller. */
    private long liquidityCap(Recipe r, long alreadyUnits) {
        long cap = marketCap(r);
        if (cap <= 0) return 0;
        cap = Math.max(0, cap - alreadyUnits / Math.max(1, r.outCount()));
        if (r.forge()) {
            cap = Math.min(cap, forgeCap(r));
        }
        return cap;
    }

    private long forgeCap(Recipe r) { return Math.max(1, (long) Math.floor(cfg.forgeSlots * cfg.forgeMaxDays * 86400.0 / r.forgeSeconds())); }

    private long marketCap(Recipe r) {
        PriceBook.Valuation out = pb.craftSale(r.output(), cfg);
        if (out == null) return 0;
        PriceBook.Bz bzo = pb.bz(r.output());
        if (bzo != null && bzo.highestBid() > 0 && (bzo.lowestAsk() <= 0 || bzo.lowestAsk() / bzo.highestBid() - 1 > cfg.maxCraftSpread)) return 0; // prix peu fiable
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
            if (!pb.hasBz(e.getKey())) {   // achete a l'AH : chaque offre de plus coute plus cher, et il n'y en a pas toujours assez
                double sum = have;
                for (double[] o : pb.ahOffers(e.getKey())) { long c = (long) ((sum += o[1]) / e.getValue()); if (c >= 1 && c < cap) cands.add(c); }
            }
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
        long cap = liquidityCap(r, alreadyUnits);
        Advice a = cap < 1 ? null : real(r, cap, inv, 2, Map.of());
        return a != null && a.steps().size() > 1 ? a : null;   // sans etape intermediaire : c'est bestOwned qui s'en charge
    }

    /** Tous les items dont depend bestChain pour cette recette (sortie, ingredients, et leurs ingredients sur 2 niveaux). */
    private Set<String> reach(Recipe r) {
        Set<String> ids = new HashSet<>();
        for (String k : r.ingredients().keySet()) ids.add(Ids.norm(k));
        for (int lvl = 0; lvl < 2; lvl++)
            for (String id : List.copyOf(ids))
                for (Recipe s : simple.getOrDefault(id, List.of())) for (String k : s.ingredients().keySet()) ids.add(Ids.norm(k));
        ids.add(Ids.norm(r.output()));
        return ids;
    }

    /** Fabrication reelle : used = ce qui sort des sacks, made = surplus des etapes, steps = crafts et forges dans l'ordre. */
    private static final class Build {
        Map<String, Long> used = new LinkedHashMap<>(), made = new HashMap<>();
        List<Step> steps = new ArrayList<>();
        double coins;
        Build copy() {
            Build b = new Build();
            b.used.putAll(used); b.made.putAll(made); b.steps.addAll(steps); b.coins = coins;
            return b;
        }
        void set(Build o) { used = o.used; made = o.made; steps = o.steps; coins = o.coins; }
    }

    /** Sort need de id des sacks, en fabriquant ce qui manque. planned = recettes deja conseillees (forges permises), les autres : crafts simples. */
    private boolean take(String id, long need, Map<String, Long> inv, Build b, int depth, Set<String> path, Map<String, List<Recipe>> planned) {
        if (id.equals(Ids.COIN)) { b.coins += need; return true; }
        long m = Math.min(b.made.getOrDefault(id, 0L), need);
        if (m > 0) b.made.merge(id, -m, Long::sum);
        long have = Math.min(Math.max(0, inv.getOrDefault(id, 0L) - b.used.getOrDefault(id, 0L)), need - m);
        if (have > 0) b.used.merge(id, have, Long::sum);
        long rem = need - m - have;
        if (rem <= 0) return true;
        if (depth <= 0 || !path.add(id)) return false;
        List<Recipe> ways = new ArrayList<>(planned.getOrDefault(id, List.of()));
        for (Recipe rr : simple.getOrDefault(id, List.of())) if (!ways.contains(rr)) ways.add(rr);
        for (Recipe rr : ways) {
            long crafts = ceilDiv(rem, rr.outCount());
            if (!possible(rr, crafts, inv, b, depth - 1, planned)) continue;
            Build t = b.copy();
            if (!make(rr, crafts, inv, t, depth - 1, path, planned)) continue;
            t.made.merge(id, crafts * rr.outCount() - rem, Long::sum);   // surplus d'un craft qui donne plusieurs items
            b.set(t);
            path.remove(id);
            return true;
        }
        path.remove(id);
        return false;
    }

    /**
     * Faux si un ingredient manque a coup sur : pas assez en stock, et rien pour le fabriquer. Evite de commencer (et de copier)
     * une fabrication perdue d'avance : c'est le cas de presque toutes les recettes.
     */
    private boolean possible(Recipe r, long n, Map<String, Long> inv, Build b, int depth, Map<String, List<Recipe>> planned) {
        for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
            String id = Ids.norm(e.getKey());
            if (id.equals(Ids.COIN) || depth > 0 && (simple.containsKey(id) || planned.containsKey(id))) continue;
            if (b.made.getOrDefault(id, 0L) + Math.max(0, inv.getOrDefault(id, 0L) - b.used.getOrDefault(id, 0L)) < e.getValue() * n) return false;
        }
        return true;
    }

    /** Fait n crafts de r (ingredients compris) et ajoute l'etape ; false si les sacks ne suffisent pas. */
    private boolean make(Recipe r, long n, Map<String, Long> inv, Build b, int depth, Set<String> path, Map<String, List<Recipe>> planned) {
        Map<String, Long> in = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
            String id = Ids.norm(e.getKey());
            in.merge(id, e.getValue() * n, Long::sum);
            if (!take(id, e.getValue() * n, inv, b, depth, path, planned)) return false;
        }
        String out = Ids.norm(r.output()), kind = r.forge() ? "FORGE" : "CRAFT";
        for (int i = 0; i < b.steps.size(); i++) {   // meme intermediaire pour deux ingredients : une seule etape
            Step s = b.steps.get(i);
            if (!s.item().equals(out) || !s.kind().equals(kind) || !s.inputs().keySet().equals(in.keySet())) continue;
            s.inputs().forEach((k, v) -> in.merge(k, v, Long::sum));
            n += s.crafts();
            b.steps.set(i, new Step(kind, out, n * r.outCount(), 0, 0, n * r.forgeSeconds(), 0, n, r.forgeSeconds(), in));
            return true;
        }
        b.steps.add(new Step(kind, out, n * r.outCount(), 0, 0, n * r.forgeSeconds(), 0, n, r.forgeSeconds(), in));
        return true;
    }

    private static final long MAX_BATCH = 10_000_000;   // evite un debordement quand le volume de vente est inconnu

    /** Le plus grand nombre de crafts (au plus cap) faisable avec inv et RIEN d'autre, chaine comprise ; null si aucun. */
    private Advice real(Recipe r, long cap, Map<String, Long> inv, int depth, Map<String, List<Recipe>> planned) {
        long lo = 0, hi = Math.min(cap, MAX_BATCH);
        Build best = null;
        for (long n = 1; hi > lo; n = lo == 1 && hi > 2 ? hi : (lo + hi + 1) >>> 1) {   // 1, puis le maximum, puis dichotomie
            Build b = new Build();
            if (possible(r, n, inv, b, depth, planned) && make(r, n, inv, b, depth, new HashSet<>(Set.of(Ids.norm(r.output()))), planned)) { lo = n; best = b; } else hi = n - 1;
        }
        PriceBook.Valuation out = pb.craftSale(r.output(), cfg);
        if (best == null || out == null) return null;
        long units = lo * r.outCount();
        double revenue = units * out.netPerUnit(), opp = 0;
        for (Map.Entry<String, Long> u : best.used.entrySet()) {
            opp += u.getValue() * pb.worth(u.getKey(), cfg);
        }
        double days = Double.NaN;
        if (out.volumeKnown()) {
            double perDay = out.demandPerDay() * (out.bazaar() ? cfg.fillShare : cfg.ahFillShare);
            days = perDay <= 0 ? Double.POSITIVE_INFINITY : units / perDay;
        }
        return new Advice(Kind.CRAFT, Ids.norm(r.output()), units, lo, revenue, opp, best.coins, revenue - opp - best.coins,
                days, out.volumeKnown(), List.of(), best.used, out.listPrice(), best.steps, r.forgeSeconds(), r);
    }

    public double minGain() { return minGain; }

    /** 5 000 coins ne montrent rien a un debutant : sans reglage du joueur, le minimum suit la valeur de son stock (1 %). */
    private void fitMinGain(Map<String, Long> inv) {
        if (cfg.minProfitCoins != Config.MIN_PROFIT) return;
        double worth = 0;
        for (Map.Entry<String, Long> e : inv.entrySet()) worth += e.getValue() * Math.max(0, pb.worth(e.getKey(), cfg));
        minGain = Math.max(100, Math.min(Config.MIN_PROFIT, worth / 100));
    }

    boolean passes(Advice a) {
        return a != null && a.profit() >= Math.max(minGain, cfg.minProfitPct * a.revenue());
    }

    /** Conseils complets pour le contenu des sacks : crafts rentables (glouton) puis ventes brutes. */
    public List<Advice> advise(Map<String, Long> sack) {
        Map<String, Long> inv = new HashMap<>();
        sack.forEach((k, v) -> { if (v > 0) inv.merge(Ids.norm(k), v, Long::sum); });
        fitMinGain(inv);
        Picks picks = choose(inv, best(inv));
        List<Advice> out = new ArrayList<>(picks.out());
        Map<String, Long> planned = picks.planned();
        for (Advice a : out) a.usedFromSack().forEach((k, v) -> inv.merge(k, -v, Long::sum));
        // Il manque un ingredient, mais ce qu'on a suffit pour le fabriquer ou le forger : a faire maintenant, pas a farmer.
        Set<Recipe> rest = new LinkedHashSet<>();
        for (Map.Entry<String, Long> e : inv.entrySet()) if (e.getValue() > 0) rest.addAll(byIngredient.getOrDefault(e.getKey(), List.of()));
        rest.removeAll(picks.done());
        List<Advice> ready = new ArrayList<>();
        for (Recipe r : rest) if (passes(bestPlan(r, inv, planned.getOrDefault(Ids.norm(r.output()), 0L)))) {
            Advice a = ready(r, inv, planned);
            if (passes(a)) ready.add(a);
        }
        ready.sort(Comparator.comparingDouble(Advice::profit).reversed());
        for (Advice p : ready) {
            Advice a = ready(p.recipe(), inv, planned);        // les precedents ont pu prendre ses ressources
            if (!passes(a)) continue;
            out.add(a);
            rest.remove(a.recipe());
            planned.merge(a.item(), a.units(), Long::sum);
            a.usedFromSack().forEach((k, v) -> inv.merge(k, -v, Long::sum));
        }
        // Crafts rentables mais incomplets -> onglet Farmer. Tous : c'est l'onglet qui dit lequel choisir pour une meme ressource.
        for (Recipe r : rest) {
            Advice a = bestPlan(r, inv, planned.getOrDefault(Ids.norm(r.output()), 0L));
            if (passes(a) && !a.missing().isEmpty()) out.add(a);
        }
        List<Advice> raw = new ArrayList<>();
        for (Map.Entry<String, Long> e : inv.entrySet()) {
            long q = e.getValue();
            if (q <= 0) continue;
            PriceBook.Valuation v = pb.sell(e.getKey(), cfg);
            if (v == null) {
                raw.add(new Advice(Kind.NO_MARKET, e.getKey(), q, 0, 0, 0, 0, 0, Double.NaN, false, List.of(), Map.of(), 0, List.of(), 0, null));
                continue;
            }
            double days = Double.NaN;
            if (v.volumeKnown()) {
                double share = v.bazaar() ? cfg.fillShare : cfg.ahFillShare;
                double perDay = v.demandPerDay() * share;
                days = perDay <= 0 ? Double.POSITIVE_INFINITY : q / perDay;
            }
            raw.add(new Advice(Kind.SELL_RAW, e.getKey(), q, 0, q * v.netPerUnit(), 0, 0, q * v.netPerUnit(),
                    days, v.volumeKnown(), List.of(), Map.of(), v.listPrice(), List.of(), 0, null));
        }
        raw.sort(Comparator.comparingDouble(Advice::profit).reversed());
        out.addAll(raw);
        return out;
    }

    /** Gain par coin engage. Prendre le plus gros gain d'abord viderait une ressource rare dans un seul craft qui l'utilise mal. */
    private static double perCoin(Advice a) { return a.profit() / Math.max(1, a.opportunity() + a.purchase()); }

    /** Recettes dont tous les ingredients sont en stock ou se fabriquent a partir du stock, sans rien acheter. */
    private Set<Recipe> reachable(Map<String, Long> inv) {
        Set<String> can = new HashSet<>(Set.of(Ids.COIN));
        inv.forEach((k, v) -> { if (v > 0) can.add(k); });
        Set<Recipe> all = new LinkedHashSet<>();
        for (boolean more = true; more; ) {
            more = false;
            for (String id : List.copyOf(can))
                for (Recipe r : byIngredient.getOrDefault(id, List.of()))
                    if (!all.contains(r) && r.ingredients().keySet().stream().allMatch(k -> can.contains(Ids.norm(k)))) { all.add(r); can.add(Ids.norm(r.output())); more = true; }
        }
        return all;
    }

    /**
     * Le partage du stock entre TOUS les crafts qui rapporte le plus, calcule d'un coup (programme lineaire). Exemple : 64 Griffin Feather
     * rapportent bien plus en 16 petits crafts qu'en un gros. Inconnues : crafts de chaque recette, unites vendues, unites prises au stock.
     */
    private List<Advice> best(Map<String, Long> inv) {
        Set<Recipe> all = reachable(inv);
        Map<String, Long> cap = new LinkedHashMap<>();
        for (Recipe r : all) { long n = Math.min(MAX_BATCH, marketCap(r)) * r.outCount(); if (n > 0) cap.putIfAbsent(Ids.norm(r.output()), n); }
        Map<String, Integer> row = new LinkedHashMap<>();
        for (String id : cap.keySet()) row.put(id, row.size());
        for (int size = -1; size != row.size(); ) {   // seulement ce qui sert a un item vendable
            size = row.size();
            for (Recipe r : all) if (row.containsKey(Ids.norm(r.output()))) for (String k : r.ingredients().keySet()) if (!Ids.norm(k).equals(Ids.COIN)) row.putIfAbsent(Ids.norm(k), row.size());
        }
        List<Recipe> rs = all.stream().filter(r -> row.containsKey(Ids.norm(r.output()))).toList();
        List<Recipe> forges = rs.stream().filter(Recipe::forge).toList();
        List<String> sold = List.copyOf(cap.keySet()), owned = row.keySet().stream().filter(k -> inv.getOrDefault(k, 0L) > 0).toList();
        int n = rs.size() + sold.size() + owned.size(), m = row.size();
        double[][] a = new double[m + sold.size() + owned.size() + forges.size()][n];
        double[] b = new double[a.length], c = new double[n];
        int x = 0;
        for (Recipe r : rs) {
            for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
                String k = Ids.norm(e.getKey());
                if (k.equals(Ids.COIN)) c[x] -= e.getValue(); else a[row.get(k)][x] += e.getValue();
            }
            a[row.get(Ids.norm(r.output()))][x] -= r.outCount();
            if (r.forge()) { a[m][x] = 1; b[m++] = forgeCap(r); }
            x++;
        }
        for (String k : sold) { a[row.get(k)][x] = a[m][x] = 1; b[m++] = cap.get(k); c[x++] = pb.craftSale(k, cfg).netPerUnit(); }
        for (String k : owned) { a[row.get(k)][x] = -1; a[m][x] = 1; b[m++] = inv.get(k); c[x++] = -pb.worth(k, cfg); }
        double[] sol = Simplex.solve(a, b, c);
        if (sol == null) return List.of();
        Map<String, List<Recipe>> used = new HashMap<>();
        for (int i = 0; i < rs.size(); i++) if (sol[i] > 0.5) used.computeIfAbsent(Ids.norm(rs.get(i).output()), k -> new ArrayList<>()).add(rs.get(i));
        // nombres entiers, en partant uniquement du stock
        Map<String, Long> left = new HashMap<>(inv);
        List<Advice> out = new ArrayList<>();
        for (int i = 0; i < sold.size(); i++) {
            List<Recipe> ways = used.getOrDefault(sold.get(i), List.of());
            if (ways.isEmpty()) continue;
            Recipe r = ways.get(0);
            long units = (long) (sol[rs.size() + i] + 1e-3);
            Advice p = units < r.outCount() ? null : withinForge(r, units / r.outCount(), left, used);
            if (!passes(p)) continue;
            out.add(p);
            p.usedFromSack().forEach((k, v) -> left.merge(k, -v, Long::sum));
        }
        return out;
    }

    /** Crafts retenus : les conseils, les unites prevues par item et les recettes deja prises. */
    private record Picks(List<Advice> out, Map<String, Long> planned, Set<Recipe> done) {}

    /** Complete first avec ce que le reste du stock permet encore, le meilleur gain par coin engage d'abord. */
    private Picks choose(Map<String, Long> stock, List<Advice> first) {
        Map<String, Long> inv = new HashMap<>(stock);
        List<Advice> out = new ArrayList<>();
        Map<String, Long> virt = new HashMap<>(); // items qu'on n'a pas encore mais qu'un craft precedent produit
        Set<Recipe> done = new HashSet<>();        // une recette n'apparait qu'UNE fois : le reste part en vente brute
        Map<String, Long> planned = new HashMap<>(); // unites deja prevues par sortie (le marche n'absorbe pas plus)
        for (Advice a : first) {
            done.add(a.recipe());
            planned.merge(a.item(), a.units(), Long::sum);
            a.usedFromSack().forEach((k, v) -> inv.merge(k, -v, Long::sum));
        }
        Map<String, Long> left = new HashMap<>(inv);
        // chaines rentables au 1er tour : les seules re-testees ensuite (les sacks ne font que diminuer), et seulement si un de leurs ingredients a bouge
        Map<Recipe, Advice> chains = new HashMap<>();
        Map<Recipe, Set<String>> chainIds = new HashMap<>();
        // Tout ce qu'on peut crafter MAINTENANT avec ce qu'on a (chaines comprises) -> onglet Fabriquer.
        for (int round = 0; round < 80; round++) {
            Set<Recipe> pool = new LinkedHashSet<>();
            for (Map.Entry<String, Long> e : inv.entrySet())
                if (e.getValue() > 0) pool.addAll(byIngredient.getOrDefault(e.getKey(), List.of()));
            // + recettes dont un ingredient se crafte a partir de ce qu'on a (2 niveaux, comme bestChain)
            for (int lvl = 0; lvl < 2; lvl++)
                for (Recipe r : new ArrayList<>(pool)) if (!r.forge()) pool.addAll(byIngredient.getOrDefault(Ids.norm(r.output()), List.of()));
            Advice best = null;
            Recipe bestR = null;
            for (Recipe r : pool) {
                if (done.contains(r)) continue;
                long already = planned.getOrDefault(Ids.norm(r.output()), 0L);
                Advice a = bestOwned(r, inv, already);
                if (passes(a) && (best == null || perCoin(a) > perCoin(best))) { best = a; bestR = r; }
                if (round == 0 || chainIds.containsKey(r)) {   // meme recette, en craftant d'abord ses ingredients avec ce qu'on a
                    Advice ch = chains.containsKey(r) ? chains.get(r) : bestChain(r, inv, already);
                    if (round == 0 && passes(ch)) chainIds.put(r, reach(r));
                    if (chainIds.containsKey(r)) chains.put(r, ch);
                    if (passes(ch) && (best == null || perCoin(ch) > perCoin(best))) { best = ch; bestR = r; }
                }
            }
            if (best == null) break;
            done.add(bestR);
            planned.merge(Ids.norm(bestR.output()), best.units(), Long::sum);
            out.add(best);
            Set<String> moved = new HashSet<>(best.usedFromSack().keySet());
            moved.add(best.item());
            chains.keySet().removeIf(r -> !Collections.disjoint(chainIds.get(r), moved));
            for (Map.Entry<String, Long> u : best.usedFromSack().entrySet()) {   // d'abord ce qu'on a vraiment, ensuite ce qu'un craft precedent produit
                long real = inv.getOrDefault(u.getKey(), 0L) - virt.getOrDefault(u.getKey(), 0L);
                if (u.getValue() > real) virt.merge(u.getKey(), real - u.getValue(), Long::sum);
                inv.merge(u.getKey(), -u.getValue(), Long::sum);
            }
            inv.merge(best.item(), best.units(), Long::sum);   // le produit peut servir a un craft suivant
            virt.merge(best.item(), best.units(), Long::sum);
        }
        // les choix sont faits : chaque conseil est recalcule en partant UNIQUEMENT des sacks
        out = onlyReal(out, left, virt);
        out.addAll(first);
        out.sort(Comparator.comparingDouble(Advice::profit).reversed());
        return new Picks(out, planned, done);
    }

    /** Craft faisable avec ce qu'on a en fabriquant ou forgeant tout ce qui manque, dans la limite des jours de forge ; null sinon. */
    private Advice ready(Recipe r, Map<String, Long> inv, Map<String, Long> planned) {
        long cap = liquidityCap(r, planned.getOrDefault(Ids.norm(r.output()), 0L));
        return cap < 1 ? null : withinForge(r, cap, inv, byOutput);
    }

    private Advice withinForge(Recipe r, long cap, Map<String, Long> inv, Map<String, List<Recipe>> ways) {
        Advice a = real(r, cap, inv, MAX_DEPTH, ways);
        double most = cfg.forgeMaxDays * 86400;
        if (a == null || a.batches() < 2 || a.forgeElapsed(cfg.forgeSlots) <= most) return a;
        return real(r, Math.max(1, (long) (a.batches() * most / a.forgeElapsed(cfg.forgeSlots))), inv, MAX_DEPTH, ways);
    }

    /**
     * Les conseils du tour glouton peuvent compter sur le produit d'un conseil precedent (Refined Umber, puis Umber Plate).
     * Ici chaque produit n'est garde que pour ce qui n'est PAS reconsomme, et sa fiche contient toute la chaine depuis les sacks.
     */
    private List<Advice> onlyReal(List<Advice> picks, Map<String, Long> sack, Map<String, Long> unsold) {
        Map<String, List<Recipe>> planned = new HashMap<>();
        for (Advice a : picks) planned.computeIfAbsent(a.item(), k -> new ArrayList<>()).add(a.recipe());
        Map<String, Long> left = new HashMap<>();
        sack.forEach((k, v) -> { if (v > 0) left.merge(Ids.norm(k), v, Long::sum); });
        List<Advice> out = new ArrayList<>();
        for (Advice p : picks) {
            long keep = Math.min(p.units(), unsold.getOrDefault(p.item(), 0L));
            unsold.merge(p.item(), -keep, Long::sum);
            Advice a = keep < p.recipe().outCount() ? null : real(p.recipe(), keep / p.recipe().outCount(), left, 8, planned);
            if (!passes(a)) continue;
            out.add(a);
            a.usedFromSack().forEach((k, v) -> left.merge(k, -v, Long::sum));
        }
        out.sort(Comparator.comparingDouble(Advice::profit).reversed());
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

    /** inputs : ce que l'etape consomme (CRAFT, FORGE). kind : HAVE (tu l'as), BUY (acheter ou farmer), FARM (pas de prix de marche : a farmer), CRAFT, FORGE, COINS. */
    public record Step(String kind, String item, long qty, double unitCost, double totalCost, long seconds, int depth, long crafts, int perSeconds, Map<String, Long> inputs) {}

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
    public Plan plan(Advice a, Map<String, Long> sack) { return plan(a, sack, null); }

    /** via = item que le joueur veut utiliser : une piece qui se fabrique avec lui est toujours fabriquee, jamais achetee. null = au moins cher. */
    public Plan plan(Advice a, Map<String, Long> sack, String via) {
        Map<String, Long> inv = new HashMap<>();
        sack.forEach((k, v) -> { if (v > 0) inv.merge(Ids.norm(k), v, Long::sum); });
        List<Step> steps = new ArrayList<>();
        Acc acc = new Acc();
        Recipe r = a.recipe();
        if (r == null) return new Plan(steps, 0, 0, 0, false);
        for (Map.Entry<String, Integer> e : r.ingredients().entrySet())
            acquire(Ids.norm(e.getKey()), (long) e.getValue() * a.batches(), inv, 0, new ArrayDeque<>(), steps, acc, via);
        long secs = r.forge() ? (long) r.forgeSeconds() * a.batches() : 0;
        steps.add(new Step(r.forge() ? "FORGE" : "CRAFT", Ids.norm(r.output()), a.units(), 0, 0, secs, 0, a.batches(), r.forgeSeconds(), inputs(r, a.batches())));
        acc.crafts++;
        acc.forge += secs;
        return new Plan(steps, acc.cost, acc.crafts, acc.forge, acc.unpriced);
    }

    private static Map<String, Long> inputs(Recipe r, long n) {
        Map<String, Long> in = new LinkedHashMap<>();
        for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) in.merge(Ids.norm(e.getKey()), e.getValue() * n, Long::sum);
        return in;
    }

    private void acquire(String item, long need, Map<String, Long> inv, int depth, Deque<String> path, List<Step> out, Acc acc, String via) {
        if (need <= 0) return;
        if (item.equals(Ids.COIN)) { out.add(new Step("COINS", item, need, 1, need, 0, depth, 0, 0, Map.of())); acc.cost += need; return; }
        long have = Math.min(inv.getOrDefault(item, 0L), need);
        if (have > 0) { inv.merge(item, -have, Long::sum); out.add(new Step("HAVE", item, have, 0, 0, 0, depth, 0, 0, Map.of())); }
        long rem = need - have;
        if (rem <= 0) return;
        String bought = "$" + item;   // deja achete par une etape d'avant : les offres les moins cheres de l'AH sont parties
        long before = inv.getOrDefault(bought, 0L);
        double buy = item.equals(via) ? viaCost(item, before + rem) : pb.buyCost(item, before + rem, cfg);
        if (before > 0) buy -= item.equals(via) ? viaCost(item, before) : pb.buyCost(item, before, cfg);
        // route "crafter l'intermediaire" : on la compare a l'achat
        Recipe bestR = null; List<Step> bestSteps = null; Map<String, Long> bestInv = null; Acc bestAcc = null;
        boolean bestVia = false;
        if (depth < MAX_DEPTH && out.size() < MAX_STEPS && !path.contains(item) && !item.equals(via)) {
            path.push(item);
            for (Recipe rr : byOutput.getOrDefault(item, List.of())) {
                long crafts = ceilDiv(rem, rr.outCount());
                Map<String, Long> inv2 = new HashMap<>(inv);
                List<Step> sub = new ArrayList<>();
                Acc sa = new Acc();
                for (Map.Entry<String, Integer> e : rr.ingredients().entrySet())
                    acquire(Ids.norm(e.getKey()), (long) e.getValue() * crafts, inv2, depth + 1, path, sub, sa, via);
                boolean uses = via != null && sub.stream().anyMatch(s -> s.item().equals(via));
                if (sa.unpriced && !uses) continue;
                if (bestR == null || uses && !bestVia || uses == bestVia && (bestAcc.unpriced && !sa.unpriced || bestAcc.unpriced == sa.unpriced && sa.cost < bestAcc.cost)) { bestVia = uses; bestR = rr; bestSteps = sub; bestInv = inv2; bestAcc = sa; }
            }
            path.pop();
        }
        boolean craftWins = bestR != null && (bestVia || Double.isNaN(buy) || bestAcc.cost < buy * 0.97);
        if (craftWins) {
            inv.clear(); inv.putAll(bestInv);
            out.addAll(bestSteps);
            long crafts = ceilDiv(rem, bestR.outCount());
            long secs = bestR.forge() ? (long) bestR.forgeSeconds() * crafts : 0;
            out.add(new Step(bestR.forge() ? "FORGE" : "CRAFT", item, crafts * bestR.outCount(), 0, 0, secs, depth, crafts, bestR.forgeSeconds(), inputs(bestR, crafts)));
            acc.cost += bestAcc.cost; acc.crafts += bestAcc.crafts + 1; acc.forge += bestAcc.forge + secs; acc.unpriced |= bestAcc.unpriced;
            return;
        }
        if (!Double.isNaN(buy)) {
            inv.merge(bought, rem, Long::sum);
            out.add(new Step("BUY", item, rem, buy / rem, buy, 0, depth, 0, 0, Map.of()));
            acc.cost += buy;
        } else {
            out.add(new Step("FARM", item, rem, 0, 0, 0, depth, 0, 0, Map.of()));
            acc.unpriced = true;
        }
    }

    /** Ce que valent qty unites d'un item que le joueur farme : au moins ce qu'il toucherait en les vendant. NaN = aucun prix. */
    private double viaCost(String item, long qty) {
        double buy = pb.buyCost(item, qty, cfg), sell = qty * pb.worth(item, cfg), c = Double.isNaN(buy) ? sell : Math.max(buy, sell);
        return c > 0 ? c : Double.NaN;
    }

    /** Items qui servent dans au moins une recette. */
    public Set<String> ingredients() { Set<String> s = new HashSet<>(byIngredient.keySet()); s.remove(Ids.COIN); return s; }

    /** Tout ce qu'on peut chercher : ce qui se fabrique et ce qui sert a fabriquer. */
    public Set<String> items() { Set<String> s = ingredients(); s.addAll(byOutput.keySet()); return s; }

    /** Matiere premiere : elle sert a fabriquer, et elle ne s'obtient pas par un craft, sauf en ouvrant un bloc (1 -> 9). */
    public boolean raw(String id) {
        return hasUses(id) && byOutput.getOrDefault(id, List.of()).stream().allMatch(r -> r.ingredients().size() == 1 && r.outCount() > r.ingredients().values().iterator().next());
    }

    public boolean hasUses(String id) { return !id.equals(Ids.COIN) && byIngredient.containsKey(id); }

    /** Une recette ou l'item sert, directement ou par une piece fabriquee avec lui ; a = un seul craft ; issue = pourquoi sa vente n'est pas sure, ou "". */
    public record Use(Advice a, Plan plan, String issue) {}

    /** Tout ce qu'on peut fabriquer avec un item, pieces intermediaires comprises. Une seule recette par resultat : la moins chere. */
    public List<Use> uses(String rawId) {
        String id = Ids.norm(rawId);
        Set<Recipe> all = new LinkedHashSet<>();
        Set<String> seen = new HashSet<>(List.of(id, Ids.COIN));
        List<String> level = List.of(id);
        for (int d = 0; d <= MAX_DEPTH && !level.isEmpty(); d++) {
            List<String> next = new ArrayList<>();
            for (String k : level) for (Recipe r : byIngredient.getOrDefault(k, List.of())) { all.add(r); if (seen.add(Ids.norm(r.output()))) next.add(Ids.norm(r.output())); }
            level = next;
        }
        Map<String, Use> best = new LinkedHashMap<>();
        for (Recipe r : all) {
            String out = Ids.norm(r.output());
            if (out.equals(id)) continue;
            Advice a = one(r);
            Plan p = plan(a, Map.of(), id);
            if (p.steps().stream().noneMatch(s -> s.item().equals(id))) continue;
            keepCheapest(best, r, p);
        }
        return List.copyOf(best.values());
    }

    /** Le craft de chaque item demande, meme sans rien avoir et meme a perte. Une seule recette par resultat : la moins chere. */
    public List<Use> crafts(java.util.function.Predicate<String> wanted) {
        Map<String, Use> best = new LinkedHashMap<>();
        byOutput.forEach((out, rs) -> { if (wanted.test(out)) for (Recipe r : rs) keepCheapest(best, r, plan(one(r), Map.of())); });
        return List.copyOf(best.values());
    }

    private void keepCheapest(Map<String, Use> best, Recipe r, Plan p) {
        String out = Ids.norm(r.output());
        Use old = best.get(out);
        if (old == null || old.plan().unpriced() && !p.unpriced() || old.plan().unpriced() == p.unpriced() && p.acquireCost() / r.outCount() < old.plan().acquireCost() / old.a().units())
            best.put(out, use(r, p));
    }

    private Use use(Recipe r, Plan p) {
        String issue = saleIssue(Ids.norm(r.output()));
        return new Use(one(r), p, issue.isEmpty() && marketCap(r) < 1 ? "Trop long à vendre pour le conseiller." : issue);
    }

    /** Le craft que le joueur suit : meme resultat, memes ingredients. null si la recette n'existe plus. */
    public Use use(Track t) {
        Recipe r = recipe(t);
        return r == null ? null : use(r, null);
    }

    private Recipe recipe(Track t) {
        if (t.steps.isEmpty()) return null;
        Track.Step s = t.steps.get(t.steps.size() - 1);
        return byOutput.getOrDefault(s.item, List.of()).stream().filter(r -> inputs(r, 1).keySet().equals(s.inputs.keySet())).findFirst().orElse(null);
    }

    /** Le craft suivi, avec ce que le joueur a maintenant ; null s'il manque quelque chose ou si son prix est inconnu. */
    public Advice ready(Track t, Map<String, Long> sack) {
        Recipe r = recipe(t);
        return r == null ? null : real(r, t.steps.get(t.steps.size() - 1).crafts, sack, MAX_DEPTH, byOutput);
    }

    /** Un craft de r, tout compris a acheter ; prix de vente 0 si l'item n'a pas de prix. */
    private Advice one(Recipe r) {
        PriceBook.Valuation v = pb.craftSale(r.output(), cfg);
        double perDay = v == null || !v.volumeKnown() ? Double.NaN : v.demandPerDay() * (v.bazaar() ? cfg.fillShare : cfg.ahFillShare);
        return new Advice(Kind.CRAFT, Ids.norm(r.output()), r.outCount(), 1, v == null ? 0 : v.netPerUnit() * r.outCount(), 0, 0, 0,
                Double.isNaN(perDay) ? Double.NaN : perDay <= 0 ? Double.POSITIVE_INFINITY : r.outCount() / perDay, v != null && v.volumeKnown(), List.of(), Map.of(),
                v == null ? 0 : v.listPrice(), List.of(), r.forgeSeconds(), r);
    }

    /** Plus grand nombre de crafts que le marche absorbe dans le delai choisi, 1 au moins. */
    public long sellable(Recipe r) { return Math.max(1, Math.min(MAX_BATCH, liquidityCap(r, 0))); }

    /** Crafts rentables et faisables maintenant, mais pas retenus : leurs ressources rapportent plus ailleurs. Chacun suppose tout le stock libre. */
    public List<Advice> others(Map<String, Long> sack, List<Advice> chosen) {
        Map<String, Long> inv = new HashMap<>();
        sack.forEach((k, v) -> { if (v > 0) inv.merge(Ids.norm(k), v, Long::sum); });
        Set<String> done = new HashSet<>();
        for (Advice a : chosen) if (a.kind() == Kind.CRAFT && a.missing().isEmpty()) done.add(a.item());
        Map<String, Advice> best = new HashMap<>();
        for (Recipe r : reachable(inv)) {
            if (done.contains(Ids.norm(r.output()))) continue;
            Advice a = ready(r, inv, Map.of());
            if (passes(a)) best.merge(a.item(), a, (x, y) -> x.profit() >= y.profit() ? x : y);
        }
        return best.values().stream().sorted(Comparator.comparingDouble(Advice::profit).reversed()).toList();
    }

    /** Crafts rentables mais incomplets : il manque des ingredients a acheter. */
    public static List<Advice> onlyMissing(List<Advice> all) {
        List<Advice> r = new ArrayList<>();
        for (Advice a : all) if (a.kind() == Kind.CRAFT && !a.missing().isEmpty()) r.add(a);
        return r;
    }
}
