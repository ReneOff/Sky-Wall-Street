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
    private final Canvas c = new Canvas();

    /** qty = "15 360 / 25 600" ; ok = l'item est reuni. */
    record GoalRow(String id, String name, String qty, boolean ok) {}
    /** state = "2 / 3", head = ce que demande l'etape, next = l'etape d'apres ("" si c'est la derniere). */
    /** key = item suivi : sa fenetre garde sa place d'une etape a l'autre. */
    record Goal(String key, String title, String state, String head, List<GoalRow> rows, String next, boolean done) {}
    java.util.function.Supplier<List<Goal>> goals = List::of;

    /** Image d'un item (null = aucune). */
    java.util.function.Function<String, net.minecraft.world.item.ItemStack> stacks = id -> null;
    ItemIcons icons;

    private record Toast(String id, String title, List<String> lines, int accent, long born) {}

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
    java.util.function.Supplier<Object> screen = () -> null;

    /** {largeur, hauteur} de l'ecran en pixels GUI. */
    static int[] guiSize() {
        try {
            Object w = Minecraft.class.getMethod("getWindow").invoke(Minecraft.getInstance());
            return new int[]{(Integer) w.getClass().getMethod("getGuiScaledWidth").invoke(w), (Integer) w.getClass().getMethod("getGuiScaledHeight").invoke(w)};
        } catch (Throwable t) { return new int[]{427, 240}; }
    }

    synchronized void push(String id, String title, String body, int accent) {
        list.add(new Toast(id, title, body == null || body.isEmpty() ? List.of() : List.of(body.split("\n")), accent, System.currentTimeMillis()));
        while (list.size() > 5) list.remove(0);
    }

    private static int height(int lines) { return PAD * 2 + 16 + lines * LINE_H; }

    /** Place prise a gauche par l'image de l'item. */
    private static final int PICTURE = 42;

    private List<String> wrapAll(List<String> lines, int left) {
        List<String> w = new ArrayList<>();
        for (String l : lines) w.addAll(c.wrap(l, MAX - PAD * 2 - left, 15, true));
        return w;
    }

    /** Toile a la taille choisie par le joueur : un point = un demi-pixel GUI x l'echelle du popup. */
    private void begin(GuiGraphicsExtractor g, double scale) {
        c.begin(g, Math.max(1, Minecraft.getInstance().getWindow().getGuiScale()) * scale / 2);
    }

    /** Point de la toile qui correspond a un pixel GUI. */
    private static int at(double gui, double scale) { return (int) Math.round(gui * 2 / scale); }

    /** Dessine un popup et retourne sa largeur. bg = opacite du fond (reglage du joueur), a = opacite de l'ensemble pendant l'animation. */
    private int box(int x, int y, net.minecraft.world.item.ItemStack st, String title, List<String> w, int accent, double bg, double a) {
        int GAP = st == null ? Toasts.GAP : PICTURE;
        int al = (int) Math.round(255 * a) << 24, tw = c.tw(title, 16, true);
        for (String l : w) tw = Math.max(tw, c.tw(l, 15, true));
        int pw = Math.min(MAX, tw + PAD * 2 + GAP);
        c.box(x, y, pw, height(w.size()), 14, BACK, bg * a);
        c.fade = a;
        if (st != null) c.item(icons, st, x + PAD + 14, y + height(w.size()) / 2.0, 30);   // une pastille garde la couleur du message
        c.fade = 1;
        if (st != null) c.box(x + PAD + 25, y + height(w.size()) / 2 + 8, 9, 9, 5, Canvas.Fill.flat(accent, 0xFF0B0E13), a);
        else c.box(x + PAD, y + PAD + 4, 8, 8, 4, Canvas.Fill.flat(accent, 0), a);
        c.text(c.fit(title, pw - PAD * 2 - GAP, 16, true), x + PAD + GAP, y + PAD + 8, 16, true, al | TEXT & 0xFFFFFF);
        int ly = y + PAD + 29;
        for (String l : w) { c.text(l, x + PAD + GAP, ly, 15, true, al | DIM & 0xFFFFFF); ly += LINE_H; }
        return pw;
    }

    static String num(long n) { return String.format(java.util.Locale.ROOT, "%,d", n).replace(',', ' '); }

    private static final int ROW_ICON = 26;

    /** Fenetre de suivi a l'ecran, en pixels GUI. */
    record Win(Goal goal, int x, int y, int w, int h, double scale, double alpha) {
        int[] box() { return new int[]{x, y, w, h}; }
    }

    /** Ce que le joueur suit en ce moment ; un exemple s'il ne suit rien (editeur). */
    List<Goal> shown(boolean sample) {
        List<Goal> gl = goals.get();
        return !gl.isEmpty() || !sample ? gl : List.of(new Goal("", "Enchanted Gold Block", "1 / 3", "À farmer", List.of(new GoalRow("GOLD_INGOT", "Gold Ingot", "15 360 / 25 600", false)), "Ensuite : fabriquer Enchanted Gold", false));
    }

    /** Une fenetre par craft suivi : la ou le joueur l'a mise, sinon a la suite des autres. Toutes ont la meme largeur, a taille egale. */
    List<Win> layout(GuiGraphicsExtractor g, Config cfg, List<Goal> gs, int sw, int sh) {
        begin(g, 1);
        int pw = 0;
        for (Goal go : gs) {
            pw = Math.max(pw, Math.max(c.tw(go.title(), 16, true) + GAP + c.tw(state(go), 15, true), Math.max(c.tw(go.head(), 15, true), c.tw(go.next(), 15, true))));
            for (GoalRow r : go.rows()) pw = Math.max(pw, ROW_ICON + c.tw(r.name(), 15, true) + GAP + c.tw(r.qty(), 15, true));
        }
        c.end();
        pw = Math.min(MAX, pw + PAD * 2);
        Win[] out = new Win[gs.size()];
        List<int[]> taken = new ArrayList<>();
        int stack = 0;
        for (int i = 0; i < out.length; i++) {
            Goal go = gs.get(i);
            Config.Hud p = cfg.goalHud.get(go.key());
            double s = p == null ? cfg.goalScale : p.scale;
            int w = (int) Math.round(pw * s / 2), h = (int) Math.round(goalHeight(go) * s / 2);
            if (p == null) { stack += h + 3; continue; }
            out[i] = new Win(go, Math.max(0, Math.min((int) (p.x * sw), sw - w)), Math.max(0, Math.min((int) (p.y * sh), sh - h)), w, h, s, p.alpha);   // une liste plus longue remonte au lieu de sortir de l'ecran
            taken.add(out[i].box());
        }
        int y0 = Math.max(0, Math.min((int) (cfg.goalY * sh), sh - stack));
        for (int i = 0; i < out.length; i++) if (out[i] == null) {
            int w = (int) Math.round(pw * cfg.goalScale / 2), h = (int) Math.round(goalHeight(gs.get(i)) * cfg.goalScale / 2);
            int[] b = com.skyflip.core.Ui.place(taken, Math.max(0, Math.min((int) (cfg.goalX * sw), sw - w)), y0, w, h, 3, sw, sh);
            taken.add(b);
            out[i] = new Win(gs.get(i), b[0], b[1], w, h, cfg.goalScale, cfg.goalAlpha);
        }
        return List.of(out);
    }

    /** Un craft suivi : l'etape en cours, ce qu'il reste a y mettre, puis l'etape suivante. */
    void drawGoal(GuiGraphicsExtractor g, Win win) {
        Goal go = win.goal();
        begin(g, win.scale());
        int x = at(win.x(), win.scale()), ly = at(win.y(), win.scale()), pw = at(win.w(), win.scale());
        int h = goalHeight(go), left = x + PAD, right = x + pw - PAD, iw = pw - PAD * 2;
        String st = state(go);
        c.box(x, ly, pw, h, 14, BACK, clampA(win.alpha()));
        c.textR(st, right, ly + PAD + 8, 15, true, go.done() || st.startsWith("+") ? GOOD : WARN);
        c.text(c.fit(go.title(), iw - 10 - c.tw(st, 15, true), 16, true), left, ly + PAD + 8, 16, true, go.done() ? GOOD : TEXT);
        int ry = ly + PAD + 29;
        if (!go.done()) {
            c.text(c.fit(go.head(), iw, 15, true), left, ry, 15, true, INFO);
            for (GoalRow r : go.rows()) {
                ry += LINE_H;
                c.textR(r.qty(), right, ry, 15, true, r.ok() ? GOOD : TEXT);   // la quantite reste toujours lisible
                var img = stacks.apply(r.id());
                if (img != null) c.item(icons, img, left + 9, ry, 18); else c.box(left + 5, ry - 4, 8, 8, 4, Canvas.Fill.flat(INFO, 0));
                c.text(c.fit(r.name(), iw - 10 - ROW_ICON - c.tw(r.qty(), 15, true), 15, true), left + ROW_ICON, ry, 15, true, DIM);
            }
            if (!go.next().isEmpty()) c.text(c.fit(go.next(), iw, 15, true), left, ry + LINE_H, 15, true, INFO);
        }
        c.end();
    }
    private static int goalHeight(Goal go) { return height(go.done() ? 0 : 1 + go.rows().size() + (go.next().isEmpty() ? 0 : 1)); }
    private static String state(Goal go) { return go.done() ? "Terminé" : go.state(); }
    /** Popup d'exemple (editeur HUD). Retourne {largeur, hauteur} en pixels GUI. */
    int[] drawSample(GuiGraphicsExtractor g, Config cfg, int sw, int sh) {
        double s = cfg.hudScale;
        begin(g, s);
        List<String> w = List.of("1.2k -> 1.5k l'unité, 3 000 en stock");
        int pw = box(at((int) (cfg.hudX * sw), s), at((int) (cfg.hudY * sh), s), stacks.apply("ENCHANTED_COAL"), "Enchanted Coal en hausse, +24%", w, WARN, clampA(cfg.hudAlpha), 1);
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
            if (!gl.isEmpty()) {
                int[] gs = guiSize();
                for (Win w : layout(g, cfg, gl, gs[0], gs[1])) drawGoal(g, w);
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
            double e = cfg.light ? 1 : age < IN_MS ? easeOut((double) age / IN_MS)
                    : age > life - OUT_MS ? 1 - easeInOut((double) (age - (life - OUT_MS)) / OUT_MS) : 1;
            var st = t.id().isEmpty() ? null : stacks.apply(t.id());
            List<String> w = wrapAll(t.lines(), st == null ? GAP : PICTURE);
            box(bx + (int) Math.round((1 - e) * 30), Math.round(ly), st, t.title(), w, t.accent(), clampA(cfg.hudAlpha), e);   // glisse depuis la droite en fondu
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
