package com.skyflip.core;

import java.util.*;

/**
 * Retire les recettes qui ne sont pas de vrais crafts : decrafts (bloc -> lingots, qui ont une recette inverse),
 * recettes circulaires, recettes qui s'utilisent elles-memes.
 * Verifie sur la base NEU du 18/12/2026 (2884 recettes brutes, crafts "recipe" + "recipes" + forge).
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
            boolean mutual = false;
            for (Map.Entry<String, Integer> e : r.ingredients().entrySet()) {
                consumed += e.getValue();
                String ing = Ids.norm(e.getKey());
                if (ing.equals(out)) self = true;
                for (Recipe s : byOut.getOrDefault(ing, List.of()))
                    if (s != r && s.ingredients().keySet().stream().anyMatch(k -> Ids.norm(k).equals(out))) mutual = true;
            }
            if (r.ingredients().isEmpty()) removed.add(out + " : sans ingredient");
            else if (self) removed.add(out + " : s'utilise lui-meme");
            // decraft = l'inverse d'un compactage (bloc -> 9 lingots) : sortie >= entree ET une recette refait l'ingredient a partir de la sortie.
            // Sans recette inverse, c'est un vrai craft qui donne beaucoup (appats x16/x32, Amalgamated Crimsonite x40...) : on le garde.
            else if (mutual && r.outCount() >= consumed) removed.add(out + " : decraft / recette circulaire (" + consumed + " -> " + r.outCount() + ")");
            else kept.add(r);
        }
        return new Result(kept, removed);
    }
}
