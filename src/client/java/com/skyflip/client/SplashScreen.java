package com.skyflip.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Method;

/**
 * Ecran d'accueil de /sws : le logo SWS seul, au centre, sur le jeu floute. Aucun bouton ni texte.
 *
 * Intro (~1 s) : le logo arrive du fond de l'ecran (perspective 1/z, acceleration jusqu'a l'impact, traine de profondeur,
 * legere rotation qui se redresse), impact (onde + micro-secousse), gonfle, se contracte d'un coup, puis rebond amorti.
 * Clic : la camera plonge dans le centre exact du logo (0,24 s, zoom exponentiel, pivot fixe). Des que sa partie pleine
 * couvre l'ecran, le mod s'ouvre dessous ; le logo continue de grossir en ralentissant et se dissout (drawExit).
 *
 * Dessin par reflexion (blit + pose), comme le reste du mod. Sans blit : le mod s'ouvre directement.
 */
public final class SplashScreen extends Screen {
    private static final int TEX_W = 1199, TEX_H = 1155;
    // partie visible du PNG (le reste est transparent) : seule elle est cliquable
    private static final int VIS_X0 = 1, VIS_Y0 = 2, VIS_X1 = 1198, VIS_Y1 = 1154;
    // autour du centre exact du logo, ce rectangle est entierement opaque : a l'ecran, il cache l'ouverture du mod
    private static final double FULL_W = 540, FULL_H = 300;

    // intro (ms)
    private static final double A_END = 420, B_END = 560, C_END = 650, D_END = 1300, WAVE_MS = 480;
    private static final double SPEED = 4.0 / 3;   // 1.8.6 : toutes les animations 1/3 plus rapides (durees x 0,75)
    private static final double INTRO = SPEED * 1.2;   // arrivee du logo : encore 20 % plus rapide
    private static final double Z0 = 14;          // profondeur de depart (1 = taille finale)
    // clic (ms) : meme vitesse de zoom a la fin de la plongee et au debut de la sortie
    private static final double DIVE_MS = 240, EXIT_ZOOM = 2.8;
    static final double EXIT_MS = 400;

    private static Method blit, pushM, popM, transM, scaleM, rotM;
    private static Object pipeline, logoId, smallId;
    private static Class<?> idClass;
    private static boolean blitTried;

    private final SkyFlipClient client;
    private final MouseKeys keys = new MouseKeys();
    private final long t0 = System.nanoTime();
    private long clickAt = 0, lastFrame = 0;
    private double hover = 0, clickScale = 1;
    private boolean opened = false;

    public SplashScreen(SkyFlipClient client) {
        super(Component.literal("Sky Wall Street"));
        this.client = client;
    }

    @Override
    protected void init() {
        SkyFlipScreen.softBlur(true, client.config().light);   // meme flou que dans le mod : pas de saut a l'ouverture
        keys.reset();
    }

    // pas d'@Override, comme SkyFlipScreen
    public void removed() { SkyFlipScreen.softBlur(false, false); }

    private void openMod() {
        if (opened) return;
        opened = true;
        Minecraft.getInstance().gui.setScreen(new SkyFlipScreen(client, client.config().place.page));
    }

    // ---------------------------------------------------------------- reflexion (une seule fois)

    /** blit(RenderPipeline, Identifier, x, y, u, v, w, h, uW, vH, texW, texH, color). */
    private static boolean ensureBlit() {
        if (blitTried) return blit != null;
        blitTried = true;
        try {
            pipeline = Class.forName("net.minecraft.client.renderer.RenderPipelines").getField("GUI_TEXTURED").get(null);
            Class<?>[] tail = {int.class, int.class, float.class, float.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class};
            for (Method m : GuiGraphicsExtractor.class.getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (!m.getName().equals("blit") || p.length != 13 || !p[0].isInstance(pipeline)) continue;
                boolean ok = true;
                for (int i = 0; i < tail.length; i++) ok &= p[i + 2] == tail[i];
                if (!ok) continue;
                idClass = p[1];
                logoId = makeId(p[1]);
                if (logoId != null) { blit = m; return true; }
            }
        } catch (Throwable ignored) { }
        return false;
    }

    /**
     * Petit logo (copie 128x123 du meme PNG, reduite proprement) pour la colonne du menu.
     * false si le dessin est impossible : l'appelant ecrit alors "SWS".
     */
    static boolean blitSmallLogo(GuiGraphicsExtractor g, int x, int y, int w, int h) {
        if (!ensureBlit()) return false;
        try {
            if (smallId == null) smallId = makeId(idClass, "logo_small.png");
            if (smallId == null) return false;
            blit.invoke(g, pipeline, smallId, x, y, 0f, 0f, w, h, 128, 123, 128, 123, 0xFFFFFFFF);
            return true;
        } catch (Throwable t) { return false; }
    }

    /** Grand logo avec couleur/alpha (ARGB, ex. 0x12FFFFFF = filigrane a 7 %). false si le dessin est impossible. */
    static boolean blitLogoTinted(GuiGraphicsExtractor g, int x, int y, int w, int h, int argb) {
        if (!ensureBlit()) return false;
        try {
            blit.invoke(g, pipeline, logoId, x, y, 0f, 0f, w, h, TEX_W, TEX_H, TEX_W, TEX_H, argb);
            return true;
        } catch (Throwable t) { return false; }
    }

    private static Object makeId(Class<?> idc) { return makeId(idc, "logo.png"); }

    private static Object makeId(Class<?> idc, String file) {
        for (Method m : idc.getMethods()) {
            if (!java.lang.reflect.Modifier.isStatic(m.getModifiers()) || m.getReturnType() != idc) continue;
            try {
                if (m.getName().equals("fromNamespaceAndPath") && m.getParameterCount() == 2) return m.invoke(null, "skyflip", "textures/gui/" + file);
                if (m.getName().equals("parse") && m.getParameterCount() == 1 && m.getParameterTypes()[0] == String.class) return m.invoke(null, "skyflip:textures/gui/" + file);
            } catch (Throwable ignored) { }
        }
        return null;
    }

    /** Pile 2D (Matrix3x2fStack) : positions et echelles en float = mouvement sans a-coups de pixel. */
    private static Object pose(GuiGraphicsExtractor g) {
        try {
            Object p = g.getClass().getMethod("pose").invoke(g);
            if (pushM == null) {
                Class<?> c = p.getClass();
                pushM = c.getMethod("pushMatrix"); popM = c.getMethod("popMatrix");
                transM = c.getMethod("translate", float.class, float.class);
                scaleM = c.getMethod("scale", float.class, float.class);
                try { rotM = c.getMethod("rotate", float.class); } catch (Throwable ignored) { }
            }
            return p;
        } catch (Throwable t) { return null; }
    }

    /**
     * Dessine le logo entier, le point (px, py) de la texture place en (ax, ay) a l'ecran, echelle s (unites GUI par pixel
     * de texture), rotation rot (radians) autour de ce point. Proportions toujours gardees (meme echelle en x et y).
     */
    private static void logo(GuiGraphicsExtractor g, float ax, float ay, float px, float py, double s, double rot, double alpha) {
        int a = (int) Math.round(255 * clamp(alpha));
        if (a <= 0 || s <= 0) return;
        int color = (a << 24) | 0xFFFFFF;
        Object p = pose(g);
        try {
            if (p != null) {
                pushM.invoke(p);
                transM.invoke(p, ax, ay);
                if (rot != 0 && rotM != null) rotM.invoke(p, (float) rot);
                scaleM.invoke(p, (float) s, (float) s);
                transM.invoke(p, -px, -py);
                try { blit.invoke(g, pipeline, logoId, 0, 0, 0f, 0f, TEX_W, TEX_H, TEX_W, TEX_H, TEX_W, TEX_H, color); }
                finally { popM.invoke(p); }
            } else {   // sans pose : meme chose en entiers (un peu moins fluide)
                int w = (int) Math.round(TEX_W * s), h = (int) Math.round(TEX_H * s);
                blit.invoke(g, pipeline, logoId, Math.round(ax - px * (float) s), Math.round(ay - py * (float) s), 0f, 0f, w, h, TEX_W, TEX_H, TEX_W, TEX_H, color);
            }
        } catch (Throwable t) { blit = null; }   // dessin impossible : le mod s'ouvre a l'image suivante
    }

    // ---------------------------------------------------------------- courbes

    private static double clamp(double v) { return v < 0 ? 0 : Math.min(v, 1); }
    private static double easeOutCubic(double t) { double u = 1 - t; return 1 - u * u * u; }
    private static double easeInCubic(double t) { return t * t * t; }
    private static double smooth(double t) { return t * t * (3 - 2 * t); }

    /** Echelle relative de l'intro (1 = taille finale) a l'instant t (ms). Continue aux jonctions 1 / 1.14 / 0.88. */
    static double introScale(double t) {
        if (t < A_END) return depth(t / A_END);
        if (t < B_END) return 1 + 0.14 * easeOutCubic((t - A_END) / (B_END - A_END));                // gonfle sur l'elan
        if (t < C_END) return 1.14 - 0.26 * easeInCubic((t - B_END) / (C_END - B_END));              // contraction brusque -> 0.88
        if (t < D_END) {                                                                             // rebond amorti -> 1
            double s = (t - C_END) / 1000;
            return 1 - 0.12 * Math.exp(-s / 0.13) * Math.cos(2 * Math.PI * 3.0 * s);
        }
        return 1;
    }

    /** Perspective : z va de Z0 a 1 en accelerant (1 - u^2), echelle = 1/z. Arrive tres vite a la fin = impact. */
    private static double depth(double u) {
        u = clamp(u);
        return 1 / (1 + (Z0 - 1) * (1 - u * u));
    }

    // ---------------------------------------------------------------- dessin

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        if (opened) return;
        if (!keys.ready() || !ensureBlit()) { openMod(); return; }   // sans clic GLFW ou sans dessin possible : pas d'ecran bloquant
        super.extractRenderState(g, mouseX, mouseY, delta);          // fond vanilla : flou + voile, derriere le logo uniquement

        long now = System.nanoTime();
        double t = client.config().light ? D_END : (now - t0) / 1e6 * INTRO;   // sans animations : le logo est deja pose
        double dt = lastFrame == 0 ? 0 : (now - lastFrame) / 1e6 * SPEED;
        lastFrame = now;

        float cx = this.width / 2f, cy = this.height / 2f;
        // taille de repos : 35 % de la largeur max, 30 % de la hauteur, ratio du PNG garde
        double base = Math.min(this.width * 0.35, this.height * 0.30 * TEX_W / TEX_H) / TEX_W;
        float midX = TEX_W / 2f, midY = TEX_H / 2f;

        if (clickAt != 0) { drawDive(g, (now - clickAt) / 1e6 / DIVE_MS); return; }

        double f = introScale(t);
        // survol (une fois l'intro posee) : +3 %, adouci
        double vis = base * f;
        float vx0 = cx + (VIS_X0 - midX) * (float) vis, vx1 = cx + (VIS_X1 - midX) * (float) vis;
        float vy0 = cy + (VIS_Y0 - midY) * (float) vis, vy1 = cy + (VIS_Y1 - midY) * (float) vis;
        boolean over = mouseX >= vx0 && mouseX < vx1 && mouseY >= vy0 && mouseY < vy1;
        hover += ((over && t >= C_END ? 1 : 0) - hover) * clamp(dt / 160);
        f *= 1 + 0.03 * hover;

        if (t < A_END) {
            double u = t / A_END;
            double rot = -0.12 * (1 - u) * (1 - u);                     // se redresse en arrivant
            for (int k = 3; k >= 1; k--) {                              // traine de profondeur (positions passees, plus loin)
                double uk = u - 0.05 * k;
                if (uk > 0) logo(g, cx, cy, midX, midY, base * depth(uk), -0.12 * (1 - uk) * (1 - uk), clamp(uk * 1.8) * 0.22 / k);
            }
            logo(g, cx, cy, midX, midY, base * f, rot, clamp(u * 1.8));   // loin = pale, proche = plein
        } else {
            double w = (t - A_END) / WAVE_MS;
            if (w < 1) logo(g, cx, cy, midX, midY, base * (1 + 0.55 * easeOutCubic(w)), 0, 0.40 * (1 - w) * (1 - w));   // onde d'impact
            float sx = 0, sy = 0;
            double sh = (t - A_END) / 200;
            if (sh < 1) {                                               // micro-secousse a l'impact
                double amp = 2.2 * (1 - sh) * (1 - sh);
                sx = (float) (amp * Math.sin(sh * 37));
                sy = (float) (amp * Math.cos(sh * 29));
            }
            logo(g, cx + sx, cy + sy, midX, midY, base * f, 0, 1);
        }

        if (keys.leftClicked() && t >= A_END && over) {
            if (client.config().light) { openMod(); return; }
            clickAt = now;
            clickScale = base * f;
        }
    }

    /** Echelle ou la partie pleine du logo couvre tout l'ecran (+2 % de marge). */
    private static double cover(int w, int h) { return Math.max(w / FULL_W, h / FULL_H) * 1.02; }

    /** Plongee dans le logo apres le clic. p = 0 au clic, 1 quand le logo couvre l'ecran. */
    private void drawDive(GuiGraphicsExtractor g, double p) {
        p = clamp(p);
        logo(g, width / 2f, height / 2f, TEX_W / 2f, TEX_H / 2f, clickScale * Math.pow(cover(width, height) / clickScale, p * p), 0, 1);
        if (p >= 1) {
            SkyFlipScreen.fromSplash = true;
            openMod();
        }
    }

    /** Par-dessus le mod qui vient de s'ouvrir : le logo grossit encore et se dissout. q de 0 a 1. */
    static void drawExit(GuiGraphicsExtractor g, int w, int h, double q) {
        if (ensureBlit()) logo(g, w / 2f, h / 2f, TEX_W / 2f, TEX_H / 2f, cover(w, h) * Math.exp(EXIT_ZOOM * easeOutCubic(q)), 0, 1 - smooth(q));
    }
}
