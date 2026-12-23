package com.skyflip.client;

import com.skyflip.core.Lang;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

import java.awt.BasicStroke;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.text.AttributedString;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Toile de l'interface : toutes les coordonnees sont celles de la maquette 1920x1080, quelle que soit l'echelle d'interface du jeu.
 * Un point de la maquette = f pixels de l'ecran (1 en 1080p, 2 en 4K). Police, panneaux et icones sont faits a cette taille exacte : rien n'est flou.
 */
final class Canvas {
    /** Paliers de taille. */
    private static final double[] STEPS = {0.5, 0.75, 5 / 6.0, 1, 4 / 3.0, 2};

    /** Remplissage en degrade a 3 couleurs (angle CSS) et contour fin. */
    record Fill(double angle, int c0, int c1, double mid, int c2, int border) {
        static Fill flat(int c, int border) { return new Fill(0, c, c, 0.5, c, border); }
    }

    /** Icones de icones.png, dans l'ordre de la planche (cases de 48 px). */
    enum Icon { SELL, CRAFT, FARM, PRICE, PIN, SACK, BELL, HUD, CMDS, SEARCH, ARROW, CHECK, DOWN, X, GRID, LIST, BACK, WARN, SORT, HIDE, GEAR, INFO, LOCK }

    private static final Identifier FOND = Identifier.fromNamespaceAndPath("skyflip", "textures/gui/fond.png"),
            ICONS = Identifier.fromNamespaceAndPath("skyflip", "textures/gui/icones.png");
    /** Panneau ou texte deja calcule, avec l'heure de sa derniere utilisation. */
    private static final class Shape { Identifier id; long used; int w, h; }
    private static final Map<String, Shape> shapes = new HashMap<>();
    private static int shapeN = 0;
    private static final Map<String, String> clean = new HashMap<>();

    private final Map<String, Integer> widths = new HashMap<>();
    private boolean widthsEn;
    GuiGraphicsExtractor g;
    /** Taille de la toile (points de maquette). */
    int w, h;
    private double f = 1;
    private int gs = 1;
    /** Coin de la fenetre du mod sur l'ecran (0 hors fenetre). */
    int ox, oy;

    void begin(GuiGraphicsExtractor g) {
        SharpItems.frame();
        var win = Minecraft.getInstance().getWindow();
        begin(g, sized(win.getWidth(), win.getHeight(), size));
    }

    /** nf = pixels de l'ecran par point (popups : taille choisie par le joueur). */
    void begin(GuiGraphicsExtractor g, double nf) {
        this.g = g;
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

    /** Opacite de tout ce qui suit (changement de page, infobulles, popups). */
    double fade = 1;

    private int faded(int argb) { return fade >= 1 ? argb : (int) Math.round((argb >>> 24) * fade) << 24 | argb & 0xFFFFFF; }

    /** Taille choisie par le joueur : -1 compact, 0 normal, 1 grand. */
    static int size;

    /** Echelle avec la taille choisie ; le menu garde toujours au moins 1560 x 880 points, sinon ses barres se chevauchent. */
    static double sized(int sw, int sh, int size) {
        double r = step(sw, sh);
        return size < 0 ? r * 0.88 : size > 0 ? Math.max(r, Math.min(r * 1.14, Math.min(sw / 1560.0, sh / 880.0))) : r;
    }

    /** Libere les panneaux inutilises depuis 5 s (jamais ceux de l'image en cours, encore a dessiner). */
    private static void dropOldShapes() {
        if (shapes.size() < 800) return;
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

    /**
     * Le texte est dessine par Java (contours lisses, vraie graisse), a la taille exacte de l'ecran, puis garde en image :
     * le moteur de Minecraft imite le gras en imprimant chaque lettre deux fois, ce qui donne des marches.
     */
    private static final class Fonts {
        static final Font MED = load("space_grotesk_medium"), THIN = load("space_grotesk");
        static final FontRenderContext CTX = new FontRenderContext(null, true, true);

        private static Font load(String name) {
            try (InputStream in = Canvas.class.getResourceAsStream("/assets/skyflip/font/" + name + ".ttf")) {
                return Font.createFont(Font.TRUETYPE_FONT, in).deriveFont(Map.of(TextAttribute.KERNING, TextAttribute.KERNING_ON));
            } catch (Exception e) { return new Font(Font.SANS_SERIF, Font.PLAIN, 1); }
        }
    }

    /** Premier texte dessine d'avance : charger les polices prend un instant. */
    static void warm() { raster("Sky Wall Street 0", 18, true, 0, -1, -1); }

    private static TextLayout layout(String s, double px, boolean med) {
        Font f = (med ? Fonts.MED : Fonts.THIN).deriveFont((float) px);
        AttributedString a = new AttributedString(s);
        a.addAttribute(TextAttribute.FONT, f);
        for (int i = 0; i < s.length(); i++)                 // symbole absent de la police : celle du systeme
            if (!f.canDisplay(s.codePointAt(i))) a.addAttribute(TextAttribute.FONT, new Font(Font.SANS_SERIF, Font.PLAIN, 1).deriveFont((float) px), i, i + 1);
        return new TextLayout(a.getIterator(), Fonts.CTX);
    }

    /** Bords un peu renforces : du texte clair sur fond sombre parait sinon trop maigre. */
    private static final int[] EDGE = java.util.stream.IntStream.range(0, 256).map(a -> (int) Math.round(255 * Math.pow(a / 255.0, 0.8)) << 24).toArray();

    /** Marge autour du texte, et hauteur de la ligne de base dans l'image. */
    private static final int PAD = 2;
    private static int base(double px) { return (int) Math.ceil(px * 1.1) + PAD; }

    /** Image du texte : bold = epaississement (part de la taille), couleur en degrade de from a to. */
    static BufferedImage raster(String s, double px, boolean med, double bold, int from, int to) {
        TextLayout l = layout(s, px, med);
        BufferedImage im = new BufferedImage((int) Math.ceil(l.getAdvance()) + 2 * PAD, base(px) + (int) Math.ceil(px * 0.4) + PAD, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        java.awt.Shape o = l.getOutline(AffineTransform.getTranslateInstance(PAD, base(px)));
        g.fill(o);
        if (bold > 0) { g.setStroke(new BasicStroke((float) (bold * px), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)); g.draw(o); }
        g.dispose();
        for (int x = 0; x < im.getWidth(); x++) {
            int col = mix(from, to, x / (double) im.getWidth()) & 0xFFFFFF;
            for (int y = 0; y < im.getHeight(); y++) im.setRGB(x, y, EDGE[im.getRGB(x, y) >>> 24] | col);
        }
        return im;
    }

    private void draw(String s, double x, double cy, int size, boolean med, int from, int to, int tint) {
        String t = clean(s);
        if (t.isEmpty()) return;
        double px = size * f, bold = med ? 0.025 : 0;
        boolean m = med || size < 72;                        // en petit, la graisse fine est trop pale
        String key = "t" + px + m + bold + "," + from + "," + to + "," + t;
        Shape sh = shapes.get(key);
        if (sh == null) {
            BufferedImage b = raster(t, px, m, bold, from, to);
            NativeImage im = new NativeImage(b.getWidth(), b.getHeight(), false);
            for (int j = 0; j < b.getHeight(); j++) for (int i = 0; i < b.getWidth(); i++) im.setPixel(i, j, b.getRGB(i, j));
            sh = add(key, im);
        }
        sh.used = System.nanoTime();
        g.blit(RenderPipelines.GUI_TEXTURED, sh.id, p(x) - PAD, p(cy + 0.35 * size) - base(px), 0f, 0f, sh.w, sh.h, sh.w, sh.h, faded(tint));
    }

    private static Shape add(String key, NativeImage im) {
        Shape sh = new Shape();
        sh.w = im.getWidth();
        sh.h = im.getHeight();
        sh.id = Identifier.fromNamespaceAndPath("skyflip", "forme/" + shapeN++);
        Minecraft.getInstance().getTextureManager().register(sh.id, new DynamicTexture(() -> "sws", im));
        shapes.put(key, sh);
        return sh;
    }

    /** Caracteres absents de la police et nombres a la francaise : 145.11M devient 145,11 M. */
    static String clean(String s) {
        if (clean.size() > 6000) clean.clear();
        if (Lang.english) return clean.computeIfAbsent(s, t -> Lang.t(t).replaceAll("(?<=\\d) (?=\\d{3}(?!\\d))", ",").replaceAll("\\.0(?=[kMB](?![\\p{L}\\d]))", "")
                .replace("\u2248", "~").replace(" \u2692", "").replace("\u25B2 ", "").replace("\u2713 ", "")
                .replaceAll("^[+-]0\\.0%", "0%").replaceAll("^0\\.0$", "0"));
        return clean.computeIfAbsent(s, t -> t.replaceAll("(\\d)\\.(\\d)", "$1,$2").replaceAll("(\\d)([kMB])(?![\\p{L}\\d])", "$1 $2")
                .replace("\u2248", "~").replace(" \u2692", "").replace("\u25B2 ", "").replace("\u2713 ", "")
                .replaceAll(",0(?= [kMB])", "").replaceAll("^[+-]0,0%", "0%").replaceAll("^0,0$", "0"));
    }

    /** Change de langue : les textes gardes en memoire sont refaits. */
    static void language(boolean english) {
        if (Lang.english == english) return;
        Lang.english = english;
        clean.clear();
    }

    int tw(String s, int size, boolean med) {
        if (s == null || s.isEmpty()) return 0;
        if (widths.size() > 6000 || widthsEn != Lang.english) { widths.clear(); widthsEn = Lang.english; }
        return widths.computeIfAbsent(size + (med ? "m" : "r") + s, k -> {
            String t = clean(s);
            return t.isEmpty() ? 0 : (int) Math.ceil(layout(t, size * f, med || size < 72).getAdvance() / f);
        });
    }

    /** Texte centre en hauteur sur cy. */
    void text(String s, double x, double cy, int size, boolean med, int color) {
        if (s == null || s.isEmpty() || (color >>> 24) < 4) return;
        draw(s, x, cy, size, med, -1, -1, color);
    }

    void textR(String s, double right, double cy, int size, boolean med, int color) { text(s, right - tw(s, size, med), cy, size, med, color); }

    void textC(String s, double cx, double cy, int size, boolean med, int color) { text(s, cx - tw(s, size, med) / 2.0, cy, size, med, color); }

    /** Texte en degrade. */
    void textGrad(String s, double x, double cy, int size, boolean med, int from, int to) { draw(s, x, cy, size, med, from, to, -1); }

    String fit(String s, int px, int size, boolean med) {
        if (s == null) return "";
        s = Lang.t(s);
        if (tw(s, size, med) <= px) return s;
        int n = s.length();
        while (n > 1 && tw(s.substring(0, n).stripTrailing() + "...", size, med) > px) n--;
        return s.substring(0, n).stripTrailing() + "...";
    }

    /** Coupe en lignes ; un nombre "145 106 840", son unite ou un " :" ne sont jamais separes. */
    List<String> wrap(String s, int px, int size, boolean med) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        s = Lang.t(s);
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
        g.fill(x0, y0, Math.max(x0 + 1, p(x + w)), Math.max(y0 + 1, p(y + h)), faded(color));
    }

    /** Voile vertical : la couleur en haut, rien en bas. */
    void veil(int x, int y, int h, int color) { if (h > 0) g.fillGradient(p(x), p(y), Math.max(p(x) + 1, p(x + 1)), p(y + h), faded(color), color & 0xFFFFFF); }

    /** Rectangle a coins arrondis lisses, en degrade. alpha 0..1 (apparitions). Au-dela de 4096 px de haut : simple aplat. */
    void box(int x, int y, int w, int h, int r, Fill s, double alpha) {
        int pw = p(x + w) - p(x), ph = p(y + h) - p(y), a = (int) Math.round(255 * alpha * fade);
        if (pw < 2 || ph < 2 || a < 2) return;
        if (pw > 4096 || ph > 4096) { rect(x, y, w, h, s.c1()); return; }
        String key = pw + "," + ph + "," + p(r) + "," + s.hashCode();
        Shape sh = shapes.get(key);
        if (sh == null) {
            sh = add(key, shape(pw, ph, r * f, s));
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
    private static final int FW = 1574, FH = 907, SHIFT_X = 110, SHIFT_Y = 60;
    private int tint;

    /**
     * Fond de la fenetre. px, py de -1 a 1 : la lumiere glisse derriere un contour fixe (contour et coins ronds sont dans l'image).
     * Le reste de l'interface ne bouge pas : textes et items restent nets, les boutons restent sous la souris.
     */
    void fond(double px, double py, double alpha) {
        tint = (int) Math.round(255 * Math.max(0.5, Math.min(1, alpha))) << 24 | 0xFFFFFF;
        int pw = p(w), ph = p(h), edge = (int) Math.ceil(32.0 * ph / FH);
        for (int y = 0; y < ph; y++) {
            int n = y == edge ? Math.max(1, ph - 2 * edge) : 1, in = (int) Math.ceil(inner((y + 0.5) * FH / ph) * pw / FW);
            double sy = y * (double) FH / ph, sh = n * (double) FH / ph;
            slice(0, y, in, n, 0, sy, in * (double) FW / pw, sh);
            slice(pw - in, y, in, n, FW - in * (double) FW / pw, sy, in * (double) FW / pw, sh);
            int mx = SHIFT_X + 4, my = SHIFT_Y + 4;
            double zx = (FW - 2.0 * mx) / pw, zy = (FH - 2.0 * my) / ph;
            slice(in, y, pw - 2 * in, n, mx + SHIFT_X * px + in * zx, my + SHIFT_Y * py + y * zy, (pw - 2 * in) * zx, n * zy);
            y += n - 1;
        }
    }

    /** blit n'accepte que des tailles entieres : tout est compte en 64e de point, sinon les coins ondulent hors 1080p. */
    private void slice(int x, int y, int w, int h, double u, double v, double sw, double sh) {
        if (w > 0) g.blit(RenderPipelines.GUI_TEXTURED, FOND, x, y, (float) (u * 64), (float) (v * 64), w, h, (int) Math.round(sw * 64), (int) Math.round(sh * 64), FW * 64, FH * 64, tint);
    }

    /** Largeur du contour fixe sur une ligne de l'image du fond : 3 points, plus l'arrondi des coins (rayon 32). */
    static double inner(double y) {
        double d = Math.min(y, FH - y) - 3;
        return d < 0 ? FW / 2.0 : d >= 29 ? 3 : 32 - Math.sqrt(29 * 29 - (29 - d) * (29 - d));
    }

    /** Lissage exponentiel : meme mouvement quel que soit le nombre d'images par seconde. */
    static double ease(double v, double to, double dtMs, double tauMs) { return Double.isNaN(v) ? to : to + (v - to) * Math.exp(-dtMs / tauMs); }

    void icon(Icon i, double x, double y, int size, int color) {
        g.blit(RenderPipelines.GUI_TEXTURED, ICONS, p(x), p(y), i.ordinal() * 48f, 0f, p(size), p(size), 48, 48, 1104, 148, faded(color));
    }

    void logo(int x, int y, int w, int h) { g.blit(RenderPipelines.GUI_TEXTURED, ICONS, p(x), p(y), 2f, 52f, p(w), p(h), 92, 88, 1104, 148, 0xFFFFFFFF); }

    /** Item centre sur (cx, cy), au multiple de 16 pixels le plus proche de size : chaque pixel de son image garde la meme taille. */
    boolean item(ItemIcons icons, ItemStack st, double cx, double cy, int size) {
        int px = 16 * (int) Math.max(1, Math.round(size * f / 16));
        if (SharpItems.draw(g, st, (int) Math.round(cx * f - px / 2.0), (int) Math.round(cy * f - px / 2.0), px, fade)) return true;
        // secours : dessin du jeu, a 16 x echelle pixels, en multiples entiers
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
