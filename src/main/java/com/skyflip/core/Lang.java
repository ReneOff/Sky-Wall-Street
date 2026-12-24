package com.skyflip.core;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Anglais. Les textes sont ecrits en francais dans le code et traduits au moment de les afficher : le reste du mod, qui se sert
 * parfois de ces libelles, ne change pas. Dictionnaire : assets/skyflip/anglais.txt, "francais => anglais", {} = n'importe quoi.
 */
public final class Lang {
    private Lang() {}

    public static volatile boolean english;

    private record Rule(Pattern from, String[] to, int weight) {}

    private static final Map<String, String> exact = new HashMap<>();
    private static final List<Rule> rules = new ArrayList<>();
    private static final Map<String, String> done = new HashMap<>();

    static {
        try (InputStream in = Lang.class.getResourceAsStream("/assets/skyflip/anglais.txt"); BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                int i = l.indexOf(" => ");
                if (i > 0) rule(l.substring(0, i), l.substring(i + 4));
            }
        } catch (Exception e) { exact.clear(); rules.clear(); }   // sans dictionnaire, tout reste en francais
        rules.sort(Comparator.comparingInt(Rule::weight).reversed());   // la regle la plus precise d'abord
    }

    private static void rule(String fr, String en) {
        if (!fr.contains("{}")) { exact.put(fr, en); return; }
        StringBuilder p = new StringBuilder();
        String[] parts = fr.split("\\{}", -1);
        String any = fr.equals("{}. {}") ? "(.+?)" : "((?:(?!\\. ).)+?)";   // ne deborde pas sur la phrase d'apres
        for (int i = 0; i < parts.length; i++) p.append(i > 0 ? any : "").append(Pattern.quote(parts[i]));
        rules.add(new Rule(Pattern.compile(p.toString(), Pattern.DOTALL), en.split("\\{}", -1),
                fr.equals("{}. {}") ? 12 : fr.length() - 2 * (parts.length - 1)));   // une phrase entiere, puis phrase par phrase, puis les petits bouts
    }

    /** Texte dans la langue choisie ; un texte inconnu (nom d'item) reste tel quel. */
    public static String t(String s) {
        if (!english || s == null || s.isEmpty()) return s;
        synchronized (done) {
            String hit = done.get(s);
            if (hit != null) return hit;
            if (done.size() > 6000) done.clear();
            String out = find(s, 0);
            done.put(s, out);
            done.put(out, out);                               // deja traduit : ne repasse pas dans les regles
            return out;
        }
    }

    private static String find(String s, int depth) {
        String e = exact.get(s);
        if (e != null) return e;
        if (depth < 4) for (Rule r : rules) {
            if (r.weight < 12 && s.endsWith(".") && !s.endsWith("..")) return find(s.substring(0, s.length() - 1), depth + 1) + ".";   // les petits bouts : sans le point final
            Matcher m = r.from.matcher(s);
            if (!m.matches()) continue;
            StringBuilder b = new StringBuilder(r.to[0]);
            for (int i = 1; i < r.to.length; i++) b.append(find(m.group(i), depth + 1)).append(r.to[i]);
            if (!b.toString().equals(s)) return b.toString();
        }
        return s.endsWith(".") && depth < 4 ? find(s.substring(0, s.length() - 1), depth + 1) + "." : time(s);
    }

    /** Durees seules : "2 j 4 h" devient "2d 4h", "12 min" devient "12m". */
    private static String time(String s) {
        return s.matches("[~<> ]*\\d[\\d,. ]*(j|h|min|s)( \\d+ (h|min))?") ? s.replaceAll("(\\d) j\\b", "$1d").replaceAll("(\\d) h\\b", "$1h").replaceAll("(\\d) min\\b", "$1m").replaceAll("(\\d) s\\b", "$1s") : s;
    }
}
