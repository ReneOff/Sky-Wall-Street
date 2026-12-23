package com.skyflip.core;

import java.util.*;

/**
 * Retire les recettes impossibles : celles qui s'utilisent elles-memes, et les allers-retours qui creeraient des items a partir de rien.
 * Un decraft exact (1 bloc -> 9 lingots, 9 lingots -> 1 bloc) est un vrai craft du jeu : on le garde.
 * Verifie sur la base NEU du 22/12/2026, comparee recette par recette a une seconde base (SkyblockRepo, tiree du wiki officiel).
 */
public final class RecipeFilter {
    private RecipeFilter() {}

    public record Result(List<Recipe> kept, List<String> removed) {}

    /** applied=false : la validation n'a pas ete appliquee (liste officielle absente ou suspecte). */
    public record Validation(List<Recipe> kept, List<String> removed, boolean applied, String reason) {}

    /**
     * Retire les recettes dont l'item final ou un ingredient n'existe pas dans la liste d'items connus
     * (liste officielle Hypixel + IDs du Bazaar) : recettes de la base NEU devenues obsoletes.
     * Garde-fou : si plus de 15 % des recettes tombent, la liste connue est jugee suspecte et rien n'est retire.
     */
    public static Validation validate(List<Recipe> in, Set<String> known) {
        if (known == null || known.size() < 1000)
            return new Validation(in, List.of(), false, "liste officielle indisponible");
        List<Recipe> kept = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        for (Recipe r : in) {
            String bad = null;
            if (!known.contains(Ids.norm(r.output()))) bad = r.output();
            else for (String ing : r.ingredients().keySet())
                if (!known.contains(Ids.norm(ing)) && !Ids.norm(ing).equals(Ids.COIN)) { bad = ing; break; }
            if (bad == null) kept.add(r); else removed.add(Ids.norm(r.output()) + " : \"" + bad + "\" n'existe plus");
        }
        if (!in.isEmpty() && removed.size() > 0.15 * in.size())
            return new Validation(in, List.of(), false, removed.size() + " recettes sur " + in.size() + " a retirer : liste suspecte, ignoree");
        return new Validation(kept, removed, true, "");
    }

    public static Result filter(List<Recipe> in) {
        Map<String, List<Recipe>> byOut = new HashMap<>();
        for (Recipe r : in) byOut.computeIfAbsent(Ids.norm(r.output()), k -> new ArrayList<>()).add(r);
        List<Recipe> kept = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        for (Recipe r : in) {
            String out = Ids.norm(r.output());
            int consumed = 0;
            boolean self = false;
            boolean free = false;
            for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
                consumed += e.getValue();
                String ing = Ids.norm(e.getKey());
                if (ing.equals(out)) self = true;
                for (Recipe s : byOut.getOrDefault(ing, List.of()))
                    for (Map.Entry<String, Integer> b : s.ingredients().entrySet())   // l'aller-retour rend plus que ce qu'on y met
                        if (s != r && Ids.norm(b.getKey()).equals(out) && (double) r.outCount() * s.outCount() > (double) e.getValue() * b.getValue()) free = true;
            }
            if (r.ingredients().isEmpty()) removed.add(out + " : sans ingredient");
            else if (self) removed.add(out + " : s'utilise lui-meme");
            else if (free && r.outCount() >= consumed) removed.add(out + " : aller-retour impossible (" + consumed + " -> " + r.outCount() + ")");
            else kept.add(r);
        }
        return new Result(kept, removed);
    }
}
