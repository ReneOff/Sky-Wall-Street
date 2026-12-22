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
 * Clic : petit recul d'anticipation, puis la camera plonge dans le centre exact du logo (zoom exponentiel tres accelere,
 * pivot fixe). En fin de zoom, le detail agrandi se fond dans une teinte unie (#672B64) ; le mod s'ouvre avec un fondu
 * adaptatif qui part de cette teinte et glisse vers celle du menu : pas de noir, pas de coupure.
 *
 * Dessin par reflexion (blit + pose), comme le reste du mod. Sans blit : le mod s'ouvre directement.
 */
public final class SplashScreen extends Screen {
    private static final int TEX_W = 1199, TEX_H = 1155;
    // partie visible du PNG (le reste est transparent) : seule elle est cliquable
    private static final int VIS_X0 = 1, VIS_Y0 = 2, VIS_X1 = 1198, VIS_Y1 = 1154;
    // 1.9.3 : la plongee se fait depuis le centre exact du logo (pivot fixe : le logo grossit sur place, sans glisser).
    // Le carre de 128 px autour du centre est opaque ; sa couleur moyenne sert de voile de fin et de depart au fondu du menu.
    private static final float DIVE_X = TEX_W / 2f, DIVE_Y = TEX_H / 2f, DIVE_HALF = 64f;
    private static final int DIVE_COLOR = 0xFF672B64;
    private static final double VEIL_FROM = 0.72;   // part du zoom ou le voile de couleur commence

    // intro (ms)
    private static final double A_END = 420, B_END = 560, C_END = 650, D_END = 1300, WAVE_MS = 480;
    private static final double SPEED = 4.0 / 3;   // 1.8.6 : toutes les animations 1/3 plus rapides (durees x 0,75)
    private static final double Z0 = 14;          // profondeur de depart (1 = taille finale)
    // clic (ms)
    private static final double ANTIC_MS = 45, ZOOM_MS = 620, ENGULF = 0.82;   // ENGULF : part du zoom ou l'ecran est couvert

    private static Method blit, pushM, popM, transM, scaleM, rotM;
    private static Object pipeline, logoId, smallId;
    private static Class<?> idClass;
    private static boolean blitTried;

    private final SkyFlipClient client;
    private final MouseKeys keys = new MouseKeys();
    private final long t0 = System.nanoTime();
    private long clickAt = 0, lastFrame = 0;
    private double hover = 0, clickScale = 1;
    private float clickPx, clickPy;              // position ecran du point vise au moment du clic
    private boolean opened = false;

    public SplashScreen(SkyFlipClient client) {
        super(Component.literal("Sky Wall Street"));
        this.client = client;
    }

    @Override
    protected void init() {
        SkyFlipScreen.softBlur(true);   // meme flou que dans le mod : pas de saut a l'ouverture
        keys.reset();
    }

    // pas d'@Override, comme SkyFlipScreen
    public void removed() { SkyFlipScreen.softBlur(false); }

    private void openMod() {
        if (opened) return;
        opened = true;
        Minecraft.getInstance().gui.setScreen(new SkyFlipScreen(client, "sell"));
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

    private static Object fadeId;

    /** Morceau du fondu noir / ardoise / ivoire du menu (texture 640x400), a partir de (u, v). false si impossible. */
    static boolean blitFade(GuiGraphicsExtractor g, int x, int y, int w, int h, float u, float v, int uw, int vh, int argb) {
        if (!ensureBlit()) return false;
        try {
            if (fadeId == null) fadeId = makeId(idClass, "fade.png");
            blit.invoke(g, pipeline, fadeId, x, y, u, v, w, h, uw, vh, 640, 400, argb);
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
    private void logo(GuiGraphicsExtractor g, float ax, float ay, float px, float py, double s, double rot, double alpha) {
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
        } catch (Throwable t) { openMod(); }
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
        double t = (now - t0) / 1e6 * SPEED;
        double dt = lastFrame == 0 ? 0 : (now - lastFrame) / 1e6 * SPEED;
        lastFrame = now;

        float cx = this.width / 2f, cy = this.height / 2f;
        // taille de repos : 35 % de la largeur max, 30 % de la hauteur, ratio du PNG garde
        double base = Math.min(this.width * 0.35, this.height * 0.30 * TEX_W / TEX_H) / TEX_W;
        float midX = TEX_W / 2f, midY = TEX_H / 2f;

        if (clickAt != 0) { drawDive(g, (now - clickAt) / 1e6 * SPEED, base, cx, cy); return; }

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
            clickAt = now;
            clickScale = base * f;
            clickPx = cx + (DIVE_X - midX) * (float) clickScale;
            clickPy = cy + (DIVE_Y - midY) * (float) clickScale;
        }
    }

    /** Plongee dans le logo apres le clic. t = ms depuis le clic. */
    private void drawDive(GuiGraphicsExtractor g, double t, double base, float cx, float cy) {
        double s0 = clickScale;
        if (t < ANTIC_MS) {                                             // recul d'anticipation, centre sur le point vise
            double q = t / ANTIC_MS;
            logo(g, clickPx, clickPy, DIVE_X, DIVE_Y, s0 * (1 - 0.07 * (1 - (1 - q) * (1 - q))), 0, 1);
            return;
        }
        double p = (t - ANTIC_MS) / ZOOM_MS;
        double s1 = s0 * 0.93;
        // echelle ou le carre plein couvre tout l'ecran une fois centre (+10 % de marge)
        double cover = Math.max(this.width, this.height) / (2 * DIVE_HALF) * 1.10;
        double pe = clamp(p / ENGULF);
        // zoom exponentiel (vitesse de camera constante en log) avec progression cubique = acceleration tres marquee
        double s = s1 * Math.pow(cover / s1, easeInCubic(pe));
        double k = smooth(pe);
        float ax = (float) (clickPx + (cx - clickPx) * k), ay = (float) (clickPy + (cy - clickPy) * k);

        if (pe < 1) {                                                   // flou de vitesse : echos legerement en avance
            logo(g, ax, ay, DIVE_X, DIVE_Y, s * 1.05, 0, 0.16 * pe);
            logo(g, ax, ay, DIVE_X, DIVE_Y, s * 1.11, 0, 0.09 * pe);
        }
        logo(g, ax, ay, DIVE_X, DIVE_Y, s, 0, 1);

        // fin du zoom : le detail agrandi se fond dans une teinte unie, celle ou le menu commence (aucune coupure)
        double veil = smooth(clamp((pe - VEIL_FROM) / (1 - VEIL_FROM)));
        if (veil > 0) {
            try { g.getClass().getMethod("nextStratum").invoke(g); } catch (Throwable ignored) { }
            g.fill(0, 0, this.width, this.height, ((int) Math.round(255 * veil)) << 24 | (DIVE_COLOR & 0xFFFFFF));
        }

        if (pe >= 1) {                                                  // ecran englouti : le mod prend le relais en partant de cette couleur
            SkyFlipScreen.pendingEnterColor = DIVE_COLOR;
            openMod();
        }
    }
}
