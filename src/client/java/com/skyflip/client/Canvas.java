package com.skyflip.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Toile de l'interface : toutes les coordonnees sont celles de la maquette 1920x1080, quelle que soit l'echelle d'interface du jeu.
 * Un point de la maquette = f pixels de l'ecran (1 en 1080p, 2 en 4K). Police, panneaux et icones sont faits a cette taille exacte : rien n'est flou.
 */
final class Canvas {
    /** Paliers de taille ; chaque police existe a ces paliers (assets/skyflip/font : m = moyen, r = fin pour les gros montants). */
    private static final double[] STEPS = {0.5, 0.75, 5 / 6.0, 1, 4 / 3.0, 2};

    /** Remplissage en degrade a 3 couleurs (angle CSS) et contour fin. */
    record Fill(double angle, int c0, int c1, double mid, int c2, int border) {
        static Fill flat(int c, int border) { return new Fill(0, c, c, 0.5, c, border); }
    }

    /** Icones de icones.png, dans l'ordre de la planche (cases de 48 px). */
    enum Icon { SELL, CRAFT, FARM, PRICE, PIN, SACK, BELL, HUD, CMDS, SEARCH, ARROW, CHECK, DOWN, X, GRID, LIST, BACK, WARN, SORT, HIDE }

    private static final Identifier FOND = Identifier.fromNamespaceAndPath("skyflip", "textures/gui/fond.png"),
            ICONS = Identifier.fromNamespaceAndPath("skyflip", "textures/gui/icones.png");
    /** Tailles de police disponibles, en pixels. */
    private static final int[] MED = {8, 9, 10, 12, 13, 14, 15, 16, 17, 18, 20, 21, 22, 23, 24, 25, 26, 27, 30, 32, 35, 36, 40, 52, 54, 60, 72, 96, 144}, THIN = {36, 54, 60, 72, 96, 144};

    /** Panneau deja calcule, avec l'heure de sa derniere utilisation. */
    private static final class Shape { Identifier id; long used; }
    private static final Map<String, Shape> shapes = new HashMap<>();
    private static int shapeN = 0;
    private static final Map<String, Style> styles = new HashMap<>();
    private static final Map<String, String> clean = new HashMap<>();

    private final Map<String, Integer> widths = new HashMap<>();
    GuiGraphicsExtractor g;
    private Font font;
    /** Taille de la toile (points de maquette). */
    int w, h;
    private double f = 1;
    private int gs = 1;
    /** Coin de la fenetre du mod sur l'ecran (0 hors fenetre). */
    int ox, oy;
    private final boolean strong;

    Canvas() { this(false); }

    /** strong : texte epaissi, pour ce qui s'affiche par-dessus le jeu. */
    Canvas(boolean strong) { this.strong = strong; }

    void begin(GuiGraphicsExtractor g, Font font) {
        var win = Minecraft.getInstance().getWindow();
        begin(g, font, step(win.getWidth(), win.getHeight()));
    }

    /** nf = pixels de l'ecran par point (popups : taille choisie par le joueur). */
    void begin(GuiGraphicsExtractor g, Font font, double nf) {
        this.g = g;
        this.font = font;
        var win = Minecraft.getInstance().getWindow();
        gs = Math.max(1, win.getGuiScale());
        if (nf != f) widths.clear();
        f = nf;
        dropOldShapes();
        w = (int) Math.ceil(win.getWidth() / f);
        h = (int) Math.ceil(win.getHeight() / f);
        ox = oy = 0;
        g.pose().pushMatrix();
        g.pose().scale(1f / gs, 1f / gs);
    }

    /** Taille de la fenetre du mod : le jeu reste visible autour ; sur un petit ecran, assez grande pour que tout tienne. */
    static int[] window(int w, int h) {
        return new int[]{Math.max((int) Math.round(w * 0.82), Math.min(w - 40, 1540)), Math.max((int) Math.round(h * 0.84), Math.min(h - 40, 880))};
    }

    /** Tout ce qui suit se dessine dans la fenetre du mod, centree. */
    void window() {
        int[] s = window(w, h);
        ox = (w - s[0]) / 2;
        oy = (h - s[1]) / 2;
        w = s[0];
        h = s[1];
        g.pose().translate(p(ox), p(oy));
    }

    void end() { g.pose().popMatrix(); }

    /** Plus grand palier qui ne depasse pas de 20 % la taille ideale de l'ecran. */
    static double step(int sw, int sh) {
        double max = Math.min(sw / 1920.0, sh / 1080.0) * 1.2 + 1e-6, r = STEPS[0];
        for (double s : STEPS) if (s <= max) r = s;
        return r;
    }

    /** Libere les panneaux inutilises depuis 5 s (jamais ceux de l'image en cours, encore a dessiner). */
    private static void dropOldShapes() {
        if (shapes.size() < 300) return;
        long old = System.nanoTime() - 5_000_000_000L;
        shapes.values().removeIf(s -> {
            if (s.used > old) return false;
            Minecraft.getInstance().getTextureManager().release(s.id);
            return true;
        });
    }

    private int p(double v) { return (int) Math.round(v * f); }

    /** Position de la souris (pixels GUI) sur la toile. */
    int fromGui(double v) { return (int) Math.floor(v * gs / f); }

    // ---------------------------------------------------------------- texte

    /** Caracteres absents de la police et nombres a la francaise : 145.11M devient 145,11 M. */
    static String clean(String s) {
        if (clean.size() > 6000) clean.clear();
        return clean.computeIfAbsent(s, t -> t.replaceAll("(\\d)\\.(\\d)", "$1,$2").replaceAll("(\\d)([kMB])(?![\\p{L}\\d])", "$1 $2")
                .replace("\u2248", "~").replace(" \u2692", "").replace("\u25B2 ", "").replace("\u2713 ", "")
                .replaceAll("^[+-]0,0%", "0%").replaceAll("^0,0$", "0"));
    }

    private Style style(int size, boolean med) {
        int best = 0;
        boolean thin = !med && size >= 72;                   // en petit, la graisse fine est trop pale une fois dessinee par le jeu
        for (int px : thin ? THIN : MED) if (best == 0 || Math.abs(px - size * f) < Math.abs(best - size * f)) best = px;
        String k = (thin ? "r" : "m") + best;
        return styles.computeIfAbsent(k + strong, x -> Style.EMPTY.withBold(strong).withFont(new FontDescription.Resource(Identifier.fromNamespaceAndPath("skyflip", k))));
    }

    int tw(String s, int size, boolean med) {
        if (s == null || s.isEmpty()) return 0;
        if (widths.size() > 6000) widths.clear();
        return widths.computeIfAbsent(size + (med ? "m" : "r") + s, k -> (int) Math.ceil(font.width(Component.literal(clean(s)).withStyle(style(size, med))) / f));
    }

    /** Texte centre en hauteur sur cy. */
    void text(String s, double x, double cy, int size, boolean med, int color) {
        if (s == null || s.isEmpty() || (color >>> 24) < 4) return;
        g.text(font, Component.literal(clean(s)).withStyle(style(size, med)), p(x), p(cy + 0.35 * size) - 7, color, false);   // Minecraft pose la ligne de base 7 px sous y
    }

    void textR(String s, double right, double cy, int size, boolean med, int color) { text(s, right - tw(s, size, med), cy, size, med, color); }

    void textC(String s, double cx, double cy, int size, boolean med, int color) { text(s, cx - tw(s, size, med) / 2.0, cy, size, med, color); }

    /** Texte en degrade, lettre par lettre. */
    void textGrad(String s, double x, double cy, int size, boolean med, int from, int to) {
        String t = clean(s);
        MutableComponent c = Component.empty();
        for (int i = 0; i < t.length(); i++)
            c.append(Component.literal(t.substring(i, i + 1)).withStyle(style(size, med).withColor(mix(from, to, i / (double) Math.max(1, t.length() - 1)) & 0xFFFFFF)));
        g.text(font, c, p(x), p(cy + 0.35 * size) - 7, 0xFFFFFFFF, false);
    }

    String fit(String s, int px, int size, boolean med) {
        if (s == null) return "";
        if (tw(s, size, med) <= px) return s;
        int n = s.length();
        while (n > 1 && tw(s.substring(0, n).stripTrailing() + "...", size, med) > px) n--;
        return s.substring(0, n).stripTrailing() + "...";
    }

    /** Coupe en lignes ; un nombre "145 106 840", son unite ou un " :" ne sont jamais separes. */
    List<String> wrap(String s, int px, int size, boolean med) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        String line = "";
        for (String word : s.split("(?<!\\d) (?![:;!?%])|(?<=\\d) (?!\\d|[:;!?%]|(?:[hjkMB]|min|an|coins)(?!\\p{L}))")) {
            String t = line.isEmpty() ? word : line + " " + word;
            if (tw(t, size, med) > px && !line.isEmpty()) { out.add(line); line = word; } else line = t;
        }
        out.add(line);
        return out;
    }

    // ---------------------------------------------------------------- formes

    static int mix(int a, int b, double t) {
        int r = 0;
        for (int sh = 0; sh <= 24; sh += 8) r |= ((int) Math.round((a >>> sh & 0xFF) + ((b >>> sh & 0xFF) - (a >>> sh & 0xFF)) * t) & 0xFF) << sh;
        return r;
    }

    void rect(double x, double y, double w, double h, int color) {
        int x0 = p(x), y0 = p(y);
        g.fill(x0, y0, Math.max(x0 + 1, p(x + w)), Math.max(y0 + 1, p(y + h)), color);
    }

    /** Rectangle a coins arrondis lisses, en degrade. alpha 0..1 (apparitions). Au-dela de 4096 px de haut : simple aplat. */
    void box(int x, int y, int w, int h, int r, Fill s, double alpha) {
        int pw = p(x + w) - p(x), ph = p(y + h) - p(y), a = (int) Math.round(255 * alpha);
        if (pw < 2 || ph < 2 || a < 2) return;
        if (pw > 4096 || ph > 4096) { rect(x, y, w, h, s.c1()); return; }
        String key = pw + "," + ph + "," + p(r) + "," + s.hashCode();
        Shape sh = shapes.get(key);
        if (sh == null) {
            sh = new Shape();
            sh.id = Identifier.fromNamespaceAndPath("skyflip", "forme/" + shapeN++);
            Minecraft.getInstance().getTextureManager().register(sh.id, new DynamicTexture(() -> "sws", shape(pw, ph, r * f, s)));
            shapes.put(key, sh);
        }
        sh.used = System.nanoTime();
        g.blit(RenderPipelines.GUI_TEXTURED, sh.id, p(x), p(y), 0f, 0f, pw, ph, pw, ph, a << 24 | 0xFFFFFF);
    }

    void box(int x, int y, int w, int h, int r, Fill s) { box(x, y, w, h, r, s, 1); }

    private NativeImage shape(int w, int h, double r, Fill s) {
        NativeImage im = new NativeImage(w, h, false);
        double an = Math.toRadians(s.angle()), dx = Math.sin(an), dy = -Math.cos(an), len = Math.abs(w * dx) + Math.abs(h * dy), bw = Math.max(1, f);
        r = Math.min(r, Math.min(w, h) / 2.0);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) im.setPixel(x, y, pixel(x + 0.5 - w / 2.0, y + 0.5 - h / 2.0, w / 2.0, h / 2.0, r, bw, s, dx, dy, len));
        return im;
    }

    /** Couleur ARGB d'un point (repere centre) : degrade, contour par-dessus, bord adouci sur un pixel. */
    static int pixel(double x, double y, double hw, double hh, double r, double bw, Fill s, double dx, double dy, double len) {
        double qx = Math.abs(x) - hw + r, qy = Math.abs(y) - hh + r;
        double d = Math.min(Math.max(qx, qy), 0) + Math.sqrt(Math.max(qx, 0) * Math.max(qx, 0) + Math.max(qy, 0) * Math.max(qy, 0)) - r;   // distance signee au bord
        double cover = Math.max(0, Math.min(1, 0.5 - d));
        if (cover == 0) return 0;
        double t = Math.max(0, Math.min(1, (x * dx + y * dy) / len + 0.5));
        int c = t < s.mid() ? blend(s.c0(), s.c1(), t / s.mid()) : blend(s.c1(), s.c2(), (t - s.mid()) / (1 - s.mid()));
        double ba = (s.border() >>> 24) / 255.0 * Math.max(0, Math.min(1, d + bw + 0.5)), ca = (c >>> 24) / 255.0, oa = ba + ca * (1 - ba);
        if (oa <= 0) return 0;
        int out = (int) Math.round(255 * oa * cover) << 24;
        for (int sh = 0; sh <= 16; sh += 8) out |= (int) Math.round(((s.border() >>> sh & 0xFF) * ba + (c >>> sh & 0xFF) * ca * (1 - ba)) / oa) << sh;
        return out;
    }

    /** Melange tenant compte de la transparence (comme un degrade CSS). */
    private static int blend(int a, int b, double t) {
        double aa = (a >>> 24) * (1 - t), ba = (b >>> 24) * t, o = aa + ba;
        if (o <= 0) return 0;
        int r = (int) Math.round(o) << 24;
        for (int sh = 0; sh <= 16; sh += 8) r |= (int) Math.round(((a >>> sh & 0xFF) * aa + (b >>> sh & 0xFF) * ba) / o) << sh;
        return r;
    }

    // ---------------------------------------------------------------- images

    /** Fondu noir / ardoise / ivoire de la fenetre ; coins ronds et contour sont dans l'image, le jeu transparait a peine. */
    void fond() { g.blit(RenderPipelines.GUI_TEXTURED, FOND, 0, 0, 0f, 0f, p(w), p(h), 1574, 907, 1574, 907, 0xF4FFFFFF); }

    void icon(Icon i, double x, double y, int size, int color) {
        g.blit(RenderPipelines.GUI_TEXTURED, ICONS, p(x), p(y), i.ordinal() * 48f, 0f, p(size), p(size), 48, 48, 960, 148, color);
    }

    void logo(int x, int y, int w, int h) { g.blit(RenderPipelines.GUI_TEXTURED, ICONS, p(x), p(y), 2f, 52f, p(w), p(h), 92, 88, 960, 148, 0xFFFFFFFF); }

    /**
     * Item centre sur (cx, cy), au plus pres de size sans l'etirer : le jeu dessine ses items a 16 x echelle pixels,
     * on ne garde que des multiples entiers de cette taille (sinon les pixels de l'image deviennent inegaux).
     */
    boolean item(ItemIcons icons, ItemStack st, double cx, double cy, int size) {
        double base = 16.0 * gs, best = base / 4;
        for (double m : new double[]{0.5, 1, 2, 3, 4}) if (base * m <= size * f * 1.25) best = Math.max(best, base * m);
        g.pose().pushMatrix();
        g.pose().translate(Math.round(cx * f - best / 2), Math.round(cy * f - best / 2));
        g.pose().scale((float) (best / 16), (float) (best / 16));
        boolean ok = icons.draw(g, st, 0, 0);
        g.pose().popMatrix();
        return ok;
    }

    // ---------------------------------------------------------------- zones

    void clip(int x, int y, int w, int h) { g.enableScissor(p(x), p(y), p(x + w), p(y + h)); }

    void unclip() { g.disableScissor(); }

    /** Tout ce qui suit passe au-dessus. */
    void layer() { g.nextStratum(); }
}
