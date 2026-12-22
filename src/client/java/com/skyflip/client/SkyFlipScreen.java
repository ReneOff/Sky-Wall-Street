package com.skyflip.client;

import com.skyflip.core.Fmt;
import com.skyflip.core.Config;
import com.skyflip.core.Ui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Interface Sky Wall Street : fenetre sombre moderne, onglets a gauche, tuiles avec icones, popup au survol,
 * filtres de tranche de prix, pages 1/2/3.
 *
 * Tout est dessine a la main (fill / text / item) et les clics sont lus via GLFW (MouseKeys) : l'ecran ne depend donc
 * d'aucune signature de mouseClicked/keyPressed. Si GLFW est inaccessible, de simples boutons Minecraft prennent le relais.
 */
public final class SkyFlipScreen extends Screen {
    // ---- palette
    // noir profond, bleu ardoise, ivoire : l'ivoire (ACCENT) sert a ce qui est actif, les couleurs vives seulement au sens (gain, manque, perte)
    private static final int BG = 0xF60A0B0E, PANEL = 0xFF0E1014, PANEL2 = 0xE61A1E26, TILE = 0xC814171D, TILE_HOVER = 0xF0272E3A,
            LINE = 0xFF2B323E, ACCENT = 0xFFEDE6E3, FRAME = 0xFF4A5361, CARD_LINE = 0xFF7F8898, TEXT = 0xFFF2EEEC, DIM = 0xFF9299A5, GOOD = 0xFF86D9A8, INFO = 0xFFA9BEDA,
            WARN = 0xFFEDB872, BAD = 0xFFE87F7F, INK = 0xFF0B0C0F;
    private static final int SIDE_OPEN = 104, SIDE_SHUT = 31, HEAD_H = 34, TOOL_H = 22, TW = 58, TH = 54, GAP = 4;
    private static final double[] MIN_STEPS = {0, 10_000, 100_000, 500_000, 1e6, 5e6, 10e6, 50e6, 100e6};
    private static final double[] MAX_STEPS = {0, 100_000, 500_000, 1e6, 5e6, 10e6, 50e6, 100e6, 500e6};
    private static final double SIDE_MS = 200;
    /** Colonne : 1 = depliee (noms + icones), 0 = repliee (icones). Depliee a l'ouverture, se replie apres un choix d'onglet. */
    private double sideAnim = 1, sideTarget = 1;
    private long sideNs = 0;
    private int laidSw = -1;
    private String sideHoverLab = null;
    private int sideHoverY;
    private final Map<String, ItemStack> tabIconCache = new HashMap<>();

    private final SkyFlipClient client;
    private final MouseKeys keys = new MouseKeys();
    private String pageId;
    private Ui.Page pg;
    private long ver = -1;
    private String filterSig = "";
    private boolean layoutDirty = true;
    private int pageIdx = 0;
    private final Map<String, Boolean> collapsedMap = new HashMap<>();

    // geometrie
    private int wx, wy, ww, wh, cx, cy, cw, ch;
    private int toolRows = 1;
    private boolean dragGoal;
    private int hudSel;        // editeur HUD : 0 rien, 1 notifications, 2 suivi A farmer
    private int dragCX, dragCY;      // coin tire : -1 gauche/haut, +1 droite/bas ; 0 = on deplace la fenetre
    private double fixX, fixY, dragHL; // coin oppose (fixe pendant l'etirement) et hauteur a l'echelle 1
    private Ui.Card hoverCard, detail, hoverRow;
    /** Onglet d'origine de la fiche ouverte (sur la page Epingles : celui de la section survolee). */
    private String detailOrigin = "", hoverOrigin = "";
    private String origin() { return pageId.equals("pins") ? detailOrigin : pageId; }
    private int detailPage;
    private int curveRange = 0, lastMx, lastMy;
    private long priceVer;
    private int[] chartRect = null;
    private record Btn(int x, int y, int w, int h, String label, int color, Runnable act) {
        boolean hit(int mx, int my) { return mx >= x && mx < x + w && my >= y && my < y + h; }
    }
    private final List<Btn> detailBtns = new ArrayList<>();
    private final long openedAt = System.nanoTime();
    /** Couleur de depart du fondu d'entree, posee par l'ecran d'accueil juste avant l'ouverture (0 = fondu noir classique). */
    static int pendingEnterColor = 0;
    private final int enterColor;
    private static final double ENTER_MS = 300;
    private static final double[] PRICE_STEPS = {0, 100, 500, 1_000, 5_000, 10_000, 50_000, 100_000, 500_000, 1e6, 5e6, 10e6};
    private static final int ROW_BTN = 12;

    // contenu
    private static final class Blk {
        int kind;                    // 0 en-tete, 1 ligne de tuiles, 2 ligne de texte, 3 message
        int h;
        boolean keep;                // reste avec le bloc suivant
        int si;
        Ui.Section sec;
        boolean collapsed;
        List<Ui.Card> cards;
        Ui.Row row;
        String text;
    }

    private static final class Pl {
        Blk b;
        int y;
    }

    private record Ctl(int x, int y, int w, int h, String label, Runnable act, boolean selected, int tab) {}

    private List<List<Pl>> pages = new ArrayList<>();
    private List<Ctl> ctls = new ArrayList<>();
    private String lastFallbackSig = "";
    private boolean fallbackRebuild = false;
    private final Map<String, Integer> widthCache = new HashMap<>();
    private Method fontWidth;
    private boolean fontWidthTried = false;

    public SkyFlipScreen(SkyFlipClient client, String pageId) {
        super(Component.literal("Sky Wall Street"));
        this.client = client;
        this.pageId = pageId;
        this.pg = client.filteredPage(pageId);
        this.ver = client.version();
        this.filterSig = filterSig();
        this.enterColor = pendingEnterColor;
        pendingEnterColor = 0;
    }

    // ---------------------------------------------------------------- cycle de vie

    /** Valeur du flou du joueur avant ouverture du mod (null = rien a restaurer). */
    private static Integer savedBlur;

    /**
     * Flou de fond un peu plus doux pendant que le mod est ouvert (environ 60 % du reglage du joueur, 5 -> 3),
     * remis a l'identique a la fermeture. Par reflexion : si l'option n'existe pas sous ce nom, rien ne change.
     */
    static void softBlur(boolean on) {
        try {
            Object opts = net.minecraft.client.Minecraft.class.getField("options").get(net.minecraft.client.Minecraft.getInstance());
            Object inst = opts.getClass().getMethod("menuBackgroundBlurriness").invoke(opts);
            Method get = inst.getClass().getMethod("get"), set = inst.getClass().getMethod("set", Object.class);
            if (on && savedBlur == null) {
                savedBlur = (Integer) get.invoke(inst);
                set.invoke(inst, (int) Math.round(savedBlur * 0.6));
            } else if (!on && savedBlur != null) {
                set.invoke(inst, savedBlur);
                savedBlur = null;
            }
        } catch (Throwable ignored) { }
    }

    // pas d'@Override : si le nom change dans une version, ca compile quand meme
    public void removed() { softBlur(false); }

    @Override
    protected void init() {
        softBlur(true);
        layoutDirty = true;
        keys.reset();
        relayoutIfNeeded();
        if (!keys.ready()) { // pas de GLFW : boutons Minecraft classiques
            for (Ctl c : ctls) {
                if (c.tab() == -3 || c.tab() == -8) continue;
                final Runnable act = c.act();
                this.addRenderableWidget(Button.builder(Component.literal(c.label()), b -> { act.run(); fallbackRebuild = true; })
                        .bounds(c.x(), c.y(), c.w(), c.h()).build());
            }
            lastFallbackSig = ctlSig();
        }
    }

    private String ctlSig() {
        StringBuilder sb = new StringBuilder();
        for (Ctl c : ctls) sb.append(c.label()).append('@').append(c.x()).append(',').append(c.y()).append(';');
        return sb.toString();
    }

    private String filterSig() {
        Config c = client.config();
        return pageId + "|" + c.minSell + "|" + c.maxSell + "|" + c.minCraft + "|" + c.maxCraft + "|" + c.minFarm + "|" + c.maxFarm + "|" + c.hideRisky + "|" + c.minPrix + "|" + c.maxPrix + "|" + c.search + "|" + searchFocus + "|" + client.useModels();
    }

    // ---------------------------------------------------------------- texte

    private int tw(String s) {
        if (s == null || s.isEmpty()) return 0;
        Integer c = widthCache.get(s);
        if (c != null) return c;
        int w = s.length() * 6;
        try {
            if (!fontWidthTried) {
                fontWidthTried = true;
                for (Method m : this.font.getClass().getMethods())
                    if (m.getName().equals("width") && m.getParameterCount() == 1 && m.getParameterTypes()[0] == String.class) { fontWidth = m; break; }
            }
            if (fontWidth != null) w = (Integer) fontWidth.invoke(this.font, s);
        } catch (Throwable ignored) { fontWidth = null; }
        if (widthCache.size() > 4000) widthCache.clear();
        widthCache.put(s, w);
        return w;
    }

    private String fit(String s, int px) {
        if (s == null) return "";
        if (tw(s) <= px) return s;
        int n = s.length();
        while (n > 1 && tw(s.substring(0, n) + "..") > px) n--;
        return s.substring(0, Math.max(0, n)) + "..";
    }

    private List<String> wrap(String s, int px) {
        List<String> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        StringBuilder line = new StringBuilder();
        for (String word : s.split("(?<!\\d) | (?!\\d)")) {
            String t = line.length() == 0 ? word : line + " " + word;
            if (tw(t) > px && line.length() > 0) { out.add(line.toString()); line = new StringBuilder(word); }
            else line = new StringBuilder(t);
        }
        if (line.length() > 0) out.add(line.toString());
        return out;
    }

    private void text(GuiGraphicsExtractor g, String s, int x, int y, int color) {
        g.text(this.font, s, x, y, color, false);
    }

    private void textC(GuiGraphicsExtractor g, String s, int cxm, int y, int color) {
        text(g, s, cxm - tw(s) / 2, y, color);
    }

    private static int tone(Ui.Tone t) {
        return switch (t) {
            case GOOD -> GOOD;
            case INFO -> INFO;
            case WARN -> WARN;
            case BAD -> BAD;
            case DIM -> DIM;
            default -> TEXT;
        };
    }

    private void rect(GuiGraphicsExtractor g, int x, int y, int w, int h, int color) {
        g.fill(x, y, x + w, y + h, color);
    }

    private void frame(GuiGraphicsExtractor g, int x, int y, int w, int h, int border, int bg) {
        roundFrameR(g, x, y, w, h, Math.min(R_BOX, Math.min(w, h) / 2), border, bg);
    }

    // ---------------------------------------------------------------- mise en page

    private boolean isCollapsed(int si) {
        Ui.Section s = pg.sections().get(si);
        Boolean b = collapsedMap.get(pageId + "#" + s.title());
        return b != null ? b : s.startCollapsed();
    }

    private void toggle(int si) {
        Ui.Section s = pg.sections().get(si);
        collapsedMap.put(pageId + "#" + s.title(), !isCollapsed(si));
        layoutDirty = true;
    }

    private void switchTo(String id) {
        if (id.equals(pageId)) return;
        if (id.equals("hud") && !pageId.equals("hud")) backPage = pageId;
        pageId = id;
        pageIdx = 0;
        pg = client.filteredPage(id);
        ver = client.version();
        filterSig = filterSig();
        layoutDirty = true;
    }

    private void relayoutIfNeeded() {
        long v = client.version();
        String fs = filterSig();
        if (v != ver || !fs.equals(filterSig)) {
            ver = v;
            filterSig = fs;
            pg = client.filteredPage(pageId);
            layoutDirty = true;
        }
        int sw = sideW();
        int nw = winW(), nh = winH();
        if (!layoutDirty && ww == nw && wh == nh && laidSw == sw) { buildControls(); return; }
        layoutDirty = false;
        laidSw = sw;
        ww = nw; wh = nh; wx = (this.width - ww) / 2; wy = (this.height - wh) / 2;
        cx = wx + sw + 6;
        cw = ww - sw - 12;
        toolRows = computeToolRows();
        cy = wy + HEAD_H + 4 + toolRows * 22 + 2;
        ch = wh - (cy - wy) - BOT_H - 6 - (pageId.equals("alerts") ? 11 : 0);   // barre du bas : vue grille/liste + pages
        buildBlocks();
        if (pageIdx >= pages.size()) pageIdx = Math.max(0, pages.size() - 1);
        buildControls();
    }

    /** Fenetre centree : 63 % x 76 % de l'ecran (taille d'une fenetre d'appli), jamais moins de 420 x 260 pour rester lisible. */
    private int winW() { return Math.max(Math.min(this.width - 12, 420), (int) Math.round(this.width * 0.63)); }
    private int winH() { return Math.max(Math.min(this.height - 12, 260), (int) Math.round(this.height * 0.76)); }

    /** Largeur actuelle de la colonne (animee, adoucie aux deux bouts). */
    private int sideW() {
        double e = sideAnim * sideAnim * (3 - 2 * sideAnim);
        return (int) Math.round(SIDE_SHUT + (SIDE_OPEN - SIDE_SHUT) * e);
    }

    private void stepSide() {
        long now = System.nanoTime();
        double dt = sideNs == 0 ? 0 : (now - sideNs) / 1e6;
        sideNs = now;
        double step = dt / SIDE_MS;
        sideAnim = sideTarget > sideAnim ? Math.min(sideTarget, sideAnim + step) : Math.max(sideTarget, sideAnim - step);
    }

    /** Crafts : 2 colonnes de cartes larges ; A farmer : 3 colonnes de cartes hautes ; autres pages : grille habituelle (0). */
    /** Vendre, Crafts et A farmer : liste a gauche, panneau de l'item choisi a droite. */
    private boolean md() { return pageId.equals("craft") || pageId.equals("farm") || pageId.equals("sell") && !client.config().sellGrid; }
    /** Largeur de la colonne des items (toute la zone hors maitre/detail). */
    private int listW() { return md() ? Math.max(140, (int) Math.round(cw * 0.42)) : cw; }

    private int cardCols() {
        if (md()) return 1;
        return client.config().listView && !pageId.equals("sell") ? (cw >= 360 ? 2 : 1) : 0;
    }
    private int cardH() { return md() ? 28 : 24; }

    private void buildBlocks() {
        List<Blk> bl = new ArrayList<>();
        int cols = Math.max(1, (cw + GAP) / (TW + GAP));
        List<Ui.Section> secs = pg.sections();
        for (int si = 0; si < secs.size(); si++) {
            Ui.Section sec = secs.get(si);
            if (sec.size() == 0) continue;
            boolean collapsed = sec.collapsible() && isCollapsed(si);
            Blk h = new Blk();
            h.kind = 0; h.si = si; h.sec = sec; h.collapsed = collapsed; h.keep = !collapsed;
            boolean sub = !collapsed && sec.subtitle() != null && !sec.subtitle().isEmpty();
            h.h = 15 + (sub ? 10 : 0) + 3;
            bl.add(h);
            if (collapsed) continue;
            if (!sec.cards().isEmpty() && cardCols() > 0) {
                List<Ui.Card> row = new ArrayList<>();
                for (Ui.Card k : sec.cards()) {
                    row.add(k);
                    if (row.size() == cardCols()) { bl.add(tileRow(row)); row = new ArrayList<>(); }
                }
                if (!row.isEmpty()) bl.add(tileRow(row));
            } else if (!sec.cards().isEmpty()) {
                int used = 0;
                List<Ui.Card> row = new ArrayList<>();
                for (Ui.Card k : sec.cards()) {
                    int span = isWide(k) ? Math.min(2, cols) : 1;
                    if (used + span > cols) { bl.add(tileRow(row)); row = new ArrayList<>(); used = 0; }
                    row.add(k);
                    used += span;
                }
                if (!row.isEmpty()) bl.add(tileRow(row));
            }
            boolean multi = multiCol();
            if (multi && !sec.rows().isEmpty()) {
                Blk hd = new Blk();
                hd.kind = 4; hd.h = 13; hd.keep = true;
                bl.add(hd);
            }
            int w0 = pg.widths().length > 0 ? pg.widths()[0] : 30;
            int colA = cw * w0 / 100;
            for (Ui.Row r : sec.rows()) {
                Blk b = new Blk();
                b.kind = 2; b.row = r; b.sec = sec;
                if (multi) {
                    int lines = 1;
                    String[] vals = {r.a(), r.b(), r.c(), r.d()};
                    for (int c = 0; c < 4; c++) lines = Math.max(lines, wrap(vals[c] == null ? "" : vals[c], colW(c) - 8).size());
                    b.h = lines * 10 + 6;
                } else {
                    int lines = Math.max(1, wrap(r.b(), cw - colA - 12).size());
                    b.h = lines * 10 + 5;
                }
                bl.add(b);
            }
        }
        if (bl.isEmpty()) {
            Blk m = new Blk();
            m.kind = 3; m.text = pg.empty() == null ? "" : pg.empty();
            m.h = ch;
            bl.add(m);
        }
        // pagination : un en-tete ne reste jamais seul en bas de page
        pages = new ArrayList<>();
        List<Pl> cur = new ArrayList<>();
        int y = 0;
        for (int i = 0; i < bl.size(); i++) {
            Blk b = bl.get(i);
            int need = b.h + (b.keep && i + 1 < bl.size() ? bl.get(i + 1).h : 0);
            if (y + need > ch && y > 0) { pages.add(cur); cur = new ArrayList<>(); y = 0; }
            Pl p = new Pl();
            p.b = b; p.y = y;
            cur.add(p);
            y += b.h;
        }
        if (!cur.isEmpty()) pages.add(cur);
    }

    private boolean multiCol() { return pg.widths().length >= 4 && pg.headers().length >= 4; }

    private int colW(int c) {
        int[] w = pg.widths();
        int sum = 0; for (int i = 0; i < 4; i++) sum += w[i];
        return Math.max(20, (cw - ROW_BTN - 4) * w[c] / Math.max(1, sum));
    }

    private int colX(int c) { int x = cx; for (int i = 0; i < c; i++) x += colW(i); return x; }

    private static boolean isWide(Ui.Card k) { return !k.parts().isEmpty(); }

    private Blk tileRow(List<Ui.Card> cards) {
        Blk b = new Blk();
        b.kind = 1; b.cards = cards; b.h = (cardCols() > 0 ? cardH() : TH) + GAP;
        return b;
    }

    // ---------------------------------------------------------------- controles (onglets, filtres, pages)

    private static String shortCoins(double v) {
        if (v >= 1e9) return trim(v / 1e9) + "B";
        if (v >= 1e6) return trim(v / 1e6) + "M";
        if (v >= 1e3) return trim(v / 1e3) + "k";
        return trim(v);
    }

    private static String trim(double v) {
        String s = String.format(Locale.ROOT, "%.1f", v);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    private static double next(double[] steps, double cur) {
        int idx = 0;
        for (int i = 0; i < steps.length; i++) if (Math.abs(steps[i] - cur) < 1e-6) idx = i;
        return steps[(idx + 1) % steps.length];
    }

    private static final int BOT_H = 22;      // barre du bas
    // ---- 1.9.3 : finitions (profondeur, degrades, animations)
    private static final int GLOW = 0x6F86A8;                 // bleu ardoise des halos (sans alpha)
    private static final int GRP = 11;                        // hauteur d'un titre de groupe dans la colonne
    private static final String[][] GROUPS = {{"0", "MARCHÉ"}, {"4", "SUIVI"}, {"7", "RÉGLAGES"}};
    private final Map<String, Double> hoverAnim = new HashMap<>();
    private long frameNs = 0;
    private double frameDt = 0;                               // ms depuis l'image precedente
    private double selY = -1;                                 // position animee du surlignage de l'onglet actif
    private long transNs = 0;                                 // debut de la transition de contenu (changement d'onglet / de page)
    private String transKey = "";
    private long dropNs = 0;                                  // ouverture de la liste deroulante
    private int lastDrop = -1;
    private final List<int[]> groupLabels = new ArrayList<>(); // {indexGroupe, y}
    private static String version = null;

    private static final int R_BOX = 6, R_WIN = 10;   // rayons des coins (tuiles/boutons, fenetre)
    /** Liste deroulante ouverte : 0 min, 1 max, 2 suspects ; -1 aucune. */
    private int openDrop = -1;
    private final int[][] dropBtn = new int[3][];

    /** Libelles des boutons de filtre de la page courante (vide si la page n'a pas de filtre). */
    private List<String> filterLabels() {
        List<String> l = new ArrayList<>();
        String key = pg.filterKey();
        if (key.isEmpty()) return l;
        Config cfg = client.config();
        String word = key.equals("sell") ? "Valeur" : key.equals("alerts") ? "Prix" : "Gain";
        double[] r = Ui.range(cfg, key);
        l.add(numText(0, word, r[0]));
        l.add(numText(1, word, r[1]));
        l.add("Cacher suspects");
        l.add(searchLabel());
        return l;
    }

    private boolean searchFocus;
    /** Champ de saisie min (0) / max (1) en cours d'edition, -1 aucun ; numBuf = texte tape. */
    private int numFocus = -1;
    private String numBuf = "";

    /** Texte d'un champ min/max : "Valeur min  5M", en edition "Valeur min  5m_". 0 = pas de borne. */
    private String numText(int i, String word, double v) {
        String head = word + (i == 0 ? " min  " : " max  ");
        if (numFocus == i) return head + numBuf + ((System.currentTimeMillis() / 500) % 2 == 0 ? "_" : " ");
        return head + (v > 0 ? shortCoins(v) : i == 0 ? "tous" : "aucun");
    }

    /** "5k", "1,2m", "2.5b", "150000", "1 000 000" -> pieces ; vide -> 0 (pas de borne) ; illisible -> -1. */
    static double parseCoins(String t) {
        t = t.trim().toLowerCase(Locale.ROOT).replace(",", ".").replace(" ", "");
        if (t.isEmpty()) return 0;
        double mul = 1;
        char last = t.charAt(t.length() - 1);
        if (last == 'k') mul = 1e3; else if (last == 'm') mul = 1e6; else if (last == 'b') mul = 1e9;
        if (mul > 1) t = t.substring(0, t.length() - 1);
        try { double v = Double.parseDouble(t) * mul; return v >= 0 && !Double.isInfinite(v) ? v : -1; }
        catch (NumberFormatException e) { return -1; }
    }

    /** Frappe dans le champ min/max : chiffres, point/virgule, k m b ; Entree ou clic ailleurs valide. */
    private void typeNum() {
        if (numFocus < 0) return;
        String add = keys.typed();
        int e = keys.edit();
        if (e == 1 && !numBuf.isEmpty()) numBuf = numBuf.substring(0, numBuf.length() - 1);
        for (char ch : add.toCharArray()) if ((Character.isDigit(ch) || ch == '.' || ch == ',' || ch == 'k' || ch == 'm' || ch == 'b') && numBuf.length() < 12) numBuf += ch;
        if (e == 2) commitNum();
    }

    /** Applique la valeur tapee (si elle est lisible) et sauvegarde la config. */
    private void commitNum() {
        int i = numFocus;
        numFocus = -1;
        String key = pg.filterKey();
        if (i < 0 || key.isEmpty()) return;
        double v = parseCoins(numBuf);
        if (v < 0) return;                                   // illisible : on garde l'ancienne valeur
        Config cfg = client.config();
        double[] c = Ui.range(cfg, key);
        if (i == 0) Ui.setRange(cfg, key, v, c[1]); else Ui.setRange(cfg, key, c[0], v);
        changed();
    }

    /** Texte editable d'une valeur : 5000000 -> "5m", 12500 -> "12.5k", 0 -> "". */
    private static String editable(double v) {
        if (v <= 0) return "";
        String[] suf = {"b", "m", "k"};
        double[] mul = {1e9, 1e6, 1e3};
        for (int j = 0; j < 3; j++) if (v >= mul[j]) {
            double q = v / mul[j];
            return (q == Math.rint(q) ? Long.toString((long) q) : Double.toString(Math.round(q * 1000) / 1000.0)) + suf[j];
        }
        return Long.toString((long) v);
    }

    private String searchLabel() {
        String q = client.config().search;
        return searchFocus ? q + "_" : q.isEmpty() ? "Recherche..." : q;
    }

    /** Frappe au clavier (GLFW) dans la barre de recherche : lettres, chiffres, espace, retour arriere ; Entree valide. */
    private void typeSearch() {
        if (!searchFocus) return;
        Config cfg = client.config();
        String add = keys.typed();
        int e = keys.edit();
        String q = cfg.search;
        if (e == 1 && !q.isEmpty()) q = q.substring(0, q.length() - 1);
        if (e == 2) { searchFocus = false; changed(); return; }
        if (!add.isEmpty() || e == 1) { cfg.search = (q + add); if (cfg.search.length() > 30) cfg.search = cfg.search.substring(0, 30); changed(); }
    }

    /** Les boutons de filtre passent sur 2 lignes si l'ecran est etroit. */
    private int computeToolRows() {
        int row = 0, x = 0;
        List<String> labs = filterLabels();
        if (labs.isEmpty()) return 0;
        for (int i = 0; i < labs.size(); i++) {
            int w = btnW(labs.get(i), i == 3);
            if (x > 0 && x + w > cw) { row++; x = 0; }
            x += w + 4;
        }
        return row + 1;
    }

    /** Largeur d'un bouton de filtre : texte + chevron ; recherche : texte + loupe, 90 mini. */
    private int btnW(String lab, boolean search) {
        if (search) return Math.max(tw(lab) + 26, Math.max(90, tw("Recherche...") + 26));
        if (lab.startsWith("Cacher")) return tw(lab) + 24;                   // case a cocher + texte
        return Math.max(tw(lab) + 16, tw(lab.substring(0, lab.indexOf("  ") + 2)) + tw("999.99m_") + 16);   // place pour taper sans que le champ bouge
    }

    private void buildControls() {
        ctls = new ArrayList<>();
        int y = wy + HEAD_H + 4;
        int tabH = Math.max(11, Math.min(18, (wh - HEAD_H - 34 - GROUPS.length * GRP) / Ui.TABS.length - 2)); // petit ecran : onglets plus serres
        groupLabels.clear();
        for (int i = 0; i < Ui.TABS.length; i++) {
            for (int gi = 0; gi < GROUPS.length; gi++) if (Integer.parseInt(GROUPS[gi][0]) == i) { groupLabels.add(new int[]{gi, y}); y += GRP; }
            final String id = Ui.TABS[i][0];
            ctls.add(new Ctl(wx + 8, y, laidSw - 10, tabH, Ui.TABS[i][1], () -> { switchTo(id); sideTarget = 0; }, id.equals(pageId), i));
            y += tabH + 2;
        }
        ctls.add(new Ctl(wx + 5, wy + 5, laidSw - 4, HEAD_H - 5, "", () -> sideTarget = sideTarget > 0.5 ? 0 : 1, false, -3));   // logo : deplier / replier
        int ty0 = wy + HEAD_H + 2;
        Config cfg = client.config();
        String key = pg.filterKey();
        if (!key.isEmpty()) {
            List<String> labs = filterLabels();
            double[] r = Ui.range(cfg, key);
            final String k = key;
            boolean typing = keys.ready();   // sans GLFW (boutons Minecraft) : un clic fait defiler les valeurs, comme avant
            Runnable[] acts = {
                    typing ? () -> { numFocus = 0; searchFocus = false; numBuf = editable(Ui.range(cfg, k)[0]); } : () -> { double[] c = Ui.range(cfg, k); Ui.setRange(cfg, k, next(k.equals("alerts") ? PRICE_STEPS : MIN_STEPS, c[0]), c[1]); changed(); },
                    typing ? () -> { numFocus = 1; searchFocus = false; numBuf = editable(Ui.range(cfg, k)[1]); } : () -> { double[] c = Ui.range(cfg, k); Ui.setRange(cfg, k, c[0], next(k.equals("alerts") ? PRICE_STEPS : MAX_STEPS, c[1])); changed(); },
                    () -> { cfg.hideRisky = !cfg.hideRisky; changed(); },
                    () -> { searchFocus = !searchFocus; numFocus = -1; changed(); }};
            boolean[] sel = {r[0] > 0, r[1] > 0, cfg.hideRisky, searchFocus || !cfg.search.isEmpty()};
            int row = 0, x = cx;
            for (int i = 0; i < labs.size(); i++) {
                boolean search = i == 3;
                int w = btnW(labs.get(i), search);
                if (x > cx && x - cx + w > cw) { row++; x = cx; }
                if (search) w = Math.max(w, cx + cw - x);          // la recherche prend le reste de la ligne
                int by = ty0 + row * 22;
                ctls.add(new Ctl(x, by, w, 18, labs.get(i), acts[i], sel[i], search ? -6 : i == 2 ? -9 : -1));
                if (!search) dropBtn[i] = new int[]{x, by, w, 18};
                x += w + 4;
            }
            if (openDrop >= 0 && dropBtn[openDrop] != null) addDropOptions(cfg, k);
        } else openDrop = -1;
        // barre du bas : vue grille / liste a gauche, pages au centre
        int by = wy + wh - BOT_H - 1;
        boolean sellP = pageId.equals("sell"), list = sellP ? !cfg.sellGrid : cfg.listView;
        if ((sellP || !md()) && pg.sections().stream().anyMatch(s -> !s.cards().isEmpty())) {   // utile seulement s'il y a des tuiles
            ctls.add(new Ctl(cx, by, 22, 18, "Grille", () -> { if (sellP) cfg.sellGrid = true; else cfg.listView = false; changed(); }, !list, -5));
            ctls.add(new Ctl(cx + 22, by, 22, 18, "Liste", () -> { if (sellP) cfg.sellGrid = false; else cfg.listView = true; changed(); }, list, -7));
        }
        int np = Math.max(1, pages.size());
        String lab = "Page " + (pageIdx + 1) + "/" + np;
        int lw = tw(lab) + 18;
        int nx = cx + cw / 2 - (20 + 4 + lw + 4 + 20) / 2;
        ctls.add(new Ctl(nx, by, 20, 18, "<", () -> { if (pageIdx > 0) pageIdx--; }, false, -4));
        pageLabelX = nx + 24;
        pageLabelW = lw;
        pageLabel = lab;
        ctls.add(new Ctl(nx + 24 + lw + 4, by, 20, 18, ">", () -> { if (pageIdx < pages.size() - 1) pageIdx++; }, false, -4));
        // en-tetes de sections repliables de la page courante
        if (!pages.isEmpty() && pageIdx < pages.size()) {
            for (Pl p : pages.get(pageIdx)) {
                if (p.b.kind == 0 && p.b.sec.collapsible()) {
                    final int si = p.b.si;
                    ctls.add(new Ctl(cx, cy + p.y, listW(), 15, (p.b.collapsed ? "[+] " : "[-] ") + p.b.sec.title(), () -> toggle(si), false, -2));
                }
            }
        }
    }

    /** Choix de la liste deroulante ouverte, sous son bouton (clic = applique et ferme). */
    private void addDropOptions(Config cfg, String k) {
        int[] b = dropBtn[openDrop];
        int ow = Math.max(b[2], 64), oy = b[1] + b[3] + 2;
        if (openDrop == 2) {
            String[] o = {"visibles", "cachés"};
            for (int j = 0; j < 2; j++) {
                final boolean hide = j == 1;
                ctls.add(new Ctl(b[0], oy + j * 12, ow, 12, o[j], () -> { cfg.hideRisky = hide; changed(); }, cfg.hideRisky == hide, -8));
            }
            return;
        }
        boolean min = openDrop == 0;
        double[] steps = k.equals("alerts") ? PRICE_STEPS : min ? MIN_STEPS : MAX_STEPS;   // memes paliers que l'ancien clic
        double cur = Ui.range(cfg, k)[min ? 0 : 1];
        for (int j = 0; j < steps.length; j++) {
            final double v = steps[j];
            String l = v == 0 ? (min ? "tous" : "aucun") : shortCoins(v);
            ctls.add(new Ctl(b[0], oy + j * 12, ow, 12, l, () -> {
                double[] c = Ui.range(cfg, k);
                if (min) Ui.setRange(cfg, k, v, c[1]); else Ui.setRange(cfg, k, c[0], v);
                changed();
            }, Math.abs(cur - v) < 1e-6, -8));
        }
    }

    private int pageLabelX, pageLabelW;
    private String pageLabel = "";

    private void changed() {
        layoutDirty = true;
        client.configChanged();
    }

    // ---------------------------------------------------------------- affichage

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        lastMx = mouseX; lastMy = mouseY;
        client.toasts.fontObj = this.font;
        long nowNs = System.nanoTime();
        frameDt = frameNs == 0 ? 0 : Math.min(100, (nowNs - frameNs) / 1e6);
        frameNs = nowNs;
        String tk = pageId + "#" + pageIdx;
        if (!tk.equals(transKey)) { if (!transKey.isEmpty()) transNs = nowNs; transKey = tk; }
        stepSide();
        relayoutIfNeeded();
        if (!keys.ready() && !lastFallbackSig.equals(ctlSig()) || fallbackRebuild) { // mode boutons : on les reconstruit
            fallbackRebuild = false;
            this.rebuildWidgets();
        }
        if (!pageId.equals("hud")) super.extractRenderState(g, mouseX, mouseY, delta); // l'editeur HUD ne dessine ni fond ni flou : on voit le jeu
        if (pageId.equals("hud")) {
            drawHudEditor(g, mouseX, mouseY);
            if (keys.leftClicked()) for (Btn b : pageBtns) if (b.hit(mouseX, mouseY)) { b.act().run(); break; }
            fadeIn(g);
            return;
        }

        // fenetre (en mode secours, les boutons Minecraft restent visibles : on ne dessine pas le fond de la fenetre)
        boolean custom = keys.ready();
        if (custom) {
            drawWindow(g);
        }
        drawHeader(g);
        if (custom) {
            drawSidebar(g, mouseX, mouseY);
            drawToolbar(g, mouseX, mouseY);
        } else {
            textC(g, pageLabel, pageLabelX + pageLabelW / 2, wy + wh - BOT_H + 4, DIM);
        }
        if (detail != null) {
            Ui.Card fresh = findCard(detail);      // le popup suit les changements (nombre de crafts...)
            if (fresh != null) detail = fresh;
            else if (detail.kind().equals("price") && priceVer != client.version()) { detail = client.priceCard(detail.id()); priceVer = client.version(); }
            drawDetail(g);
            int a = keys.arrow();
            if (a < 0 && detailPage > 0) detailPage--;
            if (a > 0) detailPage++;
            if (keys.leftClicked()) {
                boolean used = false;
                for (Btn bt : detailBtns) if (bt.hit(mouseX, mouseY)) { bt.act().run(); used = true; break; }
                if (!used && chartRect != null && mouseX >= chartRect[0] && mouseX < chartRect[0] + chartRect[2] && mouseY >= chartRect[1] && mouseY < chartRect[1] + chartRect[3]) used = true;
                if (!used) detail = null;
            }
            fadeIn(g);
            return;
        }
        typeSearch();
        typeNum();
        hoverRow = null;
        int hmx = openDrop >= 0 ? -9999 : mouseX;   // liste ouverte : pas de survol des tuiles dessous
        // transition de contenu : glisse de 6 px vers le haut + fondu (180 ms) a chaque changement d'onglet ou de page
        double tq = transNs == 0 ? 1 : Math.min(1, (nowNs - transNs) / 1e6 / 180.0);
        double te = 1 - (1 - tq) * (1 - tq) * (1 - tq);
        boolean shifted = tq < 1 && Toasts.pushScale(g, 0, (float) (6 * (1 - te)), 1f);
        Ui.Card hovered = pageId.equals("notifs") ? null : drawContent(g, hmx, mouseY);
        if (pageId.equals("notifs")) drawNotifs(g, mouseX, mouseY);
        if (shifted) Toasts.popScale(g);
        if (tq < 1) {
            try { g.getClass().getMethod("nextStratum").invoke(g); } catch (Throwable ignored) { }
            rect(g, cx - 2, cy - 2, cw + 4, ch + 4, ((int) Math.round(235 * (1 - te))) << 24 | 0x0D0F13);
        }
        hoverCard = hovered;
        hoverOrigin = "";
        if (hovered != null && pageId.equals("pins"))
            for (Ui.Section sc : pg.sections()) for (Ui.Card kk : sc.cards()) if (kk == hovered)
                for (String[] pp : com.skyflip.core.Views.PIN_PAGES) if (pp[1].equals(sc.title())) hoverOrigin = pp[0];
        if (hovered == null && hoverRow != null) drawTooltip(g, hoverRow, mouseX, mouseY);
        if (pageId.equals("alerts")) text(g, fit("x = masquer l'item | flèches : pages | Échap : fermer", cw), cx, wy + wh - BOT_H - 12, DIM);
        if (md() && !pages.isEmpty()) drawPanel(g, mouseX, mouseY);
        if (hovered != null && !md()) drawTooltip(g, hovered, mouseX, mouseY);   // maitre/detail : le panneau montre deja tout
        drawDropdown(g, mouseX, mouseY);
        drawSideLabel(g);

        // entrees (GLFW)
        int a = keys.arrow();
        if (a < 0 && pageIdx > 0) pageIdx--;
        if (a > 0 && pageIdx < pages.size() - 1) pageIdx++;
        if (keys.leftClicked()) onClick(mouseX, mouseY);
        client.toasts.render(g, client.config());
        fadeIn(g);
    }

    /** Fondu depuis le noir quand on entre dans le mod (enchaine avec l'ecran d'accueil). */
    private void fadeIn(GuiGraphicsExtractor g) {
        if (enterColor != 0) { colorFadeIn(g); return; }
        double t = (System.nanoTime() - openedAt) / 1e6 / 380.0;
        if (t >= 1) return;
        try { g.getClass().getMethod("nextStratum").invoke(g); } catch (Throwable ignored) { }
        int al = (int) Math.round(255 * (1 - t) * (1 - t));
        g.fill(0, 0, this.width, this.height, (al << 24));
    }

    /**
     * Fondu adaptatif depuis l'ecran d'accueil : le voile part de la couleur exacte du logo plein ecran (aucune coupure),
     * glisse vers la couleur de fond du mod, puis se dissout en revelant l'interface. Jamais de noir.
     */
    private void colorFadeIn(GuiGraphicsExtractor g) {
        double q = (System.nanoTime() - openedAt) / 1e6 / ENTER_MS;
        if (q >= 1) return;
        double c = q * 1.6 >= 1 ? 1 : (q * 1.6) * (q * 1.6) * (3 - 2 * q * 1.6);   // teinte : logo -> fond du mod sur ~60 % du fondu
        double a = 1 - q * q * (3 - 2 * q);                                      // opacite : 1 -> 0, douce aux deux bouts
        int r = mix(enterColor >> 16 & 0xFF, BG >> 16 & 0xFF, c), gr = mix(enterColor >> 8 & 0xFF, BG >> 8 & 0xFF, c), b = mix(enterColor & 0xFF, BG & 0xFF, c);
        try { g.getClass().getMethod("nextStratum").invoke(g); } catch (Throwable ignored) { }
        g.fill(0, 0, this.width, this.height, ((int) Math.round(255 * a)) << 24 | r << 16 | gr << 8 | b);
    }

    private static int mix(int from, int to, double k) { return (int) Math.round(from + (to - from) * k); }

    /** Identite d'une carte : deux recettes du meme item (ex. Enchanted Coal depuis Coal ou Coal Block) sont deux cartes distinctes. */
    private static String key(Ui.Card k) {
        java.util.Set<String> ing = new java.util.LinkedHashSet<>();
        for (Ui.Part p : k.schema()) ing.add(p.id());
        return k.kind() + "|" + k.id() + "|" + String.join(",", ing);
    }

    private Ui.Card findCard(Ui.Card old) {
        String want = key(old);
        Ui.Card near = null;
        for (Ui.Section sec : pg.sections()) {
            if (pageId.equals("pins")) {
                String o = "";
                for (String[] pp : com.skyflip.core.Views.PIN_PAGES) if (pp[1].equals(sec.title())) o = pp[0];
                if (!o.equals(detailOrigin)) continue;
            }
            for (Ui.Card c : sec.cards()) {
                if (key(c).equals(want)) return c;
                if (near == null && c.id().equals(old.id()) && c.kind().equals(old.kind())) near = c;
            }
        }
        return near;
    }

    private void onClick(int mx, int my) {
        if (secFocus) commitSec();   // clic ailleurs = on valide le temps tape
        if (numFocus >= 0) commitNum();
        if (openDrop >= 0) {         // liste ouverte : un choix l'applique, tout autre clic la ferme
            for (Ctl c : ctls) if (c.tab() == -8 && mx >= c.x() && mx < c.x() + c.w() && my >= c.y() && my < c.y() + c.h()) { c.act().run(); break; }
            openDrop = -1;
            return;
        }
        for (Btn b : pageBtns) if (pageId.equals("notifs") && b.hit(mx, my)) { b.act().run(); return; }
        for (int i = ctls.size() - 1; i >= 0; i--) {
            Ctl c = ctls.get(i);
            if (mx >= c.x() && mx < c.x() + c.w() && my >= c.y() && my < c.y() + c.h()) { c.act().run(); return; }
        }
        if (rowBtnClick(mx, my)) return;
        if (rowOpen(mx, my)) return;
        if (md()) {
            if (panelBtn != null && mx >= panelBtn[0] && mx < panelBtn[0] + panelBtn[2] && my >= panelBtn[1] && my < panelBtn[1] + panelBtn[3] && selCard != null) {
                detail = selCard; detailPage = 0; detailOrigin = "";
                return;
            }
            if (hoverCard != null) { selKey = key(hoverCard); panelNs = System.nanoTime(); return; }
        }
        if (hoverCard != null && !hoverCard.tip().isEmpty()) { detail = hoverCard; detailPage = 0; detailOrigin = hoverOrigin; if (hoverCard.kind().equals("price")) { priceVer = client.version(); client.loadHistory(hoverCard.id()); } }
    }

    /** Clic sur une ligne de Prix : fiche de l'item avec ses courbes. */
    private boolean rowOpen(int mx, int my) {
        if (!multiCol() || pages.isEmpty() || !pageId.equals("alerts")) return false;
        for (Pl p : pages.get(Math.min(pageIdx, pages.size() - 1))) {
            if (p.b.kind != 2 || p.b.row == null || p.b.row.id().isEmpty()) continue;
            int y = cy + p.y;
            if (mx >= cx && mx < cx + cw - ROW_BTN - 4 && my >= y && my < y + p.b.h) {
                detail = client.priceCard(p.b.row.id());
                client.loadHistory(p.b.row.id());
                detailPage = 0;
                priceVer = client.version();
                return true;
            }
        }
        return false;
    }

    /** Bouton x / + au bout des lignes de la page Prix (black list). */
    private boolean rowBtnClick(int mx, int my) {
        if (!multiCol() || pages.isEmpty()) return false;
        for (Pl p : pages.get(Math.min(pageIdx, pages.size() - 1))) {
            if (p.b.kind != 2 || p.b.row == null || p.b.row.id().isEmpty()) continue;
            int y = cy + p.y;
            if (mx >= cx + cw - ROW_BTN - 2 && mx < cx + cw && my >= y && my < y + p.b.h) {
                client.togglePriceBlacklist(p.b.row.id());
                layoutDirty = true;
                return true;
            }
        }
        return false;
    }

    /** Carte de la fiche : un bloc (titre + lignes) place dans une colonne ; les colonnes se suivent de page en page. */
    private record Box(String title, List<Ent> ents, int col, int y, int h) {}

    /** Range les blocs de haut en bas puis colonne par colonne ; un bloc trop haut continue dans la colonne suivante. */
    private List<Box> boxes(List<Ui.Line> src, int colW, int availH, int cols) {
        List<Box> out = new ArrayList<>();
        int col = 0, y = 0;
        for (int i = 0; i < src.size(); ) {
            boolean head = "H".equals(src.get(i).style());
            String title = head ? src.get(i).text() : "Détail";
            int from = head ? i + 1 : i, to = from;
            while (to < src.size() && !"H".equals(src.get(to).style())) to++;
            i = Math.max(to, i + 1);
            List<Ent> left = layoutTip(src.subList(from, to), colW - 16);
            while (!left.isEmpty()) {
                int full = 24;
                for (Ent e : left) full += e.h();
                boolean newPage = (col + 1) % cols == 0;   // on coupe un bloc plutot que de tourner la page avec de la place libre
                if (y > 0 && y + full > availH && (full <= availH && !newPage || availH - y < 70)) { col++; y = 0; }
                int used = 24, n = 0;
                while (n < left.size() && (n == 0 || y + used + left.get(n).h() <= availH)) used += left.get(n++).h();
                boolean cut = n < left.size() && n > 1 && left.get(n - 1).style().equals("ARROW");   // pas de trait dans le vide en bas de carte
                out.add(new Box(title, left.subList(0, cut ? n - 1 : n), col, y, used));
                left = left.subList(n, left.size());
                if (left.isEmpty()) y += used + 5; else { col++; y = 0; title = title.endsWith(" (suite)") ? title : title + " (suite)"; }
            }
        }
        if (col <= 1 && cols == 2 && out.stream().noneMatch(b -> b.title().endsWith(" (suite)"))) {   // tout tient sur une page : on equilibre les deux colonnes
            int total = 0, yy = 0, c = 0;
            for (Box b : out) total += b.h() + 5;
            List<Box> even = new ArrayList<>();
            for (Box b : out) {
                if (c == 0 && yy > 0 && yy + b.h() / 2 > total / 2) { c = 1; yy = 0; }
                even.add(new Box(b.title(), b.ents(), c, yy, b.h()));
                yy += b.h() + 5;
            }
            if (even.stream().allMatch(b -> b.y() + b.h() <= availH)) return even;
        }
        return out;
    }

    /** Une case du schema : icone + quantite, cadre vert = tu l'as, orange = il manque. */
    private void schemaCell(GuiGraphicsExtractor g, int x, int y, String id, String label, int border) {
        frame(g, x, y, 40, 34, border, PANEL2);
        drawIcon(g, "item", id, id, x + 12, y + 3);
        textC(g, fit(compact(label), 38), x + 20, y + 23, border == WARN ? WARN : border == GOOD ? GOOD : TEXT);
    }

    /** Vue detail : fiche complete (schema, valeurs alignees, etapes avec fleches), sur des pages. */
    private void drawDetail(GuiGraphicsExtractor g) {
        Ui.Card k = detail;
        int x = cx, y = wy + HEAD_H + 2, w = cw, h = wy + wh - 6 - y;     // la fiche recouvre aussi la barre de filtres
        roundFrameR(g, x, y, w, h, R_WIN, FRAME, 0xFF0A0B0E);
        fade(g, x + 1, y + 1, w - 2, h - 2, R_WIN - 1, 0x90FFFFFF);
        drawIcon(g, k.kind(), k.id(), k.title(), x + 8, y + 7);
        text(g, fit(k.title(), w - 220), x + 30, y + 11, TEXT);
        if (k.badge() != null && !k.badge().isEmpty()) text(g, k.badge(), x + w - 10 - tw(k.badge()), y + 11, badgeCol(k));
        rect(g, x + 6, y + 26, w - 12, 1, LINE);
        int top = y + 32;
        chartRect = null;
        List<Btn> rangeBtns = new ArrayList<>();
        if (k.kind().equals("price")) {
            int bx0 = x + 10;
            for (int i = 0; i < com.skyflip.core.Curves.NAMES.length; i++) {
                final int ri = i;
                String nm0 = com.skyflip.core.Curves.NAMES[i];
                int bw0 = tw(nm0) + 14;
                rangeBtns.add(new Btn(bx0, top, bw0, 14, nm0, INFO, () -> curveRange = ri));
                bx0 += bw0 + 4;
            }
            String legend = "bleu : achat instantané | vert : vente instantanée";
            if (bx0 + tw(legend) < x + w - 190) text(g, legend, bx0 + 6, top + 3, DIM);
            int chH = Math.max(50, Math.min(130, h / 3)), chW = Math.min(w - 20, 460);
            drawChart(g, x + 10, top + 18, chW, chH, k.id());
            chartRect = new int[]{x + 10, top + 18, chW, chH};
            top += 18 + chH + 6;
        }
        // ---- schema : ingredients -> resultat
        if (!k.schema().isEmpty() && h >= 240) {      // petit ecran : pas de schema, on garde la place pour le texte
            int cells = Math.max(1, (Math.min(w, 340) - 20 - 64) / 44);
            int px = x + 10;
            List<Ui.Part> sp = k.schema();
            for (int i = 0; i < Math.min(cells, sp.size()); i++) {
                Ui.Part pt = sp.get(i);
                schemaCell(g, px, top, pt.id(), pt.label(), pt.have() ? GOOD : WARN);
                px += 44;
            }
            if (sp.size() > cells) { text(g, "+" + (sp.size() - cells), px, top + 12, DIM); px += 22; }
            arrowRight(g, px + 2, top + 17, DIM);
            schemaCell(g, px + 16, top, k.id(), k.badge() == null ? "" : k.badge().replace("+", ""), ACCENT);
            String lg = origin().equals("craft") ? "orange = à fabriquer d'abord" : "orange = il manque";
            if (px + 64 + tw(lg) < x + w - 6) { text(g, "vert = dans tes sacks", px + 64, top + 7, GOOD); text(g, lg, px + 64, top + 19, WARN); }
            top += 42;
        }
        boolean farmItem = origin().equals("farm") && k.kind().equals("item") && !client.isBlacklisted(k.id());
        int footer = farmItem && k.max() > 1 ? 44 : 24;
        List<Ui.Line> src = k.detail().isEmpty() ? k.tip() : k.detail();
        int availH = y + h - footer - top, cols = w >= 440 ? 2 : 1, colW = (w - 16 - (cols - 1) * 6) / cols;
        List<Box> boxes = boxes(src, colW, availH, cols);
        int pagesN = Math.max(1, (boxes.isEmpty() ? 0 : boxes.get(boxes.size() - 1).col()) / cols + 1);
        detailPage = Math.max(0, Math.min(detailPage, pagesN - 1));
        for (Box b : boxes) {
            if (b.col() / cols != detailPage) continue;
            int bx = x + 8 + b.col() % cols * (colW + 6), ly = top + b.y();
            roundFrame(g, bx, ly, colW, b.h(), 0xFF262C37, 0xD812151A);
            text(g, fit(b.title(), colW - 16), bx + 8, ly + 6, INFO);
            ly += 19;
            for (Ent e : b.ents()) { drawEnt(g, e, bx + 8, ly, colW - 16); ly += e.h(); }
        }
        String foot = pagesN > 1 ? "Page " + (detailPage + 1) + "/" + pagesN + " (flèches)" : "", back = (foot.isEmpty() ? "" : " | ") + "clic : retour";
        if (tw(foot + back) < w - 160) foot += back;
        text(g, foot, x + 10, y + h - 14, DIM);
        detailBtns.clear();
        detailBtns.addAll(rangeBtns);
        if (origin().equals("farm") && k.kind().equals("item")) {
            final String id = k.id();
            boolean bl = client.isBlacklisted(id);
            String lab = bl ? "Retirer de la black list" : "Mettre en black list";
            int bw = tw(lab) + 16, bx = x + w - bw - 8, by = y + h - 20;
            detailBtns.add(new Btn(bx, by, bw, 14, lab, WARN, () -> { client.toggleBlacklist(id); detail = null; }));
            long max = k.max();
            if (!bl && max > 1) {
                int cn = 0;
                try { cn = Integer.parseInt(k.sub().replaceAll("\\D", "")); } catch (Exception ignored) { }
                final long curN = Math.max(1, cn);
                int by2 = y + h - 38, bx2 = x + 10;
                text(g, "Crafts :", bx2, by2 + 3, DIM);
                bx2 += tw("Crafts :") + 8;
                List<Btn> row = new ArrayList<>();
                if (curN > 1) row.add(new Btn(0, 0, 0, 14, "-", INFO, () -> client.setFarmCrafts(id, curN - 1)));
                for (long pv : new long[]{1, 5, 10, 15, 30, 50, 100})
                    if (pv < max) row.add(new Btn(0, 0, 0, 14, String.valueOf(pv), INFO, () -> client.setFarmCrafts(id, client.farmCrafts(id) == pv ? 0 : pv)));
                if (curN < max) row.add(new Btn(0, 0, 0, 14, "+", INFO, () -> client.setFarmCrafts(id, curN + 1)));
                row.add(new Btn(0, 0, 0, 14, "Max : " + Ui_fmt(max), GOOD, () -> client.setFarmCrafts(id, Long.MAX_VALUE)));
                int availW = w - 20 - tw("Crafts :") - 8 - 130;       // petit ecran : on retire d'abord les plus gros raccourcis
                while (true) {
                    int sum = 0;
                    for (Btn b0 : row) sum += Math.max(16, tw(b0.label()) + 10) + 3;
                    if (sum <= availW) break;
                    int rm = -1;
                    for (int i = 0; i < row.size(); i++) {
                        String l = row.get(i).label();
                        if (l.matches("\\d+") && Long.parseLong(l) > 1) rm = i;   // dernier raccourci chiffre > 1
                    }
                    if (rm < 0) for (int i = 0; i < row.size(); i++) if (row.get(i).label().equals("+") || row.get(i).label().equals("-")) { rm = i; break; }
                    if (rm < 0) break;
                    row.remove(rm);
                }
                for (Btn b0 : row) {
                    int bw0 = Math.max(16, tw(b0.label()) + 10);
                    detailBtns.add(new Btn(bx2, by2, bw0, 14, b0.label(), b0.color(), b0.act()));
                    bx2 += bw0 + 3;
                }
            }
        }
        // ---- epingler (tous les onglets) + suivi HUD (A farmer seulement) + historique externe (Prix)
        String org = origin();
        if (!org.isEmpty() && !org.equals("sacks") && (k.kind().equals("item") || k.kind().equals("price") || k.kind().equals("plain"))) {
            final String pid = k.id(), po = org;
            boolean pinned = client.isPinned(po, pid);
            String pinLab = pinned ? "Désépingler" : "Épingler";
            int pw0 = tw("Désépingler") + 16, pby = y + 6;
            int pbx = x + w - 10 - (k.badge() == null || k.badge().isEmpty() ? 0 : tw(k.badge()) + 12) - pw0;
            Map<String, Long> goal = new java.util.LinkedHashMap<>();
            if (po.equals("farm")) for (Ui.Part pt : k.parts()) goal.merge(pt.id(), parseQty(pt.label()), Long::sum);
            detailBtns.add(new Btn(pbx, pby, pw0, 14, pinLab, ACCENT, () -> client.togglePin(po, pid, goal)));
        }
        long chosen = client.farmCrafts(k.id());
        long curShown = 0;
        try { curShown = Long.parseLong(k.sub().replaceAll("\\D", "")); } catch (Exception ignored) { }
        for (Btn bt : detailBtns) {
            boolean sel = k.kind().equals("price") ? bt.label().equals(com.skyflip.core.Curves.NAMES[curveRange]) : bt.label().equals(String.valueOf(chosen))
                    || (bt.label().startsWith("Max") && (chosen == Long.MAX_VALUE || (chosen > 0 && chosen >= k.max())))
                    || (chosen > 0 && bt.label().equals(String.valueOf(curShown)));
            frame(g, bt.x(), bt.y(), bt.w(), bt.h(), bt.color(), sel ? ACCENT : 0xFF1A1E26);
            text(g, bt.label(), bt.x() + (bt.w() - tw(bt.label())) / 2, bt.y() + 3, sel ? INK : bt.color());
        }
    }


    // ---------------------------------------------------------------- courbes de prix

    private void drawChart(GuiGraphicsExtractor g, int x, int y, int w, int h, String id) {
        frame(g, x, y, w, h, LINE, 0xFF08090C);
        com.skyflip.core.Curves.Pts p = client.curves.get(id, curveRange);
        long now = System.currentTimeMillis(), win = client.curves.windowMs(curveRange, now), t0 = now - win;
        int lm = 44, px0 = x + lm, pw = w - lm - 8, py0 = y + 8, ph = h - 22;
        double lo = Double.MAX_VALUE, hi = -Double.MAX_VALUE;
        int n = 0;
        for (int i = 0; i < p.size(); i++) {
            if (p.timeMs(i) < t0) continue;
            for (float v : new float[]{p.ask()[i], p.bid()[i]}) if (v > 0) { lo = Math.min(lo, v); hi = Math.max(hi, v); }
            n++;
        }
        if (n < 2) {
            String msg = curveRange == 0
                    ? "Récente = ta session de jeu : les points arrivent toutes les minutes depuis le lancement du jeu."
                    : "Chargement de l'historique... Si rien n'arrive, la source ne répond pas : seules tes mesures s'afficheront.";
            int ly = y + h / 2 - 8;
            for (String l : wrap(msg, w - 20)) { text(g, l, x + 10, ly, DIM); ly += 10; }
            return;
        }
        double pad = (hi - lo) * 0.1;
        if (hi - lo < 1e-9) pad = Math.max(0.1, hi * 0.01);
        lo = Math.max(0, lo - pad); hi += pad;   // un prix n'est jamais negatif
        for (int k = 0; k <= 3; k++) {
            int yy = py0 + (ph - 1) * k / 3;
            rect(g, px0, yy, pw, 1, 0x22FFFFFF);
            text(g, hi < 100_000 ? Fmt.unit(hi - (hi - lo) * k / 3) : Fmt.coins(hi - (hi - lo) * k / 3), x + 3, yy - 3, DIM);
        }
        long winMin = win / 60000;
        String[] left = {"lancement du jeu (-" + (winMin < 120 ? winMin + " min" : winMin / 60 + " h") + ")", "-24 h", "-7 j", "-30 j"};
        text(g, left[curveRange], px0, y + h - 11, DIM);
        text(g, "maintenant", px0 + pw - tw("maintenant"), y + h - 11, DIM);
        long maxGap = client.curves.gapMs(id, curveRange, now);
        for (int s = 0; s < 2; s++) {
            float[] v = s == 0 ? p.ask() : p.bid();
            int color = s == 0 ? INFO : GOOD;
            int prevX = -1, prevY = -1;
            long prevT = 0;
            for (int i = 0; i < p.size(); i++) {
                long tm = p.timeMs(i);
                if (tm < t0 || v[i] <= 0) continue;
                int xx = px0 + (int) ((tm - t0) * (pw - 1) / win);
                int yy = py0 + (int) ((hi - v[i]) / (hi - lo) * (ph - 1));
                if (prevX >= 0 && tm - prevT <= maxGap && xx > prevX) {
                    int ly = prevY;
                    for (int c = prevX + 1; c <= xx; c++) {
                        int cy2 = prevY + (yy - prevY) * (c - prevX) / (xx - prevX);
                        rect(g, c, Math.min(ly, cy2), 1, Math.abs(cy2 - ly) + 1, color);
                        ly = cy2;
                    }
                } else rect(g, xx, yy, 1, 1, color);
                prevX = xx; prevY = yy; prevT = tm;
            }
        }
        // survol : valeur du point le plus proche
        if (lastMx >= px0 && lastMx < px0 + pw && lastMy >= y && lastMy < y + h) {
            long tm = t0 + (long) (lastMx - px0) * win / Math.max(1, pw - 1);
            int best = -1;
            long bd = Long.MAX_VALUE;
            for (int i = 0; i < p.size(); i++) { long d = Math.abs(p.timeMs(i) - tm); if (p.timeMs(i) >= t0 && d < bd) { bd = d; best = i; } }
            if (best >= 0) {
                int xx = px0 + (int) ((p.timeMs(best) - t0) * (pw - 1) / win);
                rect(g, xx, py0, 1, ph, 0x66FFFFFF);
                long ageMin = Math.max(0, (now - p.timeMs(best)) / 60000);
                String lab = (ageMin < 90 ? "il y a " + ageMin + " min" : ageMin < 2880 ? "il y a " + ageMin / 60 + " h" : "il y a " + ageMin / 1440 + " j")
                        + " : achat " + Fmt.unit(p.ask()[best]) + " | vente " + Fmt.unit(p.bid()[best]);
                int lx = Math.min(px0 + pw - tw(lab) - 4, Math.max(px0 + 2, xx - tw(lab) / 2));
                rect(g, lx - 2, y + 2, tw(lab) + 4, 11, 0xE00D0F13);
                text(g, lab, lx, y + 4, TEXT);
            }
        }
    }

    // ---------------------------------------------------------------- pages Notifications et HUD

    private final List<Btn> pageBtns = new ArrayList<>();
    private boolean dragging;
    private int dragDx, dragDy;
    private String backPage = "sell";

    private void checkRow(GuiGraphicsExtractor g, int x, int y, int w, String label, String desc, boolean on, Runnable toggle, int mx, int my) {
        boolean hov = mx >= x && mx < x + w && my >= y && my < y + 22;
        if (hov) rect(g, x, y, w, 22, 0x18FFFFFF);
        frame(g, x + 4, y + 5, 12, 12, on ? GOOD : LINE, 0xFF08090C);
        if (on) check(g, x + 7, y + 7, GOOD);
        text(g, label, x + 24, y + 2, TEXT);
        text(g, fit(desc, w - 30), x + 24, y + 12, DIM);
        pageBtns.add(new Btn(x, y, w, 22, label, GOOD, toggle));
    }

    private static long parseQty(String label) {
        try { return Long.parseLong(label.replaceAll("\\D", "")); } catch (Exception e) { return 0; }
    }

    private void drawNotifs(GuiGraphicsExtractor g, int mx, int my) {
        pageBtns.clear();
        Config c = client.config();
        int x = cx + 4, y = cy, w = Math.min(cw - 8, 420), step = Math.max(22, Math.min(28, (ch - 62) / 6));   // petit ecran : lignes resserrees
        text(g, "Popups à l'écran : coche celles que tu veux.", x, y, DIM);
        y += 16;
        Runnable save = () -> { client.configChanged(); };
        checkRow(g, x, y, w, "Hausse de prix", "Un item de tes sacks a assez monté pour vendre.", c.nRise, () -> { c.nRise = !c.nRise; save.run(); }, mx, my); y += step;
        checkRow(g, x, y, w, "Prix suspect", "Une hausse ressemble à une manipulation.", c.nSuspect, () -> { c.nSuspect = !c.nSuspect; save.run(); }, mx, my); y += step;
        checkRow(g, x, y, w, "Taxe Bazaar", "Quand le mod lit ta taxe dans le menu Elizabeth.", c.nTax, () -> { c.nTax = !c.nTax; save.run(); }, mx, my); y += step;
        checkRow(g, x, y, w, "Sacks lus", "Confirmation à chaque sack ouvert.", c.nSacks, () -> { c.nSacks = !c.nSacks; save.run(); }, mx, my); y += step;
        checkRow(g, x, y, w, "Objectif atteint", "Quand un suivi À farmer (HUD) est complet.", c.nGoal, () -> { c.nGoal = !c.nGoal; save.run(); }, mx, my); y += step;
        checkRow(g, x, y, w, "Son", "Petit bip quand une notification apparaît.", c.nSound, () -> { c.nSound = !c.nSound; save.run(); }, mx, my); y += step + 6;
        int bw = tw("Tester une notification") + 16;
        boolean h1 = mx >= x && mx < x + bw && my >= y && my < y + 16;
        frame(g, x, y, bw, 16, ACCENT, h1 ? TILE_HOVER : PANEL2);
        text(g, "Tester une notification", x + 8, y + 4, ACCENT);
        pageBtns.add(new Btn(x, y, bw, 16, "test", ACCENT, () -> client.toasts.push("\u25B2 HAUSSE  Enchanted Coal  +24%", "1.2k -> 1.5k l'unité, 3 000 en stock\nGain potentiel : 900 000 coins", Toasts.WARN)));
        String where = "Position et taille : onglet HUD.";
        text(g, where, x + bw + 12, y + 4, DIM);
        if (!client.toasts.hudOk) {
            text(g, fit("Le HUD n'a pas pu s'enregistrer : les notifications restent dans le chat.", w), x, y + 24, WARN);
            text(g, fit("Raison : " + client.toasts.hudError, w), x, y + 36, DIM);
        } else {
            // Temps des popups : |1,5| secondes (case modifiable au clavier, Entree ou clic ailleurs pour valider)
            int ty = y + 24;
            text(g, "Temps des popups :", x, ty + 4, DIM);
            int fx = x + tw("Temps des popups :") + 6, fw = 34;
            if (secFocus) {
                String add = keys.typed().replace('.', ',');
                int e = keys.edit();
                if (e == 1 && !secBuf.isEmpty()) secBuf = secBuf.substring(0, secBuf.length() - 1);
                for (char ch : add.toCharArray())
                    if (secBuf.length() < 4 && (Character.isDigit(ch) || ch == ',' && !secBuf.contains(","))) secBuf += ch;
                if (e == 2) commitSec();
            }
            boolean hv = mx >= fx && mx < fx + fw && my >= ty && my < ty + 16;
            frame(g, fx, ty, fw, 16, secFocus ? ACCENT : hv ? TEXT : LINE, 0xFF08090C);
            String val = secFocus ? secBuf + ((System.currentTimeMillis() / 500) % 2 == 0 ? "_" : "") : fmtSec(c.popupSec);
            textC(g, val, fx + fw / 2, ty + 4, TEXT);
            text(g, "secondes", fx + fw + 6, ty + 4, DIM);
            if (secFocus) text(g, fit("0,5 à 30 s | Entrée pour valider", x + w - (fx + fw + tw("secondes") + 16)), fx + fw + 6 + tw("secondes") + 10, ty + 4, DIM);
            pageBtns.add(new Btn(fx, ty, fw, 16, "sec", ACCENT, () -> { secFocus = true; secBuf = fmtSec(c.popupSec); }));
        }
    }

    private boolean secFocus;
    private String secBuf = "";

    private static String fmtSec(double v) {
        return (v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(Math.round(v * 10) / 10.0)).replace('.', ',');
    }

    /** Valide le temps tape : 0,5 a 30 s, arrondi au dixieme ; saisie vide ou invalide = on garde l'ancien. */
    private void commitSec() {
        secFocus = false;
        Double v = parseSec(secBuf);
        if (v != null) { client.config().popupSec = v; client.configChanged(); }
    }

    static Double parseSec(String s) {
        try {
            double v = Double.parseDouble(s.trim().replace(',', '.'));
            if (Double.isNaN(v)) return null;
            return Math.max(0.5, Math.min(30, Math.round(v * 10) / 10.0));
        } catch (NumberFormatException e) { return null; }
    }

    /** Simple cadre sans remplissage (le jeu reste visible derriere). */
    private void outline(GuiGraphicsExtractor g, int x, int y, int w, int h, int c) {
        rect(g, x, y, w, 1, c); rect(g, x, y + h - 1, w, 1, c); rect(g, x, y, 1, h, c); rect(g, x + w - 1, y, 1, h, c);
    }

    private static double stepD(double v, double d, double lo, double hi) { return Math.max(lo, Math.min(hi, Math.round((v + d) * 10) / 10.0)); }

    private void drawHudEditor(GuiGraphicsExtractor g, int mx, int my) {
        pageBtns.clear();
        Config c = client.config();
        int[] b1 = client.toasts.drawSample(g, c, this.width, this.height);
        int[] b2 = client.toasts.drawGoalSample(g, c, this.width, this.height);
        int[][] r = {null, {(int) (c.hudX * this.width), (int) (c.hudY * this.height), b1[0], b1[1]},
                {(int) (c.goalX * this.width), (int) (c.goalY * this.height), b2[0], b2[1]}};
        int over = inBox(r[1], mx, my, 3) ? 1 : inBox(r[2], mx, my, 3) ? 2 : 0;
        for (int i = 1; i <= 2; i++) {
            int[] q = r[i];
            outline(g, q[0] - 2, q[1] - 2, q[2] + 4, q[3] + 4, hudSel == i ? ACCENT : over == i ? TEXT : DIM);
            text(g, i == 1 ? "Notifications" : "Suivi À farmer", q[0], q[1] + q[3] + 4, DIM);
            if (hudSel == i)     // poignees aux 4 coins : on etire la fenetre (et le texte) en tirant un coin
                for (int k = 0; k < 4; k++) rect(g, q[0] + (k % 2 == 0 ? -3 : q[2] - 2), q[1] + (k < 2 ? -3 : q[3] - 2), 5, 5, ACCENT);
        }
        int hy = 4;
        if (hudSel == 0) for (String l : wrap("Clique une fenêtre pour la régler | glisse-la pour la déplacer | tire un coin pour l'agrandir | Échap : fermer", this.width - 8)) { textC(g, l, this.width / 2, hy, DIM); hy += 10; }

        // panneau de reglages accroche a la fenetre selectionnee : opacite du fond
        int[] pr = null;
        if (hudSel != 0) {
            int[] q = r[hudSel];
            boolean goal = hudSel == 2;
            int pw = 150, ph = 28;
            int px = Math.max(2, Math.min(this.width - pw - 2, q[0]));
            int py = q[1] + q[3] + 16;
            if (py + ph > this.height - 2) py = Math.max(2, q[1] - ph - 6);
            pr = new int[]{px, py, pw, ph};
            frame(g, px, py, pw, ph, LINE, 0xF00B0C0F);
            double bg = Toasts.clampA(goal ? c.goalAlpha : c.hudAlpha);
            stepRow(g, px + 6, py + 6, pw - 12, "Fond", Math.round(bg * 100) + " %",
                    () -> { if (goal) c.goalAlpha = stepD(c.goalAlpha, -0.1, 0, 1); else c.hudAlpha = stepD(c.hudAlpha, -0.1, 0, 1); client.configChanged(); },
                    () -> { if (goal) c.goalAlpha = stepD(c.goalAlpha, 0.1, 0, 1); else c.hudAlpha = stepD(c.hudAlpha, 0.1, 0, 1); client.configChanged(); }, mx, my);
        }

        boolean down = keys.leftDown();
        boolean onPanel = pr != null && inBox(pr, mx, my, 0);
        if (down && !dragging && !onPanel) {
            if (over != 0) {
                int[] q = r[over];
                hudSel = over; dragGoal = over == 2; dragging = true;
                double sc = dragGoal ? c.goalScale : c.hudScale;
                // a 5 px d'un coin = etirer depuis ce coin (le coin oppose reste fixe), sinon deplacer
                int cxk = Math.abs(mx - q[0]) <= 5 ? -1 : Math.abs(mx - (q[0] + q[2])) <= 5 ? 1 : 0;
                int cyk = Math.abs(my - q[1]) <= 5 ? -1 : Math.abs(my - (q[1] + q[3])) <= 5 ? 1 : 0;
                if (cxk == 0 || cyk == 0) { cxk = 0; cyk = 0; }
                dragCX = cxk; dragCY = cyk;
                fixX = cxk > 0 ? q[0] : q[0] + q[2];
                fixY = cyk > 0 ? q[1] : q[1] + q[3];
                dragHL = q[3] / sc;
                // ecart entre la souris et le coin attrape (evite un saut au premier mouvement)
                dragDx = cxk == 0 ? mx - q[0] : mx - (cxk > 0 ? q[0] + q[2] : q[0]);
                dragDy = cyk == 0 ? my - q[1] : my - (cyk > 0 ? q[1] + q[3] : q[1]);
            } else hudSel = 0;   // clic dans le vide : on deselectionne
        }
        if (dragging && down) {
            int[] q = r[dragGoal ? 2 : 1];
            if (dragCX == 0) {
                double nx = Math.max(0, Math.min((this.width - q[2]) / (double) this.width, (mx - dragDx) / (double) this.width));
                double ny = Math.max(0, Math.min((this.height - q[3]) / (double) this.height, (my - dragDy) / (double) this.height));
                if (dragGoal) { c.goalX = nx; c.goalY = ny; } else { c.hudX = nx; c.hudY = ny; }
            } else {
                double ns = cornerScale(mx - dragDx - fixX, my - dragDy - fixY, dragCX, dragCY, Toasts.W, dragHL);
                double nx = dragCX > 0 ? fixX : fixX - Toasts.W * ns;
                double ny = dragCY > 0 ? fixY : fixY - dragHL * ns;
                nx = Math.max(0, nx) / this.width; ny = Math.max(0, ny) / this.height;
                if (dragGoal) { c.goalScale = ns; c.goalX = nx; c.goalY = ny; } else { c.hudScale = ns; c.hudX = nx; c.hudY = ny; }
            }
        }
        if (dragging && !down) { dragging = false; client.configChanged(); }   // enregistre automatiquement
    }

    /**
     * Echelle quand on tire un coin : projection de la souris sur la diagonale de la fenetre (ratio garde),
     * donc tirer en biais, a l'horizontale ou a la verticale marche. Bornee a 0,5 - 2,5.
     */
    static double cornerScale(double dx, double dy, int sx, int sy, double w, double h) {
        double s = (dx * sx * w + dy * sy * h) / (w * w + h * h);
        return Math.max(0.5, Math.min(2.5, Math.round(s * 100) / 100.0));
    }

    private static boolean inBox(int[] q, int mx, int my, int m) {
        return mx >= q[0] - m && mx < q[0] + q[2] + m && my >= q[1] - m && my < q[1] + q[3] + m;
    }

    /** Ligne "Label   [-] valeur [+]". */
    private void stepRow(GuiGraphicsExtractor g, int x, int y, int w, String label, String val, Runnable minus, Runnable plus, int mx, int my) {
        text(g, label, x, y + 4, DIM);
        int bx = x + w - 16;
        smallBtn(g, bx, y, 16, "+", INFO, plus, mx, my);
        textC(g, val, bx - 22, y + 4, TEXT);
        smallBtn(g, bx - 60, y, 16, "-", INFO, minus, mx, my);
    }

    private void smallBtn(GuiGraphicsExtractor g, int x, int y, int w, String label, int col, Runnable act, int mx, int my) {
        boolean hv = mx >= x && mx < x + w && my >= y && my < y + 16;
        frame(g, x, y, w, 16, col, hv ? TILE_HOVER : PANEL2);
        textC(g, label, x + w / 2, y + 4, col);
        pageBtns.add(new Btn(x, y, w, 16, label, col, act));
    }

    private static String Ui_fmt(long n) {
        String s = Long.toString(n);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) { if (i > 0 && (s.length() - i) % 3 == 0) sb.append(' '); sb.append(s.charAt(i)); }
        return sb.toString();
    }

    private void drawHeader(GuiGraphicsExtractor g) {
        int titleW = tw(pg.title());
        boolean big = Toasts.pushScale(g, cx + 2, wy + 7, 1.5f);
        if (big) { text(g, pg.title(), 0, 0, TEXT); Toasts.popScale(g); titleW = titleW * 3 / 2; }
        else text(g, pg.title(), cx + 2, wy + 9, TEXT);
        // pastille : nombre d'items affiches
        int n = 0;
        for (Ui.Section sc : pg.sections()) n += sc.cards().size();
        if (n > 0 && !pageId.equals("hud")) {
            String cnt = Integer.toString(n);
            int px = cx + 2 + titleW + 7, pw = tw(cnt) + 10;
            roundBox(g, px, wy + 7, pw, 12, 6, ACCENT);
            textC(g, cnt, px + pw / 2, wy + 9, INK);
        }
        // pastille de fraicheur des prix : point qui pulse
        long age = client.pricesAgeSec();
        String upd = age < 0 ? "chargement des prix..." : "prix il y a " + age + " s";
        int col = age >= 0 && age < 90 ? GOOD : WARN;
        int pw = tw(upd) + 22, px = wx + ww - 8 - pw;
        roundFrameR(g, px, wy + 6, pw, 14, 7, LINE, PANEL2);
        double pulse = 0.5 + 0.5 * Math.sin(System.nanoTime() / 1e9 * 3.2);
        roundBox(g, px + 5, wy + 10, 7, 7, 3, ((int) (0x50 * pulse)) << 24 | (col & 0xFFFFFF));
        rect(g, px + 7, wy + 12, 3, 3, col);
        text(g, upd, px + 15, wy + 9, DIM);
        text(g, fit(pg.summary(), cw - 4), cx + 2, wy + 23, DIM);
    }

    /** Fenetre : ombre, contour de verre, fond noir et fondu ardoise / ivoire. */
    private void drawWindow(GuiGraphicsExtractor g) {
        roundBox(g, wx - 4, wy + 1, ww + 8, wh + 6, R_WIN + 4, 0x2A000000);            // ombre portee douce
        roundBox(g, wx - 2, wy, ww + 4, wh + 4, R_WIN + 2, 0x40000000);
        roundFrameR(g, wx, wy, ww, wh, R_WIN, FRAME, BG);
        fade(g, wx + 1, wy + 1, ww - 2, wh - 2, R_WIN - 1, 0xD0FFFFFF);
        hGrad(g, wx + R_WIN, wy + 1, (ww - 2 * R_WIN) / 2, 1, 0x00FFFFFF, 0x38FFFFFF);  // reflet du verre sur l'arete haute
        hGrad(g, wx + ww / 2, wy + 1, (ww - 2 * R_WIN) / 2, 1, 0x38FFFFFF, 0x00FFFFFF);
    }

    /** Fondu du theme dans un rectangle a coins arrondis (les lignes des coins sont dessinees une par une). */
    private void fade(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int tint) {
        if (w <= 2 * r || h <= 2 * r) return;
        float su = 640f / w, sv = 400f / h;
        for (int i = 0; i < r; i++) {
            int in = inset(r, i);
            if (!SplashScreen.blitFade(g, x + in, y + i, w - 2 * in, 1, in * su, i * sv, Math.round((w - 2 * in) * su), 1, tint)) return;
            SplashScreen.blitFade(g, x + in, y + h - 1 - i, w - 2 * in, 1, in * su, (h - 1 - i) * sv, Math.round((w - 2 * in) * su), 1, tint);
        }
        SplashScreen.blitFade(g, x, y + r, w, h - 2 * r, 0, r * sv, 640, Math.round((h - 2 * r) * sv), tint);
    }

    private void drawSidebar(GuiGraphicsExtractor g, int mx, int my) {
        int sw = laidSw, sx = wx + 5, scw = sw - 4;
        roundFrameR(g, sx, wy + 5, scw, wh - 10, 9, 0xFF2B323E, 0xE0101318);
        // logo en haut de la colonne, centre, proportions du PNG ; clic = deplier / replier
        int lh = 21, lw = Math.round(lh * 1199f / 1155f);
        if (!SplashScreen.blitSmallLogo(g, sx + (scw - lw) / 2, wy + 10, lw, lh)) textC(g, "SWS", sx + scw / 2, wy + 16, ACCENT);
        double e = (sw - SIDE_SHUT) / (double) (SIDE_OPEN - SIDE_SHUT);
        int ta = (int) Math.round(255 * Math.max(0, Math.min(1, e * 2 - 1)));   // les noms s'effacent sur la 1re moitie du repli
        sideHoverLab = null;
        // titres de groupes (depliee) ou petits traits (repliee)
        for (int[] gl : groupLabels) {
            if (ta > 3) text(g, GROUPS[gl[0]][1], wx + 13, gl[1] + 2, (Math.min(ta, 0x90) << 24) | 0x9299A5);
            else rect(g, sx + (scw - 10) / 2, gl[1] + 5, 10, 1, LINE);
        }
        // surlignage de l'onglet actif : glisse d'un onglet a l'autre
        for (Ctl c : ctls) {
            if (c.tab() < 0 || !c.selected()) continue;
            if (selY < 0) selY = c.y();
            selY += (c.y() - selY) * Math.min(1, frameDt / 70);
            int sy = (int) Math.round(selY);   // pastille ivoire
            roundBox(g, c.x(), sy, c.w(), c.h(), c.h() / 2, ACCENT);
        }
        for (Ctl c : ctls) {
            if (c.tab() < 0) continue;
            boolean hov = mx >= c.x() && mx < c.x() + c.w() && my >= c.y() && my < c.y() + c.h();
            double hv = anim("tab" + c.tab(), hov && !c.selected());
            if (hv > 0.01) roundBox(g, c.x(), c.y(), c.w(), c.h(), c.h() / 2, ((int) (0x22 * hv)) << 24 | 0xFFFFFF);
            int iy = c.y() + (c.h() - 16) / 2;
            if (!client.icons().draw(g, tabIcon(Ui.TABS[c.tab()][0]), wx + 11, iy)) rect(g, wx + 15, iy + 4, 8, 8, DIM);   // icones fixes : elles ne bougent pas pendant l'animation
            if (ta > 3) {
                int col = c.selected() ? INK : hv > 0.5 ? TEXT : DIM;
                int tx = c.x() + 23 + (int) Math.round(2 * hv);                                // le nom glisse un peu au survol
                text(g, fit(c.label(), c.w() - 27), tx, c.y() + (c.h() - 8) / 2, (ta << 24) | (col & 0xFFFFFF));
            }
            if (hov && ta <= 3) { sideHoverLab = c.label(); sideHoverY = c.y() + (c.h() - 14) / 2; }
        }
        // pied de colonne : version
        String v = modVersion();
        int fy = wy + wh - 20;
        if (ta > 3) textC(g, "SWS " + v, sx + scw / 2, fy + 1, (Math.min(ta, 0x80) << 24) | 0x9299A5);
        else textC(g, "v", sx + scw / 2, fy + 1, 0x809299A5);
    }

    private static String modVersion() {
        if (version == null) {
            try {
                version = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("skyflip")
                        .map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");
            } catch (Throwable t) { version = ""; }
        }
        return version;
    }

    /** Valeur animee 0..1 (110 ms) attachee a une cle : survols doux. */
    private double anim(String key, boolean on) {
        double v = hoverAnim.getOrDefault(key, 0.0);
        double step = frameDt / 110.0;
        v = on ? Math.min(1, v + step) : Math.max(0, v - step);
        if (v == 0) hoverAnim.remove(key); else hoverAnim.put(key, v);
        return v * v * (3 - 2 * v);
    }

    private static int lerpArgb(int a, int b, double t) {
        int r = 0;
        for (int sh = 0; sh <= 24; sh += 8) {
            int ca = a >>> sh & 0xFF, cb = b >>> sh & 0xFF;
            r |= ((int) Math.round(ca + (cb - ca) * t) & 0xFF) << sh;
        }
        return r;
    }

    /** Degrade vertical en bandes (24 au plus : leger a dessiner). */
    private void vGrad(GuiGraphicsExtractor g, int x, int y, int w, int h, int top, int bot) {
        if (w <= 0 || h <= 0) return;
        int n = Math.min(h, 24);
        for (int i = 0; i < n; i++) {
            int y0 = y + h * i / n, y1 = y + h * (i + 1) / n;
            rect(g, x, y0, w, y1 - y0, lerpArgb(top, bot, n == 1 ? 0 : i / (double) (n - 1)));
        }
    }

    /** Degrade horizontal en bandes (24 au plus). */
    private void hGrad(GuiGraphicsExtractor g, int x, int y, int w, int h, int left, int right) {
        if (w <= 0 || h <= 0) return;
        int n = Math.min(w, 24);
        for (int i = 0; i < n; i++) {
            int x0 = x + w * i / n, x1 = x + w * (i + 1) / n;
            rect(g, x0, y, x1 - x0, h, lerpArgb(left, right, n == 1 ? 0 : i / (double) (n - 1)));
        }
    }

    /**
     * Socle commun des tuiles, cartes et lignes : ombre, halo au survol, leger soulevement, contour qui s'eclaire. Renvoie le y a utiliser pour le contenu (souleve de 1 px au survol).
     */
    private int shell(GuiGraphicsExtractor g, String key, int x, int y, int w, int h, int border, boolean hov) {
        double hv = anim(key, hov);
        int lift = (int) Math.round(hv);
        if (hv > 0.01) roundBox(g, x - 2, y - 2 - lift, w + 4, h + 4, R_BOX + 2, ((int) (0x28 * hv)) << 24 | GLOW);
        roundBox(g, x, y + 1, w, h + 1 - lift, R_BOX, 0x55000000);                      // ombre
        y -= lift;
        roundFrame(g, x, y, w, h, lerpArgb(border, CARD_LINE, hv), lerpArgb(TILE, TILE_HOVER, hv));
        return y;
    }


    /** Colonne repliee : nom de l'onglet survole, dans une bulle a droite de l'icone (dessine apres le contenu). */
    private void drawSideLabel(GuiGraphicsExtractor g) {
        if (sideHoverLab == null) return;
        int x = wx + laidSw + 5, w = tw(sideHoverLab) + 12;
        try { g.getClass().getMethod("nextStratum").invoke(g); } catch (Throwable ignored) { }
        roundBox(g, x, sideHoverY, w, 14, 7, ACCENT);
        text(g, sideHoverLab, x + 6, sideHoverY + 3, INK);
    }

    /** Icone d'onglet : item Minecraft (ou tete SkyBlock du repo NEU si elle est connue). */
    private ItemStack tabIcon(String id) {
        ItemStack c = tabIconCache.get(id);
        if (c != null) return c;
        ItemStack st = switch (id) {
            case "sacks" -> skyHead("bundle", "SACK_OF_SACKS");
            case "notifs" -> skyHead("bell", "ABIPHONE_XII_MEGA", "ABIPHONE_XI_ULTRA", "ABIPHONE_X_PLUS", "ABIPHONE_XIII_PRO", "ABIPHONE_XIV_ENORMOUS");
            default -> client.icons().ofBase(switch (id) {
                case "alerts" -> "gold_ingot";
                case "sell" -> "emerald";            // tete du PNJ du Bazaar : pas de texture fiable disponible
                case "craft" -> "crafting_table";
                case "farm" -> "diamond_pickaxe";
                case "pins" -> "name_tag";
                case "hud" -> "painting";
                case "cmds" -> "command_block";
                default -> "paper";
            });
        };
        if (st != null && !(id.equals("sacks") || id.equals("notifs")) || skyFound) tabIconCache.put(id, st);
        return st;
    }

    private boolean skyFound;

    /** Tete SkyBlock du premier id connu du repo ; sinon l'item vanilla de secours (re-essaye tant que le repo n'est pas charge). */
    private ItemStack skyHead(String fallback, String... ids) {
        skyFound = false;
        for (String sid : ids) {
            String tex = client.skullTexture(sid);
            ItemStack h = tex == null ? null : client.icons().head(tex);
            if (h != null) { skyFound = true; return h; }
        }
        return client.icons().ofBase(fallback);
    }

    /** Rectangle a coins arrondis (rayon R_BOX) avec contour fin. */
    private void roundFrame(GuiGraphicsExtractor g, int x, int y, int w, int h, int border, int bg) {
        roundFrameR(g, x, y, w, h, R_BOX, border, bg);
    }

    private void roundFrameR(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int border, int bg) {
        roundBox(g, x, y, w, h, r, border);
        roundBox(g, x + 1, y + 1, w - 2, h - 2, r - 1, bg);
    }

    /** Forme pleine a coins arrondis (quart de cercle en escalier, rayon r). */
    static int inset(int r, int i) { return r - (int) Math.round(Math.sqrt(r * r - (r - i - 0.5) * (r - i - 0.5))); }

    private void roundBox(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int c) {
        r = Math.max(0, Math.min(r, Math.min(w, h) / 2));
        for (int i = 0; i < r; i++) {
            int in = inset(r, i);
            rect(g, x + in, y + i, w - 2 * in, 1, c);
            rect(g, x + in, y + h - 1 - i, w - 2 * in, 1, c);
        }
        rect(g, x, y + r, w, h - 2 * r, c);
    }

    private void drawToolbar(GuiGraphicsExtractor g, int mx, int my) {
        for (int i = 0; i < ctls.size(); i++) {
            Ctl c = ctls.get(i);
            int t = c.tab();
            if (t != -1 && t != -4 && t != -5 && t != -6 && t != -7 && t != -9) continue;
            if (detail != null) continue;   // fiche ouverte : elle recouvre les barres
            boolean hov = openDrop < 0 && mx >= c.x() && mx < c.x() + c.w() && my >= c.y() && my < c.y() + c.h();
            int x = c.x(), y = c.y(), w = c.w(), h = c.h();
            switch (t) {
                case -1 -> {   // champ de saisie min / max : libelle gris, valeur claire (violette si un filtre est actif)
                    boolean edit = numFocus >= 0 && isNumCtl(c, numFocus);
                    button(g, "b" + i, x, y, w, h, edit ? ACCENT : c.selected() ? CARD_LINE : LINE, hov);
                    int cut = c.label().indexOf("  ");
                    String head = cut > 0 ? c.label().substring(0, cut) : c.label(), val = cut > 0 ? c.label().substring(cut + 2) : "";
                    text(g, head, x + 8, y + 5, DIM);
                    text(g, val, x + 8 + tw(head) + 5, y + 5, edit ? TEXT : c.selected() ? ACCENT : TEXT);
                }
                case -9 -> {   // case a cocher : cacher les prix suspects
                    if (c.selected()) roundBox(g, x, y, w, h, h / 2, ACCENT); else button(g, "chk", x, y, w, h, LINE, hov);   // actif = pilule ivoire
                    textC(g, c.label(), x + w / 2, y + 5, c.selected() ? INK : DIM);
                }
                case -6 -> {   // recherche : texte (ou invite grise) + loupe
                    button(g, "search", x, y, w, h, searchFocus ? ACCENT : LINE, hov);
                    boolean empty = client.config().search.isEmpty() && !searchFocus;
                    roundBox(g, x, y, h, h, h / 2, ACCENT);
                    loupe(g, x + 5, y + 5, INK);
                    text(g, fit(c.label(), w - 30), x + h + 6, y + 5, empty ? DIM : TEXT);
                }
                case -4 -> {   // < >
                    button(g, "nav" + c.label(), x, y, w, h, LINE, hov);
                    textC(g, c.label(), x + w / 2, y + 5, TEXT);
                }
                case -5, -7 -> {   // vue grille / liste (deux boutons accoles)
                    if (t == -5) button(g, "view", x, y, 44, h, LINE, false);
                    if (c.selected()) roundBox(g, x + 1, y + 1, w - 2, h - 2, (h - 2) / 2, ACCENT);
                    int col = c.selected() ? INK : hov ? TEXT : DIM;
                    if (t == -5) { for (int a = 0; a < 3; a++) for (int b = 0; b < 3; b++) rect(g, x + 7 + a * 3, y + 5 + b * 3, 2, 2, col); }
                    else for (int a = 0; a < 3; a++) { rect(g, x + 6, y + 5 + a * 3, 2, 2, col); rect(g, x + 9, y + 5 + a * 3, 8, 2, col); }
                }
                default -> { }
            }
        }
        if (detail != null) return;
        button(g, "page", pageLabelX, wy + wh - BOT_H - 1, pageLabelW, 18, LINE, false);
        textC(g, pageLabel, pageLabelX + pageLabelW / 2, wy + wh - BOT_H + 4, TEXT);
        if (pg.hidden() > 0) {
            String h = pg.hidden() + " caché(s) par ton filtre";
            if (tw(h) > cx + cw - pageLabelX - pageLabelW - 34) h = pg.hidden() + " caché(s)";   // sinon il recouvre la pagination
            text(g, h, cx + cw - 2 - tw(h), wy + wh - BOT_H + 4, WARN);
        }
    }

    /** Le ctl est-il le champ min (0) ou max (1) ? (repere par sa position, enregistree a la construction) */
    private boolean isNumCtl(Ctl c, int i) { return dropBtn[i] != null && dropBtn[i][0] == c.x() && dropBtn[i][1] == c.y(); }

    /** Bouton en pilule, contour qui s'eclaire au survol (anime). */
    private void button(GuiGraphicsExtractor g, String key, int x, int y, int w, int h, int border, boolean hov) {
        double hv = anim(key, hov);
        roundFrameR(g, x, y, w, h, h / 2, lerpArgb(border, CARD_LINE, hv), lerpArgb(PANEL2, TILE_HOVER, hv));
    }

    /** Pastille pleine : texte noir sur la couleur donnee. Renvoie sa largeur. */
    private int pill(GuiGraphicsExtractor g, int right, int y, String s, int col) {
        int w = tw(s) + 10;
        roundBox(g, right - w, y, w, 11, 5, col);
        textC(g, s, right - w / 2, y + 2, INK);
        return w;
    }

    /** Liste deroulante ouverte (dessinee par-dessus le contenu). */
    private void drawDropdown(GuiGraphicsExtractor g, int mx, int my) {
        if (openDrop < 0) { lastDrop = -1; return; }
        int x0 = 0, y0 = 0, w = 0, n = 0;
        for (Ctl c : ctls) if (c.tab() == -8) { if (n == 0) { x0 = c.x(); y0 = c.y(); w = c.w(); } n++; }
        if (n == 0) return;
        if (lastDrop != openDrop) { lastDrop = openDrop; dropNs = System.nanoTime(); }
        double q = Math.min(1, (System.nanoTime() - dropNs) / 1e6 / 130.0);
        double e = 1 - (1 - q) * (1 - q) * (1 - q);
        int fullH = n * 12 + 4, vis = Math.max(6, (int) Math.round(fullH * e));
        try { g.getClass().getMethod("nextStratum").invoke(g); } catch (Throwable ignored) { }
        roundBox(g, x0 - 3, y0, w + 6, vis + 3, R_BOX + 2, 0x55000000);                 // ombre
        roundFrame(g, x0 - 1, y0 - 2, w + 2, vis, CARD_LINE, 0xFA0D0F13);
        for (Ctl c : ctls) {
            if (c.tab() != -8) continue;
            if (c.y() + c.h() > y0 - 2 + vis) continue;                                     // pas encore deroule
            boolean hov = mx >= c.x() && mx < c.x() + c.w() && my >= c.y() && my < c.y() + c.h();
            if (hov) { rect(g, c.x() + 1, c.y(), c.w() - 2, c.h(), TILE_HOVER); rect(g, c.x() + 1, c.y() + 2, 1, c.h() - 4, ACCENT); }
            if (c.selected()) rect(g, c.x() + c.w() - 8, c.y() + 5, 3, 3, ACCENT);
            text(g, c.label(), c.x() + 6, c.y() + 2, c.selected() ? ACCENT : TEXT);
        }
    }

    /** Chevron 7 px (vers le bas, ou vers le haut si la liste est ouverte). */
    private void chevron(GuiGraphicsExtractor g, int cxp, int y, int col, boolean up) {
        for (int i = 0; i < 4; i++) {
            int yy = up ? y + 3 - i : y + i;
            rect(g, cxp - 3 + i, yy, 2, 1, col);
            rect(g, cxp + 2 - i, yy, 2, 1, col);
        }
    }

    /** Loupe 9 px : anneau + manche. */
    private void loupe(GuiGraphicsExtractor g, int x, int y, int col) {
        rect(g, x + 2, y, 3, 1, col); rect(g, x + 2, y + 6, 3, 1, col);
        rect(g, x, y + 2, 1, 3, col); rect(g, x + 6, y + 2, 1, 3, col);
        rect(g, x + 1, y + 1, 1, 1, col); rect(g, x + 5, y + 1, 1, 1, col);
        rect(g, x + 1, y + 5, 1, 1, col); rect(g, x + 5, y + 5, 1, 1, col);
        rect(g, x + 6, y + 6, 2, 2, col); rect(g, x + 8, y + 8, 2, 2, col);
    }

    private Ui.Card drawContent(GuiGraphicsExtractor g, int mx, int my) {
        Ui.Card hovered = null;
        firstOnPage = null;
        if (pages.isEmpty()) return null;
        int cols = Math.max(1, (cw + GAP) / (TW + GAP));
        for (Pl p : pages.get(Math.min(pageIdx, pages.size() - 1))) {
            Blk b = p.b;
            int y = cy + p.y;
            switch (b.kind) {
                case 0 -> {
                    int lw = listW();
                    boolean hov = b.sec.collapsible() && mx >= cx && mx < cx + lw && my >= y && my < y + 15;
                    String t = (b.sec.collapsible() ? (b.collapsed ? "[+] " : "[-] ") : "") + b.sec.title() + "  " + b.sec.size();
                    text(g, fit(t, lw - 10), cx + 2, y + 3, hov ? ACCENT : INFO);
                    hGrad(g, cx, y + 13, lw, 1, 0xFF3A4250, 0x002B323E);
                    if (b.collapsed) text(g, fit("clique pour afficher", lw - tw(t) - 20), cx + 2 + tw(t) + 8, y + 3, DIM);
                    else if (b.sec.subtitle() != null && !b.sec.subtitle().isEmpty()) text(g, fit(b.sec.subtitle(), lw - 4), cx + 2, y + 16, DIM);
                }
                case 1 -> {
                    int cc = cardCols();
                    if (md()) {
                        int kw = listW(), kh = cardH();
                        for (Ui.Card k : b.cards) {
                            if (firstOnPage == null) { firstOnPage = k; selCard = findSel(); }
                            boolean hov = mx >= cx && mx < cx + kw && my >= y && my < y + kh;
                            drawMdRow(g, k, cx, y, kw, kh, hov);
                            if (hov) hovered = k;
                        }
                        break;
                    }
                    if (cc > 0) {
                        int kw = (cw - (cc - 1) * GAP) / cc, kh = cardH();
                        for (int i = 0; i < b.cards.size(); i++) {
                            Ui.Card k = b.cards.get(i);
                            int x = cx + i * (kw + GAP);
                            boolean hov = mx >= x && mx < x + kw && my >= y && my < y + kh;
                            drawListRow(g, k, x, y, kw, kh, hov);
                            if (hov) hovered = k;
                        }
                        break;
                    }
                    int col = 0;
                    for (Ui.Card k : b.cards) {
                        int span = isWide(k) ? Math.min(2, cols) : 1;
                        int x = cx + col * (TW + GAP);
                        int w = span * TW + (span - 1) * GAP;
                        boolean hov = mx >= x && mx < x + w && my >= y && my < y + TH;
                        drawTile(g, k, x, y, w, hov);
                        if (hov) hovered = k;
                        col += span;
                    }
                }
                case 4 -> {
                    for (int c = 0; c < 4; c++) text(g, fit(pg.headers()[c], colW(c) - 8), colX(c) + 4, y + 2, DIM);
                    rect(g, cx, y + 11, cw, 1, LINE);
                }
                case 2 -> {
                    if (multiCol()) {
                        Ui.Row r = b.row;
                        if (!r.id().isEmpty() && mx >= cx && mx < cx + cw - ROW_BTN - 4 && my >= y && my < y + b.h) rect(g, cx, y, cw, b.h - 1, 0x18FFFFFF);
                        int col = tone(r.tone());
                        boolean risky = r.a().startsWith("[!] ");
                        String[] vals = {risky ? r.a().substring(4) : r.a(), r.b(), r.c(), r.d()};
                        for (int c = 0; c < 4; c++) {
                            int ly = y + 2;
                            int off = c == 0 && risky ? tw("! ") : 0;
                            List<String> ls = wrap(vals[c] == null ? "" : vals[c], colW(c) - 8 - off);
                            for (String line : ls) { text(g, line, colX(c) + 4 + off, ly, c == 0 || c == 3 ? col : TEXT); ly += 10; }
                        }
                        if (risky) {
                            text(g, "!", colX(0) + 4, y + 2, BAD);
                            if (mx >= cx && mx < cx + cw && my >= y && my < y + b.h && r.hint() != null && !r.hint().isEmpty()) {
                                List<Ui.Line> hl = new ArrayList<>();
                                hl.add(Ui.Line.of(r.hint(), Ui.Tone.WARN));
                                hoverRow = new Ui.Card("plain", "", "! Prix suspect", "", "", Ui.Tone.WARN, false, 0, hl, List.of());
                            }
                        }
                        if (!r.id().isEmpty()) {
                            boolean isBl = b.sec != null && b.sec.title().startsWith("Black list");
                            int bx = cx + cw - ROW_BTN - 2, by = y + 1;
                            boolean hb = mx >= bx && mx < bx + ROW_BTN + 2 && my >= y && my < y + b.h;
                            frame(g, bx, by, ROW_BTN, ROW_BTN, isBl ? GOOD : BAD, hb ? 0xFF2F3744 : 0xFF1A1E26);
                            textC(g, isBl ? "+" : "x", bx + ROW_BTN / 2, by + 2, isBl ? GOOD : BAD);
                            if (hb) {
                                List<Ui.Line> hl = new ArrayList<>();
                                hl.add(Ui.Line.of(isBl ? "Remettre cet item dans la page Prix" : "Masquer cet item de la page Prix (black list). Clique + dans la section Black list pour le remettre.", Ui.Tone.INFO));
                                hoverRow = new Ui.Card("plain", "", isBl ? "Remettre" : "Masquer", "", "", Ui.Tone.INFO, false, 0, hl, List.of());
                            }
                        }
                        rect(g, cx, y + b.h - 2, cw, 1, 0x22FFFFFF);
                    } else {
                    int w0 = pg.widths().length > 0 ? pg.widths()[0] : 30;
                    int colA = cw * w0 / 100;
                    text(g, fit(b.row.a(), colA - 6), cx + 4, y + 1, tone(b.row.tone()));
                    int ly = y + 1;
                    for (String line : wrap(b.row.b(), cw - colA - 12)) { text(g, line, cx + colA, ly, TEXT); ly += 10; }
                    }
                }
                default -> {
                    int ly = y + 14;
                    for (String line : wrap(b.text, cw - 24)) { text(g, line, cx + 10, ly, DIM); ly += 11; }
                    if (pg.hidden() > 0) text(g, pg.hidden() + " tuile(s) cachée(s) par ton filtre de prix : change-le en haut.", cx + 10, ly + 6, WARN);
                }
            }
        }
        return hovered;
    }

    private static final java.util.Set<String> GENERIC = java.util.Set.of("paper", "player_head", "enchanted_book", "potion",
            "splash_potion", "filled_map", "barrier", "air", "written_book", "name_tag", "firework_star");

    private ItemStack stackFor(String kind, String id) {
        if (kind.equals("sack")) {
            String sid = client.sackItem(id);
            ItemStack bag = sid == null ? null : client.skullTexture(sid) != null || client.useModels() ? stackFor("item", sid) : null;
            if (bag != null) return bag;
        }
        if (kind.equals("sack")) return client.icons().ofBase(com.skyflip.core.Icons.sack(id));
        if (kind.equals("plain")) return client.icons().ofBase("barrier");
        ItemStack real = client.harvested(id);
        if (real != null) return real;
        String tex = client.skullTexture(id);
        if (tex != null) {
            ItemStack head = client.icons().head(tex);
            if (head != null) return head;
        }
        com.skyflip.core.Icons.Spec sp = client.iconSpec(id);
        if (!client.useModels() && GENERIC.contains(sp.base())) return null; // evite les "pages blanches" : tuile coloree a la place
        if (client.useModels() && "paper".equals(sp.base()) && sp.model().isEmpty()) return null;   // pas de modele connu : tuile coloree
        return client.icons().stack(sp, client.useModels());
    }

    private void drawIcon(GuiGraphicsExtractor g, String kind, String id, String title, int x, int y) {
        ItemStack st = stackFor(kind, id);
        if (client.icons().draw(g, st, x, y)) return;
        int col = client.rarityArgb(id);
        rect(g, x, y, 16, 16, col != 0 ? col : 0xFF3A4250);
        String ini = title == null || title.isEmpty() ? "?" : title.substring(0, Math.min(2, title.length())).toUpperCase(Locale.ROOT);
        textC(g, ini, x + 8, y + 4, 0xFF08090C);
    }

    private void drawTile(GuiGraphicsExtractor g, Ui.Card k, int x, int y, int w, boolean hov) {
        int rar = k.kind().equals("item") ? client.rarityArgb(k.id()) : 0;
        int border = rar != 0 ? (rar & 0x00FFFFFF) | 0xAA000000 : LINE;
        y = shell(g, "t" + k.kind() + k.id(), x, y, w, TH, border, hov);
        rect(g, x + 3, y + 1, w - 6, 2, tone(k.tone()));
        if (k.warn()) {
            rect(g, x + w - 11, y + 5, 9, 9, WARN);
            textC(g, "!", x + w - 7, y + 6, INK);
        }
        if (isWide(k)) {
            drawIcon(g, k.kind(), k.id(), k.title(), x + 5, y + 6);
            text(g, fit(k.title(), w - 52), x + 26, y + 6, TEXT);
            text(g, fit(k.badge(), w - 52), x + 26, y + 17, tone(k.tone()));
            int px = x + 5;
            int shown = 0;
            for (Ui.Part p : k.parts()) {
                if (px + 16 > x + w - 4) break;
                drawIcon(g, "item", p.id(), p.label(), px, y + 33);
                if (!p.have()) {
                    rect(g, px, y + 33, 16, 16, 0xB0000000);
                    rect(g, px, y + 33, 16, 1, BAD); rect(g, px, y + 48, 16, 1, BAD);
                    rect(g, px, y + 33, 1, 16, BAD); rect(g, px + 15, y + 33, 1, 16, BAD);
                }
                px += 19;
                shown++;
            }
            if (shown < k.parts().size()) text(g, "+" + (k.parts().size() - shown), px, y + 38, DIM);
            else if (!pg.id().equals("farm") && k.sub() != null && !k.sub().isEmpty()) {
                String s = fit(k.sub(), x + w - 4 - px);
                if (!s.isEmpty() && px + tw(s) < x + w - 3) text(g, s, x + w - 4 - tw(s), y + 38, DIM);
            }
            return;
        }
        drawIcon(g, k.kind(), k.id(), k.title(), x + (w - 16) / 2, y + 5);
        textC(g, fit(tw(k.title()) > w - 4 ? k.title().replace("Enchanted ", "Ench. ") : k.title(), w - 4), x + w / 2, y + 23, TEXT);
        textC(g, fit(k.badge(), w - 4), x + w / 2, y + 33, tone(k.tone()));
        textC(g, fit(k.sub(), w - 4), x + w / 2, y + 43, DIM);
    }

    /**
     * Carte Crafts (2 colonnes, large) ou A farmer (3 colonnes, haute) : coins arrondis, contour violet,
     * icone dans un carre a gauche, puis titre / gain / ingredients. Memes donnees et memes couleurs de sens que les tuiles.
     */
    // ================================================================ Crafts / A farmer : liste + panneau

    private Ui.Card firstOnPage, selCard;
    private String selKey;
    private int[] panelBtn;
    private long panelNs;

    private boolean isSel(Ui.Card k) {
        return k == selCard;
    }

    /** Ligne de la liste (Crafts / A farmer) : icone, nom, gain ; selection = carte ivoire. */
    private void drawMdRow(GuiGraphicsExtractor g, Ui.Card k, int x, int y, int w, int h, boolean hov) {
        boolean sel = isSel(k);
        y = shell(g, "m" + key(k), x, y, w, h, sel ? ACCENT : LINE, hov);
        if (sel) roundBox(g, x, y, w, h, R_BOX, ACCENT);                       // choisi = carte ivoire, texte noir
        int main = sel ? INK : TEXT, soft = sel ? 0xFF565B64 : DIM;
        drawIcon(g, k.kind(), k.id(), k.title(), x + 7, y + (h - 16) / 2);
        String badge = k.badge() == null ? "" : k.badge();
        int right = x + w - 8, tx = x + 29;
        text(g, badge, right - tw(badge), y + 5, sel ? k.tone() == Ui.Tone.GOOD && !pageId.equals("sell") ? 0xFF1F6B42 : INK : badgeCol(k));
        int nr = right - tw(badge) - 6;
        if (k.warn()) { roundBox(g, nr - 8, y + 4, 9, 9, 4, WARN); textC(g, "!", nr - 3, y + 5, INK); nr -= 12; }
        text(g, fit(k.title(), nr - tx), tx, y + 5, main);
        if (k.parts().isEmpty() && pageId.equals("farm")) text(g, "masqué (black list)", tx, y + 16, soft);
        else if (pageId.equals("farm")) {
            int[] st = farmStatus(k);
            boolean ok = st[1] >= st[0];
            int pw = pill(g, right, y + 15, ok ? "Prêt" : "manque " + (st[0] - st[1]), ok ? GOOD : WARN);
            String n = st[1] + "/" + st[0];
            text(g, tw(n + " ingrédients") <= right - pw - 4 - tx ? n + " ingrédients" : n, tx, y + 16, soft);
        } else if (pageId.equals("sell")) {
            String adv = tipVal(k, "Conseil");
            if (adv.isEmpty()) adv = tipVal(k, "Vente");
            int pw = adv.isEmpty() ? 0 : pill(g, right, y + 15, w >= 175 ? adv : adv.equals("INSTA-SELL") ? "INSTA" : adv.equals("SELL ORDER") ? "ORDRE" : adv, adv.equals("INSTA-SELL") ? sel ? GOOD : ACCENT : adv.equals("SELL ORDER") ? INFO : CARD_LINE);
            text(g, fit("x" + tipVal(k, "Quantité").replaceAll("\\(.*\\) ", ""), right - pw - 4 - tx), tx, y + 16, soft);
        } else {
            String n = craftCount(k);
            String st = tipVal(k, "Étapes"), all = n + "  " + (k.sub() == null ? "" : k.sub());
            int pw = st.isEmpty() ? 0 : pill(g, right, y + 15, st + " étapes", INFO);
            text(g, tw(all) <= right - pw - 4 - tx ? all : n, tx, y + 16, soft);
        }
    }

    /** Vert = gain ; un montant de vente reste clair. */
    private int badgeCol(Ui.Card k) { return origin().equals("sell") || k.tone() == Ui.Tone.INFO ? TEXT : tone(k.tone()); }

    /** Valeur d'une ligne du survol, "" si absente. */
    private static String tipVal(Ui.Card k, String label) {
        for (String[] e : kvs(k.tip())) if (e[0].equals(label)) return e[1];
        return "";
    }

    /** {nombre de ressources, nombre deja completes} d'un objectif a farmer. */
    private int[] farmStatus(Ui.Card k) {
        Map<String, long[]> res = farmRes(k);
        int ok = 0;
        for (long[] hm : res.values()) if (hm[1] == 0) ok++;
        return new int[]{res.size(), ok};
    }

    /** Ressources d'un objectif : id -> {utilise pour ces crafts, manquant, total dans les sacks}. */
    private static Map<String, long[]> farmRes(Ui.Card k) {
        Map<String, long[]> res = new java.util.LinkedHashMap<>();
        for (Ui.Part p : k.parts()) res.computeIfAbsent(p.id(), z -> new long[]{0, 0, p.stock()})[p.have() ? 0 : 1] += digits(p.label());
        return res;
    }

    /** "x 12" : nombre de crafts lu dans la ligne "Craft"/"Forge" du survol. */
    private static String craftCount(Ui.Card k) {
        for (String[] kv : kvs(k.tip())) if (kv[0].equals("Craft") || kv[0].equals("Forge")) { int end = kv[1].indexOf(" ("); return "x" + (end < 0 ? kv[1] : kv[1].substring(0, end)); }   // "1 200 (1 200 Item)" -> x1 200
        return "";
    }

    /** Lignes "libelle / valeur" (style KV) d'une liste. */
    private static List<String[]> kvs(List<Ui.Line> lines) {
        List<String[]> out = new ArrayList<>();
        for (Ui.Line l : lines) if ("KV".equals(l.style())) { int t = l.text().indexOf('\t'); if (t > 0) out.add(new String[]{l.text().substring(0, t), l.text().substring(t + 1), l.tone().name()}); }
        return out;
    }

    private Ui.Card findSel() {
        if (selKey != null) for (Ui.Section sc : pg.sections()) for (Ui.Card k : sc.cards()) if (selKey.equals(key(k))) return k;
        return firstOnPage;
    }

    /** Panneau de droite : fiche de l'item choisi. Apparait en glissant (140 ms) a chaque nouvelle selection. */
    private void drawPanel(GuiGraphicsExtractor g, int mx, int my) {
        panelBtn = null;
        selCard = findSel();
        int px = cx + listW() + 8, pw = cx + cw - px, py = cy, ph = ch;
        if (selCard == null || pw < 120 || ph < 120) return;
        Ui.Card k = selCard;
        double q = panelNs == 0 ? 1 : Math.min(1, (System.nanoTime() - panelNs) / 1e6 / 140.0);
        double e = 1 - (1 - q) * (1 - q) * (1 - q);
        boolean slid = q < 1 && Toasts.pushScale(g, (float) (8 * (1 - e)), 0, 1f);
        // coque : ombre, contour, fond en degrade, lueur en haut
        roundFrameR(g, px, py, pw, ph, R_WIN, 0xFF3A4250, 0xF008090C);
        fade(g, px + 1, py + 1, pw - 2, ph - 2, R_WIN - 1, 0x70FFFFFF);
        hGrad(g, px + R_WIN, py + 1, pw - 2 * R_WIN, 1, 0x00FFFFFF, 0x26FFFFFF);
        // petite hauteur (grande echelle d'interface) : en-tete et bouton resserres, la place va aux ingredients
        boolean small = ph < PANEL_SMALL;
        // heros : piedestal lumineux + icone x2, nom, gain
        int hx = px + 8, hy = py + 7;
        int tx = hx + (small ? 24 : 44), tr = px + pw - 8;
        String badge = k.badge() == null ? "" : k.badge();
        if (small) {
            roundFrameR(g, hx - 2, py + 4, 20, 20, 4, CARD_LINE, 0xFF1A1E26);
            drawIcon(g, k.kind(), k.id(), k.title(), hx, py + 6);
            text(g, fit(k.title(), tr - tx), tx, py + 5, TEXT);
            text(g, badge, tx, py + 15, badgeCol(k));
            if (k.warn()) text(g, fit("! prix suspect", tr - tx - tw(badge) - 6), tx + tw(badge) + 6, py + 15, WARN);
        } else {
        roundFrameR(g, hx + 1, hy + 1, 34, 34, 10, CARD_LINE, 0xFF1A1E26);
        if (Toasts.pushScale(g, hx + 4, hy + 4, 1.5f)) { drawIcon(g, k.kind(), k.id(), k.title(), 0, 0); Toasts.popScale(g); }
        else drawIcon(g, k.kind(), k.id(), k.title(), hx + 10, hy + 10);
        text(g, fit(k.title(), tr - tx), tx, hy + 3, TEXT);
        if (Toasts.pushScale(g, tx, hy + 15, 1.5f)) { text(g, fit(badge, (int) ((tr - tx) / 1.5)), 0, 0, badgeCol(k)); Toasts.popScale(g); }
        else text(g, badge, tx, hy + 17, badgeCol(k));
        if (k.warn()) text(g, "! prix suspect", tx, hy + 30, WARN);
        }
        int dy = py + (small ? 27 : 50), gap = small ? 4 : 6;
        hGrad(g, px + 8, dy, pw - 16, 1, 0xFF3A4250, 0x002B323E);
        // bouton bas : fiche complete
        int bh = small ? 14 : 18, by = py + ph - bh - (small ? 4 : 7), bx = px + 8, bw = pw - 16;
        boolean bhov = mx >= bx && mx < bx + bw && my >= by && my < by + bh && openDrop < 0;
        roundBox(g, bx, by, bw, bh, bh / 2, bhov ? 0xFFFFFFFF : ACCENT);
        textC(g, "Voir tout le détail  >", bx + bw / 2, by + (bh - 8) / 2, INK);
        panelBtn = new int[]{bx, by, bw, bh};
        if (pageId.equals("farm")) farmPanel(g, k, px, dy + gap, pw, by - gap - (dy + gap), small);
        else if (pageId.equals("sell")) sellPanel(g, k, px, dy + gap, pw, by - gap - (dy + gap), small);
        else craftPanel(g, k, px, dy + gap, pw, by - gap - (dy + gap), small);
        if (slid) Toasts.popScale(g);
    }

    /** Vendre : quoi faire, en une phrase, puis les deux facons de vendre cote a cote et le craft plus rentable s'il y en a un. */
    private void sellPanel(GuiGraphicsExtractor g, Ui.Card k, int px, int y, int pw, int h, boolean small) {
        int x = px + 8, w = pw - 16, end = y + h;
        String adv = tipVal(k, "Conseil");
        boolean inst = adv.equals("INSTA-SELL");
        String todo = inst ? "Au Bazaar : vends tout de suite (Sell Instantly)."
                : adv.equals("SELL ORDER") ? "Au Bazaar : crée un ordre de vente (Create Sell Offer)."
                : tipVal(k, "Vente").equals("BIN") ? "À l'Auction House : mets-le en vente en BIN."
                : tipVal(k, "Vente").isEmpty() ? "Aucun prix connu : le mod ne conseille rien." : "Au Bazaar : crée un ordre de vente (aucun acheteur immédiat).";
        for (String l : wrap(todo, w - 4)) { text(g, l, x + 2, y, TEXT); y += 10; }
        y += 4;
        int half = (w - 6) / 2;
        if (!adv.isEmpty()) {
            String[][] o = {{"Insta-sell", tipVal(k, "Insta-sell")}, {"Par ordre", tipVal(k, "Sell order").replaceAll(" \\(.*", "")}};
            for (int i = 0; i < 2; i++) {
                boolean best = inst == (i == 0);
                int bx = x + i * (half + 6);
                roundFrameR(g, bx, y, half, 28, R_BOX, best ? ACCENT : 0xFF262C37, best ? 0xFF1E232C : 0xFF121419);
                text(g, fit(o[i][0], half - 12 - (best ? 12 : 0)), bx + 6, y + 5, DIM);
                if (best) check(g, bx + half - 13, y + 6, GOOD);
                text(g, fitCoins(o[i][1], half - 12), bx + 6, y + 16, best ? GOOD : TEXT);
            }
            y += 34;
        }
        for (String[] e : kvs(k.tip())) {
            if (e[0].equals("Conseil") || e[0].equals("Insta-sell") || e[0].equals("Sell order") || e[0].equals("Vente") || y + 10 > end) continue;
            String v = fitCoins(e[1], w * 3 / 5);
            text(g, fit(e[0], w - tw(v) - 10), x + 2, y, DIM);
            text(g, v, x + w - 2 - tw(v), y, toneOf(e[2]));
            y += 13;
        }
        for (Ui.Line l : k.tip()) if (!l.icon().isEmpty() && l.style().isEmpty() && y + 24 <= end) {   // "Mieux : forger ..."
            y += 2;
            roundFrameR(g, x, y, w, 22, R_BOX, 0xFF3A5A49, 0xFF121A17);
            drawIcon(g, "item", l.icon(), client.itemName(l.icon()), x + 5, y + 3);
            text(g, fit(l.text(), w - 32), x + 26, y + 7, GOOD);
            y += 26;
        }
    }

    /** Petite coche 7 px. */
    private void check(GuiGraphicsExtractor g, int x, int y, int col) {
        int[] dy = {3, 4, 5, 4, 3, 2, 1};
        for (int i = 0; i < 7; i++) rect(g, x + i, y + dy[i], 1, 2, col);
    }

    private static final int PANEL_SMALL = 230;   // hauteur du panneau sous laquelle il passe en version resserree

    /** Petite tuile chiffre : libelle gris, valeur claire (ou couleur de sens), coins arrondis. */
    private void statTile(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, String value, int col) {
        roundFrame(g, x, y, w, h, 0xFF262C37, 0xD815181E);
        text(g, fit(label, w - 12), x + 6, y + 4, DIM);
        text(g, fitCoins(value, w - 12), x + 6, y + 14, col);
    }

    /** Montant trop large : on retire le pourcentage, puis "coins", puis on abrege (134.1M) : jamais de chiffres coupes. */
    private String fitCoins(String s, int px) {
        if (tw(s) > px && s.contains(" coins")) { s = s.replaceAll(" \\(.*", ""); if (tw(s) > px) s = s.replace(" coins", ""); }
        if (tw(s) > px && s.matches("[+-]?[\\d  ]+")) s = (s.startsWith("-") ? "-" : s.startsWith("+") ? "+" : "") + shortCoins(digits(s));
        return fit(s, px);
    }

    private int toneOf(String name) {
        try { return tone(Ui.Tone.valueOf(name)); } catch (Exception ex) { return TEXT; }
    }

    /**
     * Crafts, "atelier" : les ingredients en colonne a gauche (case + nom + quantite), relies par des traits a un bus
     * qui converge vers la case du resultat a droite. Dessous, les chiffres cles en tuiles.
     */
    private void craftPanel(GuiGraphicsExtractor g, Ui.Card k, int px, int y, int pw, int h, boolean small) {
        List<String[]> kv = kvs(k.tip());
        kv.removeIf(e -> e[0].equals("Craft") || e[0].equals("Forge"));   // deja sous le resultat
        if (small) kv.removeIf(e -> !e[0].equals("Gain net") && !e[0].equals("Vente estimée"));   // le nombre de crafts est deja sous le resultat
        if (small) for (String[] e : kv) if (e[0].equals("Vente estimée")) e[0] = "Vente";
        int statRows = Math.min(2, (kv.size() + 1) / 2), statH = statRows * 30;
        int areaH = h - statH - 4;
        if (!small) text(g, "RECETTE", px + 10, y, 0xFF9299A5);
        List<Ui.Part> ing = k.schema();
        int rowH = small ? 20 : 24, top = small ? y : y + 12, maxRows = Math.max(1, (areaH - (small ? -4 : 14)) / rowH);
        int n = Math.min(ing.size(), maxRows);
        int busX = px + pw - 52, resX = px + pw - 38;
        if (n > 0) {
            int firstC = top + 10, lastC = top + (n - 1) * rowH + 10;
            for (int i = 0; i < n; i++) {
                Ui.Part p = ing.get(i);
                int ry = top + i * rowH, sx = px + 10;
                if (i == n - 1 && ing.size() > n) { text(g, "+ " + (ing.size() - i) + " ingrédients (fiche complète)", sx, ry + 6, DIM); lastC = ry - rowH + 10; break; }
                roundFrameR(g, sx, ry, 20, 20, 6, 0xFF2B323E, 0xFF1A1E26);
                drawIcon(g, "item", p.id(), client.itemName(p.id()), sx + 2, ry + 2);
                int nx = sx + 25, nr = busX - 14;
                text(g, fit(client.itemName(p.id()), nr - nx), nx, ry + 2, TEXT);
                text(g, fit("x" + p.label() + (p.have() ? "" : " : à fabriquer"), nr - nx), nx, ry + 12, p.have() ? GOOD : WARN);
                // trait : du nom vers le bus (pointe lumineuse au depart)
                int cyy = ry + 10;
                hGrad(g, nr, cyy, busX - nr, 1, 0x002B323E, 0xFF6B7484);
                rect(g, busX - 1, cyy - 1, 2, 2, ACCENT);
            }
            int midY = (firstC + lastC) / 2;
            if (small) midY = Math.max(midY, top + 18);   // la case resultat ne remonte pas sur l'en-tete
            int busEnd = Math.max(lastC, midY);
            if (busEnd > firstC) vGrad(g, busX, firstC, 1, busEnd - firstC + 1, 0xFF6B7484, 0xFF6B7484);
            hGrad(g, busX, midY, resX - busX, 1, 0xFF6B7484, ACCENT);
            // case resultat : contour ivoire
            roundFrameR(g, resX, midY - 14, 28, 28, 8, ACCENT, 0xFF272E3A);
            drawIcon(g, k.kind(), k.id(), k.title(), resX + 6, midY - 8);
            String cnt = craftCount(k);
            if (!cnt.isEmpty()) textC(g, cnt, resX + 14, midY + 17, DIM);
        } else text(g, "Recette indisponible : ouvre la fiche complète.", px + 10, top + 4, DIM);
        // chiffres cles
        int sy = y + h - statH, tw2 = (pw - 22) / 2;
        for (int i = 0; i < Math.min(4, kv.size()); i++) {
            String[] e = kv.get(i);
            statTile(g, px + 8 + (i % 2) * (tw2 + 6), sy + (i / 2) * 30, tw2, 26, e[0], e[1], toneOf(e[2]));
        }
    }

    /**
     * A farmer, "fiche de collecte" : trois compteurs (ressources, pretes, a recuperer), puis un tableau
     * ressource / il faut / tu as / reste (OK en vert quand c'est complet), puis les infos utiles.
     */
    private void farmPanel(GuiGraphicsExtractor g, Ui.Card k, int px, int y, int pw, int h, boolean small) {
        Map<String, long[]> res = farmRes(k);
        if (res.isEmpty()) { int ly = y + 4; for (String l : wrap("Item masqué : ouvre le plan pour le retirer de la black list.", pw - 20)) { text(g, l, px + 10, ly, DIM); ly += 10; } return; }
        int[] st = farmStatus(k);
        int tw3 = (pw - 16 - 8) / 3;
        if (!small) {   // sinon : deja ecrit sur la ligne de la liste
        statTile(g, px + 8, y, tw3, 26, "Ressources", Integer.toString(st[0]), TEXT);
        statTile(g, px + 12 + tw3, y, tw3, 26, "Prêtes", Integer.toString(st[1]), st[1] > 0 ? GOOD : TEXT);
        statTile(g, px + 16 + 2 * tw3, y, tw3, 26, "À récupérer", Integer.toString(st[0] - st[1]), st[0] > st[1] ? WARN : GOOD);
        }
        // tableau : chaque colonne prend la largeur de son plus grand nombre, le nom garde le reste
        String[] hd = {"IL FAUT", "TU AS", "RESTE"};
        int[] wd = {tw(hd[0]), tw(hd[1]), tw(hd[2])};
        for (long[] v : res.values()) {
            long[] n = {v[0] + v[1], v[2], v[1]};
            for (int i = 0; i < 3; i++) wd[i] = Math.max(wd[i], tw(Fmt_exact(n[i])));
        }
        int ty = small ? y : y + 34, c3 = px + pw - 9, c2 = c3 - wd[2] - 7, c1 = c2 - wd[1] - 7, nameR = c1 - wd[0] - 6;
        boolean needCol = nameR - (px + 23) >= 50;      // nombres enormes : on retire "il faut" plutot que d'abreger
        if (!needCol) nameR = c1;
        text(g, fit("RESSOURCE", nameR - px - 10), px + 10, ty, 0xFF9299A5);
        int[] cr = {c1, c2, c3};
        for (int i = needCol ? 0 : 1; i < 3; i++) text(g, hd[i], cr[i] - tw(hd[i]), ty, 0xFF9299A5);
        rect(g, px + 8, ty + 10, pw - 16, 1, 0xFF262C37);
        List<String[]> info = new ArrayList<>();
        for (String[] e : kvs(k.tip())) if (!e[0].startsWith("Il te manque")) info.add(e);
        int infoN = Math.min(small ? 2 : 3, info.size());
        int infoH = infoN * 11 + (info.isEmpty() ? 0 : 8);
        int ry = ty + 14, rowsMax = Math.max(1, (y + h - infoH - ry) / 15), i = 0;
        for (Map.Entry<String, long[]> e : res.entrySet()) {
            if (i == rowsMax - 1 && res.size() > rowsMax) { text(g, "+ " + (res.size() - i) + " ressources", px + 10, ry + 3, DIM); ry += 15; break; }
            long have = e.getValue()[2], miss = e.getValue()[1], need = e.getValue()[0] + miss;
            if (i % 2 == 0) roundBox(g, px + 6, ry - 1, pw - 12, 14, 3, 0x0AFFFFFF);
            drawIconSmall(g, e.getKey(), px + 9, ry + 1);
            text(g, fit(client.itemName(e.getKey()), nameR - (px + 23)), px + 23, ry + 2, TEXT);
            String a = Fmt_exact(need), b = Fmt_exact(have);
            if (needCol) text(g, a, c1 - tw(a), ry + 2, TEXT);
            text(g, b, c2 - tw(b), ry + 2, have > 0 ? GOOD : DIM);
            if (miss == 0) {
                String ok = "OK";
                text(g, ok, c3 - tw(ok), ry + 2, GOOD);
                check(g, c3 - tw(ok) - 10, ry + 2, GOOD);
            } else {
                String m = Fmt_exact(miss);
                text(g, m, c3 - tw(m), ry + 2, WARN);
            }
            ry += 15;
            i++;
        }
        if (!info.isEmpty()) {
            int iy = y + h - infoH + 6;
            rect(g, px + 8, iy - 5, pw - 16, 1, 0xFF262C37);
            for (int j = 0; j < infoN; j++) {
                String[] e = info.get(j);
                text(g, fit(e[0], pw / 2 - 12), px + 10, iy + j * 11, DIM);
                String v = fitCoins(e[1], pw / 2 - 4);
                text(g, v, px + pw - 10 - tw(v), iy + j * 11, toneOf(e[2]));
            }
        }
    }

    /** Icone d'item reduite a 10 px (ou un point de couleur si le dessin echoue). */
    private void drawIconSmall(GuiGraphicsExtractor g, String id, int x, int y) {
        if (Toasts.pushScale(g, x, y, 0.625f)) { drawIcon(g, "item", id, id, 0, 0); Toasts.popScale(g); }
        else rect(g, x + 2, y + 2, 6, 6, DIM);
    }

    private static long digits(String s) {
        String d = s == null ? "" : s.replaceAll("[^0-9]", "");
        try { return d.isEmpty() ? 0 : Long.parseLong(d); } catch (NumberFormatException e) { return 0; }
    }

    private static String Fmt_exact(long n) { return String.format(Locale.ROOT, "%,d", n).replace(',', ' '); }


    /** Vue liste : une ligne par item (icone, nom, valeur ; ingredients ou detail a droite). Memes donnees que la tuile. */
    private void drawListRow(GuiGraphicsExtractor g, Ui.Card k, int x, int y, int w, int h, boolean hov) {
        int rar = k.kind().equals("item") ? client.rarityArgb(k.id()) : 0;
        int border = rar != 0 ? (rar & 0x00FFFFFF) | 0xAA000000 : LINE;
        y = shell(g, "l" + k.kind() + k.id(), x, y, w, h, border, hov);
        rect(g, x + 1, y + 4, 2, h - 8, tone(k.tone()));
        drawIcon(g, k.kind(), k.id(), k.title(), x + 5, y + (h - 16) / 2);
        int right = x + w - 4;
        if (k.warn()) {
            rect(g, right - 9, y + (h - 9) / 2, 9, 9, WARN);
            textC(g, "!", right - 5, y + (h - 9) / 2 + 1, INK);
            right -= 12;
        }
        int tx = x + 25;
        int px = right;
        if (!k.parts().isEmpty()) {                 // ingredients alignes a droite (cadre rouge s'il en manque)
            int n = Math.min(k.parts().size(), Math.max(0, (w - 140) / 19));
            px = right - n * 19 + 3;
            for (int i = 0; i < n; i++) {
                Ui.Part p = k.parts().get(i);
                int ix = px + i * 19, iy = y + (h - 16) / 2;
                drawIcon(g, "item", p.id(), p.label(), ix, iy);
                if (!p.have()) {
                    rect(g, ix, iy, 16, 16, 0xB0000000);
                    rect(g, ix, iy, 16, 1, BAD); rect(g, ix, iy + 15, 16, 1, BAD);
                    rect(g, ix, iy, 1, 16, BAD); rect(g, ix + 15, iy, 1, 16, BAD);
                }
            }
            if (n < k.parts().size() && n > 0) { String more = "+" + (k.parts().size() - n); px -= tw(more) + 3; text(g, more, px, y + 8, DIM); }
            px -= 4;
        } else if (k.sub() != null && !k.sub().isEmpty()) {
            String sub = fit(k.sub(), Math.max(0, (w - 30) / 2));
            px = right - tw(sub);
            text(g, sub, px, y + 8, DIM);
            px -= 6;
        }
        text(g, fit(k.title(), px - tx), tx, y + 3, TEXT);
        text(g, fit(k.badge(), px - tx), tx, y + 13, tone(k.tone()));
    }

    /** Ligne de popup deja decoupee : texte, valeur (lignes "libelle ..... valeur"), couleur, icone d'item, style. */
    private record Ent(String text, String val, int col, String icon, boolean first, String style) {
        boolean tall() { return first && !icon.isEmpty() && !icon.startsWith("-"); }
        int h() {
            return switch (style) {
                case "H" -> 16;
                case "ARROW" -> 7;
                case "STEP" -> first ? 16 : 10;
                case "SP" -> 6;
                default -> tall() ? 18 : 10;
            };
        }
    }

    private List<Ent> layoutTip(List<Ui.Line> lines, int maxW) {
        List<Ent> out = new ArrayList<>();
        for (Ui.Line l : lines) {
            String st = l.style() == null ? "" : l.style();
            String ic = l.icon() == null ? "" : l.icon();
            int col = tone(l.tone());
            switch (st) {
                case "H" -> out.add(new Ent(l.text(), "", INFO, "", true, "H"));
                case "ARROW", "SP" -> out.add(new Ent("", "", DIM, "", true, st));
                case "KV" -> {
                    int tab = l.text().indexOf('\t');
                    String label = tab < 0 ? l.text() : l.text().substring(0, tab), val = tab < 0 ? "" : l.text().substring(tab + 1);
                    int indent = ic.isEmpty() ? 0 : 20;
                    int vw = tw(val);
                    if (tw(label) + vw + 10 > maxW - indent) { // trop long pour une ligne : la valeur passe dessous, alignee a droite
                        out.add(new Ent(fit(label, maxW - indent), "", DIM, ic, true, "KVL"));
                        for (String w : wrap(val, maxW - 8)) out.add(new Ent("", w, col, "", true, "KV"));
                    } else {
                        out.add(new Ent(label, val, col, ic, true, "KV"));
                    }
                }
                default -> {
                    int indent = st.equals("STEP") || ic.equals("--") ? 37 : ic.isEmpty() ? 0 : 20;
                    List<String> w = wrap(l.text(), Math.max(40, maxW - indent));
                    if (w.isEmpty()) w = List.of("");
                    for (int j = 0; j < w.size(); j++)
                        out.add(new Ent(w.get(j), "", col, j == 0 || ic.equals("--") ? ic : ic.isEmpty() ? "" : "-", j == 0, st));
                }
            }
        }
        return out;
    }

    private void arrowRight(GuiGraphicsExtractor g, int x, int cyp, int color) {
        rect(g, x, cyp - 1, 6, 2, color);
        rect(g, x + 6, cyp - 3, 1, 6, color);
        rect(g, x + 7, cyp - 2, 1, 4, color);
        rect(g, x + 8, cyp - 1, 1, 2, color);
    }

    private void drawEnt(GuiGraphicsExtractor g, Ent e, int x, int y, int w) {
        switch (e.style()) {
            case "H" -> {
                text(g, e.text().toUpperCase(Locale.ROOT), x, y + 4, INFO);
                rect(g, x, y + 14, w, 1, LINE);
                return;
            }
            case "ARROW" -> { rect(g, x + 6, y, 1, 6, 0xFF3A4250); return; }
            case "STEP" -> {
                int dot = e.first() ? e.text().indexOf(". ") : -1, ix = x + 17;
                if (dot > 0) { roundBox(g, x, y + 1, 14, 14, 7, ACCENT); textC(g, e.text().substring(0, dot), x + 7, y + 4, INK); }
                if (dot > 0 && !e.icon().isEmpty()) drawIcon(g, "item", e.icon(), e.icon(), ix, y);
                text(g, dot > 0 ? e.text().substring(dot + 2) : e.text(), x + 37, dot > 0 ? y + 4 : y, e.col());
                return;
            }
            case "SP" -> { return; }
            default -> { }
        }
        boolean has = !e.icon().isEmpty() && !e.icon().startsWith("-");
        boolean cont = e.icon().equals("-");
        if (has) drawIcon(g, "item", e.icon(), e.icon(), x, y);
        int tx = x + (e.icon().equals("--") ? 37 : has || cont ? 20 : 0);
        int ty = e.tall() ? y + 5 : y;
        if (e.style().equals("KV")) {
            text(g, e.text(), tx, ty, DIM);
            text(g, e.val(), x + w - tw(e.val()), ty, e.col());
        } else if (e.style().equals("KVL")) {
            text(g, e.text(), tx, ty, DIM);
        } else {
            text(g, e.text(), tx, ty, e.col());
        }
    }

    private void drawTooltip(GuiGraphicsExtractor g, Ui.Card k, int mx, int my) {
        int maxW = Math.max(150, Math.min(250, this.width / 2));
        List<Ent> ents = layoutTip(k.tip(), maxW);
        int avail = this.height - 70, used = 0, keep = 0;
        for (Ent e : ents) { if (used + e.h() > avail) break; used += e.h(); keep++; }
        if (keep < ents.size()) {   // petit ecran : on coupe le popup au lieu de deborder
            ents = new ArrayList<>(ents.subList(0, Math.max(1, keep - 1)));
            ents.add(new Ent("... (clique pour tout lire)", "", DIM, "", true, ""));
        }
        int boxW = Math.max(110, tw(k.title()) + 36);
        int bodyH = 0;
        for (Ent e : ents) {
            int need = e.style().equals("KV") ? tw(e.text()) + tw(e.val()) + 24 : tw(e.text()) + 14;
            boxW = Math.max(boxW, need + (e.icon().isEmpty() ? 0 : 20));
            bodyH += e.h();
        }
        boxW = Math.min(boxW, this.width - 12);
        int boxH = 26 + bodyH + 6;
        int x = mx + 12, y = my + 8;
        if (x + boxW > this.width - 4) x = Math.max(4, mx - boxW - 8);
        if (y + boxH > this.height - 4) y = Math.max(4, this.height - boxH - 4);
        try { g.getClass().getMethod("nextStratum").invoke(g); } catch (Throwable ignored) { } // passe au-dessus des icones
        rect(g, x + 2, y + 2, boxW, boxH, 0x70000000);
        frame(g, x, y, boxW, boxH, k.warn() ? WARN : ACCENT, 0xFA0D0F13);
        drawIcon(g, k.kind(), k.id(), k.title(), x + 6, y + 5);
        text(g, fit(k.title(), boxW - 36), x + 28, y + 9, TEXT);
        rect(g, x + 6, y + 23, boxW - 12, 1, LINE);
        int ly = y + 28;
        for (Ent e : ents) { drawEnt(g, e, x + 7, ly, boxW - 14); ly += e.h(); }
    }

    private static String compact(String l) {
        try {
            long n = Long.parseLong(l.replace(" ", "").replace("\u00a0", ""));
            if (n >= 1_000_000) return String.format(Locale.ROOT, "%.1fM", n / 1e6);
            if (n >= 10_000) return String.format(Locale.ROOT, "%.0fk", n / 1e3);
            if (n >= 1_000) return String.format(Locale.ROOT, "%.1fk", n / 1e3);
            return Long.toString(n);
        } catch (Exception e) { return l; }
    }
}
