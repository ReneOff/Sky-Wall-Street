package com.skyflip.core;

import java.util.Map;

/**
 * Recette de craft ou de forge : output (xoutCount) a partir d'ingredients (id -> quantite par craft).
 * note = prerequis ("Requires: ..."). forgeSeconds > 0 = recette de la Forge (duree de base, par item).
 */
public record Recipe(String output, int outCount, Map<String, Integer> ingredients, String note, int forgeSeconds) {
    public Recipe(String output, int outCount, Map<String, Integer> ingredients) {
        this(output, outCount, ingredients, "", 0);
    }

    public Recipe(String output, int outCount, Map<String, Integer> ingredients, String note) {
        this(output, outCount, ingredients, note, 0);
    }

    public boolean forge() { return forgeSeconds > 0; }

    /** Le moteur range les recettes dans des ensembles des milliers de fois : inutile de relire tous les ingredients a chaque fois. */
    @Override public int hashCode() { return output.hashCode(); }
}
