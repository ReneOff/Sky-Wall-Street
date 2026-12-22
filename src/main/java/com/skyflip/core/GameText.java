package com.skyflip.core;

import java.util.regex.Pattern;

/** Combat de boss ou donjon en cours, d'apres le tableau a droite de l'ecran. */
public final class GameText {
    private GameText() {}

    private static final Pattern FIGHT = Pattern.compile(".*(The Catacombs \\(|Kuudra's Hollow|Slay the boss!|(Dragon|Protector) HP).*");

    /** Ligne du tableau de score visible seulement dans un donjon, Kuudra ou contre un boss. */
    public static boolean fight(String line) { return FIGHT.matcher(Ids.stripColor(line)).matches(); }
}
