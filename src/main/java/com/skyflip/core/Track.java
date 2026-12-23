package com.skyflip.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.ToLongFunction;

/**
 * Suivi d'un craft a l'ecran, etape par etape : d'abord reunir les ressources, puis chaque craft ou forge dans l'ordre.
 * Les etapes sont figees quand le joueur epingle ; elles avancent seules en regardant son stock. Une etape finie le reste :
 * pendant une forge, les ingredients ne sont plus nulle part et le resultat pas encore la.
 */
public final class Track {
    public static final class Step {
        /** GET = a reunir, CRAFT, FORGE. */
        public String kind = "", item = "";
        public long qty, crafts, base, made;
        public int seconds;
        public Map<String, Long> inputs = new LinkedHashMap<>();
        public boolean done;
        public boolean get() { return kind.equals("GET"); }
    }

    public List<Step> steps = new ArrayList<>();
    /** Il manquait quelque chose au depart : reunir les ressources est alors la premiere etape. */
    public boolean gather;
    /** Item que le joueur voulait utiliser (« Crafts avec Mithril »), "" sinon : ses pieces se fabriquent avec lui. */
    public String via = "";
    /** Suivi sans fenetre a l'ecran. */
    public boolean hidden;
    /** Quand tout a ete fini (ms), 0 sinon. */
    public long finishedAt;

    public static Track of(List<Advisor.Step> plan, ToLongFunction<String> stock) {
        Map<String, Step> make = new LinkedHashMap<>();
        for (Advisor.Step s : plan) {
            if (!s.kind().equals("CRAFT") && !s.kind().equals("FORGE")) continue;
            Step t = make.computeIfAbsent(s.item(), k -> new Step());   // meme piece pour deux ingredients : une seule etape
            t.kind = s.kind(); t.item = s.item(); t.qty += s.qty(); t.crafts += s.crafts(); t.seconds = s.perSeconds();
            s.inputs().forEach((k, v) -> t.inputs.merge(k, v, Long::sum));
        }
        Track r = new Track();
        Map<String, Step> get = new LinkedHashMap<>();
        for (Step s : make.values()) for (Map.Entry<String, Long> e : s.inputs.entrySet()) {
            if (make.containsKey(e.getKey()) || e.getKey().equals(Ids.COIN)) continue;
            Step t = get.computeIfAbsent(e.getKey(), k -> new Step());
            t.kind = "GET"; t.item = e.getKey(); t.qty += e.getValue();
        }
        r.steps.addAll(get.values());
        r.steps.addAll(make.values());
        for (Step s : r.steps) {
            s.base = stock.applyAsLong(s.item);
            if (s.get() && s.base < s.qty) r.gather = true;
        }
        return r;
    }

    private Step last() { return steps.get(steps.size() - 1); }

    /** Etapes de fabrication, sans la collecte. */
    public List<Step> crafts() { return steps.stream().filter(s -> !s.get()).toList(); }

    /** Ressources a reunir. */
    public List<Step> gets() { return steps.stream().filter(Step::get).toList(); }

    /** Quantite de s encore utile : ce que demandent les etapes suivantes, moins ce qu'elles ont deja consomme. */
    public long need(Step s) {
        if (s == last()) return s.qty;
        double n = 0;
        for (Step p : steps) if (!p.done && p.inputs.containsKey(s.item)) n += p.inputs.get(s.item) * (1 - Math.min(1, p.made / (double) Math.max(1, p.qty)));
        return (long) Math.ceil(n - 1e-6);
    }

    public long have(Step s, ToLongFunction<String> stock) { return s.done ? need(s) : Math.min(need(s), s == last() ? s.made : stock.applyAsLong(s.item)); }

    /** Regarde le stock ; vrai si une etape vient de se finir ou d'avancer. */
    public boolean update(ToLongFunction<String> stock, long now) {
        if (steps.isEmpty() || finishedAt > 0) return false;
        boolean change = false;
        for (int i = steps.size() - 1; i >= 0; i--) {               // de la fin vers le debut : une piece deja utilisee n'est plus a faire
            Step s = steps.get(i);
            if (s.done) continue;
            long q = stock.applyAsLong(s.item);
            if (!s.get() && q - s.base > s.made) { s.made = Math.min(s.qty, q - s.base); change = true; }
            if (s == last() ? s.made >= s.qty : q >= need(s)) { s.done = true; change = true; }
        }
        if (last().done) finishedAt = now;
        return change;
    }

    /** Etapes affichees en ce moment : tout ce qui reste a reunir, sinon le prochain craft. */
    public List<Step> current() {
        List<Step> out = new ArrayList<>();
        for (Step s : steps) if (!s.done) { if (s.get()) out.add(s); else { if (out.isEmpty()) out.add(s); break; } }
        return out;
    }

    /** Premiere etape apres celles de current(), ou null. */
    public Step next() {
        List<Step> cur = current();
        for (Step s : steps) if (!s.done && !s.get() && !cur.contains(s)) return s;
        return null;
    }

    /** Reunir ce qui manque compte pour une etape, puis une par craft. */
    public int stages() { return (gather ? 1 : 0) + crafts().size(); }

    /** Numero de l'etape en cours, a partir de 1. */
    public int stage() {
        List<Step> cur = current();
        if (cur.isEmpty()) return stages();
        return cur.get(0).get() ? 1 : (gather ? 1 : 0) + crafts().indexOf(cur.get(0)) + 1;
    }
}
