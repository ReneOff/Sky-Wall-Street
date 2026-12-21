package com.skyflip.core;

import java.util.Locale;
import java.util.regex.Pattern;

public final class Ids {
    private static final Pattern COLOR = Pattern.compile("(?i)\u00a7[0-9A-FK-OR]");

    /** Pseudo-ingredient des recettes de forge : des coins (quantite = nombre de coins). */
    public static final String COIN = "SKYBLOCK_COIN";

    private Ids() {}

    /** Normalise un ID SkyBlock (INK_SACK:3 et INK_SACK-3 deviennent identiques). */
    public static String norm(String id) {
        return id == null ? "" : id.trim().toUpperCase(Locale.ROOT).replace(':', '-');
    }

    public static String stripColor(String s) {
        return s == null ? "" : COLOR.matcher(s).replaceAll("");
    }

    /**
     * Cle de recherche pour un nom affiche (sans couleurs, minuscules, espaces simples). Le symbole du debut (gemmes, runes...)
     * est ignore : il change selon le resource pack, donc il n'est pas forcement le meme dans le jeu, NEU et l'API.
     */
    public static String nameKey(String displayName) {
        return stripColor(displayName).trim().replaceFirst("^[^\\x20-\\x7E\\p{L}]+\\s*", "").toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }
}
