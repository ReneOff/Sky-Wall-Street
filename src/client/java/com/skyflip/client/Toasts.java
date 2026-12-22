package com.skyflip.client;

import com.skyflip.core.Config;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Notifications popup a l'ecran (a la place du chat). Position, taille et duree viennent de la config (onglet HUD).
 * Le dessin passe par le HUD de Fabric (enregistre par reflexion : si ca echoue, tout retombe dans le chat, rien n'est perdu).
 */
final class Toasts {
    static final int W = 230, PAD = 6, LINE_H = 10;
    static final int GOOD = 0xFF86D9A8, WARN = 0xFFEDB872, INFO = 0xFFA9BEDA, BAD = 0xFFE87F7F, TEXT = 0xFFF2EEEC, DIM = 0xFF9299A5;

    record GoalRow(String name, long have, long need) {}
    record Goal(String title, List<GoalRow> rows, boolean done) {}
    java.util.function.Supplier<List<Goal>> goals = List::of;

    private record Toast(String title, List<String> lines, int accent, long born) {}

    private final List<Toast> list = new ArrayList<>();
    /** true quand le dessin sur le HUD est branche (sinon l'appelant utilise le chat). */
    volatile boolean hudOk = false;
    /** Raison de l'echec d'enregistrement du HUD (affichee dans l'onglet Notifications). */
    volatile String hudError = "";
    /** Animation : apparition (pop in), 1,5 s affiche, disparition (pop out), avec fondu aux deux. */
    static final long IN_MS = 320, OUT_MS = 320;

    /** Duree de vie d'un popup : entree + temps choisi (onglet Notifications, 0,5 a 30 s) + sortie. */
    static long lifeMs(Config c) { return IN_MS + Math.round(Math.max(0.5, Math.min(30, c.popupSec)) * 1000) + OUT_MS; }

    /** Opacite du FOND seulement (0 = transparent, 1 = opaque) ; texte et couleurs restent pleins. */
    static double clampA(double a) { return Math.max(0.0, Math.min(1.0, a)); }

    private static double easeOut(double t) { t = Math.max(0, Math.min(1, t)); double u = 1 - t; return 1 - u * u * u; }
    private static double easeInOut(double t) { t = Math.max(0, Math.min(1, t)); return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) / 2; }
    private Method widthM;
    Object fontObj;   // renseigne aussi par l'ecran (sa propre police) ; sinon retrouve par reflexion
    java.util.function.Supplier<Object> screen = () -> null;

    private Object font() {
        if (fontObj != null) return fontObj;
        Minecraft mc = Minecraft.getInstance();
        try { fontObj = Minecraft.class.getField("font").get(mc); } catch (Throwable t) {
            try { fontObj = Minecraft.class.getMethod("font").invoke(mc); } catch (Throwable t2) { /* pas de police : rien ne s'affiche */ }
        }
        return fontObj;
    }

    /** {largeur, hauteur} de l'ecran en pixels GUI. */
    static int[] guiSize() {
        try {
            Object w = Minecraft.class.getMethod("getWindow").invoke(Minecraft.getInstance());
            return new int[]{(Integer) w.getClass().getMethod("getGuiScaledWidth").invoke(w), (Integer) w.getClass().getMethod("getGuiScaledHeight").invoke(w)};
        } catch (Throwable t) { return new int[]{427, 240}; }
    }
    private boolean widthTried;

    synchronized void push(String title, String body, int accent) {
        list.add(new Toast(title, body == null || body.isEmpty() ? List.of() : List.of(body.split("\n")), accent, System.currentTimeMillis()));
        while (list.size() > 5) list.remove(0);
    }

    int width(String s) {
        Minecraft mc = Minecraft.getInstance();
        if (!widthTried) {
            widthTried = true;
            if (font() != null) for (Method m : font().getClass().getMethods())
                if (m.getName().equals("width") && m.getParameterCount() == 1 && m.getParameterTypes()[0] == String.class) { widthM = m; break; }
        }
        try { if (widthM != null) return (Integer) widthM.invoke(font(), s); } catch (Throwable ignored) { widthM = null; }
        return s.length() * 6;
    }

    private List<String> wrap(String s, int px) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : s.split(" ")) {
            String t = line.length() == 0 ? word : line + " " + word;
            if (width(t) > px && line.length() > 0) { out.add(line.toString()); line = new StringBuilder(word); }
            else line = new StringBuilder(t);
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    /** Hauteur d'un popup (en unites avant mise a l'echelle). */
    private int height(List<String> wrapped) { return PAD * 2 + 12 + wrapped.size() * LINE_H; }

    private String fit(String s, int px) {
        if (width(s) <= px) return s;
        int n = s.length();
        while (n > 1 && width(s.substring(0, n) + "..") > px) n--;
        return s.substring(0, n) + "..";
    }

    /** Lignes coupees pour une largeur locale bw (avant mise a l'echelle du texte). */
    private List<String> wrapAll(List<String> lines, int bw) {
        List<String> w = new ArrayList<>();
        for (String l : lines) w.addAll(wrap(l, bw - PAD * 2 - 3));
        return w;
    }

    /** bg = opacite du fond (0..255), fg = opacite du texte / bords (0..255, seulement < 255 pendant l'animation). */
    private void box(GuiGraphicsExtractor g, int x, int y, int bw, String title, List<String> w, int accent, int bg, int fg) {
        int h = height(w);
        int a = fg << 24;
        if (bg > 0) g.fill(x, y, x + bw, y + h, (0xE6 * bg / 255 << 24) | 0x0B0D11);
        if (fg < 8) return;   // texte quasi invisible : MC le dessinerait opaque sous ~4
        g.fill(x, y, x + 3, y + h, a | (accent & 0xFFFFFF));
        g.fill(x, y, x + bw, y + 1, a | 0x363E4B);
        g.fill(x, y + h - 1, x + bw, y + h, a | 0x363E4B);
        g.fill(x + bw - 1, y, x + bw, y + h, a | 0x363E4B);
        g.text((net.minecraft.client.gui.Font) font(), fit(title, bw - PAD * 2 - 3), x + PAD + 3, y + PAD, a | (accent & 0xFFFFFF), false);
        int ly = y + PAD + 12;
        for (String l : w) { g.text((net.minecraft.client.gui.Font) font(), l, x + PAD + 3, ly, a | (TEXT & 0xFFFFFF), false); ly += LINE_H; }
    }

    private static Object pose(GuiGraphicsExtractor g) {
        try { return g.getClass().getMethod("pose").invoke(g); } catch (Throwable t) { return null; }
    }

    /** Applique translation + echelle ; false si l'echelle n'est pas disponible (on dessine alors a taille normale). */
    static boolean pushScale(GuiGraphicsExtractor g, float x, float y, float s) {
        Object p = pose(g);
        if (p == null) return false;
        try {
            p.getClass().getMethod("pushMatrix").invoke(p);
            p.getClass().getMethod("translate", float.class, float.class).invoke(p, x, y);
            p.getClass().getMethod("scale", float.class, float.class).invoke(p, s, s);
            return true;
        } catch (Throwable t) { return false; }
    }

    static void translate(GuiGraphicsExtractor g, float x, float y) {
        Object p = pose(g);
        try { if (p != null) p.getClass().getMethod("translate", float.class, float.class).invoke(p, x, y); } catch (Throwable ignored) { }
    }

    static void popScale(GuiGraphicsExtractor g) {
        Object p = pose(g);
        try { if (p != null) p.getClass().getMethod("popMatrix").invoke(p); } catch (Throwable ignored) { }
    }

    private static String num(long n) { return String.format(java.util.Locale.ROOT, "%,d", n).replace(',', ' '); }

    /** Suivi d'objectifs A farmer : une ligne par ingredient (orange tant qu'il manque, vert quand complet). Retourne la hauteur dessinee. */
    int drawGoals(GuiGraphicsExtractor g, List<Goal> gs, int x, int y, int bw, double alpha) {
        int ly = y;
        int al = 0xFF << 24;
        int bg = (int) (0xCC * clampA(alpha));
        int tx = bw - PAD * 2 - 3;
        for (Goal go : gs) {
            int accent = go.done() ? GOOD : WARN;
            int h = PAD * 2 + 12 + go.rows().size() * LINE_H;
            if (bg > 0) g.fill(x, ly, x + bw, ly + h, (bg << 24) | 0x0B0D11);
            g.fill(x, ly, x + 3, ly + h, al | (accent & 0xFFFFFF));
            g.text((net.minecraft.client.gui.Font) font(), fit((go.done() ? "\u2713 " : "") + go.title(), tx), x + PAD + 3, ly + PAD, al | (accent & 0xFFFFFF), false);
            int ry = ly + PAD + 12;
            for (GoalRow r : go.rows()) {
                boolean full = r.have() >= r.need();
                String qty = "  " + num(r.have()) + "/" + num(r.need());
                String t = fit(r.name(), Math.max(20, tx - width(qty))) + qty;   // la quantite reste toujours lisible
                g.text((net.minecraft.client.gui.Font) font(), t, x + PAD + 3, ry, al | ((full ? GOOD : TEXT) & 0xFFFFFF), false);
                ry += LINE_H;
            }
            ly += h + 4;
        }
        return ly - y;
    }

    /** Exemple pour l'editeur HUD. */
    int[] drawGoalSample(GuiGraphicsExtractor g, Config cfg, int sw, int sh) {
        List<Goal> sample = List.of(new Goal("Enchanted Gold Block", List.of(new GoalRow("Enchanted Gold", 96, 160), new GoalRow("Gold Ingot", 64, 64)), false));
        int x = (int) (cfg.goalX * sw), y = (int) (cfg.goalY * sh);
        float s = (float) cfg.goalScale;
        boolean scaled = pushScale(g, x, y, s);
        int h = drawGoals(g, sample, scaled ? 0 : x, scaled ? 0 : y, W, cfg.goalAlpha);
        if (scaled) popScale(g);
        return new int[]{Math.round(W * (scaled ? s : 1)), Math.round(Math.max(0, h - 4) * (scaled ? s : 1))};
    }

    /** Dessine un popup d'exemple (editeur HUD). Retourne {largeur, hauteur} a l'ecran. */
    int[] drawSample(GuiGraphicsExtractor g, Config cfg, int sw, int sh) {
        float s = (float) cfg.hudScale;
        int x = (int) (cfg.hudX * sw), y = (int) (cfg.hudY * sh);
        List<String> lines = List.of("Exemple de notification.", "Glisse-moi où tu veux.");
        boolean scaled = pushScale(g, x, y, s);
        List<String> w = wrapAll(lines, W);
        box(g, scaled ? 0 : x, scaled ? 0 : y, W, "\u25B2 HAUSSE  Enchanted Coal", w, WARN, (int) (255 * clampA(cfg.hudAlpha)), 255);
        if (scaled) popScale(g);
        return new int[]{Math.round(W * (scaled ? s : 1)), Math.round(height(w) * (scaled ? s : 1))};
    }

    /** Appele a chaque image par le HUD. */
    void render(GuiGraphicsExtractor g, Config cfg) {
        long now = System.currentTimeMillis();
        long life = lifeMs(cfg);
        Minecraft mc = Minecraft.getInstance();
        Object scr = screen.get();
        if (scr instanceof SkyFlipScreen || scr instanceof SplashScreen) return;
        try {
            List<Goal> gl = goals.get();
            if (!gl.isEmpty() && font() != null) {
                int[] gs0 = guiSize();
                boolean sc = pushScale(g, (int) (cfg.goalX * gs0[0]), (int) (cfg.goalY * gs0[1]), (float) cfg.goalScale);
                drawGoals(g, gl, sc ? 0 : (int) (cfg.goalX * gs0[0]), sc ? 0 : (int) (cfg.goalY * gs0[1]), W, cfg.goalAlpha);
                if (sc) popScale(g);
            }
        } catch (Throwable ignored) { }
        List<Toast> live;
        synchronized (this) {
            list.removeIf(t -> now - t.born() > life);
            live = new ArrayList<>(list);
        }
        if (live.isEmpty()) return;
        int[] gs = guiSize();
        int sw = gs[0], sh = gs[1];
        float s = (float) cfg.hudScale;
        int x = (int) (cfg.hudX * sw), y = (int) (cfg.hudY * sh);
        boolean scaled = pushScale(g, x, y, s);
        float ly = scaled ? 0 : y;
        int bx = scaled ? 0 : x;
        int bw = W;
        for (Toast t : live) {
            long age = now - t.born();
            // e : 0..1 (1 = pleinement affiche). Entree ease-out, sortie ease-in-out : pas d'a-coup aux extremites.
            double e = age < IN_MS ? easeOut((double) age / IN_MS)
                    : age > life - OUT_MS ? 1 - easeInOut((double) (age - (life - OUT_MS)) / OUT_MS) : 1;
            List<String> w = wrapAll(t.lines(), bw);
            int h = height(w);
            float cx = bx + bw / 2f, cy = ly + h / 2f;
            // leger glissement depuis la droite + zoom 0.92 -> 1 + fondu
            boolean pop = e < 1 && pushScale(g, cx + (float) ((1 - e) * 10), cy, (float) (0.92 + 0.08 * e));
            if (pop) translate(g, -cx, -cy);
            box(g, bx, Math.round(ly), bw, t.title(), w, t.accent(), (int) (255 * e * clampA(cfg.hudAlpha)), (int) (255 * e));
            if (pop) popScale(g);
            // a la sortie, la place se referme en douceur : les popups suivants remontent sans sauter
            ly += (h + 4) * (float) (age > life - OUT_MS ? e : 1);
        }
        if (scaled) popScale(g);
    }

    /** Branche le dessin sur le HUD Fabric par reflexion. La police n'existe pas encore au demarrage : elle est lue au dessin. */
    void register(Config cfgRef) {
        try {
            Class<?> reg = Class.forName("net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry");
            Class<?> elem = Class.forName("net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement");
            Class<?> idc = null;
            for (String n : new String[]{"net.minecraft.resources.Identifier", "net.minecraft.resources.ResourceLocation"}) {
                try { idc = Class.forName(n); break; } catch (ClassNotFoundException ignored) { }
            }
            if (idc == null) { hudError = "classe Identifier introuvable"; return; }
            Object id = null;
            for (Method m : idc.getMethods()) {
                if (!java.lang.reflect.Modifier.isStatic(m.getModifiers()) || m.getReturnType() != idc) continue;
                try {
                    if (m.getName().equals("fromNamespaceAndPath") && m.getParameterCount() == 2) id = m.invoke(null, "skyflip", "toasts");
                    else if (m.getName().equals("of") && m.getParameterCount() == 2) id = m.invoke(null, "skyflip", "toasts");
                    else if (m.getName().equals("parse") && m.getParameterCount() == 1) id = m.invoke(null, "skyflip:toasts");
                } catch (Throwable ignored) { }
                if (id != null) break;
            }
            if (id == null) { hudError = "création de l'identifiant impossible"; return; }
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(elem.getClassLoader(), new Class<?>[]{elem}, (p, m, a) -> {
                if (m.getDeclaringClass() == Object.class) {   // le registre peut hasher / comparer l'element
                    switch (m.getName()) {
                        case "hashCode": return System.identityHashCode(p);
                        case "equals": return p == a[0];
                        default: return "SWS-hud";
                    }
                }
                if (a != null) for (Object o : a) if (o instanceof GuiGraphicsExtractor g) { try { render(g, cfgRef); } catch (Throwable ignored) { } }
                return null;
            });
            for (Method m : reg.getMethods())
                if (m.getName().equals("addLast") && m.getParameterCount() == 2) { m.invoke(null, id, proxy); hudOk = true; hudError = ""; return; }
            // Plan B : apres le chat.
            Class<?> van = Class.forName("net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements");
            Object chat = van.getField("CHAT").get(null);
            for (Method m : reg.getMethods())
                if (m.getName().equals("attachElementAfter") && m.getParameterCount() == 3) { m.invoke(null, chat, id, proxy); hudOk = true; hudError = ""; return; }
            hudError = "aucune méthode d'enregistrement trouvée (Fabric API)";
        } catch (Throwable t) {
            hudOk = false;
            Throwable c = t.getCause() != null ? t.getCause() : t;
            hudError = c.getClass().getSimpleName() + ": " + c.getMessage();
        }
    }
}
