package com.skyflip.client;

import com.skyflip.client.Canvas.Fill;
import com.skyflip.client.Canvas.Icon;
import com.skyflip.core.Config;
import com.skyflip.core.Curves;
import com.skyflip.core.Fmt;
import com.skyflip.core.Track;
import com.skyflip.core.Ui;
import com.skyflip.core.Views;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Interface Sky Wall Street, plein ecran : onglets en haut, liste a gauche, item choisi a droite, fiche complete au clic.
 * Tout est place en points de la maquette 1920x1080 (voir Canvas). Les zones cliquables sont refaites a chaque image, en dessinant.
 */
public final class SkyFlipScreen extends Screen {
    // ---- couleurs : noir profond, ardoise, ivoire ; menthe = gain ou possede, sable = manque ou attention, rouge = perte
    private static final int TEXT = 0xFFEFE8E4, SOFT = 0xFFABB5C4, INK = 0xFF12161D, GOOD = 0xFFB7D8C4, WARN = 0xFFE6C79C, BAD = 0xFFE79C97,
            IVORY = 0xFFFFFAF7, SLATE = 0xFFA6B7CE, LINE = 0x1AD6DEEA;
    static final Fill GLASS = new Fill(150, 0x5C4A5A74, 0xA30E1219, 0.45, 0x3A56637A, 0x29D6DEEA),
            BTN = new Fill(120, 0x33A0B4D2, 0x23909FBE, 0.5, 0x12788CAA, 0x2ED6DEEA),
            MAIN = new Fill(105, 0xFFF3EBE7, 0xFFD9D3D3, 0.45, 0xFFA9B8CC, 0),
            PICK = new Fill(100, 0x66D6DEEA, 0x4D96ACCC, 0.55, 0x3D6E84A6, 0x6BD6DEEA),   // choix en cours d'un filtre ou d'un menu : en retrait, l'oeil va d'abord a l'onglet et au bouton principal
            ON = new Fill(100, 0xFF8FA6C6, 0xFF7A90B2, 0.5, 0xFF667C9E, 0),
            SEL = new Fill(100, 0x4DF0E6E1, 0x3396ACCC, 0.55, 0x1A6E84A6, 0x57F0E6E1),
            PIC = new Fill(140, 0x61F3EBE7, 0x509FA6B5, 0.5, 0x405A7092, 0x4DF0E6E1),
            BOX = Fill.flat(0x570A0D12, 0x1FD6DEEA),
            BOX_ON = new Fill(125, 0x42F3EBE7, 0x38B6BECE, 0.5, 0x2E7890B4, 0x6BF0E6E1),
            MINT = new Fill(100, 0x33A6CDB7, 0x248FAFB6, 0.5, 0x147890B4, 0x42B0D4C0),
            SAND = new Fill(100, 0x33E1BE8C, 0x24AAA7A0, 0.5, 0x147890B4, 0x42E6C79C),
            DARK = new Fill(150, 0xF52E394B, 0xF5161B24, 0.5, 0xF50E1218, 0x40D6DEEA),
            TOOL = new Fill(120, 0xE0263042, 0xD8202836, 0.5, 0xD1181E29, 0x2ED6DEEA),
            HOVER = Fill.flat(0x14FFFFFF, 0), SHINE = Fill.flat(0x40FFFFFF, 0), KNOB = Fill.flat(0xFF12161D, 0), KNOB_OFF = Fill.flat(0xFFC2CAD6, 0);
    private static final int M = 24, TOP = 122, TOOLS = 115;           // marge dans la fenetre, haut du contenu
    private static final Icon[] TAB_ICONS = {Icon.SELL, Icon.CRAFT, Icon.FARM, Icon.PRICE, Icon.PIN, Icon.GEAR},
            SET_ICONS = {Icon.SACK, Icon.BELL, Icon.LIST, Icon.HUD, Icon.GEAR, Icon.PRICE, Icon.CMDS, Icon.INFO};

    private final SkyFlipClient client;
    private final MouseKeys keys = new MouseKeys();
    private final Canvas c = new Canvas();
    private String pageId;
    private Ui.Page pg;
    private long ver;
    private String filterSig;
    private final Map<String, Boolean> collapsedMap = new HashMap<>();

    // souris et zones cliquables de l'image en cours
    private record Hit(int x, int y, int w, int h, Runnable act) {}
    private final List<Hit> hits = new ArrayList<>(), rights = new ArrayList<>();
    private int mx, my, clip0 = 0, clip1 = Integer.MAX_VALUE;
    private boolean clickPending, rightPending;
    private List<Ui.Line> tooltip;
    private String tooltipTitle = "";

    // animations
    private final Map<String, Double> anims = new HashMap<>();
    private long frameNs = 0, transNs = 0;
    private double frameDt = 0;
    /** Parallaxe du fond, de -1 a 1 : suit la souris avec retard. */
    private double lightX = Double.NaN, lightY = Double.NaN;
    /** Pose par l'ecran d'accueil juste avant l'ouverture : le logo se dissout par-dessus le mod. */
    static boolean fromSplash = false;
    private final boolean zoomIn;
    /** Avancee de l'entree (ms) ; compte par petits pas : la premiere image, plus lente, ne mange pas l'animation. */
    private double enterMs = 0;

    // selection : onglet d'origine + identite de la carte ; fiche = vue complete de cet item
    private String selKey = "";
    private Ui.Card cur;
    private String curOrg = "";
    private boolean fiche;
    private String priceId = "";                           // item choisi dans l'onglet Prix
    private long priceVer = -1;
    private Ui.Card priceCard;
    private int curveRange = 1;   // 24 h : "Récente" est vide au lancement

    /** Defilement doux d'une zone. */
    private static final class Scroll {
        double pos, target;
        int max;
        int step(double dt, int content, int view) {
            max = Math.max(0, content - view);
            target = Math.max(0, Math.min(max, target));
            pos += (target - pos) * Math.min(1, dt / 60);
            if (Math.abs(target - pos) < 0.5) pos = target;
            pos = Math.max(0, Math.min(max, pos));
            return (int) Math.round(pos);
        }
        void reset() { pos = target = 0; }
        void at(double y) { pos = target = y; }
    }
    private final Scroll listScroll = new Scroll(), ficheScroll = new Scroll(), sackScroll = new Scroll();
    private int viewH = 600;

    public SkyFlipScreen(SkyFlipClient client, String pageId) {
        super(Component.literal("Sky Wall Street"));
        this.client = client;
        this.pageId = pageId;
        Config.Place p = client.config().place;
        if (p.page.equals(pageId)) {
            todo = p;
            selKey = p.item;
            sellSack = p.sack;
            craftKind = p.kind;
            if (pageId.equals("farm") && client.using().isEmpty() && !p.using.isEmpty()) client.use(p.using);
            curveRange = p.range;
            backPage = p.back;
            collapsedMap.putAll(p.collapsed);
        }
        load();
        this.ver = client.version();
        this.filterSig = filterSig();
        this.zoomIn = fromSplash;
        fromSplash = false;
        client.menuOpened();
    }

    /** /sws hud : l'editeur tout de suite ; « Terminé » revient au jeu et le mod rouvrira la ou il etait. */
    static SkyFlipScreen hud(SkyFlipClient client) {
        SkyFlipScreen s = new SkyFlipScreen(client, "hud");
        s.backPage = "";
        s.todo = null;
        return s;
    }

    // ---------------------------------------------------------------- cycle de vie

    /** Valeur du flou du joueur avant ouverture du mod (null = rien a restaurer). */
    private static Integer savedBlur;

    /**
     * Flou de fond un peu plus doux pendant que le mod est ouvert (environ 60 % du reglage du joueur, 5 -> 3),
     * remis a l'identique a la fermeture. Par reflexion : si l'option n'existe pas sous ce nom, rien ne change.
     */
    static void softBlur(boolean on, boolean light) {
        try {
            Object opts = net.minecraft.client.Minecraft.class.getField("options").get(net.minecraft.client.Minecraft.getInstance());
            Object inst = opts.getClass().getMethod("menuBackgroundBlurriness").invoke(opts);
            Method get = inst.getClass().getMethod("get"), set = inst.getClass().getMethod("set", Object.class);
            if (on && savedBlur == null) {
                savedBlur = (Integer) get.invoke(inst);
                set.invoke(inst, light ? 0 : (int) Math.round(savedBlur * 0.6));
            } else if (!on && savedBlur != null) {
                set.invoke(inst, savedBlur);
                savedBlur = null;
            }
        } catch (Throwable ignored) { }
    }

    @Override
    public void removed() { softBlur(false, false); SharpItems.clear(); savePlace(); client.menuClosed(); }

    // ---- reprise : le mod rouvre a l'endroit exact ou il a ete ferme

    /** Endroit pas encore retrouve (au lancement, les donnees arrivent en quelques secondes) ; un geste du joueur l'annule. */
    private Config.Place todo;

    private void savePlace() {
        Config k = client.config();
        if (todo == null && !backPage.isEmpty()) {
            Config.Place p = new Config.Place();
            p.page = client.firstOpen && pageId.equals("cmds") ? "sell" : pageId;
            client.firstOpen = false;
            p.item = cur == null || pageId.equals("alerts") ? selKey : key(curOrg, cur);
            p.priceId = priceId;
            p.sack = sellSack;
            p.back = backPage;
            p.fiche = fiche;
            p.kind = craftKind;
            p.using = client.using();
            p.range = curveRange;
            p.list = k.search.isEmpty() ? listScroll.target : -1;
            p.detail = ficheScroll.target;
            p.steps = benchScroll.target;
            p.sacks = sackScroll.target;
            p.collapsed.putAll(collapsedMap);
            k.place = p;
        }
        k.search = "";
        changed();
    }

    /** Remet la liste en place des qu'elle a du contenu, puis l'item et son detail des qu'il est la. */
    private void restore() {
        Config.Place p = todo;
        if (pg.sections().stream().allMatch(s -> s.size() == 0)) return;
        sackScroll.at(p.sacks);
        if (p.list >= 0) listScroll.at(p.list); else reveal = true;   // liste filtree a la fermeture : on va jusqu'a l'item
        if (pageId.equals("alerts") && p.fiche) {
            priceId = p.priceId;
            findCurrent();
            if (cur == null) return;
        } else if (!p.item.isEmpty()) {
            if (cur == null || !p.item.startsWith(curOrg + "|" + cur.kind() + "|" + cur.id() + "|")) return;
            select(curOrg, cur);
        }
        fiche = p.fiche;
        ficheScroll.at(p.detail);
        benchScroll.at(p.steps);
        if (pageId.equals("craft") && cur != null) { benchOpen = true; craftQ = 1; }   // volet deja ouvert, sans animation
        todo = null;
    }

    @Override
    protected void init() {
        softBlur(true, client.config().light);
        keys.reset();
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean twice) {
        if (e.button() == 0) clickPending = true;
        if (e.button() == 1) rightPending = true;
        return super.mouseClicked(e, twice);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        menu = null;
        todo = null;
        if (pageId.equals("hud")) { hudZoom += (int) Math.signum(dy); return true; }
        (fiche ? ficheScroll : pageId.equals("craft") && cur != null && mx > M + craftW || (pageId.equals("pins") || pageId.equals("farm")) && mx > c.w - M - panelW() ? benchScroll : pageId.equals("sell") && mx < M + SACKS_W ? sackScroll : listScroll).target -= dy * 90;
        return true;
    }

    /** Echap ferme le menu Trier ou la saisie, sinon le mod : il rouvrira au meme endroit. */
    @Override
    public void onClose() {
        if (askId != null) askId = null;
        else if (menu != null) menu = null;
        else if (sortOpen) sortOpen = false;
        else if (searchFocus) searchFocus = false;
        else super.onClose();
    }

    private String filterSig() {
        Config k = client.config();
        return pageId + "|" + client.using() + "|" + k.hideRisky + "|" + k.market + "|" + client.priceMarket + "|" + k.search
                + "|" + k.sorts + "|" + sellSack + "|" + craftKind + "|" + onlyHidden + "|" + k.blacklist;
    }

    private void refresh() {
        String q = pageId.equals("farm") ? client.config().search.strip() : "";
        if (!q.isEmpty() && using()) client.use("");   // une nouvelle recherche remplace « Crafts avec X »
        client.find(q);
        String fs = filterSig();
        if (client.version() == ver && fs.equals(filterSig)) return;
        ver = client.version();
        filterSig = fs;
        load();
    }

    /** Suivi des etapes de cette carte : le vrai s'il est epingle, sinon le plan de la fiche. */
    private Track plan(String org, Ui.Card k) {
        Track t = client.track(org, k.id());
        return t != null ? t : plans.computeIfAbsent(k, z -> Track.of(k.steps(), client::owned));
    }

    /** Plans des cartes de la page affichee ; vide a chaque mise a jour. */
    private final Map<Ui.Card, Track> plans = new java.util.IdentityHashMap<>();

    /** Une etape prete a dessiner : ingredients d'un cote, resultat de l'autre. */
    private static int stepH(Track.Step s) { return Math.max(104, s.inputs.size() * 38 + 30); }

    private static int stepsH(Track t) {
        int h = -26;
        for (Track.Step s : t.crafts()) h += stepH(s) + 26;
        return h + (t.gather ? 26 + 54 + t.gets().size() * 38 : 0);
    }

    /**
     * Les etapes d'un craft, dans l'ordre : ce que tu mets, une fleche, ce que tu obtiens. S'il manque des ressources, les reunir
     * est la premiere etape. Un clic sur le resultat ouvre sa recette dans le jeu.
     */
    private void drawSteps(Track t, int x, int y, int w) {
        int n = 0;
        List<Track.Step> make = t.crafts(), cur = t.current();
        if (t.gather) {
            List<Track.Step> get = t.gets();
            int h = 54 + get.size() * 38;
            boolean done = get.stream().allMatch(s -> s.done);
            c.box(x, y, w, h, 22, !done && !cur.isEmpty() && cur.get(0).get() ? BOX_ON : BOX);
            bubble(++n, x + 18, y + 14, done);
            c.text("Réunis les ressources", x + 66, y + 31, 20, true, TEXT);
            c.textR("tu as / il faut", x + w - 24, y + 31, 16, false, SOFT);
            for (int i = 0; i < get.size(); i++) {
                Track.Step s = get.get(i);
                int cy = y + 70 + i * 38;
                long need = t.need(s), have = Math.min(need, client.owned(s.item));
                boolean ok = s.done || have >= need;
                String q = s.done ? Fmt.exact(s.qty) : Fmt.exact(have) + " / " + Fmt.exact(need);
                icon("item", s.item, x + 82, cy, 28);
                right(x + 62, cy - 19, w - 70, 38, () -> itemMenu(s.item));
                c.textR(q, x + w - 24, cy, 18, true, ok ? GOOD : WARN);
                c.text(c.fit(client.itemName(s.item), w - 150 - c.tw(q, 18, true), 18, false), x + 106, cy, 18, false, TEXT);
            }
            y += h + 26;
            c.icon(Icon.DOWN, x + w / 2 - 11, y - 24, 22, SOFT);
        }
        for (int j = 0; j < make.size(); j++) {
            Track.Step s = make.get(j);
            int h = stepH(s), rw = Math.min(290, w * 38 / 100), rx = x + w - rw - 10, iw = rx - 52 - (x + 62);
            c.box(x, y, w, h, 22, cur.size() == 1 && cur.get(0) == s ? BOX_ON : BOX);
            bubble(++n, x + 18, y + h / 2 - 17, s.done);
            int cy = y + h / 2 - (s.inputs.size() - 1) * 19;
            for (Map.Entry<String, Long> e : s.inputs.entrySet()) {
                boolean coin = e.getKey().equals(com.skyflip.core.Ids.COIN);
                int from = 0;                                   // piece fabriquee a une etape precedente
                for (int i = 0; i < j; i++) if (make.get(i).item.equals(e.getKey())) from = i + 1 + (t.gather ? 1 : 0);
                String q = Fmt.exact(e.getValue()), nm = coin ? "coins" : client.itemName(e.getKey());
                if (!coin) { icon("item", e.getKey(), x + 82, cy, 30); right(x + 62, cy - 19, iw, 38, () -> itemMenu(e.getKey())); }
                c.text(q, x + 106, cy, 18, true, from > 0 ? WARN : TEXT);
                int nx = x + 106 + c.tw(q, 18, true) + 10, max = x + 62 + iw - nx;
                String shown = c.fit(nm, max - (from > 0 ? 34 : 0), 18, false);
                c.text(shown, nx, cy, 18, false, SOFT);
                if (from > 0) {
                    int tx = nx + c.tw(shown, 18, false) + 8;
                    c.box(tx, cy - 12, 24, 24, 12, SAND);
                    c.textC(Integer.toString(from), tx + 12, cy, 15, true, WARN);
                }
                if (over(x + 62, cy - 19, iw, 38) && (from > 0 || shown.endsWith("..."))) tip(nm, from > 0 ? List.of(Ui.Line.of("Fabriqué à l'étape " + from + ".", Ui.Tone.WARN)) : List.of());
                cy += 38;
            }
            c.icon(Icon.ARROW, rx - 39, y + h / 2 - 13, 26, SOFT);
            boolean forge = s.kind.equals("FORGE");
            int slots = client.config().forgeSlots;
            int ry = y + 10, rh = h - 20;
            boolean hov = zone(rx, ry, rw, rh, forge ? () -> { } : () -> client.openRecipe(s.item));
            c.box(rx, ry, rw, rh, 18, j == make.size() - 1 ? MINT : BTN);
            c.box(rx, ry, rw, rh, 18, HOVER, anim("st" + s.item, hov && !forge));
            icon("item", s.item, rx + 42, y + h / 2.0, 44);
            int tx = rx + 78, tw = rw - 92;
            List<String> name = c.wrap(client.itemName(s.item), tw, 18, true);
            if (name.size() > 2) name = List.of(name.get(0), c.fit(String.join(" ", name.subList(1, name.size())), tw, 18, true));
            String how = "x" + Fmt.exact(s.qty) + (forge ? ", forge " + Fmt.duration((s.crafts + slots - 1) / slots * s.seconds) : "");
            int ty = y + h / 2 - (name.size() * 22 + 20) / 2 + 11;
            for (String l : name) { c.text(l, tx, ty, 18, true, TEXT); ty += 22; }
            c.text(c.fit(how, tw, 16, false), tx, ty, 16, false, SOFT);
            if (hov) tip(forge ? "À faire à la forge" : "Ouvrir la recette dans le jeu", forge ? List.of(Ui.Line.of(Fmt.duration(s.seconds) + " par item. Durée affichée avec " + slots + (slots > 1 ? " slots libres." : " slot libre."), Ui.Tone.DIM)) : List.of());
            y += h + 26;
            if (j < make.size() - 1) c.icon(Icon.DOWN, x + w / 2 - 11, y - 24, 22, SOFT);
        }
    }

    private void bubble(int n, int x, int y, boolean done) {
        c.box(x, y, 34, 34, 17, done ? MINT : MAIN);
        if (done) c.icon(Icon.CHECK, x + 7, y + 7, 20, GOOD); else c.textC(Integer.toString(n), x + 17, y + 17, 18, true, INK);
    }

    private boolean settings() { return java.util.Arrays.stream(Ui.SETTINGS).anyMatch(t -> t[0].equals(pageId)); }

    private void switchTo(String id) {
        fiche = false;
        if (id.equals("settings")) id = settings() ? pageId : "sacks";
        if (using()) client.use("");
        if (id.equals(pageId)) return;
        if (id.equals("hud")) { backPage = pageId; wasDown = true; hudSel = -1; }
        if (id.equals("alerts")) client.priceMarket = "bz";
        pageId = id;
        onlyHidden = false;
        todo = null;
        client.config().search = "";
        ver = -1;
        refresh();
        listScroll.reset();
        selKey = "";
        cur = benchCard = null;
        craftQ = 0;
        benchOpen = reveal = false;
        searchFocus = false;
        sortOpen = false;
        menu = null;
        askId = null;
        transNs = System.nanoTime();
    }

    // ---------------------------------------------------------------- petits outils

    private static int tone(Ui.Tone t) {
        return switch (t) {
            case GOOD -> GOOD;
            case WARN -> WARN;
            case BAD -> BAD;
            case DIM -> SOFT;
            default -> TEXT;
        };
    }

    private boolean over(int x, int y, int w, int h) { return mx >= x && mx < x + w && my >= Math.max(y, clip0) && my < Math.min(y + h, clip1); }

    /** Zone cliquable ; vrai si la souris est dessus. */
    private boolean zone(int x, int y, int w, int h, Runnable act) {
        int y0 = Math.max(y, clip0), y1 = Math.min(y + h, clip1);
        if (y1 > y0) hits.add(new Hit(x, y0, w, y1 - y0, act));
        return over(x, y, w, h);
    }

    /** Zone qui repond au clic droit. */
    private void right(int x, int y, int w, int h, Runnable act) {
        int y0 = Math.max(y, clip0), y1 = Math.min(y + h, clip1);
        if (y1 > y0) rights.add(new Hit(x, y0, w, y1 - y0, act));
    }

    /** Valeur animee 0..1 (130 ms) attachee a une cle. */
    private double anim(String key, boolean on) {
        double v = anims.getOrDefault(key, 0.0), step = frameDt / 130.0;
        v = on ? Math.min(1, v + step) : Math.max(0, v - step);
        if (v == 0) anims.remove(key); else anims.put(key, v);
        return v * v * (3 - 2 * v);
    }

    private final Map<String, double[]> pills = new HashMap<>();

    /** Pastille active : glisse de l'ancien choix au nouveau. Rend {position, taille} le long de l'axe. */
    private double[] glide(String key, double at, double size) {
        double[] p = pills.computeIfAbsent(key, z -> new double[]{at, size});
        p[0] = Math.abs(p[0] - at) < 0.5 ? at : Canvas.ease(p[0], at, frameDt, 55);
        p[1] = Math.abs(p[1] - size) < 0.5 ? size : Canvas.ease(p[1], size, frameDt, 55);
        return p;
    }

    /** Part d'un choix recouverte par la pastille : son texte fonce quand elle passe dessus. */
    private static double under(double[] p, double at, double size) { return Math.max(0, 1 - Math.abs(p[0] + p[1] / 2 - at - size / 2) / size); }

    /** Le seul bouton du mod : pilule de verre, ou degrade ivoire vers ardoise s'il est principal ou actif. */
    private void button(String key, int x, int y, int w, int h, boolean on, Runnable act) {
        boolean hov = zone(x, y, w, h, act);
        double a = anim("on" + key, on), hv = anim("hv" + key, hov);
        if (a < 1) c.box(x, y, w, h, h / 2, BTN, 1 - a);
        c.box(x, y, w, h, h / 2, MAIN, a);
        c.box(x, y, w, h, h / 2, on ? SHINE : HOVER, hv);
    }

    /** Bouton a bascule (filtre, choix) : allume, il reste en retrait du bouton principal. */
    private void choice(String key, String label, int x, int y, int w, int h, boolean on, Runnable act) {
        choice(key, x, y, w, h, on, act);
        c.textC(label, x + w / 2.0, y + h / 2.0, 18, on, TEXT);
    }

    private void choice(String key, int x, int y, int w, int h, boolean on, Runnable act) {
        boolean hov = zone(x, y, w, h, act);
        double a = anim("on" + key, on), hv = anim("hv" + key, hov);
        if (a < 1) c.box(x, y, w, h, h / 2, BTN, 1 - a);
        c.box(x, y, w, h, h / 2, PICK, a);
        c.box(x, y, w, h, h / 2, HOVER, hv);
    }

    private void button(String key, String label, int x, int y, int w, int h, boolean on, Runnable act) {
        button(key, x, y, w, h, on, act);
        c.textC(label, x + w / 2.0, y + h / 2.0, 18, on, on ? INK : TEXT);
    }

    private int bw(String label) { return c.tw(label, 18, false) + 52; }

    /** Image de l'item, ou un carre de la couleur de sa rarete s'il n'en a pas. */
    private void icon(String kind, String id, double cx, double cy, int size) {
        if (kind.equals("plain") && pageId.equals("sacks")) kind = "sack";   // sack ou rangement pas encore lu
        if (c.item(client.icons(), stackFor(kind, id), cx, cy, size)) return;
        int col = client.rarityArgb(id);
        size = size * 3 / 4;
        c.box((int) cx - size / 2, (int) cy - size / 2, size, size, size / 4, Fill.flat(Canvas.mix(col != 0 ? col : 0xFF4A5670, 0xFF4A5670, 0.55), 0x40FFFFFF));
    }

    private static final java.util.Set<String> GENERIC = java.util.Set.of("paper", "player_head", "enchanted_book", "potion",
            "splash_potion", "filled_map", "barrier", "air", "written_book", "name_tag", "firework_star");

    private ItemStack stackFor(String kind, String id) { return stackFor(client, kind, id); }

    /** Image d'un item, aussi utilisee par les notifications. */
    static ItemStack stackFor(SkyFlipClient client, String kind, String id) {
        if (kind.equals("sack")) {
            String sid = client.sackItem(id);
            ItemStack bag = sid == null ? null : client.skullTexture(sid) != null || client.useModels() ? stackFor(client, "item", sid) : null;
            return bag != null ? bag : client.icons().ofBase(com.skyflip.core.Icons.sack(id));
        }
        ItemStack real = client.harvested(id);
        if (real != null) return real;
        String tex = client.skullTexture(id);
        if (tex != null) {
            ItemStack head = client.icons().head(tex);
            if (head != null) return head;
        }
        com.skyflip.core.Icons.Spec sp = client.iconSpec(id);
        if (!client.useModels() && GENERIC.contains(sp.base())) return null; // evite les "pages blanches"
        if (client.useModels() && "paper".equals(sp.base()) && sp.model().isEmpty()) return null;   // pas de modele connu
        return client.icons().stack(sp, client.useModels());
    }

    /** Lignes "libelle / valeur" (style KV) d'une liste : {libelle, valeur, ton}. */
    private static List<String[]> kvs(List<Ui.Line> lines) {
        List<String[]> out = new ArrayList<>();
        for (Ui.Line l : lines) if ("KV".equals(l.style())) { int t = l.text().indexOf('\t'); if (t > 0) out.add(new String[]{l.text().substring(0, t), l.text().substring(t + 1), l.tone().name()}); }
        return out;
    }

    /** Valeur d'une ligne, "" si absente. */
    private static String val(List<Ui.Line> lines, String label) {
        for (String[] e : kvs(lines)) if (e[0].equals(label)) return e[1];
        return "";
    }

    /** "145 106 840 coins (+8%)" -> "145 106 840". */
    private static String number(String s) { return s.replaceAll(" \\(.*", "").replace(" coins", ""); }

    private static long digits(String s) {
        String d = s == null ? "" : s.replaceAll("[^0-9]", "");
        try { return d.isEmpty() ? 0 : Long.parseLong(d); } catch (NumberFormatException e) { return 0; }
    }

    private static String about(String time) { return time.replace("~", "environ "); }

    /** Montant trop large : sans pourcentage, puis sans "coins", puis abrege. Jamais de chiffres coupes. */
    private String fitCoins(String s, int px, int size, boolean med) {
        if (c.tw(s, size, med) > px) s = s.replaceAll(" \\(.*", "");
        if (c.tw(s, size, med) > px) s = s.replace(" coins", "");
        if (c.tw(s, size, med) > px && s.matches("[+-]?[\\d ]+")) s = (s.startsWith("-") ? "-" : s.startsWith("+") ? "+" : "") + Fmt.coins(digits(s));
        return c.fit(s, px, size, med);
    }

    private void changed() { client.configChanged(); }

    // ---------------------------------------------------------------- selection

    /** Identite d'une carte : deux recettes du meme item sont deux cartes distinctes. */
    private static String key(String org, Ui.Card k) {
        java.util.Set<String> ing = new java.util.LinkedHashSet<>();
        for (Ui.Part p : k.schema()) ing.add(p.id());
        return org + "|" + k.kind() + "|" + k.id() + "|" + String.join(",", ing);
    }

    /** Onglet d'origine d'une section (sur la page Epingles : celui dont elle porte le nom). */
    private String origin(Ui.Section s) {
        if (!pageId.equals("pins")) return pageId;
        for (String[] pp : Views.PIN_PAGES) if (pp[1].equals(s.title())) return pp[0];
        return pageId;
    }

    /** Suit l'item choisi quand les donnees changent ; sinon le premier de la page. */
    private void findCurrent() {
        if (pageId.equals("alerts")) {
            curOrg = "alerts";
            if (priceId.isEmpty()) { cur = null; return; }
            if (priceCard == null || priceVer != client.version() || !priceCard.id().equals(priceId)) { priceCard = client.priceCard(priceId); priceVer = client.version(); }
            cur = priceCard;
            return;
        }
        Ui.Card near = null, first = null;
        String nearO = "", firstO = "";
        for (Ui.Section s : pg.sections()) {
            String o = origin(s);
            for (Ui.Card k : s.cards()) {
                if (first == null) { first = k; firstO = o; }
                if (key(o, k).equals(selKey)) { cur = k; curOrg = o; return; }
                if (near == null && selKey.startsWith(o + "|" + k.kind() + "|" + k.id() + "|")) { near = k; nearO = o; }
            }
        }
        if (near != null) { cur = near; curOrg = nearO; }
        else if (!fiche) { cur = pageId.equals("craft") ? null : first; curOrg = firstO; }   // Crafts : rien d'ouvert tant qu'on n'a pas clique
    }

    private void select(String org, Ui.Card k) {
        benchScroll.reset();
        selKey = key(org, k);
    }

    /** Ouvre l'onglet Crafts sur cet item. */
    private void goCraft(Ui.Card k) {
        if (!client.inMarket(k.id())) { client.config().market = ""; changed(); }
        switchTo("craft");
        selKey = key("craft", k);
    }

    /** Fleches : item precedent ou suivant de la page, sans repasser par la liste. */
    private void neighbor(int dir) {
        List<Object[]> all = new ArrayList<>();
        int at = -1;
        for (int si = 0; si < pg.sections().size(); si++) {
            Ui.Section s = pg.sections().get(si);
            if (collapsed(si)) continue;
            for (Ui.Card k : s.cards()) { if (k == cur) at = all.size(); all.add(new Object[]{origin(s), k}); }
        }
        if (at < 0 || at + dir < 0 || at + dir >= all.size()) return;
        select((String) all.get(at + dir)[0], (Ui.Card) all.get(at + dir)[1]);
        ficheScroll.reset();
        reveal = true;
    }

    // ---------------------------------------------------------------- image

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        long now = System.nanoTime();
        boolean light = client.config().light;
        frameDt = light ? 1e6 : frameNs == 0 ? 0 : Math.min(100, (now - frameNs) / 1e6);   // sans animations : tout arrive au bout en une image
        frameNs = now;
        if (todo != null) sellSack = todo.sack;               // Vendre l'oublie tant que les sacks ne sont pas lus
        refresh();
        hits.clear();
        rights.clear();
        tooltip = null;
        enterMs += light ? SplashScreen.EXIT_MS : Math.min(34, frameDt);
        double in = Math.min(1, enterMs / SplashScreen.EXIT_MS);
        float z = zoomIn ? (float) (1 - 0.12 * Math.pow(1 - in, 3)) : 1;   // le mod avance vers le joueur pendant que le logo se dissout
        g.pose().pushMatrix();
        g.pose().translate(width / 2f * (1 - z), height / 2f * (1 - z));
        g.pose().scale(z, z);
        Canvas.size = client.config().menuSize;
        c.begin(g);
        mx = c.fromGui(mouseX);
        my = c.fromGui(mouseY);
        if (pageId.equals("hud")) { drawHudEditor(g, mouseX, mouseY); drawTooltip(); }
        else {
            c.window();
            mx -= c.ox;
            my -= c.oy;
            boolean still = light;
            lightX = still ? 0 : Canvas.ease(lightX, Math.max(-1, Math.min(1, 2.0 * mx / c.w - 1)), frameDt, 180);
            lightY = still ? 0 : Canvas.ease(lightY, Math.max(-1, Math.min(1, 2.0 * my / c.h - 1)), frameDt, 180);
            c.fond(lightX, lightY, light ? 1 : client.config().menuAlpha);   // sans flou, le jeu se lirait a travers
            drawNav();
            findCurrent();
            if (todo != null) restore();
            if (fiche && cur == null) fiche = false;
            // changement d'onglet ou de vue : glisse de 14 points vers le haut
            double q = transNs == 0 || light ? 1 : Math.min(1, (now - transNs) / 1e6 / 200.0), e = 1 - (1 - q) * (1 - q) * (1 - q);
            g.pose().pushMatrix();
            g.pose().translate(0, (float) Math.round(14 * (1 - e)));
            c.fade = e;
            int rx = mx, ry = my;
            if (sortOpen || menu != null || askId != null || sugBox != null && over(sugBox[0], sugBox[1], sugBox[2], sugBox[3])) mx = my = -1;   // rien ne reagit sous le menu ouvert
            if (fiche) drawFiche(); else if (pageId.equals("sell")) drawSell(); else if (pageId.equals("alerts")) drawPrices(); else if (pageId.equals("craft")) drawCraft(); else drawPage();
            mx = rx;
            my = ry;
            sugBox = null;
            if (sortOpen) sortMenu(); else if (menu == null && askId == null && !fiche && pageId.equals("farm")) drawSuggest(searchR, 254 + 56, searchW);
            if (askId != null) askBox(); else if (menu != null) drawMenu();
            g.pose().popMatrix();
            c.fade = 1;
            drawNotice(now);
            drawTooltip();
        }
        type();
        int a = keys.arrow();
        if (a != 0 && cur != null && !pageId.equals("alerts") && (fiche || pageId.equals("craft"))) neighbor(a);
        else if (a != 0) (fiche ? ficheScroll : listScroll).target += a * (viewH - 80);
        boolean click = clickPending, rightClick = rightPending;
        clickPending = rightPending = false;
        if (rightClick && !sortOpen && askId == null) {
            menu = null;
            for (int i = rights.size() - 1; i >= 0; i--) {
                Hit h = rights.get(i);
                if (mx >= h.x() && mx < h.x() + h.w() && my >= h.y() && my < h.y() + h.h()) { h.act().run(); break; }
            }
        }
        if (click || a != 0) todo = null;
        if (click) onClick();
        c.end();
        g.pose().popMatrix();
        fadeIn(g, in);
    }

    private void onClick() {
        commitSec();                 // clic ailleurs = on valide la saisie en cours
        searchFocus = false;
        for (int i = hits.size() - 1; i >= 0; i--) {
            Hit h = hits.get(i);
            if (mx >= h.x() && mx < h.x() + h.w() && my >= h.y() && my < h.y() + h.h()) { client.click(); h.act().run(); return; }
        }
    }

    // ---- petit mot en bas de la fenetre apres une action

    private String notice = "";
    private long noticeNs;

    private void notice(String text) { notice = text; noticeNs = System.nanoTime(); }

    private void drawNotice(long now) {
        double t = (now - noticeNs) / 1e6;
        if (notice.isEmpty() || t > 2200) return;
        double e = client.config().light ? 1 : Math.min(1, Math.min(t / 160, (2200 - t) / 260));
        int w = c.tw(notice, 18, true) + 96, x = (c.w - w) / 2, y = c.h - M - 150 + (int) Math.round(10 * (1 - e));
        c.layer();
        c.fade = e;
        c.box(x, y, w, 50, 25, DARK);
        c.icon(Icon.CHECK, x + 22, y + 14, 22, GOOD);
        c.text(notice, x + 56, y + 25, 18, true, TEXT);
        c.fade = 1;
    }

    /** Tab : onglet suivant ; Maj + Tab : precedent. */
    @Override
    public boolean keyPressed(net.minecraft.client.input.KeyEvent e) {
        if (e.key() != 258 || askId != null || pageId.equals("hud")) return super.keyPressed(e);
        int at = 0;
        for (int i = 0; i < Ui.TABS.length; i++) if (Ui.TABS[i][0].equals(pageId) || i == Ui.TABS.length - 1 && settings()) at = i;
        client.click();
        switchTo(Ui.TABS[Math.floorMod(at + (e.hasShiftDown() ? -1 : 1), Ui.TABS.length)][0]);
        return true;
    }

    /** Entree : le logo de l'accueil se dissout par-dessus le mod ; sans accueil, simple fondu depuis le noir. */
    private void fadeIn(GuiGraphicsExtractor g, double q) {
        if (q >= 1) return;
        g.nextStratum();
        if (zoomIn) SplashScreen.drawExit(g, width, height, q);
        else g.fill(0, 0, width, height, (int) Math.round(255 * (1 - q) * (1 - q)) << 24);
    }

    // ---------------------------------------------------------------- navigation

    private void drawNav() {
        int w = c.w - 2 * M;
        c.box(M, M, w, 74, 37, GLASS);
        c.logo(M + 26, M + 15, 46, 44);
        int need = 0;
        for (String[] t : Ui.TABS) need += c.tw(t[1], 18, false) + 74;
        boolean names = need < w - 90;                       // fenetre etroite : le nom du mod part d'abord, puis ceux des onglets
        if (need < w - 260 || !names && w > 900) c.text("Sky Wall Street", M + 84, M + 37, 20, true, TEXT);
        int x = M + w - 10, px = x;
        double[] pill = {0, 1};
        for (int i = Ui.TABS.length - 1; i >= 0; i--) {
            boolean on = Ui.TABS[i][0].equals(pageId) || Ui.TABS[i][0].equals("settings") && settings();
            int tw = (names || on ? c.tw(Ui.TABS[i][1], 18, on) + 10 : 0) + 24 + 36;
            px -= tw;
            if (on) pill = glide("tab", px, tw);
            px -= 4;
        }
        c.box((int) pill[0], M + 10, (int) pill[1], 54, 27, MAIN);
        for (int i = Ui.TABS.length - 1; i >= 0; i--) {
            String id = Ui.TABS[i][0], lab = Ui.TABS[i][1];
            boolean on = id.equals(pageId) || id.equals("settings") && settings(), txt = names || on;
            int tw = (txt ? c.tw(lab, 18, on) + 10 : 0) + 24 + 36;
            x -= tw;
            boolean hov = zone(x, M + 10, tw, 54, () -> switchTo(id));
            double a = under(pill, x, tw);
            c.box(x, M + 10, tw, 54, 27, HOVER, anim("tabh" + id, hov && !on));
            int col = Canvas.mix(hov ? TEXT : SOFT, INK, a);
            c.icon(TAB_ICONS[i], x + 18, M + 25, 24, col);
            if (txt) c.text(lab, x + 52, M + 37, 18, on, col);
            if (hov && !on) tip(lab, Ui.TABS[i][2].isEmpty() ? List.of() : List.of(Ui.Line.of(Ui.TABS[i][2], Ui.Tone.DIM)));
            x -= 4;
        }
    }

    // ---------------------------------------------------------------- page : titre, filtres, liste, panneau

    private int panelW() { return pageId.equals("pins") ? c.w * 54 / 100 : settings() ? 480 : Math.max(600, Math.min(640, (int) (c.w * 0.36))); }

    private static final int SET_W = 250;

    /** Colonne de l'onglet Reglages. */
    private void settingsMenu() {
        c.box(M, TOP, SET_W, c.h - M - TOP, 26, GLASS);
        c.text("Réglages", M + 26, TOP + 42, 26, true, TEXT);
        int sel = 0;
        for (int i = 0; i < Ui.SETTINGS.length; i++) if (Ui.SETTINGS[i][0].equals(pageId)) sel = i;
        double[] pill = glide("set", TOP + 78 + sel * 56, 52);
        c.box(M + 14, (int) pill[0], SET_W - 28, 52, 18, PICK);
        for (int i = 0; i < Ui.SETTINGS.length; i++) {
            String id = Ui.SETTINGS[i][0];
            int y = TOP + 78 + i * 56;
            boolean on = id.equals(pageId), hov = zone(M + 14, y, SET_W - 28, 52, () -> switchTo(id));
            double a = under(pill, y, 52);
            c.box(M + 14, y, SET_W - 28, 52, 18, HOVER, anim("seth" + id, hov && !on));
            int col = Canvas.mix(hov ? TEXT : SOFT, TEXT, a);
            c.icon(SET_ICONS[i], M + 30, y + 14, 24, col);
            c.text(Ui.SETTINGS[i][1], M + 66, y + 26, 18, on, col);
        }
    }

    // ---- Farmer : tous les crafts possibles avec un item

    private boolean using() { return pageId.equals("farm") && !client.using().isEmpty(); }

    /** Page affichee : dans Farmer, la liste normale, la recherche ou les crafts possibles avec un item. */
    private String listId() { return using() ? "uses" : pageId.equals("farm") && !client.config().search.isBlank() ? "find" : pageId; }

    /** Montre dans Farmer tout ce qu'on peut fabriquer avec cet item ; "" = retour a la liste normale. */
    private void use(String id) {
        if (!pageId.equals("farm")) switchTo("farm");
        client.use(id);
        onlyHidden = false;
        client.config().search = "";
        searchFocus = fiche = false;
        selKey = "";
        listScroll.reset();
        ver = -1;
        refresh();
        transNs = System.nanoTime();
    }

    private static final int USE_H = 74;

    /** En haut de la liste : l'item choisi, ce qu'il en a, et la croix pour revenir. */
    private void useHead(int x, int y, int w) {
        String id = client.using();
        icon("item", id, x + 44, y + 34, 44);
        long own = client.owned(id);
        String have = own > 0 ? "Tu en as " + Fmt.exact(own) : "Tu n'en as pas encore";
        c.text(c.fit((client.raw(id) ? "Crafts avec " : "") + client.itemName(id), w - 170, 22, true), x + 84, y + 24, 22, true, TEXT);
        c.text(have, x + 84, y + 50, 16, false, own > 0 ? GOOD : SOFT);
        button("useX", x + w - 58, y + 10, 48, 48, false, () -> use(""));
        c.icon(Icon.X, x + w - 45, y + 23, 22, TEXT);
        if (over(x + w - 58, y + 10, 48, 48)) tip("Revenir à Farmer", List.of());
        c.rect(x + 14, y + USE_H - 6, w - 28, 1, LINE);
    }

    /** Items proposes pendant la frappe, sous la recherche de Farmer ; sugBox = leur cadre {x, y, largeur, hauteur}, null s'il n'y en a pas. */
    private List<String> sug = List.of();
    private String sugFor = "";
    private int[] sugBox;

    private void drawSuggest(int right, int y, int sw) {
        String q = client.config().search;
        sugBox = null;
        if (!pageId.equals("farm") || !searchFocus || q.isBlank()) return;
        if (!q.equals(sugFor)) { sugFor = q; sug = client.suggest(q); }
        if (sug.isEmpty()) return;
        int w = Math.max(sw, 420), x = right - w, h = 50 + sug.size() * 52;
        sugBox = new int[]{x, y, w, h};
        c.layer();
        c.box(x, y, w, h, 24, Fill.flat(0xFF12161D, 0x40D6DEEA));
        hits.add(new Hit(x, y, w, h, () -> { }));
        if (over(x, y, w, h)) rights.clear();
        c.text("Choisis un item", x + 26, y + 24, 16, false, SOFT);
        for (int i = 0; i < sug.size(); i++) {
            String id = sug.get(i);
            int iy = y + 40 + i * 52;
            boolean hov = zone(x + 10, iy, w - 20, 50, () -> use(id));
            c.box(x + 10, iy, w - 20, 50, 16, HOVER, hov ? 1 : 0);
            icon("item", id, x + 40, iy + 25, 34);
            long own = client.owned(id);
            String n = own > 0 ? Fmt.exact(own) : "";
            c.textR(n, x + w - 28, iy + 25, 16, false, GOOD);
            c.text(c.fit(client.itemName(id), w - 116 - c.tw(n, 16, false), 18, false), x + 68, iy + 25, 18, i == 0, hov || i == 0 ? TEXT : SOFT);
        }
    }

    private void drawPage() {
        if (pageId.equals("pins") && pg.rowCount() == 0) { noPins(); return; }
        boolean set = settings(), wide = pageId.equals("credits") || pageId.equals("hist") || pageId.equals("prefs") || pageId.equals("calc");
        if (set) settingsMenu();
        int l = set ? M + SET_W + 24 : M, lw = c.w - M - l - (wide ? 0 : 24 + panelW()), right = l + lw - 6;
        c.text(pg.title(), l + 6, 169, 72, true, TEXT);
        // fraicheur des prix
        long age = client.pricesAgeSec();
        String upd = age < 0 ? "Chargement des prix..." : age < 90 ? "Prix en direct" : "Prix d'il y a " + Fmt.duration(age);
        int ux = right - c.tw(upd, 16, false);
        if (ownPage() || textPage()) ux = right + 40;
        else {
            c.text(upd, ux, 227, 16, false, TEXT);
            c.box(ux - 18, 223, 9, 9, 5, Fill.flat(age >= 0 && age < 90 ? GOOD : WARN, 0));
        }
        // vue liste ou grille
        Config cfg = client.config();
        boolean toggle = pageId.equals("sacks");
        if (toggle && pg.rowCount() > 0) {
            boolean grid = grid();
            sortButton(right - 114, 145);
            c.box(right - 100, 148, 100, 44, 22, BTN);
            for (int i = 0; i < 2; i++) {
                boolean g = i == 1;
                int bx = right - 98 + i * 48;
                boolean hov = zone(bx, 150, 48, 40, () -> { cfg.listView = !g; listScroll.reset(); changed(); });
                double a = anim("view" + i, g == grid);
                c.box(bx, 150, 48, 40, 20, PICK, a);
                c.icon(g ? Icon.GRID : Icon.LIST, bx + 13, 159, 22, Canvas.mix(hov ? TEXT : SOFT, TEXT, a));
                if (hov) tip(g ? "Vue grille" : "Vue liste", List.of());
            }
        }
        String hid = pg.hidden() > 0 ? pg.hidden() + (pg.hidden() > 1 ? " cachés" : " caché") + " par tes filtres" : "";
        int subR = ux - 40;
        c.text(c.fit(pg.summary(), subR - l - 6 - c.tw(hid, 18, false) - 20, 18, false), l + 6, 227, 18, false, SOFT);
        c.textR(hid, subR, 227, 18, false, WARN);
        int y = 254;
        if (!pg.filterKey().isEmpty()) { market(right - marketW(), 145, marketW()); if (!using()) hiddenTool(right - marketW() - 14, 145); filters(l + 6, l + lw - 6, y, 9999); y += 82; } else y += pg.summary().isEmpty() && (ownPage() || textPage()) ? -26 : 4;
        int h = c.h - M - y;
        c.box(l, y, lw, pageId.equals("prefs") ? 6 * 64 + 20 : pageId.equals("calc") ? 7 * 64 + 20 : h, 26, GLASS);
        if (pageId.equals("notifs")) drawNotifs(l + 10, y + 10, lw - 20, h - 20);
        else if (pageId.equals("prefs")) drawPrefs(l + 10, y + 10, lw - 20);
        else if (pageId.equals("calc")) drawCalc(l + 10, y + 10, lw - 20);
        else {
            int top = using() ? USE_H : 0;
            if (top > 0) useHead(l + 10, y + 10, lw - 20);
            drawList(l + 10, y + 10 + top, lw - 20, h - 20 - top);
        }
        if (wide) return;
        int px = l + lw + 24, pw = panelW();
        c.box(px, TOP, pw, c.h - M - TOP, 26, GLASS);
        if (pageId.equals("notifs")) notifPanel(px, TOP, pw, c.h - M - TOP);
        else if (pageId.equals("cmds")) helpPanel(px, TOP, pw);
        else drawPanel(px, TOP, pw, c.h - M - TOP);
    }

    /** Rien d'epingle : a quoi sert l'onglet et ou commencer. */
    private void noPins() {
        c.text(pg.title(), M + 6, 169, 72, true, TEXT);
        int y = 234, w = c.w - 2 * M, h = c.h - M - y, cy = y + h / 2 - 110;
        c.box(M, y, w, h, 26, GLASS);
        c.box(c.w / 2 - 42, cy, 84, 84, 24, PIC);
        c.icon(Icon.PIN, c.w / 2 - 20, cy + 22, 40, TEXT);
        c.textC("Aucun item suivi", c.w / 2.0, cy + 124, 30, true, TEXT);
        c.textC("Suis un craft dans Farmer : ce qu'il reste à réunir s'affiche pendant que tu joues.", c.w / 2.0, cy + 164, 18, false, SOFT);
        String a = "Choisir un craft", b = "Choisir quoi farmer";
        int x = (c.w - bw(a) - bw(b) - 14) / 2;
        button("goC", a, x, cy + 196, bw(a), 50, true, () -> switchTo("craft"));
        button("goF", b, x + bw(a) + 14, cy + 196, bw(b), 50, false, () -> switchTo("farm"));
    }

    // ---- Crafts : une grille pleine page ; un clic deplie l'etabli a droite (gain, puis les etapes de haut en bas)

    private final Scroll benchScroll = new Scroll();
    /** Volet des etapes : 0 = ferme, 1 = ouvert ; benchCard reste dessinee pendant la fermeture. */
    private double craftQ;
    private Ui.Card benchCard;
    private boolean benchOpen, reveal;
    private int craftW;

    private void drawCraft() {
        int right = c.w - M, y = 208, h = c.h - M - y;
        filters(titleBar(onlyHidden ? 0 : pg.rowCount()), hiddenTool(right - 6, TOOLS), TOOLS, 340);
        boolean open = cur != null;
        if (open) benchCard = cur;
        if (open != benchOpen) { benchOpen = open; reveal = true; }
        craftQ = Math.max(0, Math.min(1, craftQ + (open ? 1 : -1) * frameDt / 220));
        int full = right - M, side = Math.max(480, full * 38 / 100);
        int lw = craftW = full - (int) Math.round((full - side) * (1 - Math.pow(1 - craftQ, 3)));
        c.box(M, y, lw, h, 26, GLASS);
        c.clip(M, y, lw, h);
        String[] kinds = {"Tous", "À la main", "Forge"};
        int kx = M + 16;
        for (int i = 0; i < 3; i++) {
            final int kind = i;
            int w = bw(kinds[i]) - 8;
            choice("kind" + i, kinds[i], kx, y + 14, w, 42, craftKind == i, () -> { craftKind = kind; listScroll.reset(); selKey = ""; });
            kx += w + 8;
        }
        drawList(M + 14, y + 68, (open ? side : full) - 28, h - 80);
        c.unclip();
        if (craftQ == 0 || benchCard == null) return;
        c.clip(M, y, full, h);
        bench(benchCard, M + lw + 24, y, full - side - 24, h);
        c.unclip();
    }

    /** L'etabli : l'item choisi, ce qu'il rapporte et comment le faire. */
    private void bench(Ui.Card k, int x, int y, int w, int h) {
        c.box(x, y, w, h, 26, GLASS);
        int ix = x + 28, iw = w - 56, by = y + h - 24 - 50;
        List<Ui.Line> t = k.tip();
        String gain = "+" + number(val(t, "Profit net")), than = "de profit";
        int gr = ix + iw - 68;                                // a gauche de la croix
        button("close", ix + iw - 48, y + 26, 48, 48, false, () -> selKey = "");
        c.icon(Icon.X, ix + iw - 35, y + 39, 22, TEXT);
        if (over(ix + iw - 48, y + 26, 48, 48)) tip("Fermer", List.of(Ui.Line.of("Ou un nouveau clic sur l'item. Flèches : craft suivant.", Ui.Tone.DIM)));
        c.textGrad(gain, gr - c.tw(gain, 40, true), y + 50, 40, true, IVORY, 0xFF93CBAA);
        c.textR(than, gr, y + 86, 16, false, SOFT);
        head(k, sub("craft", k), ix, y + 20, iw - 68 - Math.max(c.tw(gain, 40, true), c.tw(than, 16, false)) - 24);
        // actions
        int right = ix + iw;
        right -= hideW(k);
        hideButton(k, right, by);
        String pin = pinLabel("craft", k);
        right -= 12 + bw(pin);
        button("pin", pin, right, by, bw(pin), 50, false, () -> togglePin("craft", k));
        button("open", "Voir le détail", ix, by, Math.min(300, right - 12 - ix), 50, true, () -> { fiche = true; ficheScroll.reset(); selKey = key("craft", k); transNs = System.nanoTime(); });
        // trois reperes
        boolean forged = k.perHour() >= 0;
        int top = y + 126, sw = forged ? (iw - 36) / 4 : (iw - 24) / 3;
        String forge = val(t, "Durée de forge");
        stat(ix, top, sw, 84, "Vente", number(val(k.detail(), "Vente, taxe déduite")), "", false, TEXT);
        stat(ix + sw + 12, top, sw, 84, "Temps de vente", about(val(t, "Vente estimée")), "", false, TEXT);
        if (forge.isEmpty()) stat(ix + 2 * (sw + 12), top, sw, 84, "Profit par craft", number(val(t, "Profit par craft")), "", false, TEXT);
        else stat(ix + 2 * (sw + 12), top, sw, 84, "Forge, " + client.config().forgeSlots + (client.config().forgeSlots > 1 ? " slots" : " slot"), number(forge), "", false, TEXT);
        if (forged) {
            stat(ix + 3 * (sw + 12), top, sw, 84, "Profit par heure", Fmt.coins(k.perHour()), "", false, GOOD);
            if (over(ix + 3 * (sw + 12), top, sw, 84)) tip("Profit par heure de forge", List.of(Ui.Line.of("Ce que rapporte un slot en une heure.", Ui.Tone.DIM)));
        }
        top += 100;
        if (doubt(k, ix, top, iw)) top += 60;
        for (Ui.Line l : t) if (l.style().equals("RANK")) {   // un meilleur craft prend les memes ressources
            Ui.Card best = craftOf(l);
            final int ty = top;
            boolean hov = zone(ix, ty, iw, 52, () -> { if (best != null) { select("craft", best); reveal = true; } });
            c.box(ix, ty, iw, 52, 18, MINT);
            c.box(ix, ty, iw, 52, 18, HOVER, anim("tipCraft", hov));
            icon("item", l.icon(), ix + 34, ty + 26, 34);
            c.text(c.fit(l.text(), iw - 116, 18, false), ix + 62, ty + 26, 18, false, TEXT);
            c.icon(Icon.ARROW, ix + iw - 42, ty + 15, 22, TEXT);
            top += 66;
        }
        Track plan = plan("craft", k);
        int view = by - 16 - top, off = benchScroll.step(frameDt, stepsH(plan), view), bar = benchScroll.max > 0 ? 14 : 0;
        if (bar > 0) bar(ix + iw - 5, top, view, off, benchScroll.max);
        c.clip(x, top, w, view);
        clip0 = top; clip1 = top + view;
        drawSteps(plan, ix, top - off, iw - bar);
        c.unclip();
        clip0 = 0; clip1 = Integer.MAX_VALUE;
    }

    // ---- Vendre : les sacks a gauche, leurs items sur deux colonnes, l'item choisi en bas

    private static final int SACKS_W = 320;
    private static final String BL = "#blacklist", OUT = "Hors des sacks";
    /** Sack affiche : "" = tous, BL = la black list, sinon l'id de sa carte dans l'onglet Sacks. */
    private String sellSack = "";
    private boolean sortOpen;
    /** Droite et haut du bouton Trier : le menu s'ouvre dessous. */
    private int sortR, sortY;
    private int sellCount, blCount;
    private record SackRow(String id, String name, double value) {}
    private List<SackRow> sackRows = List.of();

    /** Charge la page ; Vendre : ne garde que le sack choisi. */
    private void load() {
        Ui.Page p = client.filteredPage(listId());
        pg = p;
        plans.clear();
        if (pageId.equals("craft") && craftKind > 0) {
            List<Ui.Section> only = new ArrayList<>();
            for (Ui.Section s : p.sections()) if (s.title().startsWith("Masqués")) only.add(s); else only.add(Ui.Section.ofCards(s.title(), s.subtitle(), s.collapsible(), s.startCollapsed(), s.cards().stream().filter(k -> forged(k) == (craftKind == 2)).toList()));
            pg = new Ui.Page(p.id(), p.title(), p.summary(), p.headers(), p.widths(), only, !client.config().market.isEmpty() ? p.empty() : craftKind == 2 ? "Aucune forge rentable avec ce que tu as." : "Aucun craft à la main rentable avec ce que tu as.", p.filterKey(), p.hidden());
        }
        if (pageId.equals("craft") || pageId.equals("farm")) splitHidden();
        total = 0;
        for (Ui.Section s : pg.sections()) if (!s.title().startsWith("Masqués") && !s.title().startsWith("Vente incertaine")) for (Ui.Card k : s.cards()) total += k.value();
        if (!pageId.equals("sell")) return;
        Map<String, Map<String, Long>> in = new LinkedHashMap<>();   // endroit -> item -> quantite ; tout ce qui n'est pas un sack tient en une ligne
        for (Ui.Section s : client.page("sacks").sections()) for (Ui.Card k : s.cards()) {
            if (client.locked(k.id())) continue;
            boolean box = s.title().equals(Views.STORAGE);
            if (k.kind().equals("sack"))
                for (Ui.Part q : k.parts()) in.computeIfAbsent(box ? OUT : k.id(), z -> new HashMap<>()).merge(q.id(), q.stock(), Long::sum);
        }
        if (!sellSack.equals(BL) && !in.containsKey(sellSack)) sellSack = "";
        List<Ui.Section> out = new ArrayList<>();
        Map<String, Double> sum = new HashMap<>();
        sellCount = blCount = 0;
        for (Ui.Section s : p.sections()) {
            boolean bl = s.title().startsWith("Masqués");
            if (bl) blCount += s.size(); else sellCount += s.size();
            List<Ui.Card> keep = new ArrayList<>();
            for (Ui.Card k : s.cards()) {
                String id = com.skyflip.core.Ids.norm(k.id());
                // le total d'un sack ne compte ni les ventes incertaines ni la black list
                if (!bl) for (var e : in.entrySet()) if (e.getValue().containsKey(id)) sum.merge(e.getKey(), s.title().startsWith("Vente incertaine") ? 0
                        : k.value() * Math.min(1, e.getValue().get(id) / (double) Math.max(1, k.stock())), Double::sum);
                if (bl ? sellSack.equals(BL) : sellSack.isEmpty() || !sellSack.equals(BL) && in.get(sellSack).containsKey(id)) keep.add(k);
            }
            out.add(Ui.Section.ofCards(s.title(), s.subtitle(), s.collapsible(), s.startCollapsed(), keep));
        }
        List<SackRow> rows = new ArrayList<>();
        for (var e : sum.entrySet()) rows.add(new SackRow(e.getKey(), e.getKey().replaceAll(" Sack$", "").replace("Enchanted ", "Ench. "), e.getValue()));
        rows.sort(java.util.Comparator.comparingDouble(SackRow::value).reversed().thenComparing(SackRow::name));
        sackRows = rows;
        pg = new Ui.Page(p.id(), p.title(), p.summary(), p.headers(), p.widths(), out,
                sellSack.equals(BL) ? NO_HIDDEN : p.empty(), p.filterKey(), p.hidden());
    }

    /** Fabriquer et Farmer : montre seulement les items masques. */
    private boolean onlyHidden;
    private int hiddenCount;

    /** Les masques ont leur propre vue, ouverte par le bouton du haut. */
    private void splitHidden() {
        List<Ui.Section> keep = new ArrayList<>();
        hiddenCount = 0;
        for (Ui.Section s : pg.sections()) {
            boolean hid = s.title().startsWith("Masqués");
            if (hid) hiddenCount += s.size();
            if (hid && onlyHidden) keep.add(Ui.Section.ofCards(s.title(), "", false, false, s.cards()));
            else if (!hid && !onlyHidden) keep.add(s);
        }
        pg = new Ui.Page(pg.id(), pg.title(), pg.summary(), pg.headers(), pg.widths(), keep, onlyHidden ? NO_HIDDEN : pg.empty(), pg.filterKey(), pg.hidden());
    }

    private int hiddenTool(int right, int y) {
        return tool("bl", hiddenCount > 0 ? "Masqués " + hiddenCount : "Masqués", Icon.HIDE, null, right, y, onlyHidden, () -> { onlyHidden = !onlyHidden; listScroll.reset(); selKey = ""; });
    }

    private static final String NO_HIDDEN = "Rien de masqué. Clique Masquer sur un item et il viendra ici.";

    /** Somme des cartes de la page (Vendre, Crafts), sans la black list ni les ventes incertaines. */
    private double total;
    /** Crafts : 0 = tous, 1 = a la main, 2 = avec une forge. */
    private int craftKind;

    private static boolean forged(Ui.Card k) { return k.steps().stream().anyMatch(s -> s.kind().equals("FORGE")); }

    private void showSack(String id) { sellSack = id; listScroll.reset(); selKey = ""; }

    private int tool(String key, String label, Icon ic, Icon end, int right, int y, boolean on, Runnable act) {
        int w = c.tw(label, 18, on) + 88 + (end != null ? 32 : 0), x = right - w;
        c.box(x, y, w, 50, 25, TOOL);
        choice(key, x, y, w, 50, on, act);
        int col = TEXT;
        c.icon(ic, x + 24, y + 14, 22, col);
        c.text(label, x + 58, y + 25, 18, on, col);
        if (end != null) c.icon(end, right - 42, y + 14, 22, col);
        return x - 14;
    }

    private int titleBar(int n) {
        Config cfg = client.config();
        c.text(pg.title(), M + 6, 140, 56, true, TEXT);
        String s = n > 1 ? "s" : "", say = n == 0 ? "" : pageId.equals("sell") ? n + " item" + s + ", " + Fmt.coins(total) + " en tout"
                : pageId.equals("craft") ? n + " item" + s + " à faire avec ce que tu as dans tes sacks" : "";
        c.text(say, M + 8, 184, 18, false, 0xFFD5DAE2);
        if (pg.hidden() > 0) {                                // un filtre actif se voit et s'enleve d'un clic
            String hid = pg.hidden() + (pg.hidden() > 1 ? " cachés, tout afficher" : " caché, tout afficher");
            int hx = M + 8 + (say.isEmpty() ? 0 : 24 + c.tw(say, 18, false));
            boolean hov = zone(hx - 8, 170, c.tw(hid, 18, false) + 16, 28, () -> { cfg.search = ""; cfg.hideRisky = false; changed(); });
            c.text(hid, hx, 184, 18, false, hov ? TEXT : WARN);
        }
        long age = client.pricesAgeSec();
        String upd = age < 0 ? "Chargement des prix..." : age < 90 ? "Prix en direct" : "Prix d'il y a " + Fmt.duration(age);
        int ux = c.w - M - 8 - c.tw(upd, 16, false);
        c.box(ux - 18, 180, 9, 9, 5, Fill.flat(age >= 0 && age < 90 ? GOOD : WARN, 0));
        c.text(upd, ux, 184, 16, false, TEXT);
        return M + 36 + c.tw(pg.title(), 56, true);
    }

    private void drawSell() {
        Config cfg = client.config();
        int right = c.w - M, y = 208, barH = 96, h = c.h - M - barH - 18 - y;
        // titre
        int left = titleBar(sellCount);
        // outils, de droite a gauche
        boolean bl = sellSack.equals(BL);
        int x = tool("bl", blCount > 0 ? "Masqués " + blCount : "Masqués", Icon.HIDE, null, right - 6, TOOLS, bl, () -> showSack(bl ? "" : BL));
        filters(left, x, TOOLS, 340);
        // sacks
        c.box(M, y, SACKS_W, h, 26, GLASS);
        market(M + 14, y + 14, SACKS_W - 28);
        int sy = y + 76, sh = h - 90, off = sackScroll.step(frameDt, (sackRows.size() + 1) * 52, sh), iw = SACKS_W - 28;
        if (sackScroll.max > 0) { bar(M + SACKS_W - 11, sy, sh, off, sackScroll.max); }
        c.clip(M, sy, SACKS_W, sh);
        clip0 = sy; clip1 = sy + sh;
        int at = -1;
        for (int i = 0; i < sackRows.size(); i++) if (sackRows.get(i).id().equals(sellSack)) at = i;
        double[] pill = glide("sack", (at + 1) * 52, 50);
        boolean any = at >= 0 || sellSack.isEmpty();
        if (any) c.box(M + 14, sy + (int) pill[0] - off, iw, 50, 18, PICK);
        for (int i = -1; i < sackRows.size(); i++) {
            SackRow s = i < 0 ? new SackRow("", "Tout", 0) : sackRows.get(i);
            int iy = sy + (i + 1) * 52 - off;
            if (iy + 50 < sy || iy > sy + sh) continue;
            boolean on = s.id().equals(sellSack), hov = zone(M + 14, iy, iw, 50, () -> showSack(s.id()));
            double a = any ? under(pill, (i + 1) * 52, 50) : 0;
            c.box(M + 14, iy, iw, 50, 18, HOVER, anim("skh" + s.id(), hov && !on));
            String v = i < 0 ? "" : Fmt.coins(s.value());
            c.textR(v, M + iw - 4, iy + 25, 18, true, TEXT);
            c.text(c.fit(s.name(), iw - 50 - c.tw(v, 18, true), 18, on), M + 32, iy + 25, 18, on, Canvas.mix(hov ? TEXT : SOFT, TEXT, a));
        }
        c.unclip();
        clip0 = 0; clip1 = Integer.MAX_VALUE;
        // items
        int lx = M + SACKS_W + 24, lw = right - lx;
        c.box(lx, y, lw, h, 26, GLASS);
        var v = client.visit;
        int top = v == null || sellSack.equals(BL) ? 0 : 46;
        if (top > 0) {
            String gain = signed(v.total()), lab = "Depuis ta dernière visite :";
            c.text(lab, lx + 38, y + 30, 16, false, SOFT);
            int gx = lx + 46 + c.tw(lab, 16, false);
            c.text(gain, gx, y + 30, 18, true, v.total() >= 0 ? GOOD : BAD);
            c.rect(lx + 24, y + 50, lw - 48, 1, LINE);
        }
        drawList(lx + 14, y + 10 + top, lw - 28, h - 20 - top);
        sellBar(M, y + h + 18, c.w - 2 * M, barH);
    }

    private static String signed(double v) { return (v < 0 ? "" : "+") + Fmt.coins(v); }

    private void sortMenu() {
        Config cfg = client.config();
        String[][] all = Ui.sorts(listId());
        int w = 300, x = sortR - w, y = sortY + 58;
        hits.add(new Hit(0, 0, c.w, c.h, () -> sortOpen = false));
        c.layer();
        c.box(x, y, w, all.length * 48 + 20, 24, Fill.flat(0xFF12161D, 0x40D6DEEA));
        for (int i = 0; i < all.length; i++) {
            String[] s = all[i];
            int iy = y + 10 + i * 48;
            boolean on = s[0].equals(Ui.sort(cfg, listId())[0]), hov = zone(x + 10, iy, w - 20, 46, () -> { cfg.sorts.put(listId(), s[0]); sortOpen = false; listScroll.reset(); changed(); });
            c.box(x + 10, iy, w - 20, 46, 16, HOVER, on || hov ? 1 : 0);
            c.text(s[1], x + 28, iy + 23, 18, on, on || hov ? TEXT : SOFT);
            if (on) c.icon(Icon.CHECK, x + w - 50, iy + 12, 22, TEXT);
        }
    }

    // ---- clic droit : ce qu'on peut faire d'un item, sans l'ouvrir

    private record Act(String label, Icon icon, Runnable run) {}
    private List<Act> menu;
    private int menuX, menuY;

    private void openMenu(String org, Ui.Card k) {
        List<Act> l = new ArrayList<>();
        String id = k.id();
        boolean item = k.kind().equals("item") || k.kind().equals("price");
        if (k.kind().equals("sack")) l.add(new Act(client.locked(id) ? "Déverrouiller" : "Verrouiller", Icon.LOCK, () -> toggleLock(id)));
        if (pinnable(org, k)) l.add(new Act(pinLabel(org, k), Icon.PIN, () -> togglePin(org, k)));
        if (hudable(org, k)) l.add(new Act(hudLabel(org, k), Icon.HUD, () -> toggleHud(org, k)));
        if (item && org.equals("alerts")) l.add(new Act(client.isPriceBlacklisted(id) ? "Remettre" : "Masquer", Icon.HIDE, () -> client.togglePriceBlacklist(id)));
        else if (item && List.of("sell", "craft", "farm").contains(org)) {
            boolean farm = org.equals("farm"), off = farm ? client.isBlacklisted(id) : client.isHidden(org, id);
            l.add(new Act(off ? "Remettre" : "Masquer", off ? Icon.BACK : Icon.HIDE, () -> { if (farm) client.toggleBlacklist(id); else client.toggleHidden(org, id); if (key(org, k).equals(selKey)) selKey = ""; notice(off ? "De retour dans la liste" : "Masqué : il est dans Masqués"); }));
        }
        if (item && !(using() && id.equals(client.using()))) usesAct(l, id);
        double ask = item ? client.sellPrice(id) : 0;
        if (ask > 0) l.add(new Act("Copier le prix : " + Fmt.unit(ask), Icon.PRICE, () -> {
            net.minecraft.client.Minecraft.getInstance().keyboardHandler.setClipboard(new java.math.BigDecimal(Double.toString(ask)).stripTrailingZeros().toPlainString());
            notice("Prix copié : juste sous le vendeur le moins cher");
        }));
        if (item) marketActs(l, id);
        showMenu(l);
    }

    private void usesAct(List<Act> l, String id) { if (client.hasUses(id)) l.add(new Act("Crafts possibles", Icon.CRAFT, () -> use(id))); }

    private void marketActs(List<Act> l, String id) {
        l.add(new Act(client.onBazaar(id) ? "Ouvrir au Bazaar" : "Chercher à l'AH", Icon.SELL, () -> client.openMarket(id)));
        l.add(new Act(targetLabel(id), Icon.BELL, () -> ask(id)));
    }

    /** Clic droit sur un item cite dans une fiche : contenu d'un sack, ressource, etape. */
    private void itemMenu(String id) {
        List<Act> l = new ArrayList<>();
        usesAct(l, id);
        marketActs(l, id);
        showMenu(l);
    }

    private void showMenu(List<Act> l) {
        if (l.isEmpty()) return;
        menu = l;
        menuX = mx;
        menuY = my;
    }

    private void drawMenu() {
        int w = 60;
        for (Act a : menu) w = Math.max(w, c.tw(a.label(), 18, false) + 96);
        int h = menu.size() * 48 + 20, x = Math.max(8, Math.min(menuX, c.w - w - 8)), y = Math.max(8, Math.min(menuY, c.h - h - 8));
        hits.add(new Hit(0, 0, c.w, c.h, () -> menu = null));
        c.layer();
        c.box(x, y, w, h, 24, Fill.flat(0xFF12161D, 0x40D6DEEA));
        for (int i = 0; i < menu.size(); i++) {
            Act a = menu.get(i);
            int iy = y + 10 + i * 48;
            boolean hov = zone(x + 10, iy, w - 20, 46, () -> { menu = null; a.run().run(); });
            c.box(x + 10, iy, w - 20, 46, 16, HOVER, hov ? 1 : 0);
            c.icon(a.icon(), x + 26, iy + 12, 22, hov ? TEXT : SOFT);
            c.text(a.label(), x + 62, iy + 23, 18, false, hov ? TEXT : SOFT);
        }
    }

    // ---- alerte a un prix choisi

    private String askId, askBuf = "";

    private String targetLabel(String id) {
        Config.Target t = client.config().targets.get(com.skyflip.core.Ids.norm(id));
        return t == null ? "Alerte de prix" : "Alerte : " + Fmt.coins(t.price);
    }

    private void ask(String id) {
        Config.Target t = client.config().targets.get(com.skyflip.core.Ids.norm(id));
        askId = id;
        askBuf = t == null ? "" : t.price == Math.rint(t.price) ? Fmt.exact((long) t.price) : String.valueOf(t.price);
        searchFocus = false;
        keys.typed();
    }

    private void saveAsk() {
        double v = Fmt.parse(askBuf);
        if (v <= 0) return;
        client.setTarget(askId, v);
        askId = null;
    }

    private void askBox() {
        String id = askId;
        double now = client.priceNow(id), v = Fmt.parse(askBuf);
        int w = 520, h = 262, x = (c.w - w) / 2, y = (c.h - h) / 2;
        hits.add(new Hit(0, 0, c.w, c.h, () -> askId = null));
        c.layer();
        c.box(x, y, w, h, 26, Fill.flat(0xFF12161D, 0x40D6DEEA));
        hits.add(new Hit(x, y, w, h, () -> { }));
        icon("item", id, x + 50, y + 48, 40);
        c.text(c.fit(client.itemName(id), w - 110, 20, true), x + 84, y + 36, 20, true, TEXT);
        c.text(now > 0 ? "Prix actuel : " + Fmt.unit(now) + (client.onBazaar(id) ? " (insta-buy)" : " (BIN le plus bas)") : "Prix actuel inconnu", x + 84, y + 62, 16, false, SOFT);
        c.box(x + 28, y + 92, w - 56, 50, 25, BTN);
        c.box(x + 28, y + 92, w - 56, 50, 25, Fill.flat(0, 0xB0F0E6E1));
        c.text(askBuf + cursor(), x + 52, y + 117, 18, true, TEXT);
        c.text(v > 0 ? "Tu seras prévenu si le prix " + new Config.Target(v, v >= now).text() + "." : "Tape un prix : 1500, 5k ou 1,2m.", x + 34, y + 164, 16, false, SOFT);
        boolean has = client.config().targets.containsKey(com.skyflip.core.Ids.norm(id));
        String del = "Retirer l'alerte";
        button("askOk", "Valider", x + w - 28 - bw("Valider"), y + h - 70, bw("Valider"), 50, v > 0, this::saveAsk);
        if (has) button("askNo", del, x + 28, y + h - 70, bw(del), 50, false, () -> { client.setTarget(id, 0); askId = null; });
    }

    // ---- tendance : petit triangle a cote d'un prix, sur la derniere heure

    /** Dessine la fleche centree sur (x, cy) ; faux si l'evolution n'est pas encore mesuree. */
    private boolean trend(String id, int x, int cy) {
        double t = client.trend(id);
        if (Double.isNaN(t)) return false;
        if (Math.abs(t) <= 0.005) c.rect(x - 5, cy - 1, 10, 2, SOFT);
        else for (int i = 0; i < 6; i++) c.rect(x - 1 - i, t > 0 ? cy - 3 + i : cy + 2 - i, 2 + 2 * i, 1, t > 0 ? GOOD : BAD);
        if (over(x - 10, cy - 12, 20, 24)) tip("Prix " + (Math.abs(t) <= 0.005 ? "stable" : t > 0 ? "en hausse" : "en baisse"), List.of(Ui.Line.of(Fmt.pct(t).replace('.', ',') + " sur la dernière heure.", Ui.Tone.DIM)));
        return true;
    }

    private String hideLabel(Ui.Card k) { return hiddenNow(k) ? "Remettre" : "Masquer"; }

    private boolean hiddenNow(Ui.Card k) { return curOrg.equals("farm") ? client.isBlacklisted(k.id()) : client.isHidden(curOrg, k.id()); }

    /** Panneau de Farmer : l'icone seule, la place va aux autres boutons. */
    private boolean hideIcon() { return pageId.equals("farm") && !fiche; }

    private int hideW(Ui.Card k) { return hideIcon() ? 50 : bw(hideLabel(k)) + 32; }
    private void hideButton(Ui.Card k, int x, int y) {
        boolean bl = hiddenNow(k);
        String org = curOrg;
        int w = hideW(k);
        button("hide", x, y, w, 50, false, () -> { if (org.equals("farm")) client.toggleBlacklist(k.id()); else client.toggleHidden(org, k.id()); fiche = false; selKey = ""; });
        c.icon(bl ? Icon.BACK : Icon.HIDE, x + (hideIcon() ? 14 : 24), y + 14, 22, TEXT);
        if (!hideIcon()) c.text(hideLabel(k), x + 58, y + 25, 18, false, TEXT);
        if (over(x, y, w, 50) && bl && hideIcon()) tip(hideLabel(k), List.of());
        if (over(x, y, w, 50) && !bl) tip("Masquer", List.of(Ui.Line.of("Tu le retrouves en haut, dans Masqués.", Ui.Tone.DIM)));
    }
    /** L'item choisi : quoi en faire, combien il rapporte, et les actions. */
    private void sellBar(int x, int y, int w, int h) {
        Ui.Card k = cur;
        if (k == null) return;
        c.box(x, y, w, h, 30, GLASS);
        String org = curOrg, pin = client.isPinned(org, k.id()) ? "Ne plus suivre" : "Suivre";
        int by = y + 23, right = x + w - 24 - hideW(k);
        hideButton(k, right, by);
        if (pinnable(org, k)) {
            right -= 12 + 50;
            choice("pin", right, by, 50, 50, client.isPinned(org, k.id()), () -> togglePin(org, k));
            c.icon(Icon.PIN, right + 14, by + 14, 22, TEXT);
            if (over(right, by, 50, 50)) tip(pin, List.of());
        }
        if (!k.kind().equals("plain")) {
            right -= 12 + 50;
            button("market", right, by, 50, 50, false, () -> client.openMarket(k.id()));
            c.icon(Icon.SELL, right + 14, by + 14, 22, TEXT);
            if (over(right, by, 50, 50)) tip(client.onBazaar(k.id()) ? "Ouvrir au Bazaar" : "Chercher à l'Auction House", List.of(Ui.Line.of("Il faut un Booster Cookie actif.", Ui.Tone.DIM)));
        }
        String all = "Voir le détail";
        right -= 12 + c.tw(all, 18, true) + 52;
        button("open", all, right, by, c.tw(all, 18, true) + 52, 50, true, () -> { fiche = true; ficheScroll.reset(); selKey = key(org, k); transNs = System.nanoTime(); });
        String[] sale = sale(k);
        right -= 30;
        if (!sale[0].isEmpty()) {
            c.textR("Tu reçois", right, y + 32, 16, false, SOFT);
            c.textR(sale[0], right, y + 60, 26, true, TEXT);
            trend(k.id(), right - c.tw(sale[0], 26, true) - 16, y + 60);
            right -= Math.max(c.tw(sale[0], 26, true) + 24, c.tw("Tu reçois", 16, false)) + 30;
        }
        Ui.Line better = betterLine(k);
        Ui.Card craft = better == null ? null : craftOf(better);
        if (craft != null) {
            String t = better.text().replaceAll(" rapporte .*", ""), gain = "+" + Fmt.coins(digits(better.text().replaceAll(".* rapporte (.*) de plus.*", "$1"))) + " de profit";
            int pw = Math.min(330, Math.max(c.tw(t, 18, true), c.tw(gain, 16, true)) + 116), px = right - pw;
            boolean hov = zone(px, y + 14, pw, h - 28, () -> goCraft(craft));
            c.box(px, y + 14, pw, h - 28, 22, MINT);
            c.box(px, y + 14, pw, h - 28, 22, HOVER, anim("better", hov));
            icon("item", better.icon(), px + 36, y + h / 2.0, 36);
            c.text("Conseil", px + 66, y + 28, 15, false, SOFT);
            c.text(c.fit(t, pw - 116, 18, true), px + 66, y + 48, 18, true, TEXT);
            c.text(gain, px + 66, y + 69, 16, true, GOOD);
            c.icon(Icon.ARROW, px + pw - 40, y + h / 2 - 11, 22, TEXT);
            right = px - 24;
        }
        icon(k.kind(), k.id(), x + 54, y + h / 2.0, 48);
        int tx = x + 98, max = right - tx;
        String todo = sale[3];
        List<String> l = c.wrap(todo, max, 16, false);
        if (l.size() > 2 && over(tx, y, max, h)) tip(k.title(), List.of(Ui.Line.of(todo, Ui.Tone.DIM)));
        if (l.size() > 2) l = List.of(l.get(0), c.fit(String.join(" ", l.subList(1, l.size())), max, 16, false));
        name(k.title(), k.warn(), tx, y + (l.size() == 1 ? 36 : 24), max, 20);
        for (int i = 0; i < l.size(); i++) c.text(l.get(i), tx, y + (l.size() == 1 ? 62 : 50 + i * 22), 16, false, SOFT);
    }

    /** Commandes et Credits : des lignes de texte, pas d'items. */
    private boolean textPage() { return pageId.equals("cmds") || pageId.equals("credits") || pageId.equals("hist"); }

    /** Reglages dessines a la main : interrupteurs. */
    private boolean ownPage() { return pageId.equals("notifs") || pageId.equals("prefs") || pageId.equals("calc"); }

    private boolean grid() { return pageId.equals("craft") || pageId.equals("sacks") && !client.config().listView; }

    // ---- filtres

    private boolean searchFocus, secFocus;
    /** Bord droit et largeur du champ de recherche : les suggestions s'ouvrent dessous. */
    private int searchR, searchW;
    private String secBuf = "";

    private static String cursor() { return (System.currentTimeMillis() / 500) % 2 == 0 ? "|" : " "; }

    /** Trier, Cacher les suspects, Rechercher : poses de droite a gauche ; la recherche prend la place libre, jusqu'a max. */
    private void filters(int left, int right, int y, int max) {
        boolean mk = pageId.equals("craft") || pageId.equals("alerts");   // Vendre : au-dessus des sacks ; A farmer : a cote du titre
        int rw = bw("Cacher les suspects"), sw = Math.max(150, Math.min(max, right - left - rw - sortW() - 28 - (mk ? marketW() + 14 : 0))), x = right - sw;
        c.box(x, y, sw, 50, 25, TOOL);
        drawSearch(x, y, sw);
        searchR = right; searchW = sw;
        x -= 14 + rw;
        c.box(x, y, rw, 50, 25, TOOL);
        drawRisky(x, y);
        x -= 14;
        if (mk) { x -= marketW(); market(x, y, marketW()); x -= 14; }
        sortButton(x, y);
    }

    private static final String[][] MARKETS = {{"", "Tous", "Bazaar et Auction House"}, {"bz", "BZ", "Seulement ce qui se vend au Bazaar"}, {"ah", "AH", "Seulement ce qui se vend à l'Auction House"}};

    private int marketW() {
        int w = 8;
        for (String[] m : MARKETS) w += c.tw(m[1], 18, true) + 30;
        return w;
    }

    /** Tous, Bazaar ou Auction House. */
    private void market(int x, int y, int width) {
        Config cfg = client.config();
        boolean prix = pageId.equals("alerts");
        String cur = prix ? client.priceMarket : cfg.market;
        int more = (width - marketW()) / MARKETS.length;
        c.box(x, y, width, 50, 25, TOOL);
        c.box(x, y, width, 50, 25, BTN);
        x += 4;
        int px = x;
        double[] pill = {0, 1};
        for (String[] m : MARKETS) {
            int w = c.tw(m[1], 18, true) + 30 + more;
            if (m[0].equals(cur)) pill = glide("mk" + pageId, px - x, w);     // relatif : la barre peut bouger
            px += w;
        }
        c.box(x + (int) pill[0], y + 4, (int) pill[1], 42, 21, PICK);
        int x0 = x;
        for (String[] m : MARKETS) {
            int w = c.tw(m[1], 18, true) + 30 + more;
            boolean on = m[0].equals(cur), hov = zone(x, y + 4, w, 42, () -> { if (prix) client.priceMarket = m[0]; else cfg.market = m[0]; listScroll.reset(); changed(); });
            double a = under(pill, x - x0, w);
            c.textC(m[1], x + w / 2.0, y + 25, 18, on, Canvas.mix(hov ? TEXT : SOFT, TEXT, a));
            if (hov) tip(m[2], List.of());
            x += w;
        }
    }


    private String sortLabel() {
        String by = Ui.sort(client.config(), listId())[1];
        return "Trier : " + by.substring(0, 1).toLowerCase(Locale.ROOT) + by.substring(1);
    }

    private int sortW() { return c.tw(sortLabel(), 18, false) + 120; }

    private void sortButton(int right, int y) {
        sortR = Math.max(right, M + 6 + 300);
        sortY = y;
        tool("sort", sortLabel(), Icon.SORT, Icon.DOWN, right, y, false, () -> sortOpen = !sortOpen);
    }

    /** Interrupteur des prix suspects. */
    private void drawRisky(int x, int y) {
        Config cfg = client.config();
        String sus = "Cacher les suspects";
        choice("risky", sus, x, y, bw(sus), 50, cfg.hideRisky, () -> { cfg.hideRisky = !cfg.hideRisky; changed(); });
        if (over(x, y, bw(sus), 50)) tip(sus, List.of(Ui.Line.of("Ceux avec un losange orange.", Ui.Tone.DIM)));
    }

    private void drawSearch(int x, int y, int sw) {
        Config cfg = client.config();
        int right = x + sw;
        button("search", x, y, sw, 50, false, () -> { searchFocus = true; keys.typed(); });
        if (searchFocus) c.box(x, y, sw, 50, 25, Fill.flat(0, 0xB0F0E6E1));
        c.icon(Icon.SEARCH, x + 26, y + 13, 24, SOFT);
        boolean empty = cfg.search.isEmpty() && !searchFocus;
        String typed = cfg.search + (searchFocus ? cursor() : "");
        while (typed.length() > 1 && c.tw(typed, 18, true) > sw - 112) typed = typed.substring(1);   // la fin de la saisie reste visible
        String hint = pageId.equals("farm") ? "Que veux-tu farmer ?" : "Rechercher un item";
        c.text(empty ? c.tw(hint, 18, false) > sw - 80 ? "Chercher" : hint : typed, x + 62, y + 25, 18, !empty, empty ? SOFT : TEXT);
        if (!cfg.search.isEmpty()) {
            int cx = right - 44;
            boolean hov = zone(cx, y + 7, 36, 36, () -> { cfg.search = ""; changed(); });
            c.icon(Icon.X, cx + 8, y + 15, 20, hov ? IVORY : SOFT);
        }
    }

    /** Frappe au clavier dans le champ actif : recherche ou duree des popups. Entree valide. */
    private void type() {
        if (askId != null) {
            String add = keys.typed();
            int e = keys.edit();
            if (e == 1 && !askBuf.isEmpty()) askBuf = askBuf.substring(0, askBuf.length() - 1);
            for (char ch : add.toCharArray()) if (askBuf.length() < 14 && (Character.isDigit(ch) || "kmb,. ".indexOf(ch) >= 0)) askBuf += ch;
            if (e == 2) saveAsk();
            return;
        }
        if (!searchFocus && !secFocus) {                      // taper une lettre suffit pour chercher
            if (fiche || sortOpen || menu != null || pg.filterKey().isEmpty()) return;
            String first = keys.typed().strip();
            if (first.isEmpty()) return;
            Config cfg = client.config();
            todo = null;
            String q = cfg.search + first;
            cfg.search = q.substring(0, Math.min(30, q.length()));
            searchFocus = true;
            listScroll.reset();
            changed();
            return;
        }
        String add = keys.typed();
        int e = keys.edit();
        if (searchFocus) {
            Config cfg = client.config();
            String q = cfg.search;
            if (e == 1 && !q.isEmpty()) q = q.substring(0, q.length() - 1);
            q += add;
            if (q.length() > 30) q = q.substring(0, 30);
            if (!q.equals(cfg.search)) { cfg.search = q; listScroll.reset(); changed(); }
            if (e == 2 && pageId.equals("farm") && !sug.isEmpty() && cfg.search.equals(sugFor) && !cfg.search.isBlank()) use(sug.get(0));   // Entree : la premiere suggestion
            if (e == 2) searchFocus = false;
        } else {
            if (e == 1 && !secBuf.isEmpty()) secBuf = secBuf.substring(0, secBuf.length() - 1);
            for (char ch : add.replace('.', ',').toCharArray()) if (secBuf.length() < 4 && (Character.isDigit(ch) || ch == ',' && !secBuf.contains(","))) secBuf += ch;
            if (e == 2) commitSec();
        }
    }

    // ---- liste

    /** Element de la liste : titre de section, carte, rangee de tuiles, ligne de Prix ou commande. */
    private static final class It {
        final int h;
        Ui.Section head, sec;
        Ui.Card card;
        List<Ui.Card> tiles;
        Ui.Row row;
        int si;
        It(int h) { this.h = h; }
    }

    private boolean collapsed(int si) {
        Ui.Section s = pg.sections().get(si);
        return s.collapsible() && collapsedMap.getOrDefault(pageId + "#" + s.title(), s.startCollapsed() && (!pageId.equals("sell") || sellSack.isEmpty()));   // un sack choisi montre tout
    }

    private static final int TILE = 146;

    /** Crafts sans volet ouvert : la grille prend toute la page, ses tuiles sont plus grandes. */
    private boolean wide() { return pageId.equals("craft") && cur == null; }

    private int tileH() { return wide() ? 186 : TILE; }

    private int cols(int w) { return Math.max(1, (w - 6) / ((wide() ? 186 : TILE) + 8)); }

    private List<It> items(int w) {
        List<It> out = new ArrayList<>();
        int cols = pageId.equals("sell") ? 2 : cols(w);
        for (int si = 0; si < pg.sections().size(); si++) {
            Ui.Section s = pg.sections().get(si);
            if (s.size() == 0) continue;
            boolean obvious = out.isEmpty() && !s.collapsible() && !pageId.equals("pins") && !textPage() && !pageId.equals("sacks") && !pageId.equals("alerts");
            if (!obvious) { It t = new It(s.subtitle().isEmpty() || collapsed(si) ? 62 : 84); t.head = s; t.si = si; out.add(t); }
            if (collapsed(si)) continue;
            if (grid() || pageId.equals("sell")) for (int i = 0; i < s.cards().size(); i += cols) { It t = new It(grid() ? tileH() + 8 : 58); t.tiles = s.cards().subList(i, Math.min(s.cards().size(), i + cols)); t.sec = s; out.add(t); }
            else for (Ui.Card k : s.cards()) { It t = new It(75); t.card = k; t.sec = s; out.add(t); }
            for (Ui.Row r : s.rows()) { It t = new It(textPage() ? 28 + 24 * c.wrap(r.b(), w - w * pg.widths()[0] / 100 - 38, 18, false).size() : PRICE_ROW); t.row = r; t.sec = s; out.add(t); }
        }
        return out;
    }

    private void drawList(int x, int y, int w, int h) {
        List<It> its = items(w);
        if (its.isEmpty() && !client.ready(listId())) { skeleton(x, y, w, h); return; }
        if (its.isEmpty() && listId().equals(pageId) && client.newcomer() && List.of("sell", "craft", "farm").contains(pageId)) { welcome(x, y, w, h); return; }
        if (its.isEmpty()) {
            int ly = y + 50;
            for (String l : c.wrap(pg.empty(), w - 80, 20, false)) { c.text(l, x + 40, ly, 20, false, SOFT); ly += 32; }
            if (pg.hidden() > 0) c.text("Tes filtres cachent " + pg.hidden() + " item(s) : change-les au-dessus.", x + 40, ly + 12, 18, false, WARN);
            return;
        }
        int total = 0;
        for (It t : its) total += t.h;
        viewH = h;
        if (reveal) {                                         // la grille vient de changer : l'item choisi reste a l'ecran
            reveal = false;
            Ui.Card k = cur != null ? cur : benchCard;
            int ry = 0;
            for (It t : its) {
                if (k != null && !client.isHidden("craft", k.id()) && (t.card == k || t.tiles != null && t.tiles.stream().anyMatch(z -> z == k))) {
                    listScroll.pos = listScroll.target = Math.max(ry + t.h - h, Math.min(ry, listScroll.target));
                    break;
                }
                ry += t.h;
            }
        }
        int off = listScroll.step(frameDt, total, h);
        if (listScroll.max > 0) { bar(x + w - 6, y, h, off, listScroll.max); w -= 14; }
        c.clip(x, y, w, h);
        clip0 = y; clip1 = y + h;
        int iy = y - off, cols = cols(its.size() > 0 && listScroll.max > 0 ? w + 14 : w), tw = (w + 8) / cols - 8;
        for (int i = 0; i < its.size() && iy < y + h; i++) {
            It t = its.get(i);
            if (iy + t.h > y) {
                boolean sep = i + 1 < its.size() && its.get(i + 1).head == null;
                if (t.head != null) drawHead(t, x, iy, w);
                else if (t.tiles != null && !grid()) for (int j = 0; j < t.tiles.size(); j++) drawRow(origin(t.sec), t.tiles.get(j), x + j * (w / 2 + 14), iy, w / 2 - 14, t.h, true);
                else if (t.tiles != null) for (int j = 0; j < t.tiles.size(); j++) drawTile(origin(t.sec), t.tiles.get(j), x + j * (tw + 8), iy, tw);
                else if (t.card != null) drawRow(origin(t.sec), t.card, x, iy, w, t.h, sep);
                else if (pageId.equals("alerts")) drawPriceRow(t, priceAt, x, iy, w, sep);
                else drawCmd(t, x, iy, w, sep);
            }
            iy += t.h;
        }
        c.unclip();
        clip0 = 0; clip1 = Integer.MAX_VALUE;
    }

    /** Chargement : la forme de la liste, parcourue par une lueur. */
    private void skeleton(int x, int y, int w, int h) {
        double wave = client.config().light ? 0 : System.nanoTime() / 1e9;
        for (int i = 0; i * 66 + 60 < h - 60; i++) {
            double a = 0.45 + 0.4 * Math.sin(wave * 3 - i * 0.6);
            int ry = y + 8 + i * 66;
            c.box(x + 14, ry, 44, 44, 14, PIC, a);
            c.box(x + 76, ry + 4, 150 + i * 47 % 120, 15, 7, HOLE, a);
            c.box(x + 76, ry + 27, 90 + i * 31 % 70, 12, 6, HOLE, a * 0.7);
            c.box(x + w - 130, ry + 12, 110, 16, 8, HOLE, a);
        }
        c.textC("Le mod charge les prix et les recettes...", x + w / 2.0, y + h - 26, 18, false, SOFT);
    }

    private static final Fill HOLE = Fill.flat(0x40C2CAD6, 0);

    /** Premier lancement : trois gestes, puis un bouton. */
    private void welcome(int x, int y, int w, int h) {
        String[][] s = {{"Ouvre tes sacks", "Tape /sacks et ouvre chaque sack une fois."},
                {"Continue à jouer", "Ensuite, tes sacks se mettent à jour tout seuls."},
                {"Reviens ici", "Tu verras quoi vendre, fabriquer et farmer."}};
        int cw = Math.min(720, w - 60), cx = x + (w - cw) / 2, cy = y + Math.max(20, (h - 470) / 2);
        c.textC("Bienvenue !", x + w / 2.0, cy + 22, 40, true, TEXT);
        c.textC("Le mod ne connaît pas encore tes items.", x + w / 2.0, cy + 66, 18, false, SOFT);
        for (int i = 0; i < s.length; i++) {
            int ry = cy + 100 + i * 92;
            c.box(cx, ry, cw, 80, 22, i == 0 ? BOX_ON : BOX);
            bubble(i + 1, cx + 24, ry + 23, false);
            c.text(s[i][0], cx + 82, ry + 27, 20, true, TEXT);
            c.text(c.fit(s[i][1], cw - 104, 18, false), cx + 82, ry + 54, 18, false, SOFT);
        }
        String a = "Ouvrir mes sacks", b = "Lire le guide";
        int bx = x + (w - bw(a) - bw(b) - 14) / 2, by = cy + 392;
        button("wGo", a, bx, by, bw(a), 50, true, () -> client.run("sacks"));
        button("wHelp", b, bx + bw(a) + 14, by, bw(b), 50, false, () -> switchTo("cmds"));
    }

    /** Barre de defilement fine. */
    private void bar(int x, int y, int h, int off, int max) {
        int bh = Math.max(50, h * h / (h + max));
        c.box(x, y + (h - bh) * off / max, 5, bh, 3, Fill.flat(0x60C2CAD6, 0));
    }

    private void drawHead(It t, int x, int y, int w) {
        Ui.Section s = t.head;
        boolean col = collapsed(t.si), hov = s.collapsible() && zone(x, y, w, t.h, () -> collapsedMap.put(pageId + "#" + s.title(), !col));
        c.box(x, y + 4, w, t.h - 8, 18, HOVER, anim("sec" + s.title(), hov));
        String title = s.title().replaceAll(" \\(\\d+ items\\)", "");
        c.text(title, x + 24, y + 33, 20, true, TEXT);
        if (!textPage()) c.text(Integer.toString(s.size()), x + 36 + c.tw(title, 20, true), y + 33, 18, false, SOFT);
        if (!col) c.text(c.fit(s.subtitle(), w - 48, 16, false), x + 24, y + 60, 16, false, SOFT);
        if (s.collapsible()) {
            c.textR(col ? "Déplier" : "Replier", x + w - 56, y + 33, 16, false, hov ? TEXT : SOFT);
            c.icon(col ? Icon.ARROW : Icon.DOWN, x + w - 46, y + 22, 22, hov ? TEXT : SOFT);
        }
    }

    /** Fond commun des lignes : choisi, survole ou simple filet. */
    private void rowBack(String key, int x, int y, int w, int h, boolean sel, boolean hov, boolean sep) {
        if (sep && !sel) c.rect(x, y + h - 1, w, 1, LINE);
        c.box(x, y + 1, w, h - 2, 18, HOVER, anim("r" + key, hov && !sel));
        c.box(x, y, w, h, 18, SEL, anim("s" + key, sel));
    }

    private void drawRow(String org, Ui.Card k, int x, int y, int w, int h, boolean sep) {
        String id = key(org, k);
        boolean sel = k == cur;
        boolean hov = zone(x, y, w, h, () -> select(org, k));
        rowBack(id, x, y, w, h, sel, hov, sep);
        right(x, y, w, h, () -> openMenu(org, k));
        boolean small = h < 70;                               // rangee sur deux colonnes (Vendre)
        int y1 = y + (small ? 20 : 26), y2 = y + (small ? 42 : 52), size = small ? 18 : 20;
        icon(k.kind(), k.id(), x + (small ? 34 : 44), y + h / 2.0, 40);
        String[] s = sub(org, k);
        int right = x + w - (small ? 16 : 24), badgeW = c.tw(k.badge(), size, true), tx = x + (small ? 68 : 84);
        c.text(k.badge(), right - badgeW, y1, size, true, badgeCol(org, k));
        if ((org.equals("sell") || org.equals("alerts")) && trend(k.id(), right - badgeW - 14, y1)) badgeW += 24;
        c.textR(s[1], right, y2, 16, false, s[1].startsWith("Manque") || s[1].startsWith("Étape") ? WARN : s[1].equals("Prêt") || s[1].equals("Terminé") ? GOOD : sel ? 0xFFD3D8E0 : SOFT);
        int max = right - Math.max(badgeW, c.tw(s[1], 16, false)) - 24 - tx;
        name(k.title(), k.warn(), tx, y1, max, size);
        c.text(c.fit(s[0], max, 16, false), tx, y2, 16, false, sel ? 0xFFD3D8E0 : SOFT);
    }

    /** Bandeau : pourquoi se mefier du prix. Sable et losange si le prix est suspect, neutre s'il est seulement a surveiller. */
    private boolean doubt(Ui.Card k, int x, int y, int w) {
        List<String> why = k.doubts();
        if (why.isEmpty()) return false;
        c.box(x, y, w, 46, 18, k.warn() ? SAND : BOX);
        c.icon(k.warn() ? Icon.WARN : Icon.INFO, x + 22, y + 11, 24, k.warn() ? WARN : SLATE);
        String all = String.join(". ", why), one = c.fit(all, w - 80, 18, false);
        c.text(one, x + 60, y + 23, 18, false, k.warn() ? WARN : SOFT);
        if (over(x, y, w, 46)) tip(k.warn() ? "Prix suspect" : "Prix à surveiller", why.stream().map(t -> Ui.Line.of(t, k.warn() ? Ui.Tone.WARN : Ui.Tone.NORMAL)).toList());
        return true;
    }

    private void name(String title, boolean warn, int x, int cy, int max, int size) {
        String t = c.fit(title, max - (warn ? 34 : 0), size, true);
        c.text(t, x, cy, size, true, TEXT);
        if (warn) c.icon(Icon.WARN, x + c.tw(t, size, true) + 10, cy - 11, 22, WARN);
    }

    /** Vert = gain ; un montant de vente ou une valeur reste clair. */
    private static int badgeCol(String org, Ui.Card k) { return org.equals("craft") || org.equals("farm") ? tone(k.tone()) : TEXT; }

    /** Deux petites lignes grises d'un item : {a gauche, a droite}. */
    private String[] sub(String org, Ui.Card k) {
        Track t = pageId.equals("pins") ? client.track(org, k.id()) : null;
        if (t != null && !t.steps.isEmpty()) return new String[]{stage(t), t.finishedAt > 0 ? "Terminé" : "Étape " + t.stage() + " sur " + t.stages()};
        if (k.kind().equals("plain")) return new String[]{k.sub(), ""};
        switch (org) {
            case "sell" -> {
                String adv = val(k.tip(), "Conseil"), how = val(k.tip(), "Vente");
                String at = val(k.tip(), "Rangé");
                return new String[]{val(k.tip(), "Quantité").replaceAll("\\(.*\\) ", "environ ") + (at.isEmpty() ? " en stock" : at.contains(" (") ? fiche ? " en stock : " + at : ", à " + at.split(", ").length + " endroits" : ", " + at),
                        adv.equals("INSTA-SELL") ? "Insta-sell" : adv.equals("SELL ORDER") || how.equals("SELL ORDER") ? "Sell order" : how.equals("BIN") ? "BIN" : how.equals("PNJ") ? "PNJ" : ""};
            }
            case "craft" -> {
                String n = val(k.tip(), "Craft"), st = val(k.tip(), "Étapes");
                boolean forge = n.isEmpty();
                n = number(forge ? val(k.tip(), "Forge") : n);
                return new String[]{n + (forge ? " forge" : " craft") + (digits(n) > 1 ? "s" : "") + (st.isEmpty() ? "" : ", " + st + " étapes"), k.sub()};
            }
            case "farm" -> {
                if (k.parts().isEmpty()) return new String[]{"Masqué", ""};
                int miss = 0;
                Map<String, long[]> res = farmRes(k);
                for (long[] v : res.values()) if (v[1] > 0) miss++;
                long[] via = using() ? res.get(client.using()) : null;
                if (via != null) return new String[]{k.sub() + ", " + Fmt.exact(via[0] + via[1]) + " " + client.itemName(client.using()), miss == 0 ? "Prêt" : "Manque " + miss};
                return new String[]{k.sub() + ", " + (res.size() - miss) + " / " + res.size() + (res.size() > 1 ? " ressources" : " ressource"), miss == 0 ? "Prêt" : "Manque " + miss};
            }
            case "alerts" -> { return new String[]{val(k.detail(), "BIN le plus bas").isEmpty() ? "Insta-buy" : "BIN", ""}; }
            default -> { return new String[]{k.sub(), ""}; }
        }
    }

    /** "Réunis Sugar Cane et 2 autres", "Fabrique Enchanted Paper"... */
    private String stage(Track t) {
        List<Track.Step> cur = t.current();
        if (cur.isEmpty()) return "Il ne reste qu'à le vendre";
        return SkyFlipClient.stageName(t) + " : " + client.itemName(cur.get(0).item) + (cur.size() > 2 ? " et " + (cur.size() - 1) + " autres" : cur.size() == 2 ? " et 1 autre" : "");
    }

    private void drawTile(String org, Ui.Card k, int x, int y, int w) {
        boolean sel = k == cur, wide = wide(), hov = zone(x, y, w, tileH(), () -> { if (sel && pageId.equals("craft")) selKey = ""; else select(org, k); });
        String id = key(org, k);
        right(x, y, w, tileH(), () -> openMenu(org, k));
        int h = tileH(), ty = y + (wide ? 100 : 87);
        c.box(x, y, w, h, 18, BOX);
        c.box(x, y, w, h, 18, HOVER, anim("r" + id, hov && !sel));
        c.box(x, y, w, h, 18, SEL, anim("s" + id, sel));
        icon(k.kind(), k.id(), x + w / 2.0, y + (wide ? 44 : 38), wide ? 60 : 48);
        if (k.kind().equals("sack") && client.locked(k.id())) c.icon(Icon.LOCK, x + w - 32, y + 10, 22, TEXT);
        else if (k.warn()) c.icon(Icon.WARN, x + w - 32, y + 10, 22, WARN);
        List<String> t = c.wrap(k.title().replace("Enchanted ", "Ench. "), w - 16, 16, false);
        if (t.size() > 1) t = List.of(t.get(0), c.fit(String.join(" ", t.subList(1, t.size())), w - 16, 16, false));
        for (int i = 0; i < t.size(); i++) c.textC(t.get(i), x + w / 2.0, t.size() == 1 ? ty : ty - 9 + i * 20, 16, false, wide ? TEXT : SOFT);
        c.textC(c.fit(k.badge(), w - 12, 20, true), x + w / 2.0, y + (wide ? 138 : 124), 20, true, badgeCol(org, k));
        if (wide) {
            String forge = val(k.tip(), "Durée de forge");
            boolean hour = k.perHour() >= 0 && (craftKind == 2 || Ui.sort(client.config(), "craft")[0].equals("heure"));
            c.textC(hour ? c.fit(Fmt.coins(k.perHour()) + " par heure", w - 12, 16, false) : c.fit(k.makes() + (k.makes() > 1 ? " étapes" : " étape") + (forge.isEmpty() ? ", à la main" : ", forge " + number(forge)), w - 12, 16, false), x + w / 2.0, y + 164, 16, false, SOFT);
        }
        if (hov) tip(k.title(), List.of(Ui.Line.of(String.join(", ", java.util.Arrays.stream(sub(org, k)).filter(z -> !z.isEmpty()).toList()), Ui.Tone.DIM)));
    }

    // ---- Prix : tableau pleine largeur ; un clic ouvre la courbe

    private static final int PRICE_ROW = 38;
    /** Bord gauche des colonnes de Prix. */
    private final int[] priceAt = new int[5];

    private void drawPrices() {
        int right = c.w - M, y = 208, h = c.h - M - y, x = M + 12, w = right - 12 - x;
        int left = titleBar(0);
        filters(left, right - 6, TOOLS, 340);
        c.box(M, y, right - M, h, 26, GLASS);
        priceAt[0] = x + 24;
        for (int i = 0; i < 4; i++) { priceAt[i + 1] = priceAt[i] + (w - 90) * pg.widths()[i] / 100; c.text(pg.headers()[i], priceAt[i], y + 26, 16, false, SOFT); }
        c.rect(x, y + 46, w, 1, LINE);
        drawList(x, y + 50, w, h - 62);
    }

    private void drawPriceRow(It t, int[] at, int x, int y, int w, boolean sep) {
        Ui.Row r = t.row;
        boolean risky = r.a().startsWith("[!] "), masked = t.sec.title().startsWith("Masqués"), asked = t.sec.title().equals(Views.ASKED);
        int h = PRICE_ROW, cy = y + h / 2, bx = x + w - 44;
        boolean hov = zone(x, y, w, h, () -> { priceId = r.id(); fiche = true; ficheScroll.reset(); transNs = System.nanoTime(); });
        rowBack("p" + t.sec.title().charAt(0) + r.id() + r.b(), x, y, w, h, false, hov, sep);
        String title = risky ? r.a().substring(4) : r.a();
        right(x, y, w, h, () -> openMenu("alerts", new Ui.Card("price", r.id(), title, "", "", Ui.Tone.NORMAL, false, r.value(), List.of(), List.of())));
        icon("item", r.id(), at[0] + 14, cy, 26);
        name(title, risky, at[0] + 40, cy, at[1] - at[0] - 60, 18);
        c.text(c.fit(r.b(), at[2] - at[1] - 16, 18, false), at[1], cy, 18, false, TEXT);
        String price = c.fit(r.c(), at[3] - at[2] - 40, 18, false);
        c.text(price, at[2], cy, 18, false, TEXT);
        if (!masked && !price.isEmpty()) trend(r.id(), at[2] + c.tw(price, 18, false) + 16, cy);
        c.text(r.d(), at[3], cy, 18, true, tone(r.tone()));
        boolean hb = zone(bx, y + 5, 28, 28, () -> { if (asked) client.setTarget(r.id(), 0); else client.togglePriceBlacklist(r.id()); });
        c.box(bx, y + 5, 28, 28, 14, BTN);
        if (masked) c.textC("+", bx + 14, cy, 18, true, GOOD); else c.icon(Icon.X, bx + 6, y + 11, 16, hb ? BAD : SOFT);
        if (hb) tip(asked ? "Retirer l'alerte" : masked ? "Remettre cet item" : "Masquer cet item", asked || masked ? List.of() : List.of(Ui.Line.of("Tu le retrouves en bas de la liste, dans Masqués.", Ui.Tone.DIM)));
        else if (hov && !r.hint().isEmpty()) tip(risky ? "Prix suspect" : "Prix à surveiller", List.of(Ui.Line.of(r.hint(), risky ? Ui.Tone.WARN : Ui.Tone.NORMAL)));
    }

    private void drawCmd(It t, int x, int y, int w, boolean sep) {
        Ui.Row r = t.row;
        int a = w * pg.widths()[0] / 100;
        c.text(c.fit(r.a(), a - 34, 18, true), x + 24, y + 26, 18, true, TEXT);
        int ly = y + 26;
        boolean link = r.hint().startsWith("https://"), hov = link && zone(x + a - 8, y, w - a, t.h, () -> net.minecraft.util.Util.getPlatform().openUri(r.hint())); // [API MC]
        for (String l : c.wrap(r.b(), w - a - 24, 18, false)) {
            c.text(l, x + a, ly, 18, false, hov ? TEXT : link ? 0xFFA9C4E8 : SOFT);
            if (link) c.rect(x + a, ly + 11, c.tw(l, 18, false), 1, hov ? TEXT : 0x60C2CAD6);
            ly += 24;
        }
        if (sep) c.rect(x, y + t.h - 1, w, 1, LINE);
    }

    // ---------------------------------------------------------------- panneau de l'item choisi

    private int py, pEnd;                                   // ou on en est dans le panneau, et sa limite basse

    private void say(String s, int x, int w, int col) {
        for (String l : c.wrap(s, w, 18, false)) { if (py + 29 > pEnd) return; c.text(l, x, py + 14, 18, false, col); py += 29; }
        py += 22;
    }

    /** Gros montant du panneau : ivoire vers ardoise, ou vers menthe pour un gain. */
    private void big(String label, String num, boolean gain, int x, int w) {
        c.text(label, x, py + 10, 16, false, SOFT);
        int unit = c.tw("coins", 18, false) + 14;
        String s = num;
        if (c.tw(s, 72, false) > w - unit) s = (num.startsWith("+") ? "+" : num.startsWith("-") ? "-" : "") + Fmt.coins(digits(num));
        c.textGrad(s, x - 2, py + 58, 72, false, IVORY, gain ? 0xFF93CBAA : SLATE);
        c.text("coins", x + c.tw(s, 72, false) + 12, py + 77, 18, false, SOFT);
        py += 108;
    }

    private void drawPanel(int x, int y, int w, int h) {
        int ix = x + 36, iw = w - 72;
        if (cur == null) {
            int ly = y + 60;
            for (String l : c.wrap("Rien à afficher ici pour l'instant.", iw, 20, false)) { c.text(l, ix, ly, 20, false, SOFT); ly += 32; }
            return;
        }
        Ui.Card k = cur;
        String org = curOrg;
        head(k, sub(org, k), ix, y + 36, iw);
        int by = y + h - 24 - 50;
        boolean pinnable = pinnable(org, k), farm = pageId.equals("farm"), todo = org.equals("sacks") && k.kind().equals("plain"), buy = org.equals("pins");
        Track track = pageId.equals("pins") ? client.track(org, k.id()) : null;
        String pin = pinLabel(org, k);
        int pw = pinnable ? bw(pin) : 0;
        if (pinnable) pw += hudButton(org, k, ix + iw - pw, by);
        boolean sack = k.kind().equals("sack");
        String lock = client.locked(k.id()) ? "Déverrouiller" : "Verrouiller";
        int hw = farm ? hideW(k) + 12 : sack ? bw(lock) + 12 : 0;
        boolean plain = k.kind().equals("plain");
        if (!plain || todo) button("open", todo ? "Ouvrir dans le jeu" : buy ? client.onBazaar(k.id()) ? "Ouvrir au Bazaar" : "Chercher à l'Auction House" : k.kind().equals("sack") ? "Voir tout le contenu" : farm ? "Voir le détail" : "Voir tout le détail", ix, by, iw - (pinnable ? pw + 14 : 0) - hw, 50, true,
                todo ? () -> client.run(openCommand(k.id())) : buy ? () -> client.openMarket(k.id()) : () -> { fiche = true; ficheScroll.reset(); selKey = key(org, k); transNs = System.nanoTime(); });
        if (sack) {
            button("lock", lock, ix + iw - bw(lock), by, bw(lock), 50, false, () -> toggleLock(k.id()));
            if (over(ix + iw - bw(lock), by, bw(lock), 50)) tip(lock, List.of(Ui.Line.of("Verrouillé : le mod ne propose plus de vendre ou d'utiliser ce qu'il contient.", Ui.Tone.DIM)));
        }
        if (farm) hideButton(k, ix + iw - pw - 14 - hw + 12, by);
        if (pinnable) button("pin", pin, ix + iw - bw(pin), by, bw(pin), 50, false, () -> togglePin(org, k));
        py = y + 130;
        pEnd = by - 16;
        if (track != null && !track.steps.isEmpty()) {
            if (plain) { py -= 14; say(track.finishedAt > 0 ? "Terminé." : k.tip().get(0).text(), ix, iw, SOFT); }
            int view = pEnd - py, off = benchScroll.step(frameDt, stepsH(track), view), bar = benchScroll.max > 0 ? 14 : 0;
            if (bar > 0) bar(ix + iw - 5, py, view, off, benchScroll.max);
            c.clip(x, py, w, view);
            clip0 = py; clip1 = py + view;
            drawSteps(track, ix, py - off, iw - bar);
            c.unclip();
            clip0 = 0; clip1 = Integer.MAX_VALUE;
            return;
        }
        if (plain) { for (Ui.Line l : k.tip()) { say(l.text(), ix, iw, tone(l.tone())); py -= 10; } }
        else if (k.kind().equals("price")) pricePanel(k, ix, iw);
        else if (k.kind().equals("sack")) sackPanel(k, ix, iw);
        else switch (org) {
            case "farm" -> farmPanel(k, ix, iw);
            case "sell" -> sellPanel(k, ix, iw);
            default -> { for (Ui.Line l : k.tip()) { say(l.text(), ix, iw, tone(l.tone())); py -= 10; } }
        }
        if (py + 46 <= pEnd) doubt(k, ix, py, iw);
    }

    /** Commande Hypixel qui ouvre un sack ou un rangement. */
    private static String openCommand(String id) {
        return id.equals("Storage") ? "storage" : id.startsWith("Ender Chest ") ? "ec " + id.substring(12) : id.startsWith("Backpack ") ? "bp " + id.substring(9) : "sacks";
    }

    private void head(Ui.Card k, String[] sub, int x, int y, int w) {
        c.box(x, y, 84, 84, 24, PIC);
        icon(k.kind(), k.id(), x + 42, y + 42, 60);
        int size = c.tw(k.title(), 30, true) <= w - 104 ? 30 : 20;
        c.text(c.fit(k.title(), w - 104, size, true), x + 104, y + 28, size, true, TEXT);
        c.text(c.fit(sub[0], w - 104, 18, false), x + 104, y + 64, 18, false, SOFT);
    }

    private static boolean pinnable(String org, Ui.Card k) {
        return !org.isEmpty() && !org.equals("sacks") && !org.equals("pins") && (k.kind().equals("item") || k.kind().equals("price") || k.kind().equals("plain"));
    }

    /** Un craft epingle dans Farmer est suivi a l'ecran ; le reste est seulement garde dans Suivis. */
    private String pinLabel(String org, Ui.Card k) {
        boolean on = client.isPinned(org, k.id());
        return on ? "Ne plus suivre" : org.equals("farm") ? "Suivre à l'écran" : "Suivre";
    }

    private void toggleLock(String id) {
        client.toggleLock(id);
        notice(client.locked(id) ? "Verrouillé : son contenu ne compte plus" : "Déverrouillé : son contenu compte à nouveau");
    }

    /** Farmer : un craft peut etre suivi sans fenetre a l'ecran. */
    private boolean hudable(String org, Ui.Card k) {
        return org.equals("farm") && (client.isPinned(org, k.id()) ? client.track(org, k.id()) != null : pinnable(org, k) && !k.steps().isEmpty());
    }

    private String hudLabel(String org, Ui.Card k) {
        return !client.isPinned(org, k.id()) ? "Suivre sans afficher à l'écran" : client.onHud(org, k.id()) ? "Cacher de l'écran" : "Afficher à l'écran";
    }

    private void toggleHud(String org, Ui.Card k) {
        if (!client.isPinned(org, k.id())) togglePin(org, k);
        client.toggleHud(org, k.id());
        notice(client.onHud(org, k.id()) ? "Affiché à l'écran pendant que tu joues" : "Suivi, sans affichage à l'écran");
    }

    /** Bouton rond a gauche de right : allume = affiche a l'ecran. Retourne la place prise. */
    private int hudButton(String org, Ui.Card k, int right, int y) {
        if (!hudable(org, k)) return 0;
        choice("hud", right - 62, y, 50, 50, client.onHud(org, k.id()), () -> toggleHud(org, k));
        c.icon(Icon.HUD, right - 48, y + 14, 22, TEXT);
        if (over(right - 62, y, 50, 50)) tip(hudLabel(org, k), List.of());
        return 62;
    }

    private void togglePin(String org, Ui.Card k) {
        if (org.equals("farm") && !k.steps().isEmpty() && !client.isPinned(org, k.id())) client.setFarmCrafts(k.id(), Math.max(1, digits(k.sub())));   // la quantite suivie ne bouge plus avec les prix
        client.togglePin(org, k);
        notice(!client.isPinned(org, k.id()) ? "Retiré de Suivis" : client.onHud(org, k.id()) && client.track(org, k.id()).gather ? "Suivi à l'écran pendant que tu joues" : "Ajouté à Suivis");
    }

    /** Case chiffre : libelle, valeur, precision. */
    private void stat(int x, int y, int w, int h, String label, String value, String more, boolean on, int col) {
        c.box(x, y, w, h, 22, on ? BOX_ON : BOX);
        c.text(c.fit(label, w - 44, 16, false), x + 22, y + (more.isEmpty() ? 28 : 31), 16, false, SOFT);
        int size = c.tw(value, 26, true) <= w - 40 ? 26 : 20;
        c.text(fitCoins(value, w - 40, size, true), x + 22, y + (more.isEmpty() ? 58 : 64), size, true, col);
        if (!more.isEmpty()) c.text(c.fit(more, w - 44, 16, false), x + 22, y + 96, 16, false, SOFT);
    }

    /** Un marchand ne prend pas de taxe. */
    private static String got(Ui.Card k) { return val(k.tip(), "Vente").equals("PNJ") ? "Tu reçois" : "Tu reçois, taxe déduite"; }

    /** Vendre : {montant net, quoi faire, part vendable tout de suite, quoi faire en une ligne}. Montant vide = pas de prix connu. */
    private static String[] sale(Ui.Card k) {
        String adv = val(k.tip(), "Conseil"), order = val(k.tip(), "Sell order"), direct = val(k.tip(), "Insta-sell"), net = val(k.tip(), "Net après taxes");
        boolean inst = adv.equals("INSTA-SELL");
        String num = number(!net.isEmpty() ? net : inst ? direct : order);
        String why = "", part = "", time = about(val(k.tip(), "Vente estimée"));
        for (Ui.Line l : k.detail()) {
            if (why.isEmpty() && (l.text().startsWith("Vends tout de suite") || l.text().startsWith("Mets un sell order"))) why = l.text();
            if (l.text().startsWith("Seulement ")) part = l.text().replaceAll("^Seulement ([\\d ]+) de tes ([\\d ]+) unités.*", "$1 sur $2");
        }
        long more = digits(number(order)) - digits(number(direct));
        String todo;
        if (num.isEmpty()) todo = k.tip().stream().filter(l -> l.style().isEmpty()).map(Ui.Line::text).findFirst().orElse("");
        else if (val(k.tip(), "Vente").equals("PNJ")) todo = k.detail().get(1).text();
        else if (adv.isEmpty()) todo = val(k.tip(), "Vente").equals("BIN") ? "Mets-le en BIN à l'Auction House. Temps de vente : " + time + "."
                : "Mets un sell order au Bazaar. Personne n'achète tout de suite. Temps de vente : " + time + ".";
        else if (inst) todo = why;
        else if (!part.isEmpty()) todo = "Mets un sell order au Bazaar. Trop peu d'acheteurs pour tout vendre d'un coup. Compte " + time + ".";
        else todo = "Mets un sell order au Bazaar. Tu gagnes " + Fmt.coins(more) + " de plus, compte " + time + ".";
        String quick = num.isEmpty() ? todo : val(k.tip(), "Vente").equals("PNJ") ? "Vends-le à un PNJ."
                : inst ? "Vends-le en insta-sell. " + (part.isEmpty() ? "C'est immédiat." : part + " ont un acheteur.")
                : (val(k.tip(), "Vente").equals("BIN") ? "Mets-le en BIN." : "Mets-le en sell order.") + (time.matches(".*\\d.*") ? " Vendu en " + time + "." : "");
        return new String[]{num, todo, part, quick};
    }

    /** Ligne "Forger X rapporte N coins de plus" d'un item, ou null ; et la carte du craft. */
    private static Ui.Line betterLine(Ui.Card k) {
        for (Ui.Line l : k.detail()) if (!l.icon().isEmpty() && l.text().contains(" rapporte ")) return l;
        return null;
    }

    private Ui.Card craftOf(Ui.Line better) {
        for (Ui.Section s : client.page("craft").sections()) for (Ui.Card z : s.cards()) if (z.id().equals(better.icon())) return z;
        return null;
    }

    /** Vendre : combien, comment, les deux facons de vendre, et le craft plus rentable s'il y en a un. */
    private void sellPanel(Ui.Card k, int x, int w) {
        String adv = val(k.tip(), "Conseil"), order = val(k.tip(), "Sell order"), direct = val(k.tip(), "Insta-sell");
        boolean inst = adv.equals("INSTA-SELL");
        String[] sale = sale(k);
        String num = sale[0], part = sale[2], time = about(val(k.tip(), "Vente estimée"));
        if (num.isEmpty()) { for (Ui.Line l : k.tip()) if (l.style().isEmpty()) { say(l.text(), x, w, tone(l.tone())); py -= 10; } return; }
        big(got(k), num, false, x, w);
        say(sale[1], x, w, 0xFFD5DAE2);
        if (!adv.isEmpty() && py + 128 <= pEnd) {
            int half = (w - 14) / 2;
            String slow = val(k.tip(), "Sell order : durée");
            stat(x, py, half, 128, "Sell order", number(order), inst ? slow.isEmpty() ? "plus long" : about(slow) : time, !inst, TEXT);
            stat(x + half + 14, py, half, 128, "Insta-sell", number(direct), part.isEmpty() ? "immédiat" : part, inst, TEXT);
            py += 154;
        }
        Ui.Line l = betterLine(k);
        if (l != null && py + 80 <= pEnd) {
            Ui.Card craft = craftOf(l);
            boolean hov = zone(x, py, w, 80, () -> { if (craft != null) goCraft(craft); });
            c.box(x, py, w, 80, 22, MINT);
            c.box(x, py, w, 80, 22, HOVER, anim("better", hov));
            icon("item", l.icon(), x + 42, py + 40, 40);
            String t = l.text(), gain = t.replaceAll(".* rapporte (.*) de plus.*", "$1"), st = craft == null ? "" : val(craft.tip(), "Étapes");
            c.text(c.fit(t.replaceAll(" rapporte .*", "") + " rapporte plus", w - 140, 20, true), x + 80, py + 28, 20, true, TEXT);
            c.text("+" + gain + (st.isEmpty() ? "" : ", " + st + " étapes"), x + 80, py + 54, 16, false, GOOD);
            c.icon(Icon.ARROW, x + w - 46, py + 28, 24, TEXT);
            py += 104;
        }
    }

    /** Ressources de base a reunir : id -> {deja la, manquant, total possede}. Les memes que le suivi a l'ecran. */
    private Map<String, long[]> farmRes(Ui.Card k) {
        Map<String, long[]> res = new LinkedHashMap<>();
        Track t = plan("farm", k);
        for (int pass = 0; pass < 3; pass++) for (Track.Step s : t.gets()) {   // l'item cherche, puis ce qui manque
            long need = t.need(s), own = client.owned(s.item), have = s.done ? need : Math.min(need, own);
            if ((s.item.equals(client.using()) ? 0 : have < need ? 1 : 2) == pass) res.put(s.item, new long[]{have, need - have, own});
        }
        return res;
    }
    /** A farmer : combien de crafts, le tableau Il faut / Tu as / Reste, puis ce qu'il faudra fabriquer. */
    private void farmPanel(Ui.Card k, int x, int w) {
        Map<String, long[]> res = farmRes(k);
        if (k.steps().isEmpty()) { say("Tu l'as masqué. Clique Remettre pour le revoir.", x, w, SOFT); return; }
        String gain = number(val(k.tip(), "Profit total")), cost = val(k.detail(), "Coût de ce qui manque");
        String g = gain.isEmpty() ? "Inconnu" : (gain.startsWith("-") ? "" : "+") + gain;
        c.text("Profit", x, py + 10, 16, false, SOFT);
        boolean unsure = k.tip().stream().anyMatch(l -> l.style().equals("RANK") && l.tone() == Ui.Tone.WARN);
        c.textGrad(g, x - 1, py + 44, 44, true, gain.startsWith("-") ? BAD : IVORY, gain.startsWith("-") ? BAD : gain.isEmpty() || unsure ? SLATE : 0xFF93CBAA);
        if (!gain.isEmpty()) c.text("coins", x + c.tw(g, 44, true) + 12, py + 52, 18, false, SOFT);
        py += 78;
        // nombre de crafts, sans ouvrir la fiche
        long max = k.max(), n = Math.max(1, digits(k.sub()));
        String id = k.id(), lab = Fmt.exact(n) + (n > 1 ? " crafts" : " craft");
        if (max > 1) {
            int lw = Math.max(150, c.tw(lab, 18, true) + 40), bx = x;
            button("less", "-", bx, py, 46, 46, false, () -> client.setFarmCrafts(id, Math.max(1, n - 1)));
            c.box(bx + 54, py, lw, 46, 23, BOX);
            c.textC(lab, bx + 54 + lw / 2.0, py + 23, 18, true, TEXT);
            bx += 62 + lw;
            button("more", "+", bx, py, 46, 46, false, () -> client.setFarmCrafts(id, Math.min(max, n + 1)));
            String all = "Max " + Fmt.exact(max);
            choice("max", all, bx + 54, py, bw(all) - 10, 46, n >= max, () -> client.setFarmCrafts(id, Long.MAX_VALUE));
            py += 60;
        }
        int miss = 0;
        for (long[] v : res.values()) if (v[1] > 0) miss++;
        boolean only = cost.endsWith("+ farm");
        for (Ui.Line l : k.tip()) if (l.style().equals("RANK")) { say(l.text(), x, w, l.tone() == Ui.Tone.GOOD ? GOOD : l.tone() == Ui.Tone.WARN ? WARN : 0xFFD5DAE2); py -= 10; }
        say(miss == 0 ? "Tu as tout. Tu peux le fabriquer." : only ? "Une partie ne s'achète pas. Il faut la farmer."
                : "Acheter ce qui manque : " + Fmt.coins(digits(number(cost))) + ", déjà déduit.", x, w, SOFT);
        py -= 8;
        for (Ui.Line l : k.tip()) if (l.text().startsWith("Il faut : ")) { py -= 10; say(l.text(), x, w, WARN); }
        // la suite, en bas : les pieces a fabriquer dans l'ordre
        List<Track.Step> make = plan("farm", k).crafts();
        int end = pEnd - (k.doubts().isEmpty() ? 0 : 58), bottom = end - 66;
        String[] hd = {"Il faut", "Tu as", "Reste"};
        int[] wd = new int[3], cr = new int[3];
        for (int i = 0; i < 3; i++) wd[i] = c.tw(hd[i], 16, false);
        for (long[] v : res.values()) { long[] q = {v[0] + v[1], v[2], v[1]}; for (int i = 0; i < 3; i++) wd[i] = Math.max(wd[i], c.tw(Fmt.exact(q[i]), 18, true)); }
        cr[2] = x + w - 24; cr[1] = cr[2] - wd[2] - 22; cr[0] = cr[1] - wd[1] - 22;
        boolean need = cr[0] - wd[0] - x - 70 > 110;        // nombres enormes : on retire "Il faut" plutot que d'abreger
        int nameR = need ? cr[0] - wd[0] - 14 : cr[0];
        int rows = Math.min(res.size(), Math.max(1, (bottom - py - 62) / 36)), i = 0, ty = py + 46;
        int first = Math.round(benchScroll.step(frameDt, res.size() * 36, rows * 36) / 36f), n0 = 0;   // la molette fait defiler le tableau, ligne par ligne
        if (benchScroll.max > 0) bar(x + w - 9, ty, rows * 36, first * 36, benchScroll.max);
        c.box(x, py, w, 50 + rows * 36, 22, BOX);
        c.text("Ressource", x + 24, py + 26, 16, false, SOFT);
        for (int j = need ? 0 : 1; j < 3; j++) c.textR(hd[j], cr[j], py + 26, 16, false, SOFT);
        for (Map.Entry<String, long[]> e : res.entrySet()) {
            if (n0++ < first) continue;
            if (i == rows) break;
            int cy = py + 64 + i++ * 36;
            c.rect(x + 20, cy - 18, w - 40, 1, LINE);
            long[] v = e.getValue();
            icon("item", e.getKey(), x + 40, cy, 32);
            right(x, cy - 18, w, 36, () -> itemMenu(e.getKey()));
            c.text(c.fit(client.itemName(e.getKey()), nameR - x - 70, 18, false), x + 70, cy, 18, false, TEXT);
            if (need) c.textR(Fmt.exact(v[0] + v[1]), cr[0], cy, 18, false, TEXT);
            c.textR(Fmt.exact(v[2]), cr[1], cy, 18, true, v[2] > 0 ? GOOD : SOFT);
            if (v[1] > 0) c.textR(Fmt.exact(v[1]), cr[2], cy, 18, true, WARN); else c.icon(Icon.CHECK, cr[2] - 22, cy - 12, 24, GOOD);
        }
        py += 50 + rows * 36 + 12;
        if (py + 52 > end) return;
        c.text("Ensuite", x, py + 26, 16, false, SOFT);
        int fx = x + c.tw("Ensuite", 16, false) + 20, left = 0;
        for (Track.Step s : make) {
            String q = "x" + Fmt.exact(s.qty);
            int sw = 68 + c.tw(q, 18, true);
            if (fx + sw + (left > 0 ? 34 : 0) > x + w - (left < make.size() - 1 ? 40 : 0)) { c.text("+" + (make.size() - left), fx + 8, py + 26, 18, true, SOFT); break; }
            if (left++ > 0) { c.icon(Icon.ARROW, fx + 4, py + 16, 20, SOFT); fx += 34; }
            c.box(fx, py + 2, sw, 48, 18, left == make.size() ? MINT : BOX);
            icon("item", s.item, fx + 28, py + 26, 32);
            c.text(q, fx + 56, py + 26, 18, true, TEXT);
            if (over(fx, py + 2, sw, 48)) tip((s.kind.equals("FORGE") ? "Forger " : "Fabriquer ") + client.itemName(s.item), List.of());
            fx += sw;
        }
        py += 62;
    }
    private void sackPanel(Ui.Card k, int x, int w) {
        big("Valeur du contenu, taxe déduite", number(val(k.detail(), "Valeur nette (comme Vendre)")), false, x, w);
        String pages = val(k.detail(), "Pages lues");
        String read = "Lu " + val(k.detail(), "Dernière lecture") + ". ";
        if (client.locked(k.id())) say("Verrouillé : son contenu ne compte ni pour vendre, ni pour fabriquer.", x, w, WARN);
        else
        say(pages.isEmpty() ? k.id().equals(com.skyflip.core.Storage.INVENTORY) ? "Suivi en direct. L'équipement amélioré n'est pas compté." : com.skyflip.core.Storage.boxOf(k.id()) != null || k.id().matches("(Ender Chest|Backpack) \\d+")
                ? read + "Il est relu à chaque fois que tu l'ouvres." : read + "Il se met à jour tout seul quand tu farmes." : "Pages lues : " + pages + ".", x, w, pages.isEmpty() ? 0xFFD5DAE2 : WARN);
        List<String[]> in = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        boolean on = false;
        for (Ui.Line l : k.detail()) { if ("H".equals(l.style())) on = l.text().equals("Contenu complet"); else if (on) { in.addAll(kvs(List.of(l))); ids.add(l.icon()); } }
        int n = Math.min(in.size(), (pEnd - py - 16) / 44);
        if (n < 1) return;
        c.box(x, py, w, n * 44 + 16, 22, BOX);
        for (int i = 0; i < n; i++) {
            int cy = py + 30 + i * 44;
            if (i == n - 1 && in.size() > n) { c.text("+ " + (in.size() - i) + " autres dans le contenu complet", x + 24, cy, 18, false, SOFT); break; }
            String[] v = in.get(i)[1].split(" {2}");
            c.textR(v.length > 1 ? v[1] : "", x + w - 24, cy, 18, true, TEXT);
            c.textR(v[0], x + w - 124, cy, 18, false, SOFT);
            String sid = ids.get(i);
            if (!sid.isEmpty()) {
                icon("item", sid, x + 38, cy, 30);
                right(x + 8, cy - 22, w - 16, 44, () -> itemMenu(sid));
                if (over(x + 8, cy - 22, w - 16, 44)) c.box(x + 8, cy - 22, w - 16, 44, 16, HOVER);
            }
            c.text(c.fit(in.get(i)[0], w - 202 - c.tw(v[0], 18, false), 18, false), x + 66, cy, 18, false, TEXT);
        }
    }

    private void pricePanel(Ui.Card k, int x, int w) {
        String ask = number(val(k.detail(), "Insta-buy"));
        if (ask.isEmpty()) {
            for (String[] e : kvs(k.detail())) { c.text(e[0], x, py + 14, 18, false, SOFT); c.textR(e[1], x + w, py + 14, 18, true, tone(Ui.Tone.valueOf(e[2]))); py += 40; }
            py += 10;
            for (Ui.Line l : k.detail()) if (l.style().isEmpty()) say(l.text(), x, w, tone(l.tone()));
            return;
        }
        c.text("Insta-buy", x, py + 10, 16, false, SOFT);
        c.textGrad(ask, x - 2, py + 66, c.tw(ask, 72, false) > w - 70 ? 30 : 72, false, IVORY, SLATE);
        py += 124;
        py += ranges(x, py) + 14;
        int ch = Math.min(280, pEnd - py - 206);
        if (ch >= 120) { drawChart(x, py, w, ch, k.id()); py += ch + 14; }
        List<String[]> v = new ArrayList<>();
        for (String[] e : kvs(k.detail())) if (e[0].matches("(1 h|24 h|7 jours|30 jours).*")) v.add(e);
        int half = (w - 14) / 2;
        for (int i = 0; i < Math.min(4, v.size()); i++) {
            int bx = x + i % 2 * (half + 14), y = py + i / 2 * 94;
            if (y + 84 > pEnd) break;
            boolean known = !v.get(i)[1].startsWith("pas");
            stat(bx, y, half, 84, "Sur " + v.get(i)[0], known ? v.get(i)[1].split(" {2}")[0] : "en attente", "", false, known ? tone(Ui.Tone.valueOf(v.get(i)[2])) : SOFT);
        }
        py = pEnd;
    }

    /** Choix de la duree de la courbe ; renvoie la hauteur prise. */
    private int ranges(int x, int y) {
        for (int i = 0; i < Curves.NAMES.length; i++) {
            final int ri = i;
            int w = c.tw(Curves.NAMES[i], 18, false) + 40;
            choice("range" + i, Curves.NAMES[i], x, y, w, 40, curveRange == i, () -> curveRange = ri);
            x += w + 8;
        }
        return 40;
    }

    private void helpPanel(int x, int y, int w) {
        py = y + 40;
        pEnd = c.h - M - 30;
        c.text("Première utilisation", x + 36, py + 10, 30, true, TEXT);
        py += 56;
        String[] s = {"1. Tape /sacks et ouvre chaque sack.",
                "2. Tape /storage, puis ouvre chaque Ender Chest et chaque backpack.",
                "3. Va voir Elizabeth : dans Account & Profile Upgrades, regarde Bazaar Flipper. Le mod lit ta taxe Bazaar.",
                "4. C'est prêt, tu peux jouer !"};
        for (String l : s) say(l, x + 36, w - 72, 0xFFD5DAE2);
    }

    // ---------------------------------------------------------------- fiche complete

    /** Ligne de fiche deja decoupee. kind : K libelle/valeur, V valeur seule, T texte, S etape, - petit texte sous une etape. */
    private record Ent(char kind, String text, String val, int col, String icon, int h) {}

    private record Block(String title, List<Ent> ents, int h) {}

    private List<Ent> entries(List<Ui.Line> lines, int w) {
        List<Ent> out = new ArrayList<>();
        for (Ui.Line l : lines) {
            String st = l.style(), ic = l.icon();
            int col = tone(l.tone());
            switch (st) {
                case "ARROW", "SP" -> { }
                case "KV" -> {
                    int tab = l.text().indexOf('\t'), in = ic.isEmpty() ? 0 : 46;
                    String a = l.text().substring(0, tab), v = l.text().substring(tab + 1);
                    if (c.tw(a, 18, false) + c.tw(v, 18, true) + 20 <= w - in) out.add(new Ent('K', a, v, col, ic, ic.isEmpty() ? 34 : 46));
                    else {
                        out.add(new Ent('K', c.fit(a, w - in, 18, false), "", col, ic, ic.isEmpty() ? 30 : 42));
                        for (String x : c.wrap(v, w, 18, true)) out.add(new Ent('V', "", x, col, "", 30));
                    }
                }
                case "STEP" -> {
                    int dot = l.text().indexOf(". ");
                    List<String> t = c.wrap(l.text().substring(dot + 2), w - 92, 18, false);
                    for (int i = 0; i < t.size(); i++) out.add(new Ent('S', t.get(i), i == 0 ? l.text().substring(0, dot) : "", col, i == 0 ? ic : "", i == 0 ? 44 : 26));
                }
                default -> {
                    boolean under = ic.equals("--");
                    int in = under ? 92 : ic.isEmpty() ? 0 : 46;
                    List<String> t = c.wrap(l.text(), w - in, under ? 16 : 18, false);
                    for (int i = 0; i < t.size(); i++) out.add(new Ent(under ? '-' : 'T', t.get(i), "", col, under || i > 0 ? "" : ic, under ? 24 : i == 0 && !ic.isEmpty() ? 46 : 28));
                }
            }
        }
        return out;
    }

    /** Blocs de la fiche (un titre + ses lignes) ; un bloc plus haut que la vue continue dans le suivant. */
    private List<Block> blocks(Ui.Card k, String org, int w, int maxH) {
        List<Block> out = new ArrayList<>();
        List<Ui.Line> src = k.detail().isEmpty() ? k.tip() : k.detail();
        for (int i = 0; i < src.size(); ) {
            boolean head = "H".equals(src.get(i).style());
            String title = head ? src.get(i).text() : "À savoir";
            int to = head ? i + 1 : i;
            int from = to;
            while (to < src.size() && !"H".equals(src.get(to).style())) to++;
            i = Math.max(to, i + 1);
            if (!k.steps().isEmpty() && (title.startsWith("Étapes") || title.equals("À faire"))) continue;   // dessinees a gauche
            add(out, title, entries(src.subList(from, to), w - 48), maxH);
        }
        return out;
    }

    private static void add(List<Block> out, String title, List<Ent> ents, int maxH) {
        List<Ent> part = new ArrayList<>();
        int h = 76;
        for (Ent e : ents) {
            if (h + e.h() > maxH && !part.isEmpty() && e.kind() != '-') {
                out.add(new Block(title, part, h));
                if (!title.endsWith(" (suite)")) title += " (suite)";
                part = new ArrayList<>();
                h = 76;
            }
            part.add(e);
            h += e.h();
        }
        out.add(new Block(title, part, h));
    }

    private void drawFiche() {
        Ui.Card k = cur;
        String org = curOrg;
        int x = M, y = TOP, w = c.w - 2 * M, h = c.h - M - TOP, ix = x + 36, iw = w - 72;
        c.box(x, y, w, h, 26, GLASS);
        // en-tete : retour, item, montant, epingler
        int bk = c.tw("Retour", 18, false) + 82;
        button("back", ix, y + 36, bk, 50, false, () -> { fiche = false; transNs = System.nanoTime(); });
        c.icon(Icon.BACK, ix + 24, y + 49, 24, TEXT);
        c.text("Retour", ix + 56, y + 61, 18, false, TEXT);
        int right = ix + iw;
        if (pinnable(org, k)) {
            String lab = pinLabel(org, k);
            right -= bw(lab);
            button("pin", lab, right, y + 36, bw(lab), 50, false, () -> togglePin(org, k));
            right -= 24 + hudButton(org, k, right, y + 36);
        }
        if (org.equals("sell") && pageId.equals("sell") || org.equals("craft") && pageId.equals("craft")) {
            right -= hideW(k) - 12;
            hideButton(k, right, y + 36);
            right -= 24;
        }
        if (org.equals("alerts")) {
            String lab = targetLabel(k.id());
            right -= bw(lab);
            choice("target", lab, right, y + 36, bw(lab), 50, client.config().targets.containsKey(com.skyflip.core.Ids.norm(k.id())), () -> ask(k.id()));
            right -= 24;
        }
        c.textR(k.badge(), right, y + 61, 30, true, badgeCol(org, k));
        right -= c.tw(k.badge(), 30, true) + 24;
        head(k, sub(org, k), ix + bk + 28, y + 19, right - ix - bk - 28);
        int top = y + 126;
        if (org.equals("farm") && k.kind().equals("item")) { farmTools(k, ix, top, iw); top += 70; }
        if (k.kind().equals("price") && !val(k.detail(), "Insta-buy").isEmpty()) {
            ranges(ix, top);
            c.textR("Bleu : insta-buy.  Vert : insta-sell.  Pâle : jeu fermé.", ix + iw, top + 20, 16, false, SOFT);
            int ch = Math.min(320, h / 3);
            drawChart(ix, top + 54, iw, ch, k.id());
            top += 54 + ch + 20;
        }
        // blocs ranges en colonnes, dans l'ordre de lecture
        Track plan = k.steps().isEmpty() ? null : plan(org, k);
        int bx0 = plan == null ? ix : ix + iw * 52 / 100 + 20, bw = ix + iw - 14 - bx0;
        int view = y + h - 20 - top, cols = plan != null ? 1 : iw >= 1380 ? 3 : 2, cw = (bw - (cols - 1) * 20) / cols;
        List<Block> bl = blocks(k, org, cw, Math.max(400, view));
        int total = 0, col = 0, cy = 0, tall = 0;
        for (Block b : bl) total += b.h() + 20;
        int goal = total / cols;
        int[][] at = new int[bl.size()][];
        boolean curve = org.equals("sell") && client.onBazaar(k.id());   // est-ce le bon moment pour vendre ?
        int[] colH = new int[cols];
        for (int i = 0; i < bl.size(); i++) {
            int bh = bl.get(i).h();
            if (curve) {                                      // colonne la plus courte : la courbe remonte
                int best = 0;
                for (int j = 1; j < cols; j++) if (colH[j] < colH[best]) best = j;
                at[i] = new int[]{best, colH[best]};
                tall = Math.max(tall, colH[best] += bh + 20);
                continue;
            }
            if (cy > 0 && cy + bh / 2 > goal && col < cols - 1) { col++; cy = 0; }
            at[i] = new int[]{col, cy};
            cy += bh + 20;
            tall = Math.max(tall, cy);
        }
        if (plan != null) tall = Math.max(tall, stepsH(plan) + 20);
        int curveY = tall, curveH = Math.max(185, view - tall - 54);
        if (curve) tall += 54 + curveH + 20;
        viewH = view;
        int off = ficheScroll.step(frameDt, tall - 20, view);
        if (ficheScroll.max > 0) bar(ix + iw - 5, top, view, off, ficheScroll.max);
        c.clip(x, top, w, view);
        clip0 = top; clip1 = top + view;
        if (plan != null) drawSteps(plan, ix, top - off, bx0 - 20 - ix);
        if (curve) {
            ranges(ix, top - off + curveY);
            c.textR("Bleu : insta-buy.  Vert : insta-sell.  Pâle : jeu fermé.", bx0 + bw, top - off + curveY + 20, 16, false, SOFT);
            drawChart(ix, top - off + curveY + 54, bw, curveH, k.id());
        }
        for (int i = 0; i < bl.size(); i++) {
            Block b = bl.get(i);
            int bx = bx0 + at[i][0] * (cw + 20), by = top - off + at[i][1];
            if (by + b.h() < top || by > top + view) continue;
            c.box(bx, by, cw, b.h(), 22, BOX);
            c.text(c.fit(b.title(), cw - 48, 20, true), bx + 24, by + 34, 20, true, TEXT);
            int ey = by + 58;
            for (Ent e : b.ents()) { drawEnt(e, bx + 24, ey, cw - 48); ey += e.h(); }
        }
        c.unclip();
        clip0 = 0; clip1 = Integer.MAX_VALUE;
    }

    private void drawEnt(Ent e, int x, int y, int w) {
        double cy = y + e.h() / 2.0;
        int in = e.icon().isEmpty() ? 0 : 46;
        if (in > 0) right(x, y, w, e.h(), () -> itemMenu(e.icon()));
        switch (e.kind()) {
            case 'S' -> {
                if (!e.val().isEmpty()) {
                    c.box(x, (int) cy - 16, 32, 32, 16, MAIN);
                    c.textC(e.val(), x + 16, cy, 16, true, INK);
                    if (!e.icon().isEmpty()) icon("item", e.icon(), x + 62, cy, 32);
                }
                c.text(e.text(), x + 92, e.val().isEmpty() ? cy - 6 : cy, 18, false, e.col());   // suite de ligne : resserree
            }
            case '-' -> c.text(e.text(), x + 92, cy - 2, 16, false, SOFT);
            default -> {
                if (in > 0) icon("item", e.icon(), x + 16, cy, 32);
                c.text(e.text(), x + in, cy, 18, false, e.kind() == 'T' ? e.col() : SOFT);
                c.textR(e.val(), x + w, cy, 18, true, e.col());
            }
        }
    }

    /** A farmer : choix du nombre de crafts et black list. */
    private void farmTools(Ui.Card k, int x, int y, int w) {
        String id = k.id();
        boolean bl = client.isBlacklisted(id);
        String lab = bl ? "Remettre dans la liste" : "Masquer";
        button("bl", lab, x + w - bw(lab), y, bw(lab), 50, false, () -> { client.toggleBlacklist(id); fiche = false; });
        long max = k.max(), n = Math.max(1, digits(k.sub())), chosen = client.farmCrafts(id);
        if (bl || max <= 1) return;
        c.text("Combien de crafts ?", x, y + 25, 18, false, SOFT);
        x += c.tw("Combien de crafts ?", 18, false) + 20;
        x = qty("-", x, y, false, () -> client.setFarmCrafts(id, Math.max(1, n - 1)));
        for (long v : new long[]{1, 5, 10, 15, 30, 50, 100}) if (v < max) x = qty(Long.toString(v), x, y, chosen > 0 && n == v, () -> client.setFarmCrafts(id, client.farmCrafts(id) == v ? 0 : v));
        x = qty("+", x, y, false, () -> client.setFarmCrafts(id, Math.min(max, n + 1)));
        qty("Max : " + Fmt.exact(max), x, y, chosen >= max, () -> client.setFarmCrafts(id, Long.MAX_VALUE));
    }

    private int qty(String lab, int x, int y, boolean on, Runnable act) {
        int w = Math.max(50, c.tw(lab, 18, true) + 32);
        choice("q" + lab.charAt(0) + lab.length(), lab, x, y, w, 50, on, act);
        return x + w + 8;
    }

    // ---------------------------------------------------------------- courbes de prix

    private void drawChart(int x, int y, int w, int h, String id) {
        c.box(x, y, w, h, 22, BOX);
        Curves.Pts p = client.curves.get(id, curveRange);
        long now = System.currentTimeMillis(), win = client.curves.windowMs(curveRange, now);
        if (curveRange > 0 && (p.size() < 2 || p.timeMs(p.size() - 2) < now - win)) p = client.curves.get(id, 0);   // debut de partie : les mesures a la minute suffisent
        for (int i = 0; i < p.size(); i++) if (p.timeMs(i) >= now - win) { win = Math.max(60_000L, now - p.timeMs(i)); break; }   // cadre sur ce qui est mesure, sans vide a gauche
        long t0 = now - win;
        int px0 = x + 88, pw = w - 88 - 24, py0 = y + 26, ph = h - 70;
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        int n = 0;
        for (int i = 0; i < p.size(); i++) {
            if (p.timeMs(i) < t0) continue;
            for (float v : new float[]{p.ask()[i], p.bid()[i]}) if (v > 0) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
            n++;
        }
        if (n < 2) {
            int ly = y + h / 2 - 20;
            for (String l : c.wrap(curveRange == 0 ? "Un point par minute."
                    : "Pas encore de courbe. Elle se remplit quand tu joues.", w - 60, 18, false)) { c.textC(l, x + w / 2.0, ly, 18, false, SOFT); ly += 28; }
            return;
        }
        double pad = hi - lo < 1e-9 ? Math.max(0.1, hi * 0.01) : (hi - lo) * 0.1;
        lo = Math.max(0, lo - pad); hi += pad;   // un prix n'est jamais negatif
        for (int k = 0; k <= 3; k++) {
            int yy = py0 + (ph - 1) * k / 3;
            double v = hi - (hi - lo) * k / 3;
            c.rect(px0, yy, pw, 1, LINE);
            c.textR(hi < 100_000 ? Fmt.unit(v) : Fmt.coins(v), px0 - 12, yy, 16, false, SOFT);
        }
        long min = win / 60000;
        c.text("il y a " + (min < 120 ? min + " min" : min < 2880 ? min / 60 + " h" : Math.round(min / 1440.0) + " jours"), px0, y + h - 22, 16, false, SOFT);
        c.textR("maintenant", px0 + pw, y + h - 22, 16, false, SOFT);
        long maxGap = client.curves.gapMs(curveRange, now);
        for (int s = 1; s >= 0; s--) {
            float[] v = s == 0 ? p.ask() : p.bid();
            int color = s == 0 ? 0xFFBFD0E8 : 0xFF93CBAA, prevX = -1, prevY = -1;
            long prevT = 0;
            for (int i = 0; i < p.size(); i++) {
                long tm = p.timeMs(i);
                if (tm < t0 || v[i] <= 0) continue;
                int xx = px0 + (int) ((tm - t0) * (pw - 1) / win), yy = py0 + (int) ((hi - v[i]) / (hi - lo) * (ph - 1));
                if (prevX >= 0 && xx > prevX) {
                    int ly = prevY, col = tm - prevT <= maxGap ? color : color & 0x50FFFFFF;
                    for (int cx = prevX + 1; cx <= xx; cx++) {
                        int cy = prevY + (yy - prevY) * (cx - prevX) / (xx - prevX);
                        if (s == 0) c.veil(cx, cy, py0 + ph - cy, 0x30BFD0E8);
                        c.rect(cx, Math.min(ly, cy) - 1, 1, Math.abs(cy - ly) + 2, col);
                        ly = cy;
                    }
                } else c.rect(xx, yy - 1, 2, 2, color);
                prevX = xx; prevY = yy; prevT = tm;
            }
        }
        if (!over(px0, y, pw, h)) return;
        long tm = t0 + (long) (mx - px0) * win / Math.max(1, pw - 1), bd = Long.MAX_VALUE;
        int best = -1;
        for (int i = 0; i < p.size(); i++) { long d = Math.abs(p.timeMs(i) - tm); if (p.timeMs(i) >= t0 && d < bd) { bd = d; best = i; } }
        if (best < 0) return;
        int bx = px0 + (int) ((p.timeMs(best) - t0) * (pw - 1) / win);
        c.rect(bx, py0, 1, ph, 0x90F0E6E1);
        for (int s = 0; s < 2; s++) {
            float v = s == 0 ? p.ask()[best] : p.bid()[best];
            if (v > 0) c.box(bx - 5, py0 + (int) ((hi - v) / (hi - lo) * (ph - 1)) - 5, 10, 10, 5, Fill.flat(s == 0 ? 0xFFBFD0E8 : 0xFF93CBAA, 0));
        }
        long age = Math.max(0, (now - p.timeMs(best)) / 60000);
        tip(age < 90 ? "Il y a " + age + " min" : age < 2880 ? "Il y a " + age / 60 + " h" : "Il y a " + age / 1440 + " jours",
                List.of(Ui.Line.kv("Achat", Fmt.unit(p.ask()[best]), Ui.Tone.NORMAL), Ui.Line.kv("Vente", Fmt.unit(p.bid()[best]), Ui.Tone.GOOD)));
    }

    // ---------------------------------------------------------------- bulle d'aide

    private void tip(String title, List<Ui.Line> lines) { tooltipTitle = title; tooltip = lines; }

    private String tipShown = "";
    private double tipFade;

    private void drawTooltip() {
        if (tooltip == null) { tipShown = ""; return; }
        if (!tipShown.equals(tooltipTitle)) { tipShown = tooltipTitle; tipFade = 0; }
        tipFade = Math.min(1, tipFade + frameDt / 110);
        c.fade = tipFade;
        List<Ent> es = entries(tooltip.stream().filter(l -> !l.text().isEmpty()).toList(), 380);
        int w = c.tw(tooltipTitle, 18, true), h = 48;
        for (Ent e : es) { w = Math.max(w, c.tw(e.text(), 18, false) + (e.val().isEmpty() ? 0 : c.tw(e.val(), 18, true) + 30)); h += e.h(); }
        w += 44;
        if (!es.isEmpty()) h += 8;
        int x = Math.max(8, Math.min(c.w - w - 8, mx + 18)), y = my + 24 + h > c.h ? my - h - 10 : my + 24;
        c.layer();
        c.box(x, y, w, h, 18, DARK);
        c.text(tooltipTitle, x + 22, y + 24, 18, true, TEXT);
        int ey = y + 42;
        for (Ent e : es) { drawEnt(e, x + 22, ey, w - 44); ey += e.h(); }
        c.fade = 1;
    }

    // ---------------------------------------------------------------- notifications

    private void drawNotifs(int x, int y, int w, int h) {
        Config k = client.config();
        int off = listScroll.step(frameDt, 9 * 64, h);
        if (listScroll.max > 0) { bar(x + w - 6, y, h, off, listScroll.max); w -= 14; }
        c.clip(x, y, w, h);
        clip0 = y; clip1 = y + h;
        y -= off;
        toggle("Hausse de prix", "", k.nRise, () -> k.nRise = !k.nRise, x, y, w, 0, 9);
        toggle("Baisse d'un item suivi", "", k.nDrop, () -> k.nDrop = !k.nDrop, x, y, w, 1, 9);
        toggle("Alerte de prix", "Clic droit sur un item pour en créer une.", k.nTarget, () -> k.nTarget = !k.nTarget, x, y, w, 2, 9);
        toggle("Prix suspect", "", k.nSuspect, () -> k.nSuspect = !k.nSuspect, x, y, w, 3, 9);
        toggle("Étape de craft finie", "", k.nGoal, () -> k.nGoal = !k.nGoal, x, y, w, 4, 9);
        toggle("Taxe Bazaar lue", "", k.nTax, () -> k.nTax = !k.nTax, x, y, w, 5, 9);
        toggle("Sack lu", "", k.nSacks, () -> k.nSacks = !k.nSacks, x, y, w, 6, 9);
        toggle("Son", "", k.nSound, () -> k.nSound = !k.nSound, x, y, w, 7, 9);
        toggle("Tout désactiver", "Plus aucun popup ni son.", k.nOff, () -> k.nOff = !k.nOff, x, y, w, 8, 9);
        c.unclip();
        clip0 = 0; clip1 = Integer.MAX_VALUE;
    }

    private void drawPrefs(int x, int y, int w) {
        Config k = client.config();
        pick("Taille du menu", "", new String[]{"Compact", "Normal", "Grand"}, k.menuSize + 1, i -> k.menuSize = i - 1, x, y, w, 0, 6);
        rowText("Opacité du fond", "", x, y + 64, w, 360, 1, 6);
        c.textR(Math.round(k.menuAlpha * 100) + " %", x + w - 30, y + 96, 18, true, TEXT);
        slider("menu", x + w - 354, y + 96, 240, k.menuAlpha, v -> k.menuAlpha = v);
        toggle("Son des clics", "", k.clicks, () -> k.clicks = !k.clicks, x, y, w, 2, 6);
        toggle("Passer l'écran d'accueil", "", k.skipSplash, () -> k.skipSplash = !k.skipSplash, x, y, w, 3, 6);
        toggle("Mode léger", "Sans animations ni flou.", k.light, () -> { k.light = !k.light; softBlur(false, false); softBlur(true, k.light); }, x, y, w, 4, 6);
        String key = client.openKeyName();
        rowText("Touche pour ouvrir le mod", "Se change dans les contrôles de Minecraft.", x, y + 5 * 64, w, 230, 5, 6);
        c.textR(key.isEmpty() ? "/sws" : key, x + w - 30, y + 5 * 64 + 32, 18, true, TEXT);
    }

    private static final double[] TAXES = {0.01, 0.01125, 0.0125}, SLOTS = {1, 2, 3, 4, 5, 6, 7}, DAYS = {0.5, 1, 2, 3, 5, 7},
            GAINS = {0, 1000, 5000, 10_000, 25_000, 50_000, 100_000, 250_000, 500_000, 1_000_000, 5_000_000}, SMALL = {0, 1000, 5000, 10_000, 50_000, 100_000},
            PCTS = {0.05, 0.1, 0.15, 0.2, 0.3, 0.5}, VOLUMES = {0.2, 0.4, 0.6, 0.8, 1, 1.5, 2};

    /** Ce que le mod suppose pour conseiller. */
    private void drawCalc(int x, int y, int w) {
        Config k = client.config();
        steps("Taxe du Bazaar", k.bzTaxDetected ? "" : "Ouvre Bazaar Flipper chez Elizabeth pour la lire.", String.format(Locale.ROOT, "%.3f", k.bzTax * 100).replaceAll("0+$", "").replaceAll("\\.$", "") + " %",
                d -> { k.bzTax = Config.next(TAXES, k.bzTax, d); k.bzTaxDetected = true; client.calcChanged(); }, x, y, w, 0, 7);
        steps("Slots de forge", "", Integer.toString(k.forgeSlots), d -> { k.forgeSlots = (int) Config.next(SLOTS, k.forgeSlots, d); client.calcChanged(); }, x, y, w, 1, 7);
        steps("Temps de forge maximum", "", days(k.forgeMaxDays), d -> { k.forgeMaxDays = Config.next(DAYS, k.forgeMaxDays, d); client.calcChanged(); }, x, y, w, 2, 7);
        steps("Temps de vente maximum", "", days(k.maxDaysToSell), d -> { k.maxDaysToSell = Config.next(DAYS, k.maxDaysToSell, d); client.calcChanged(); }, x, y, w, 3, 7);
        steps("Profit minimum d'un craft", "", k.minProfitCoins == Config.MIN_PROFIT ? "Auto" : Fmt.coins(k.minProfitCoins), d -> { k.minProfitCoins = Config.next(GAINS, k.minProfitCoins, d); client.calcChanged(); }, x, y, w, 4, 7);
        steps("Vendre : regrouper les items sous", "", Fmt.coins(k.minRowCoins), d -> { k.minRowCoins = Config.next(SMALL, k.minRowCoins, d); client.calcChanged(); }, x, y, w, 5, 7);
        toggle("Montrer les crafts AH risqués", "On ne sait pas s'ils se vendent vite.", k.allowUnknownAhVolume, () -> { k.allowUnknownAhVolume = !k.allowUnknownAhVolume; client.calcChanged(); }, x, y, w, 6, 7);
    }

    private static String days(double d) { return d < 1 ? "12 h" : (int) d + (d >= 2 ? " jours" : " jour"); }

    /** Ligne de reglage : titre et explication. */
    private void rowText(String label, String desc, int x, int y, int w, int right, int i, int n) {
        rowBack("n" + i, x, y, w, 64, false, false, i < n - 1);
        c.text(label, x + 24, y + (desc.isEmpty() ? 32 : 21), 20, true, TEXT);
        String shown = c.fit(desc, w - 48 - right, 16, false);
        c.text(shown, x + 24, y + 45, 16, false, SOFT);
        if (shown.endsWith("...") && over(x, y, w - right, 64)) tip(label, List.of(Ui.Line.of(desc, Ui.Tone.DIM)));
    }

    /** Curseur que la souris tient en ce moment, "" sinon. */
    private String slideKey = "";

    /** Un point a glisser, de 0 (a gauche) a 1 (a droite) ; enregistre quand on le lache. */
    private void slider(String key, int x, int cy, int w, double v, java.util.function.DoubleConsumer set) {
        zone(x - 14, cy - 20, w + 28, 40, () -> slideKey = key);
        if (slideKey.equals(key)) {
            set.accept(v = Math.max(0, Math.min(100, Math.round((mx - x) * 100.0 / w))) / 100.0);
            if (!keys.leftDown()) { slideKey = ""; changed(); }
        }
        int kx = x + (int) Math.round(w * v);
        c.box(x, cy - 2, w, 4, 2, Fill.flat(0x50C2CAD6, 0));
        if (kx - x >= 4) c.box(x, cy - 2, kx - x, 4, 2, Fill.flat(0xFFF0E6E1, 0));
        c.box(kx - 9, cy - 9, 18, 18, 9, MAIN);
    }

    /** Reglage a valeur : moins, valeur, plus. */
    private void steps(String label, String desc, String value, java.util.function.IntConsumer move, int x, int y, int w, int i, int n) {
        y += i * 64;
        rowText(label, desc, x, y, w, 230, i, n);
        stepper(label, value, move, x + w - 214, y + 12, 190);
    }

    private void stepper(String key, String value, java.util.function.IntConsumer move, int x, int y, int w) {
        for (int d = -1; d <= 1; d += 2) {
            final int dir = d;
            button("st" + key + d, d < 0 ? "-" : "+", d < 0 ? x : x + w - 40, y, 40, 40, false, () -> { move.accept(dir); changed(); });
        }
        c.textC(value, x + w / 2.0, y + 20, 18, true, TEXT);
    }

    /** Reglage a choix. */
    private void pick(String label, String desc, String[] all, int on, java.util.function.IntConsumer set, int x, int y, int w, int i, int n) {
        y += i * 64;
        int tw = 8;
        for (String s : all) tw += c.tw(s, 18, true) + 30;
        rowText(label, desc, x, y, w, tw + 40, i, n);
        int px = x + w - 24 - tw;
        c.box(px, y + 9, tw, 46, 23, BTN);
        px += 4;
        int to = px;
        for (int j = 0; j < on; j++) to += c.tw(all[j], 18, true) + 30;
        double[] pill = glide("pk" + label, to, c.tw(all[on], 18, true) + 30);
        c.box((int) pill[0], y + 13, (int) pill[1], 38, 19, PICK);
        for (int j = 0; j < all.length; j++) {
            final int at = j;
            int bw = c.tw(all[j], 18, true) + 30;
            boolean hov = zone(px, y + 13, bw, 38, () -> { set.accept(at); changed(); });
            double a = under(pill, px, bw);
            c.textC(all[j], px + bw / 2.0, y + 32, 18, j == on, Canvas.mix(hov ? TEXT : SOFT, TEXT, a));
            px += bw;
        }
    }

    private void toggle(String label, String desc, boolean on, Runnable flip, int x, int y, int w, int i, int n) {
        y += i * 64;
        boolean hov = zone(x, y, w, 64, () -> { flip.run(); changed(); });
        rowBack("n" + i, x, y, w, 64, false, hov, i < n - 1);
        c.text(label, x + 24, y + (desc.isEmpty() ? 32 : 21), 20, true, TEXT);
        String shown = c.fit(desc, w - 140, 16, false);
        c.text(shown, x + 24, y + 45, 16, false, SOFT);
        if (hov && shown.endsWith("...")) tip(label, List.of(Ui.Line.of(desc, Ui.Tone.DIM)));
        double a = anim("t" + pageId + i, on);
        int sx = x + w - 84;
        c.box(sx, y + 16, 60, 32, 16, BTN);
        c.box(sx, y + 16, 60, 32, 16, ON, a);
        c.box(sx + 5 + (int) Math.round(28 * a), y + 21, 22, 22, 11, on ? KNOB : KNOB_OFF);
    }

    private void notifPanel(int x, int y, int w, int h) {
        int ix = x + 36, iw = w - 72;
        py = y + 40;
        pEnd = y + h - 30;
        c.text("Options", ix, py + 10, 30, true, TEXT);
        py += 56;
        if (!client.toasts.hudOk) {
            say("Affichage impossible. Les notifications restent dans le chat.", ix, iw, WARN);
            say("Raison : " + client.toasts.hudError, ix, iw, SOFT);
        } else {
            Config k = client.config();
            String v = secFocus ? secBuf + cursor() : fmtSec(k.popupSec) + " s";
            c.text("Durée", ix, py + 20, 18, false, SOFT);
            button("sec", v, ix + iw - 190, py, 190, 40, false, () -> { secFocus = true; secBuf = fmtSec(k.popupSec); keys.typed(); });
            if (secFocus) c.box(ix + iw - 190, py, 190, 40, 20, Fill.flat(0, 0xB0F0E6E1));
            if (over(ix, py, iw, 40)) tip("Durée d'un popup", List.of(Ui.Line.of("De 0,5 à 30 secondes. Clique la valeur pour taper la tienne.", Ui.Tone.DIM)));
            py += 52;
            mini("Son", SkyFlipClient.SOUNDS[Math.floorMod(k.sound, SkyFlipClient.SOUNDS.length)], d -> { k.sound = Math.floorMod(k.sound + d, SkyFlipClient.SOUNDS.length); client.ping(); }, ix, iw);
            mini("Volume", Math.round(k.volume * 100) + " %", d -> { k.volume = Config.next(VOLUMES, k.volume, d); client.ping(); }, ix, iw);
            mini("Hausse dès", Math.round(k.alertRisePct * 100) + " %", d -> k.alertRisePct = Config.next(PCTS, k.alertRisePct, d), ix, iw);
            mini("Baisse dès", Math.round(k.dropPct * 100) + " %", d -> k.dropPct = Config.next(PCTS, k.dropPct, d), ix, iw);
            py += 14;
        }
        button("test", "Tester une notification", ix, py, iw, 50, true, () -> client.toasts.push("ENCHANTED_COAL", "Enchanted Coal en hausse, +24%", "1.2k -> 1.5k l'unité, 3 000 en stock\nGain potentiel : 900 000 coins", Toasts.WARN));
        button("place", "Choisir la position et la taille", ix, py + 64, iw, 50, false, () -> switchTo("hud"));
        py += 146;
        say("Le test s'affiche quand tu fermes ce menu.", ix, iw, SOFT);
    }

    /** Reglage compact du panneau de droite. */
    private void mini(String label, String value, java.util.function.IntConsumer move, int x, int w) {
        c.text(label, x, py + 20, 18, false, SOFT);
        stepper(label, value, move, x + w - 190, py, 190);
        py += 52;
    }

    private static String fmtSec(double v) {
        return (v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(Math.round(v * 10) / 10.0)).replace('.', ',');
    }

    /** Valide le temps tape : 0,5 a 30 s, arrondi au dixieme ; saisie vide ou invalide = on garde l'ancien. */
    private void commitSec() {
        if (!secFocus) return;
        secFocus = false;
        Double v = parseSec(secBuf);
        if (v != null) { client.config().popupSec = v; changed(); }
    }

    static Double parseSec(String s) {
        try {
            double v = Double.parseDouble(s.trim().replace(',', '.'));
            if (Double.isNaN(v)) return null;
            return Math.max(0.5, Math.min(30, Math.round(v * 10) / 10.0));
        } catch (NumberFormatException e) { return null; }
    }

    // ---------------------------------------------------------------- editeur HUD (le jeu reste visible derriere)

    private String backPage = "sell";
    private boolean dragging, wasDown = true;   // le clic qui ouvre l'editeur n'attrape rien
    private int dragDx, dragDy, dragCX, dragCY;  // coin tire : -1 gauche/haut, +1 droite/bas ; 0 = on deplace la fenetre
    private int hudZoom;                         // crans de molette pas encore appliques
    private int hudSel = -1;                     // fenetre choisie : 0 = notifications, puis les crafts suivis ; -1 = aucune
    private double fixX, fixY, dragWL, dragHL;   // coin oppose (fixe pendant l'etirement), largeur et hauteur a l'echelle 1

    /** Aimante une fenetre aux bords (8 pixels), au centre de l'ecran et aux autres fenetres (box = {debut, taille} de chacune). */
    static int snap(int at, int size, int screen, List<int[]> others) {
        for (int to : new int[]{8, (screen - size) / 2, screen - size - 8}) if (Math.abs(at - to) <= 5) return to;
        for (int[] o : others) for (int to : new int[]{o[0], o[0] + o[1] + 3, o[0] - size - 3}) if (Math.abs(at - to) <= 3 && to >= 0 && to + size <= screen) return to;
        return Math.max(0, Math.min(screen - size, at));
    }

    /** Reglages d'une fenetre. */
    private Config.Hud hudOf(int i, List<Toasts.Win> wins) {
        Config k = client.config();
        Config.Hud h = new Config.Hud();
        if (i == 0) { h.x = k.hudX; h.y = k.hudY; h.scale = k.hudScale; h.alpha = k.hudAlpha; return h; }
        Toasts.Win w = wins.get(i - 1);
        h.x = (w.x() + 0.01) / this.width; h.y = (w.y() + 0.01) / this.height; h.scale = w.scale(); h.alpha = w.alpha();
        return h;
    }

    /** Enregistre ; le prochain craft suivi prendra la place, la taille et l'opacite de la derniere fenetre reglee. */
    private void setHud(int i, List<Toasts.Win> wins, Config.Hud h) {
        Config k = client.config();
        if (i == 0) { k.hudX = h.x; k.hudY = h.y; k.hudScale = h.scale; k.hudAlpha = h.alpha; return; }
        for (int j = 1; j <= wins.size(); j++) {   // tous gardent leur place : bouger l'un ne deplace pas les autres
            String key = wins.get(j - 1).goal().key();
            if (key.isEmpty()) continue;
            if (j == i) k.goalHud.put(key, h); else k.goalHud.putIfAbsent(key, hudOf(j, wins));
        }
        k.goalX = h.x; k.goalY = h.y; k.goalScale = h.scale; k.goalAlpha = h.alpha;
    }

    /** gx, gy : souris en pixels GUI, comme les fenetres ; les reglages sont dessines sur la toile. */
    private void drawHudEditor(GuiGraphicsExtractor g, int gx, int gy) {
        Config k = client.config();
        c.end();
        int[] b1 = client.toasts.drawSample(g, k, this.width, this.height);
        List<Toasts.Win> wins = client.toasts.layout(g, k, client.toasts.shown(true), this.width, this.height);
        for (Toasts.Win w : wins) client.toasts.drawGoal(g, w);
        c.begin(g);
        List<int[]> r = new ArrayList<>();
        r.add(new int[]{(int) (k.hudX * this.width), (int) (k.hudY * this.height), b1[0], b1[1]});
        for (Toasts.Win w : wins) r.add(w.box());
        if (hudSel >= r.size()) { hudSel = -1; dragging = false; }   // un craft vient de se finir
        int over = hudSel >= 0 && inBox(r.get(hudSel), gx, gy, 3) ? hudSel : -1;
        for (int i = r.size() - 1; i >= 0 && over < 0; i--) if (inBox(r.get(i), gx, gy, 1)) over = i;
        for (int i = 0; i < r.size(); i++) if (i != hudSel) {
            frame(r.get(i), over == i ? 0xB0F0E6E1 : 0x60C2CAD6);
            String name = i == 0 ? "Notifications" : wins.get(i - 1).goal().key().isEmpty() ? "Crafts suivis" : "";
            c.text(name, c.fromGui(r.get(i)[0]) - 6, c.fromGui(r.get(i)[1] + r.get(i)[3]) + 24, 18, true, TEXT);
        }
        boolean down = keys.leftDown(), press = down && !wasDown;
        wasDown = down;
        int[] pr = null;
        if (hudSel >= 0) {
            int[] b = r.get(hudSel);
            int x = c.fromGui(b[0]) - 6, y = c.fromGui(b[1]) - 6, w = c.fromGui(b[2]) + 12, h = c.fromGui(b[3]) + 12;
            frame(b, 0xFFF0E6E1);
            for (int j = 0; j < 4; j++) c.box(x + (j % 2 == 0 ? -7 : w - 9), y + (j < 2 ? -7 : h - 9), 16, 16, 8, MAIN);   // poignees : tirer un coin agrandit
            // opacite : un point a glisser, sur toute la largeur de la fenetre
            int py = y + h + 12;
            if (py + 40 > c.h - 8) py = y - 52 >= 8 ? y - 52 : c.h - 48;
            pr = new int[]{x, py, w, 40};
            Config.Hud v = hudOf(hudSel, wins);
            String pct = Math.round(Toasts.clampA(v.alpha) * 100) + " %";
            int tx = x + 22, tw = w - 44 - (w > 190 ? c.tw("100 %", 16, false) + 14 : 0);
            c.box(x, py, w, 40, 20, DARK);
            slider("hud", tx, py + 20, tw, Toasts.clampA(v.alpha), a -> { v.alpha = a; setHud(hudSel, wins, v); });
            if (w > 190) c.textR(pct, x + w - 18, py + 20, 16, false, TEXT);
            if (inBox(pr, mx, my, 0) && slideKey.isEmpty()) tip("Opacité du fond", List.of());
        }
        String help = "Glisse pour déplacer, molette pour agrandir.", back = "Remettre au départ";
        int hw = c.tw(help, 18, false) + 160 + bw(back), hx = (c.w - hw) / 2;
        int hy = c.h - 180;
        int[] top = {hx, hy, hw, 62};
        c.box(hx, hy, hw, 62, 31, DARK);
        c.text(help, hx + 26, hy + 31, 18, false, TEXT);
        button("hudreset", back, hx + hw - 122 - bw(back), hy + 6, bw(back), 50, false, () -> {
            Config d = new Config();
            k.hudX = d.hudX; k.hudY = d.hudY; k.hudScale = d.hudScale; k.hudAlpha = d.hudAlpha;
            k.goalX = d.goalX; k.goalY = d.goalY; k.goalScale = d.goalScale; k.goalAlpha = d.goalAlpha;
            k.goalHud.clear();
            changed();
        });
        button("hudok", "Terminé", hx + hw - 116, hy + 6, 110, 50, true, () -> { if (backPage.isEmpty()) onClose(); else switchTo(backPage); });

        boolean onPanel = pr != null && inBox(pr, mx, my, 0) || inBox(top, mx, my, 0);
        if (press && !onPanel) {
            hudSel = over;   // clic dans le vide : on deselectionne
            if (over >= 0) {
                int[] q = r.get(over);
                double s = hudOf(over, wins).scale;
                dragging = true;
                // a 5 px d'un coin = etirer depuis ce coin (le coin oppose reste fixe), sinon deplacer
                int cxk = Math.abs(gx - q[0]) <= 5 ? -1 : Math.abs(gx - (q[0] + q[2])) <= 5 ? 1 : 0;
                int cyk = Math.abs(gy - q[1]) <= 5 ? -1 : Math.abs(gy - (q[1] + q[3])) <= 5 ? 1 : 0;
                if (cxk == 0 || cyk == 0) { cxk = 0; cyk = 0; }
                dragCX = cxk; dragCY = cyk;
                fixX = cxk > 0 ? q[0] : q[0] + q[2];
                fixY = cyk > 0 ? q[1] : q[1] + q[3];
                dragWL = q[2] / s;
                dragHL = q[3] / s;
                // ecart entre la souris et le coin attrape (evite un saut au premier mouvement)
                dragDx = cxk == 0 ? gx - q[0] : gx - (cxk > 0 ? q[0] + q[2] : q[0]);
                dragDy = cyk == 0 ? gy - q[1] : gy - (cyk > 0 ? q[1] + q[3] : q[1]);
            }
        } else if (dragging && down) {
            int[] q = r.get(hudSel);
            Config.Hud v = hudOf(hudSel, wins);
            if (dragCX == 0) {
                List<int[]> ox = new ArrayList<>(), oy = new ArrayList<>();
                for (int[] o : r) if (o != q) { ox.add(new int[]{o[0], o[2]}); oy.add(new int[]{o[1], o[3]}); }
                int sx = snap(gx - dragDx, q[2], this.width, ox), sy = snap(gy - dragDy, q[3], this.height, oy);
                if (sx * 2 + q[2] == this.width || sx * 2 + q[2] + 1 == this.width) c.rect(c.w / 2.0 - 1, 0, 2, c.h, 0x60F0E6E1);   // repere : centre
                if (sy * 2 + q[3] == this.height || sy * 2 + q[3] + 1 == this.height) c.rect(0, c.h / 2.0 - 1, c.w, 2, 0x60F0E6E1);
                v.x = (sx + 0.01) / this.width;   // 0,01 : l'arrondi ne perd pas un pixel
                v.y = (sy + 0.01) / this.height;
            } else {
                v.scale = cornerScale(gx - dragDx - fixX, gy - dragDy - fixY, dragCX, dragCY, dragWL, dragHL);
                v.x = Math.max(0, dragCX > 0 ? fixX : fixX - dragWL * v.scale) / this.width;
                v.y = Math.max(0, dragCY > 0 ? fixY : fixY - dragHL * v.scale) / this.height;
            }
            if (dragCX != 0 || gx - dragDx != q[0] || gy - dragDy != q[1]) setHud(hudSel, wins, v);   // un simple clic ne change rien
        }
        if (dragging && !down) { dragging = false; changed(); }   // enregistre automatiquement
        int on = over >= 0 ? over : hudSel;
        if (hudZoom != 0 && on >= 0 && !dragging) {               // molette : sur la fenetre survolee, sinon la choisie
            Config.Hud v = hudOf(on, wins);
            v.scale = Math.max(0.5, Math.min(2.5, Math.round((v.scale + hudZoom * 0.05) * 100) / 100.0));
            setHud(on, wins, v);
            hudSel = on;
            changed();
        }
        hudZoom = 0;
        if (!down) {      // agrandie pres d'un bord, elle reste a l'ecran (les crafts suivis : voir Toasts.layout)
            k.hudX = Math.min(k.hudX, Math.max(0, this.width - b1[0]) / (double) this.width);
            k.hudY = Math.min(k.hudY, Math.max(0, this.height - b1[1]) / (double) this.height);
        }
    }

    /** Contour d'une fenetre du HUD. */
    private void frame(int[] b, int col) {
        int x = c.fromGui(b[0]) - 6, y = c.fromGui(b[1]) - 6, w = c.fromGui(b[2]) + 12, h = c.fromGui(b[3]) + 12;
        c.rect(x, y, w, 2, col); c.rect(x, y + h - 2, w, 2, col); c.rect(x, y, 2, h, col); c.rect(x + w - 2, y, 2, h, col);
    }

    /**
     * Echelle quand on tire un coin : projection de la souris sur la diagonale de la fenetre (ratio garde),
     * donc tirer en biais, a l'horizontale ou a la verticale marche. Bornee a 0,5 - 2,5.
     */
    static double cornerScale(double dx, double dy, int sx, int sy, double w, double h) {
        double s = (dx * sx * w + dy * sy * h) / (w * w + h * h);
        return Math.max(0.5, Math.min(2.5, Math.round(s * 100) / 100.0));
    }

    private static boolean inBox(int[] q, int x, int y, int m) {
        return x >= q[0] - m && x < q[0] + q[2] + m && y >= q[1] - m && y < q[1] + q[3] + m;
    }
}
