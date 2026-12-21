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

    public static String qty(long q) {
        return String.format(Locale.ROOT, "%,d", q);
    }

    public static String days(double d) {
        if (Double.isNaN(d)) return "?";
        if (Double.isInfinite(d)) return "jamais";
        if (d < 1.0 / 24) return "< 1h";
        if (d < 1) return String.format(Locale.ROOT, "%.0fh", d * 24);
        return String.format(Locale.ROOT, "%.1fj", d);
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
