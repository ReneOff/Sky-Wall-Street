package com.skyflip.core;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Courbes de prix Bazaar (offre la moins chere et ordre d'achat le plus haut) a 4 echelles.
 * Chaque echelle est un tampon circulaire : on garde un point toutes les STEP_MS, jusqu'a CAP points.
 * Memoire : environ 13 Mo pour tout le Bazaar une fois les 30 jours remplis. Le temps de chaque point est conserve
 * (une pause du mod laisse un vrai trou dans la courbe, jamais une courbe inventee).
 */
public final class Curves {
    public static final String[] NAMES = {"Recente", "24 h", "Semaine", "Mois"};
    /** Debut de la session de jeu (Recente ne montre que ce qui a ete mesure depuis). */
    private final long sessionStart = System.currentTimeMillis();

    /** Duree affichee : Recente = depuis le lancement du jeu (10 min mini, 24 h maxi), sinon WINDOW_MS. */
    public long windowMs(int tier, long now) {
        return tier == 0 ? Math.max(10 * 60_000L, Math.min(WINDOW_MS[1], now - sessionStart)) : WINDOW_MS[tier];
    }
    /** Duree affichee par echelle. */
    public static final long[] WINDOW_MS = {2 * 3600_000L, 24 * 3600_000L, 7 * 86_400_000L, 30 * 86_400_000L};
    static final long[] STEP_MS = {60_000L, 300_000L, 1_800_000L, 7_200_000L};
    static final int[] CAP = {120, 288, 336, 360};
    private static final long EPOCH = 1_700_000_000_000L;   // temps stocke en secondes depuis cette date (tient dans un int)

    public static long stepMs(int tier) { return STEP_MS[tier]; }

    public record Pts(int[] t, float[] ask, float[] bid) {
        public long timeMs(int i) { return EPOCH + t[i] * 1000L; }
        public int size() { return t.length; }
    }

    private static final class Tier {
        final int[] t; final float[] ask, bid;
        int count, pos; long lastMs;
        Tier(int cap) { t = new int[cap]; ask = new float[cap]; bid = new float[cap]; }
        void add(long now, double a, double b) {
            t[pos] = (int) ((now - EPOCH) / 1000L); ask[pos] = (float) a; bid[pos] = (float) b;
            pos = (pos + 1) % t.length;
            if (count < t.length) count++;
            lastMs = now;
        }
        Pts get() {
            int[] tt = new int[count]; float[] aa = new float[count], bb = new float[count];
            for (int i = 0; i < count; i++) {
                int idx = (pos - count + i + t.length * 2) % t.length;
                tt[i] = t[idx]; aa[i] = ask[idx]; bb[i] = bid[idx];
            }
            return new Pts(tt, aa, bb);
        }
    }

    private final Map<String, Tier[]> data = new HashMap<>();
    private long sinceMs = 0;

    /** Date du premier point enregistre (0 = rien). */
    public synchronized long sinceMs() { return sinceMs; }

    /** A appeler a chaque mise a jour du Bazaar (toutes les ~20 s) pour chaque item. */
    public synchronized void observe(String id, double ask, double bid, long now) {
        if (!(ask > 0) && !(bid > 0)) return;
        Tier[] ts = data.computeIfAbsent(Ids.norm(id), k -> {
            Tier[] a = new Tier[4];
            for (int i = 0; i < 4; i++) a[i] = new Tier(CAP[i]);
            return a;
        });
        if (sinceMs == 0 || now < sinceMs) sinceMs = now;
        for (int i = 0; i < 4; i++) if (now - ts[i].lastMs >= STEP_MS[i]) ts[i].add(now, ask, bid);
    }

    /**
     * Historique externe par item et par echelle (24 h, Semaine, Mois ; jamais "Recente").
     * Garde en memoire seulement : recharge a l'ouverture d'une fiche.
     */
    private final Map<String, Pts[]> ext = new HashMap<>();

    public synchronized void setExternal(String id, int tier, long[] ms, double[] ask, double[] bid) {
        if (tier < 1 || tier > 3 || ms.length == 0) return;
        int[] t = new int[ms.length];
        float[] a = new float[ms.length], b = new float[ms.length];
        for (int i = 0; i < ms.length; i++) { t[i] = (int) ((ms[i] - EPOCH) / 1000L); a[i] = (float) ask[i]; b[i] = (float) bid[i]; }
        ext.computeIfAbsent(Ids.norm(id), k -> new Pts[4])[tier] = new Pts(t, a, b);
    }

    /** Ecart max entre deux points relies par un trait : serie externe = tout relie (source continue) ; tes mesures = 3 pas. */
    public synchronized long gapMs(String id, int tier, long now) {
        if (hasExternal(id, tier)) return Long.MAX_VALUE;
        return STEP_MS[tier == 0 && now - sessionStart > WINDOW_MS[0] ? 1 : tier] * 3;
    }

    /** true si l'echelle affiche l'historique externe (serie continue : le graphe relie tous ses points). */
    public synchronized boolean hasExternal(String id, int tier) {
        Pts[] e = ext.get(Ids.norm(id));
        return e != null && tier >= 1 && tier <= 3 && e[tier] != null && e[tier].size() > 1;
    }

    /**
     * Points d'une echelle. Recente = uniquement tes mesures. 24 h / Semaine / Mois = l'historique externe s'il est charge,
     * prolonge par tes mesures plus recentes que son dernier point (jusqu'a "maintenant") ; sinon tes mesures seules.
     */
    public synchronized Pts get(String id, int tier) {
        Tier[] ts = data.get(Ids.norm(id));
        if (tier == 0) {   // session : points a la minute si elle dure moins de 2 h, sinon toutes les 5 min ; jamais d'avant le lancement
            if (ts == null) return new Pts(new int[0], new float[0], new float[0]);
            Pts p = ts[System.currentTimeMillis() - sessionStart <= WINDOW_MS[0] ? 0 : 1].get();
            int from = 0, s0 = (int) ((sessionStart - EPOCH) / 1000L);
            while (from < p.size() && p.t()[from] < s0) from++;
            return new Pts(java.util.Arrays.copyOfRange(p.t(), from, p.size()), java.util.Arrays.copyOfRange(p.ask(), from, p.size()), java.util.Arrays.copyOfRange(p.bid(), from, p.size()));
        }
        Pts mine = ts == null ? new Pts(new int[0], new float[0], new float[0]) : ts[tier].get();
        if (!hasExternal(id, tier)) return mine;
        Pts e = ext.get(Ids.norm(id))[tier];
        int lastT = e.t()[e.size() - 1], extra = 0;
        for (int i = 0; i < mine.size(); i++) if (mine.t()[i] > lastT) extra++;
        int n = e.size() + extra;
        int[] t = java.util.Arrays.copyOf(e.t(), n);
        float[] a = java.util.Arrays.copyOf(e.ask(), n), b = java.util.Arrays.copyOf(e.bid(), n);
        int k = e.size();
        for (int i = 0; i < mine.size(); i++) if (mine.t()[i] > lastT) { t[k] = mine.t()[i]; a[k] = mine.ask()[i]; b[k] = mine.bid()[i]; k++; }
        return new Pts(t, a, b);
    }

    /** Prix d'offre il y a ~windowMs (ou le plus ancien point si le mod tourne depuis moins longtemps) : {prix, age reel en ms} ou null. */
    public synchronized double[] askThen(String id, long windowMs, long now) {
        Tier[] ts = data.get(Ids.norm(id));
        if (ts == null) return null;
        int tier = windowMs <= WINDOW_MS[0] ? 0 : windowMs <= WINDOW_MS[1] ? 1 : windowMs <= WINDOW_MS[2] ? 2 : 3;
        Pts p = ts[tier].get();
        if (p.size() < 2) return null;
        int best = 0;
        for (int i = 0; i < p.size(); i++) if (now - p.timeMs(i) >= windowMs) best = i; else break;   // dernier point assez ancien
        double age = now - p.timeMs(best);
        return p.ask()[best] > 0 && age >= 120_000 ? new double[]{p.ask()[best], age} : null;
    }

    public synchronized void save(Path file) {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(tmp))))) {
                o.writeInt(1);
                o.writeLong(sinceMs);
                o.writeInt(data.size());
                for (Map.Entry<String, Tier[]> e : data.entrySet()) {
                    o.writeUTF(e.getKey());
                    for (Tier t : e.getValue()) {
                        Pts p = t.get();
                        o.writeLong(t.lastMs);
                        o.writeInt(p.size());
                        for (int i = 0; i < p.size(); i++) { o.writeInt(p.t()[i]); o.writeFloat(p.ask()[i]); o.writeFloat(p.bid()[i]); }
                    }
                }
            }
            Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception ignored) { /* pas de sauvegarde : les courbes repartent de zero, rien de grave */ }
    }

    public synchronized void load(Path file) {
        if (!Files.exists(file)) return;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file))))) {
            if (in.readInt() != 1) return;
            sinceMs = in.readLong();
            int n = in.readInt();
            for (int k = 0; k < n; k++) {
                String id = in.readUTF();
                Tier[] ts = new Tier[4];
                for (int i = 0; i < 4; i++) {
                    ts[i] = new Tier(CAP[i]);
                    ts[i].lastMs = in.readLong();
                    int c = Math.min(in.readInt(), CAP[i]);
                    for (int j = 0; j < c; j++) {
                        int tt = in.readInt(); float a = in.readFloat(), b = in.readFloat();
                        ts[i].t[ts[i].pos] = tt; ts[i].ask[ts[i].pos] = a; ts[i].bid[ts[i].pos] = b;
                        ts[i].pos = (ts[i].pos + 1) % CAP[i];
                        ts[i].count = Math.min(ts[i].count + 1, CAP[i]);
                    }
                }
                data.put(id, ts);
            }
        } catch (Exception e) {
            data.clear(); sinceMs = 0;   // fichier abime : on repart de zero
        }
    }
}
