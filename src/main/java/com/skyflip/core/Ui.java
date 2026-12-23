package com.skyflip.core;

import java.util.ArrayList;
import java.util.List;

/** Modele d'interface, independant de Minecraft (donc testable) : l'ecran ne fait que l'afficher. */
public final class Ui {
    private Ui() {}

    public enum Tone { GOOD, NORMAL, INFO, WARN, BAD, DIM }

    /** Ligne de texte (liste simple : accueil, commandes). */
    public record Row(int indent, String a, String b, String c, String d, Tone tone, String hint, String id, double value) {
        public static Row of(String a, String b, String c, String d, Tone tone, String hint) {
            return new Row(0, a, b, c, d, tone, hint, "", 0);
        }
        /** id = item concerne (pour la black list), value = prix unitaire actuel (pour le tri). */
        public static Row of(String a, String b, String c, String d, Tone tone, String hint, String id, double value) {
            return new Row(0, a, b, c, d, tone, hint, id == null ? "" : id, value);
        }
    }

    /**
     * Ligne de popup. style : "" texte simple ; "H" titre de bloc ; "KV" (text = "libelle\tvaleur", valeur alignee a droite) ;
     * "STEP" etape (icone + texte) ; "ARROW" fleche vers le bas entre deux etapes ; "SP" petit espace.
     */
    public record Line(String text, Tone tone, String icon, String style) {
        public Line(String text, Tone tone) { this(text, tone, "", ""); }
        public Line(String text, Tone tone, String icon) { this(text, tone, icon == null ? "" : icon, ""); }
        public static Line of(String text, Tone tone) { return new Line(text, tone, "", ""); }
        /** Ligne avec l'icone de l'item (id) devant. */
        public static Line of(String text, Tone tone, String icon) { return new Line(text, tone, icon == null ? "" : icon, ""); }
        public static Line of(String text) { return new Line(text, Tone.NORMAL, "", ""); }
        public static Line h(String text) { return new Line(text, Tone.INFO, "", "H"); }
        public static Line kv(String label, String value, Tone tone) { return new Line(label + "\t" + value, tone, "", "KV"); }
        public static Line kv(String label, String value, Tone tone, String icon) { return new Line(label + "\t" + value, tone, icon == null ? "" : icon, "KV"); }
        public static Line step(String text, Tone tone, String icon) { return new Line(text, tone, icon == null ? "" : icon, "STEP"); }
        public static Line arrow() { return new Line("", Tone.DIM, "", "ARROW"); }
        /** Raison de se mefier d'un prix. */
        public static Line risk(String text, Tone tone) { return new Line(text, tone, "", "RISK"); }
        public static Line sp() { return new Line("", Tone.DIM, "", "SP"); }
    }

    /** Ingredient d'un craft (tuile "a farmer") : have=false -> affiche grise (il manque). stock = total reel dans les sacks (A farmer). */
    public record Part(String id, String label, boolean have, long stock) {
        public Part(String id, String label, boolean have) { this(id, label, have, 0); }
    }

    /**
     * Tuile carree. kind : "item" (id = ID SkyBlock), "sack" (id = titre du sack), "plain" (id = texte).
     * value = valeur en coins utilisee pour le tri.
     * tip = l'essentiel (survol) ; detail = tout (vue ouverte au clic, vide = on reprend tip) ;
     * schema = ingredients -> resultat dessines en haut de la vue detail ; max = nombre de crafts maximum (0 = n/a).
     * steps = etapes du craft (Crafts, A farmer).
     * stock et days (temps de vente estime) servent au tri de Vendre ; crafts d'un item : stock = combien il en faut ; parts d'un sack = les items qu'il contient.
     */
    public record Card(String kind, String id, String title, String badge, String sub, Tone tone, boolean warn,
                       double value, List<Line> tip, List<Part> parts, List<Line> detail, List<Part> schema, long max, long stock, double days, List<Advisor.Step> steps) {
        public Card(String kind, String id, String title, String badge, String sub, Tone tone, boolean warn,
                    double value, List<Line> tip, List<Part> parts) {
            this(kind, id, title, badge, sub, tone, warn, value, tip, parts, List.of(), List.of(), 0, 0, Double.POSITIVE_INFINITY, List.of());
        }
        public Card withDetail(List<Line> d, List<Part> sch, long max) {
            return new Card(kind, id, title, badge, sub, tone, warn, value, tip, parts, d, sch, max, stock, days, steps);
        }
        public Card withSale(long stock, double days) {
            return new Card(kind, id, title, badge, sub, tone, warn, value, tip, parts, detail, schema, max, stock, Double.isNaN(days) ? Double.POSITIVE_INFINITY : days, steps);
        }
        public Card withSteps(List<Advisor.Step> s) {
            return new Card(kind, id, title, badge, sub, tone, warn, value, tip, parts, detail, schema, max, stock, days, s);
        }
        /** Pourquoi se mefier du prix, vide si rien a signaler. */
        public List<String> doubts() { return detail.stream().filter(l -> l.style().equals("RISK")).map(Line::text).toList(); }
        /** Nombre de crafts ou forges a la suite. */
        public long makes() { return steps.stream().filter(s -> s.kind().equals("CRAFT") || s.kind().equals("FORGE")).count(); }
        /** Profit par heure de forge et par emplacement ; -1 si rien ne passe par la forge. */
        public double perHour() {
            long sec = steps.stream().filter(s -> s.kind().equals("FORGE")).mapToLong(Advisor.Step::seconds).sum();
            return sec <= 0 ? -1 : value * 3600 / sec;
        }
        /** Ressources qu'il reste a farmer ou acheter. */
        public long missing() {
            return steps.isEmpty() ? parts.stream().filter(x -> !x.have()).count() : steps.stream().filter(s -> s.kind().equals("BUY") || s.kind().equals("FARM")).map(Advisor.Step::item).distinct().count();
        }
    }

    public record Section(String title, String subtitle, boolean collapsible, boolean startCollapsed, List<Row> rows, List<Card> cards) {
        public Section(String title, String subtitle, boolean collapsible, boolean startCollapsed, List<Row> rows) {
            this(title, subtitle, collapsible, startCollapsed, rows, List.of());
        }
        public static Section ofCards(String title, String subtitle, boolean collapsible, boolean startCollapsed, List<Card> cards) {
            return new Section(title, subtitle, collapsible, startCollapsed, List.of(), cards);
        }
        public int size() { return rows.size() + cards.size(); }
    }

    /** filterKey : "sell", "craft", "farm" ou "alerts" (recherche et prix suspects) ou "". hidden = tuiles cachees par les filtres. */
    public record Page(String id, String title, String summary, String[] headers, int[] widths,
                       List<Section> sections, String empty, String filterKey, int hidden) {
        public Page(String id, String title, String summary, String[] headers, int[] widths, List<Section> sections, String empty) {
            this(id, title, summary, headers, widths, sections, empty, "", 0);
        }
        public int rowCount() {
            int n = 0;
            for (Section s : sections) n += s.size();
            return n;
        }
    }

    /** Onglets (id, libelle) dans l'ordre d'affichage. */
    public static final String[][] TABS = {
            {"sell", "Vendre", "Ce que valent tes items."}, {"craft", "Fabriquer", "Avec ce que tu as déjà."},
            {"farm", "Farmer", "Il manque des ressources."}, {"alerts", "Prix", "Le marché en direct."},
            {"pins", "Suivis", "Tes items et crafts suivis."}, {"settings", "Réglages", ""}
    };
    /** Pages rangees dans l'onglet Reglages. */
    public static final String[][] SETTINGS = {
            {"sacks", "Sacks"}, {"notifs", "Notifications"}, {"hist", "Historique"}, {"hud", "HUD"}, {"prefs", "Affichage"}, {"calc", "Conseils"}, {"cmds", "Guide"}, {"credits", "Crédits"}
    };

    private static final String[] FAST = {"vite", "Vente la plus rapide"}, NAME = {"nom", "Nom, de A à Z"},
            DEAR = {"cher", "Plus cher d'abord"}, CHEAP = {"moins", "Moins cher d'abord"}, GAIN = {"cher", "Plus gros profit"};

    /** Tris d'un onglet (cle, libelle), le premier par defaut ; vide = pas de tri. */
    public static String[][] sorts(String page) {
        return switch (page) {
            case "sell" -> new String[][]{DEAR, CHEAP, {"stock", "Plus gros stock"}, FAST, NAME};
            case "craft" -> new String[][]{GAIN, {"heure", "Profit par heure de forge"}, {"simple", "Le moins d'étapes"}, FAST, NAME};
            case "farm" -> new String[][]{GAIN, {"manque", "Le moins à ramener"}, FAST, NAME};
            case "find" -> sorts("farm");
            case "uses" -> new String[][]{GAIN, {"rend", "Profit par unité"}, {"manque", "Le moins à ramener"}, FAST, NAME};
            case "alerts" -> new String[][]{{"hausse", "Plus forte hausse"}, {"baisse", "Plus forte baisse"}, DEAR, CHEAP, NAME};
            case "sacks" -> new String[][]{DEAR, CHEAP, {"items", "Plus d'items"}, NAME};
            default -> new String[0][];
        };
    }

    /** Tri choisi pour cet onglet, ou le premier. */
    public static String[] sort(Config c, String page) {
        String[][] all = sorts(page);
        for (String[] s : all) if (c.sorts != null && s[0].equals(c.sorts.get(page))) return s;
        return all[0];
    }

    /** Page dont chaque section est triee selon le choix du joueur. */
    public static Page sorted(Page p, Config c) {
        if (sorts(p.id()).length == 0) return p;
        String by = sort(c, p.id())[0];
        List<Section> out = new ArrayList<>();
        for (Section s : p.sections()) out.add(new Section(s.title(), s.subtitle(), s.collapsible(), s.startCollapsed(), sortRows(s.rows(), by), sort(s.cards(), by)));
        return new Page(p.id(), p.title(), p.summary(), p.headers(), p.widths(), out, p.empty(), p.filterKey(), p.hidden());
    }

    /** Lignes de Prix : deja rangees par hausse. */
    static List<Row> sortRows(List<Row> rows, String by) {
        java.util.Comparator<Row> cmp = switch (by) {
            case "baisse" -> java.util.Comparator.comparingDouble(r -> r.d().matches("[+-]?[\\d.]+%") ? Double.parseDouble(r.d().replace("%", "")) : 0);
            case "cher" -> java.util.Comparator.comparingDouble(Row::value).reversed();
            case "moins" -> java.util.Comparator.comparingDouble(Row::value);
            case "nom" -> java.util.Comparator.comparing(r -> r.a().replace("[!] ", ""), String.CASE_INSENSITIVE_ORDER);
            default -> null;
        };
        return cmp == null ? rows : rows.stream().sorted(cmp).toList();
    }

    /** Copie triee ; a egalite, le plus cher d'abord. */
    public static List<Card> sort(List<Card> cards, String by) {
        java.util.Comparator<Card> dear = java.util.Comparator.comparingDouble(Card::value).reversed();
        List<Card> out = new ArrayList<>(cards);
        out.sort((switch (by == null ? "" : by) {
            case "moins" -> java.util.Comparator.comparingDouble(Card::value);
            case "manque" -> java.util.Comparator.comparingLong(Card::missing);
            case "heure" -> java.util.Comparator.comparingDouble(Card::perHour).reversed();
            case "simple" -> java.util.Comparator.comparingLong(Card::makes);
            case "items" -> java.util.Comparator.<Card>comparingInt(k -> k.parts().size()).reversed();
            case "stock" -> java.util.Comparator.comparingLong(Card::stock).reversed();
            case "rend" -> java.util.Comparator.<Card>comparingDouble(k -> k.value() / Math.max(1, k.stock())).reversed();
            case "vite" -> java.util.Comparator.comparingDouble(Card::days);
            case "nom" -> java.util.Comparator.comparing(Card::title, String.CASE_INSENSITIVE_ORDER);
            default -> dear;
        }).thenComparing(dear));
        return out;
    }

    /**
     * Items proposes pendant la frappe : d'abord les noms qui commencent par la recherche, puis ceux dont un mot commence par elle,
     * puis les autres ; le nom le plus court d'abord. Vide tant que rien n'est ecrit.
     */
    public static List<String> suggest(java.util.Collection<String> ids, java.util.function.Function<String, String> name, String query, int max) {
        String q = norm(query);
        if (q.isEmpty()) return List.of();
        record Hit(String id, String name, int rank) {}
        return ids.stream().filter(id -> matches(q, name.apply(id))).map(id -> {
            String n = norm(name.apply(id));
            return new Hit(id, n, n.startsWith(q) ? 0 : n.contains(" " + q) ? 1 : 2);
        }).sorted(java.util.Comparator.comparingInt(Hit::rank).thenComparingInt(h -> h.name().length()).thenComparing(Hit::name)).limit(max).map(Hit::id).toList();
    }

    private static String norm(String s) { return s == null ? "" : s.toLowerCase(java.util.Locale.ROOT).replace('_', ' ').trim(); }

    /**
     * Place une fenetre de suivi : sous celles deja posees, puis dans une nouvelle colonne a droite quand l'ecran est plein.
     * Boites {x, y, largeur, hauteur} ; gap = espace entre deux fenetres.
     */
    public static int[] place(List<int[]> taken, int x0, int y0, int w, int h, int gap, int sw, int sh) {
        for (int x = x0; x == x0 || x + w <= sw; x += w + gap) {
            int y = Math.max(0, Math.min(y0, sh - h));
            for (boolean moved = true; moved; ) {
                moved = false;
                for (int[] b : taken) if (x < b[0] + b[2] && b[0] < x + w && y < b[1] + b[3] && b[1] < y + h) { y = b[1] + b[3] + gap; moved = true; }
            }
            if (y + h <= sh) return new int[]{x, y, w, h};
        }
        return new int[]{x0, Math.max(0, Math.min(y0, sh - h)), w, h};   // plus de place nulle part
    }

    /** Tous les mots de la recherche doivent apparaitre dans le nom ou l'id. */
    static boolean matches(String query, String... fields) {
        String q = norm(query);
        if (q.isEmpty()) return true;
        String hay = norm(String.join(" ", fields));
        for (String w : q.split("\\s+")) if (!hay.contains(w)) return false;
        return true;
    }

    /** Range les items blacklistes de la page dans une section "Masqués", en dernier. */
    private static Page blacklist(Page p, Config c) {
        if (c.blacklist == null || c.blacklist.isEmpty()) return p;
        List<Section> out = new ArrayList<>();
        List<Card> bl = new ArrayList<>();
        for (Section s : p.sections()) {
            List<Card> keep = new ArrayList<>();
            for (Card k : s.cards()) (c.blacklist.contains(p.id() + "|" + Ids.norm(k.id())) ? bl : keep).add(k);
            out.add(new Section(s.title(), s.subtitle(), s.collapsible(), s.startCollapsed(), s.rows(), keep));
        }
        if (bl.isEmpty()) return p;
        out.add(Section.ofCards("Masqués", "", false, true, bl));
        return new Page(p.id(), p.title(), p.summary(), p.headers(), p.widths(), out, p.empty(), p.filterKey(), p.hidden());
    }

    /** Ne garde que les items du marche choisi ("bz" ou "ah", "" = tous) ; la black list reste entiere. */
    public static Page market(Page p, String market, PriceBook pb) {
        if (p.filterKey().isEmpty() || pb == null || market == null || market.isEmpty()) return p;
        List<Section> out = new ArrayList<>();
        for (Section s : p.sections()) out.add(s.title().startsWith("Masqués") ? s : new Section(s.title(), s.subtitle(), s.collapsible(), s.startCollapsed() && (market.equals("bz") || s.cards().isEmpty()),
                s.rows().stream().filter(r -> market.equals(pb.market(r.id()))).toList(), s.cards().stream().filter(k -> market.equals(pb.market(k.id()))).toList()));
        return new Page(p.id(), p.title(), p.summary(), p.headers(), p.widths(), out,
                "Rien ici " + (market.equals("bz") ? "au Bazaar" : "à l'Auction House") + ". Clique « Tous » pour revoir les deux marchés.", p.filterKey(), p.hidden());
    }

    /** Applique la black list, la recherche et le masquage des prix suspects. Les tuiles cachees sont comptees dans hidden. */
    public static Page filter(Page p, Config c) {
        if (p.filterKey().isEmpty()) return p;
        p = blacklist(p, c);
        String search = p.id().equals("find") ? "" : c.search;   // deja cherche par Views.find
        boolean any = c.hideRisky || !norm(search).isEmpty();
        if (!any) return p;
        List<Section> out = new ArrayList<>();
        int hidden = 0;
        for (Section s : p.sections()) {
            if (s.title().startsWith("Masqués")) { out.add(s); continue; }
            if (s.cards().isEmpty() && !s.rows().isEmpty()) {          // listes (page Prix) 
                List<Row> keepR = new ArrayList<>();
                for (Row r : s.rows()) {
                    boolean ok = matches(search, r.a().replace("[!] ", ""), r.id()) && !(c.hideRisky && r.a().startsWith("[!] "));
                    if (ok) keepR.add(r); else hidden++;
                }
                out.add(new Section(s.title(), s.subtitle(), s.collapsible(), s.startCollapsed(), keepR, s.cards()));
                continue;
            }
            if (s.cards().isEmpty()) { out.add(s); continue; }
            List<Card> keep = new ArrayList<>();
            for (Card k : s.cards()) {
                boolean ok = matches(search, k.title(), k.id()) && !(c.hideRisky && k.warn());
                if (ok) keep.add(k); else hidden++;
            }
            out.add(new Section(s.title(), s.subtitle(), s.collapsible(), s.startCollapsed(), s.rows(), keep));
        }
        return new Page(p.id(), p.title(), p.summary(), p.headers(), p.widths(), out, p.empty(), p.filterKey(), p.hidden() + hidden);
    }
}
