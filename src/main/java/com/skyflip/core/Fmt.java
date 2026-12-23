package com.skyflip.core;

import java.util.Locale;

public final class Fmt {
    private Fmt() {}

    public static String coins(double v) {
        double a = Math.abs(v);
        if (a >= 1e9) return String.format(Locale.ROOT, "%.2fB", v / 1e9);
        if (a >= 1e6) return String.format(Locale.ROOT, "%.2fM", v / 1e6);
        if (a >= 1e3) return String.format(Locale.ROOT, "%.1fk", v / 1e3);
        return String.format(Locale.ROOT, "%.1f", v);
    }

    public static String days(double d) {
        if (Double.isNaN(d)) return "?";
        if (Double.isInfinite(d)) return "jamais";
        if (d < 1.0 / 24) return "< 1 h";
        if (d < 1) return String.format(Locale.ROOT, "%.0f h", d * 24);
        if (d > 365) return "> 1 an";
        return String.format(Locale.ROOT, d < 10 ? "%.1f j" : "%.0f j", d);
    }

    /** Entier exact avec espaces : 1 234 567 (jamais d'abreviation "k"). */
    public static String exact(long n) {
        return String.format(Locale.ROOT, "%,d", n).replace(',', ' ');
    }

    /** Coins exacts : 116 860 000 coins. */
    public static String coinsExact(double v) {
        return exact(Math.round(v)) + " coins";
    }

    /** Prix unitaire exact : 8.5 pour les petits prix, 1 450 sinon. */
    public static String unit(double v) {
        if (Math.abs(v) < 100) return String.format(Locale.ROOT, "%.1f", v);
        return exact(Math.round(v));
    }

    /** Prix tape par le joueur : "1500", "1 500", "5k", "1,2m", "2.5b" ; 0 si ce n'est pas un prix. */
    public static double parse(String s) {
        String t = s.toLowerCase(Locale.ROOT).replace(" ", "").replace(',', '.');
        if (!t.matches("\\d+(\\.\\d*)?[kmb]?")) return 0;
        char u = t.charAt(t.length() - 1);
        double v = Double.parseDouble(Character.isDigit(u) || u == '.' ? t : t.substring(0, t.length() - 1));
        return v * switch (u) { case 'k' -> 1e3; case 'm' -> 1e6; case 'b' -> 1e9; default -> 1; };
    }

    /** Pourcentage signe a une decimale : +43.2% */
    public static String pct(double ratio) {
        return String.format(Locale.ROOT, "%+.1f%%", ratio * 100);
    }

    /** Duree lisible : 1 h 30, 2 j 4 h. */
    public static String duration(long seconds) {
        if (seconds < 60) return seconds + " s";
        long m = seconds / 60;
        if (m < 60) return m + " min";
        long h = m / 60;
        if (h < 48) return h + " h" + (m % 60 > 0 ? " " + (m % 60) + " min" : "");
        return (h / 24) + " j" + (h % 24 > 0 ? " " + (h % 24) + " h" : "");
    }
}
