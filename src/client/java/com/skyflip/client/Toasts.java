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
    /** Largeur maximale en points (demi-pixels GUI) : chaque fenetre se serre sur son contenu. */
    private static final int MAX = 360, PAD = 12, GAP = 18, LINE_H = 21;
    static final int GOOD = 0xFFB7D8C4, WARN = 0xFFE6C79C, INFO = 0xFFA6B7CE, BAD = 0xFFE79C97, TEXT = 0xFFFFFFFF, DIM = 0xFFE3E7ED;
    private static final Canvas.Fill BACK = Canvas.Fill.flat(0xF00B0E13, 0x40D6DEEA);   // presque noir : le texte se lit sur n'importe quel decor
    private final Canvas c = new Canvas(true);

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

    synchronized void push(String title, String body, int accent) {
        list.add(new Toast(title, body == null || body.isEmpty() ? List.of() : List.of(body.split("\n")), accent, System.currentTimeMillis()));
        while (list.size() > 5) list.remove(0);
    }

    private static int height(int lines) { return PAD * 2 + 16 + lines * LINE_H; }

    private List<String> wrapAll(List<String> lines) {
        List<String> w = new ArrayList<>();
        for (String l : lines) w.addAll(c.wrap(l, MAX - PAD * 2 - GAP, 15, true));
        return w;
    }

    /** Toile a la taille choisie par le joueur : un point = un demi-pixel GUI x l'echelle du popup. */
    private void begin(GuiGraphicsExtractor g, double scale) {
        c.begin(g, (net.minecraft.client.gui.Font) font(), Math.max(1, Minecraft.getInstance().getWindow().getGuiScale()) * scale / 2);
    }

    /** Point de la toile qui correspond a un pixel GUI. */
    private static int at(double gui, double scale) { return (int) Math.round(gui * 2 / scale); }

    /** Dessine un popup et retourne sa largeur. bg = opacite du fond (reglage du joueur), a = opacite de l'ensemble pendant l'animation. */
    private int box(int x, int y, String title, List<String> w, int accent, double bg, double a) {
        int al = (int) Math.round(255 * a) << 24, tw = c.tw(title, 16, true);
        for (String l : w) tw = Math.max(tw, c.tw(l, 15, true));
        int pw = Math.min(MAX, tw + PAD * 2 + GAP);
        c.box(x, y, pw, height(w.size()), 14, BACK, bg * a);
        c.box(x + PAD, y + PAD + 4, 8, 8, 4, Canvas.Fill.flat(accent, 0), a);
        c.text(c.fit(title, pw - PAD * 2 - GAP, 16, true), x + PAD + GAP, y + PAD + 8, 16, true, al | TEXT & 0xFFFFFF);
        int ly = y + PAD + 29;
        for (String l : w) { c.text(l, x + PAD + GAP, ly, 15, true, al | DIM & 0xFFFFFF); ly += LINE_H; }
        return pw;
    }

    private static String num(long n) { return String.format(java.util.Locale.ROOT, "%,d", n).replace(',', ' '); }

    /** Suivi d'objectifs A farmer : seulement ce qui manque encore, le reste est compte dans le titre. Retourne {largeur, hauteur}. */
    private int[] drawGoals(List<Goal> gs, int x, int y, double alpha) {
        int ly = y, pw = 0;
        List<List<GoalRow>> miss = new ArrayList<>();
        for (Goal go : gs) {
            List<GoalRow> m = go.rows().stream().filter(r -> r.have() < r.need()).toList();
            miss.add(m);
            pw = Math.max(pw, c.tw(go.title(), 16, true) + GAP + c.tw(state(go, m), 15, true));
            for (GoalRow r : m) pw = Math.max(pw, c.tw(r.name(), 15, true) + GAP + c.tw(num(r.have()) + " / " + num(r.need()), 15, true));
        }
        pw = Math.min(MAX, pw + PAD * 2);
        for (int i = 0; i < gs.size(); i++) {
            Goal go = gs.get(i);
            int h = height(miss.get(i).size()), right = x + pw - PAD;
            String st = state(go, miss.get(i));
            c.box(x, ly, pw, h, 14, BACK, clampA(alpha));
            c.textR(st, right, ly + PAD + 8, 15, true, go.done() ? GOOD : WARN);
            c.text(c.fit(go.title(), pw - PAD * 2 - 10 - c.tw(st, 15, true), 16, true), x + PAD, ly + PAD + 8, 16, true, go.done() ? GOOD : TEXT);
            int ry = ly + PAD + 29;
            for (GoalRow r : miss.get(i)) {
                String qty = num(r.have()) + " / " + num(r.need());   // la quantite reste toujours lisible
                c.textR(qty, right, ry, 15, true, TEXT);
                c.text(c.fit(r.name(), pw - PAD * 2 - 10 - c.tw(qty, 15, true), 15, true), x + PAD, ry, 15, true, DIM);
                ry += LINE_H;
            }
            ly += h + 6;
        }
        return new int[]{pw, Math.max(0, ly - y - 6)};
    }

    private static String state(Goal go, List<GoalRow> miss) { return go.done() ? "Prêt" : (go.rows().size() - miss.size()) + " / " + go.rows().size(); }

    /** Exemple pour l'editeur HUD. Retourne {largeur, hauteur} en pixels GUI. */
    int[] drawGoalSample(GuiGraphicsExtractor g, Config cfg, int sw, int sh) {
        double s = cfg.goalScale;
        begin(g, s);
        int[] d = drawGoals(List.of(new Goal("Enchanted Gold Block", List.of(new GoalRow("Enchanted Gold", 96, 160), new GoalRow("Gold Ingot", 64, 64)), false)),
                at((int) (cfg.goalX * sw), s), at((int) (cfg.goalY * sh), s), cfg.goalAlpha);
        c.end();
        return new int[]{(int) Math.round(d[0] * s / 2), (int) Math.round(d[1] * s / 2)};
    }

    /** Popup d'exemple (editeur HUD). Retourne {largeur, hauteur} en pixels GUI. */
    int[] drawSample(GuiGraphicsExtractor g, Config cfg, int sw, int sh) {
        double s = cfg.hudScale;
        begin(g, s);
        List<String> w = List.of("1.2k -> 1.5k l'unité, 3 000 en stock");
        int pw = box(at((int) (cfg.hudX * sw), s), at((int) (cfg.hudY * sh), s), "Enchanted Coal en hausse", w, WARN, clampA(cfg.hudAlpha), 1);
        c.end();
        return new int[]{(int) Math.round(pw * s / 2), (int) Math.round(height(w.size()) * s / 2)};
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
                int[] gs = guiSize();
                begin(g, cfg.goalScale);
                drawGoals(gl, at((int) (cfg.goalX * gs[0]), cfg.goalScale), at((int) (cfg.goalY * gs[1]), cfg.goalScale), cfg.goalAlpha);
                c.end();
            }
        } catch (Throwable ignored) { }
        List<Toast> live;
        synchronized (this) {
            list.removeIf(t -> now - t.born() > life);
            live = new ArrayList<>(list);
        }
        if (live.isEmpty()) return;
        int[] gs = guiSize();
        double s = cfg.hudScale;
        begin(g, s);
        int bx = at((int) (cfg.hudX * gs[0]), s);
        float ly = at((int) (cfg.hudY * gs[1]), s);
        for (Toast t : live) {
            long age = now - t.born();
            // e : 0..1 (1 = pleinement affiche). Entree ease-out, sortie ease-in-out : pas d'a-coup aux extremites.
            double e = age < IN_MS ? easeOut((double) age / IN_MS)
                    : age > life - OUT_MS ? 1 - easeInOut((double) (age - (life - OUT_MS)) / OUT_MS) : 1;
            List<String> w = wrapAll(t.lines());
            box(bx + (int) Math.round((1 - e) * 30), Math.round(ly), t.title(), w, t.accent(), clampA(cfg.hudAlpha), e);   // glisse depuis la droite en fondu
            // a la sortie, la place se referme en douceur : les popups suivants remontent sans sauter
            ly += (height(w.size()) + 6) * (float) (age > life - OUT_MS ? e : 1);
        }
        c.end();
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
