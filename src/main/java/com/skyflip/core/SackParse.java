package com.skyflip.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parsing des textes Hypixel : lore du GUI /sacks et message de chat [Sacks]. */
public final class SackParse {
    private SackParse() {}

    /** Changement [Sacks] : nom de l'item, quantite (+/-), sack concerne ("Mining Sack", "" si absent). */
    public record Delta(String name, long qty, String sack) {}

    private static final Pattern STORED = Pattern.compile("(?i)stored:\\s*([0-9][0-9,.]*)\\s*([kmb]?)(?![a-z0-9])");
    private static final Pattern DELTA = Pattern.compile("^\\s*([+\\-\\u2212])\\s*([0-9][0-9,]*)\\s*x?\\s+(.+?)\\s*$");

    /** Quantite lue meme si abregee ("1.2k" -> 1200) ; -1 si pas une ligne de quantite. Ne sert qu'a un affichage approximatif. */
    public static long parseStoredApprox(String loreLine) {
        Matcher m = STORED.matcher(Ids.stripColor(loreLine));
        if (!m.find()) return -1;
        try {
            double v = Double.parseDouble(m.group(1).replace(",", ""));
            String suf = m.group(2).toLowerCase();
            if (suf.equals("k")) v *= 1e3; else if (suf.equals("m")) v *= 1e6; else if (suf.equals("b")) v *= 1e9;
            return Math.round(v);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Quantite EXACTE d'une ligne de lore, ou -1 si absente ou abregee ("1.2k") : jamais de chiffre approximatif. */
    public static long parseStored(String loreLine) {
        Matcher m = STORED.matcher(Ids.stripColor(loreLine));
        if (!m.find()) return -1;
        if (!m.group(2).isEmpty()) return -1;
        String num = m.group(1);
        if (num.indexOf('.') >= 0) return -1;
        try {
            return Long.parseLong(num.replace(",", ""));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static final Pattern WINDOW = Pattern.compile("\\(Last\\s+(\\d+)\\s*s\\.?\\)", Pattern.CASE_INSENSITIVE);

    /** Duree couverte par un message [Sacks] : "(Last 30s.)" -> 30. 30 par defaut (valeur Hypixel habituelle). */
    public static int windowSec(String plain) {
        Matcher m = WINDOW.matcher(Ids.stripColor(plain));
        if (!m.find()) return 30;
        try { return Math.max(1, Math.min(600, Integer.parseInt(m.group(1)))); } catch (NumberFormatException e) { return 30; }
    }

    /**
     * Un changement [Sacks] doit-il s'appliquer ? Non si le sack a ete relu dans le menu PENDANT la periode couverte par le
     * message : la quantite lue contient deja ce changement (sinon il serait compte deux fois).
     */
    public static boolean applyDelta(long readAtMs, long msgAtMs, int windowSec) {
        return readAtMs <= 0 || readAtMs < msgAtMs - windowSec * 1000L;
    }

    /** Lignes "+1,234 Nom" / "-50x Nom" d'un texte de survol. */
    public static List<Delta> parseDeltas(String hoverText) {
        List<Delta> out = new ArrayList<>();
        for (String raw : Ids.stripColor(hoverText).split("\\R")) {
            Matcher m = DELTA.matcher(raw);
            if (!m.matches()) continue;
            long q;
            try { q = Long.parseLong(m.group(2).replace(",", "")); } catch (NumberFormatException e) { continue; }
            if (!m.group(1).equals("+")) q = -q;
            if (m.group(3).toLowerCase(java.util.Locale.ROOT).contains("other items")) continue;   // resume Hypixel, pas un item
            out.add(new Delta(stripSacks(m.group(3)), q, sackOf(m.group(3))));
        }
        return out;
    }

    /** "800", "1,5k", "2m" -> nombre. -1 si invalide. */
    public static long parseAmount(String s) {
        s = s.trim().toLowerCase().replace(" ", "").replace(',', '.');
        double mult = 1;
        if (s.endsWith("k")) { mult = 1e3; s = s.substring(0, s.length() - 1); }
        else if (s.endsWith("m")) { mult = 1e6; s = s.substring(0, s.length() - 1); }
        try {
            double v = Double.parseDouble(s) * mult;
            return v > 0 ? Math.round(v) : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static final Pattern TAX = Pattern.compile("(?i)tax rate:\\s*([0-9]+(?:[.,][0-9]+)?)\\s*%");
    private static final Pattern SELL_ROW = Pattern.compile("^\\s*([0-9][0-9,]*)x\\s+(.+?)\\s+for\\s+([0-9][0-9,]*)\\s+coins\\s*$");
    private static final Pattern EARN = Pattern.compile("(?i)you earn:\\s*([0-9][0-9,]*)\\s+coins");

    /** "Your Tax Rate: 1.125%" (menu Elizabeth > Bazaar Flipper) -> 0.01125 ; -1 si ce n'est pas cette ligne ou valeur absurde. */
    public static double parseTaxRate(String loreLine) {
        Matcher m = TAX.matcher(Ids.stripColor(loreLine));
        if (!m.find()) return -1;
        try {
            double v = Double.parseDouble(m.group(1).replace(',', '.')) / 100.0;
            return v > 0 && v <= 0.0125 ? v : -1;   // 1.25 % est le maximum (taxe de base)
        } catch (NumberFormatException e) { return -1; }
    }

    /** Ce que le jeu annonce dans "Sell Sacks Now" : lignes {nom -> {quantite, coins}} et total ("You earn"). */
    public record GameSell(java.util.Map<String, long[]> rows, long total, boolean someUnsold) {}

    /** null si ces lignes de lore ne sont pas celles de "Sell Sacks Now". */
    public static GameSell parseGameSell(List<String> lore) {
        java.util.Map<String, long[]> rows = new java.util.LinkedHashMap<>();
        long total = -1;
        boolean unsold = false;
        for (String raw : lore) {
            String l = Ids.stripColor(raw);
            Matcher e = EARN.matcher(l);
            if (e.find()) { total = Long.parseLong(e.group(1).replace(",", "")); continue; }
            if (l.toLowerCase().contains("can't be sold")) unsold = true;
            Matcher r = SELL_ROW.matcher(l);
            if (r.matches()) rows.put(r.group(2), new long[]{Long.parseLong(r.group(1).replace(",", "")), Long.parseLong(r.group(3).replace(",", ""))});
        }
        return total < 0 ? null : new GameSell(rows, total, unsold);
    }

    /** Le survol Hypixel ajoute les sacks concernes : "Green Candy (Spooky Sack, Events Sack)" -> "Green Candy". */
    private static final Pattern SACK_PAREN = Pattern.compile("\\(([^)]*)\\)\\s*$");

    /** "Mithril (Mining Sack, Mining Sack)" -> "Mining Sack" ; "" si pas de sack entre parentheses. */
    public static String sackOf(String line) {
        Matcher m = SACK_PAREN.matcher(Ids.stripColor(line).trim());
        if (!m.find()) return "";
        String first = m.group(1).split(",")[0].trim();
        return first.toLowerCase(java.util.Locale.ROOT).contains("sack") ? first : "";
    }

    public static String stripSacks(String name) {
        return Ids.stripColor(name).replaceAll("\\s*\\([^)]*\\)\\s*$", "").trim();
    }

    private static final Pattern RUNE_TIER = Pattern.compile("^\\s*(IV|V|I{1,3}):\\s*([0-9][0-9,]*)\\s*/\\s*[0-9][0-9,.]*[kKmM]?\\s*$");
    private static final Pattern PAGE = Pattern.compile("^\\((\\d+)/(\\d+)\\)\\s*");

    /** Ligne "II: 2/192" du Rune Sack : {niveau, quantite} ou null. */
    public static long[] parseRuneTier(String loreLine) {
        Matcher m = RUNE_TIER.matcher(Ids.stripColor(loreLine));
        if (!m.matches()) return null;
        int tier = switch (m.group(1)) { case "I" -> 1; case "II" -> 2; case "III" -> 3; case "IV" -> 4; default -> 5; };
        try { return new long[]{tier, Long.parseLong(m.group(2).replace(",", ""))}; } catch (NumberFormatException e) { return null; }
    }

    private static final Pattern GEM_NAME = Pattern.compile("(?:(?:Rough|Flawed|Fine) )?([A-Za-z]+) Gemstones?$");
    private static final Pattern GEM_LINE = Pattern.compile("^\\s*(Rough|Flawed|Fine|Amount):\\s*([0-9][0-9,.]*)\\s*([kKmM]?)(?:\\s*\\(.*\\))?\\s*$");
    private static final Pattern GEM_FILTER = Pattern.compile("^\\s*\u25B6\\s*(Rough|Flawed|Fine)\\s*$");

    /** Gemstones Sack : une ligne "Rough: 78,999 (78,999)" par qualite, sans "Stored:". exact=false si la quantite est abregee. */
    public record Gem(String id, long qty, boolean exact) {}

    /** filter = qualite choisie dans le menu ("Rough"...), "" sans filtre : avec un filtre, la ligne devient "Amount: 5,968". null si pas une gemme. */
    public static Gem parseGem(String display, String loreLine, String filter) {
        Matcher n = GEM_NAME.matcher(Ids.stripColor(display).trim()), l = GEM_LINE.matcher(Ids.stripColor(loreLine));
        if (!n.find() || !l.matches()) return null;
        String quality = l.group(1).equals("Amount") ? filter : l.group(1);
        if (quality.isEmpty()) return null;
        try {
            double v = Double.parseDouble(l.group(2).replace(",", ""));
            String suf = l.group(3).toLowerCase(java.util.Locale.ROOT);
            if (suf.equals("k")) v *= 1e3; else if (suf.equals("m")) v *= 1e6;
            return new Gem((quality + "_" + n.group(1) + "_GEM").toUpperCase(java.util.Locale.ROOT), Math.round(v), suf.isEmpty());
        } catch (NumberFormatException e) { return null; }
    }

    /** Qualite filtree dans le Gemstones Sack (ligne "\u25B6 Rough" du bouton de filtre), ou "". */
    public static String gemFilter(String loreLine) {
        Matcher m = GEM_FILTER.matcher(Ids.stripColor(loreLine));
        return m.matches() ? m.group(1) : "";
    }

    /** Id d'une rune a partir de son nom affiche ("\u25C6 Blood Rune") et de son niveau : BLOOD_RUNE;2. */
    public static String runeId(String display, int tier) {
        String base = Ids.stripColor(display).replace("\u25C6", "").trim().toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_|_$", "");
        return base + ";" + tier;
    }

    /** {numero, total} d'un titre "(1/2) Runes Sack", sinon null. */
    public static int[] pageOf(String title) {
        Matcher m = PAGE.matcher(title.trim());
        return m.find() ? new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))} : null;
    }

    /** Titre sans le "(1/2) " : "(1/2) Runes Sack" -> "Runes Sack". */
    public static String baseTitle(String title) { return PAGE.matcher(title.trim()).replaceFirst("").trim(); }

    /**
     * Un meme sack n'a pas le meme nom dans "Sack of Sacks" (Large Mining Sack, Rune Sack) et dans son menu (Mining Sack, Runes Sack).
     * On compare sans taille, sans "sack", au singulier. Les mots de KINDS designent un AUTRE sack : ils doivent etre des deux
     * cotes ou d'aucun (Fishing / Lava Fishing / Bronze Trophy Fishing sont trois sacks differents).
     */
    private static final java.util.Set<String> KINDS = java.util.Set.of("enchanted", "lava", "trophy", "bronze", "silver", "frog");
    private static final java.util.Set<String> SIZES = java.util.Set.of("beginner", "small", "medium", "large", "extra", "sack", "sacks");

    public static boolean sameSack(String a, String b) {
        java.util.Set<String> x = sackTokens(a), y = sackTokens(b);
        if (x.isEmpty() || y.isEmpty()) return false;
        for (String k : KINDS) if (x.contains(k) != y.contains(k)) return false;
        return x.containsAll(y) || y.containsAll(x);
    }

    private static java.util.Set<String> sackTokens(String name) {
        java.util.Set<String> t = new java.util.HashSet<>();
        for (String w : baseTitle(Ids.stripColor(name)).toLowerCase(java.util.Locale.ROOT).split("[^a-z]+")) {
            if (w.isEmpty() || SIZES.contains(w)) continue;
            t.add(w.length() > 3 && w.endsWith("s") ? w.substring(0, w.length() - 1) : w);
        }
        return t;
    }
}
