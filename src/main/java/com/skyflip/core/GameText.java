package com.skyflip.core;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Textes d'Hypixel lus par le mod : ventes finies (chat), temps de forge (menu The Forge), combat de boss (tableau a droite). */
public final class GameText {
    private GameText() {}

    // le message doit COMMENCER par [Bazaar] ou [Auction] : un joueur qui l'ecrit a toujours son nom devant
    private static final Pattern BZ = Pattern.compile("\\[Bazaar] Your (Sell Offer|Buy Order) for ([\\d,]+)x (.+?) was filled!.*"),
            AH = Pattern.compile("\\[Auction] .+? bought (.+) for ([\\d,]+) coins.*"),
            FORGE = Pattern.compile("Time Remaining: ((?:\\d+[dhms] ?)+)"), PART = Pattern.compile("(\\d+)([dhms])"),
            FIGHT = Pattern.compile(".*(The Catacombs \\(|Kuudra's Hollow|Slay the boss!|(Dragon|Protector) HP).*");

    /** Fin d'une attente : kind = bz, ah ou forge. */
    public record Done(String kind, String title, String body) {}

    /** Ordre du Bazaar rempli ou item vendu a l'AH, sinon null. L'acheteur n'est pas garde. */
    public static Done sale(String chat) {
        String t = Ids.stripColor(chat).trim();
        Matcher m = BZ.matcher(t);
        if (m.matches()) return new Done("bz", m.group(1).startsWith("Sell") ? "Vente Bazaar terminée" : "Achat Bazaar terminé", m.group(2).replace(',', ' ') + " x " + m.group(3));
        m = AH.matcher(t);
        return m.matches() ? new Done("ah", "Vendu à l'Auction House", m.group(1) + " pour " + m.group(2).replace(',', ' ') + " coins") : null;
    }

    /** "Time Remaining: 3h 20m" -> duree en ms, -1 si ce n'est pas cette ligne. Sans les secondes, on arrondit a la minute d'apres : jamais trop tot. */
    public static long forgeMs(String line) {
        Matcher m = FORGE.matcher(Ids.stripColor(line).trim());
        if (!m.matches()) return -1;
        long sec = m.group(1).contains("s") ? 0 : 59;
        for (Matcher p = PART.matcher(m.group(1)); p.find(); )
            sec += Long.parseLong(p.group(1)) * switch (p.group(2)) { case "d" -> 86_400; case "h" -> 3600; case "m" -> 60; default -> 1; };
        return sec * 1000;
    }

    /** Ligne du tableau de score visible seulement dans un donjon, Kuudra ou contre un boss. */
    public static boolean fight(String line) { return FIGHT.matcher(Ids.stripColor(line)).matches(); }
}
