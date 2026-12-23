package com.skyflip.core;

/** Reglages. Champs publics pour une serialisation JSON simple. */
public final class Config {
    /** Taxe de vente Bazaar (1.25% de base ; baisse selon l'amelioration du shop communautaire). A VERIFIER pour ton compte. */
    public double bzTax = 0.0125;
    /** 4 quand Derpy est maire (QUAD TAXES : taxe Bazaar et taxe de collecte AH), sinon 1. Lu sur l'API, jamais sauvegarde. */
    public transient double taxMult = 1;
    /** Taxe Bazaar reellement appliquee en ce moment. */
    public double bzTaxNow() { return bzTax * taxMult; }
    /** true = la taxe a ete lue dans ton jeu (menu Elizabeth > Bazaar Flipper) ou fixee par /sws tax. */
    public boolean bzTaxDetected = false;
    /** Ecart de prix pour passer devant les autres offres/ordres (pas minimal du Bazaar). */
    public double undercut = 0.1;
    /** Undercut applique au BIN le plus bas quand on liste a l'AH. */
    public double ahUndercutPct = 0.01;
    /** Marge de securite minimale (part du revenu) pour recommander un craft. */
    public double minProfitPct = 0.03;
    /** Profit minimal en coins pour recommander un craft. */
    public double minProfitCoins = MIN_PROFIT;
    /** Valeur de depart : tant qu'elle n'est pas changee, elle baisse toute seule pour un petit stock (Advisor). */
    public static final double MIN_PROFIT = 5000;
    /** Part des achats instantanes quotidiens qu'on peut raisonnablement capter avec un sell offer (BZ). */
    public double fillShare = 0.10;
    /** Part des ventes quotidiennes qu'on peut raisonnablement capter a l'AH. */
    public double ahFillShare = 0.5;
    /** Duree max acceptee pour ecouler une vente (jours). */
    public double maxDaysToSell = 2.0;
    /** Ventes/jour minimum a l'AH pour conseiller un item. */
    public double ahMinSalesPerDay = 3.0;
    /** Autoriser des items AH dont le volume n'est pas encore connu (deconseille : risque de perte). */
    public boolean allowUnknownAhVolume = false;
    /** Alerte de hausse : hausse minimale depuis l'obtention. */
    public double alertRisePct = 0.15;
    /** Alerte de hausse : gain potentiel minimal (coins). */
    public double alertMinGainCoins = 50_000;
    /** Nouvelle alerte seulement si la hausse a encore progresse de ce pas. */
    public double alertStepPct = 0.05;
    /** Ecart max (offre/ordre) d'un item a crafter : au-dela le prix est juge peu fiable. */
    public double maxCraftSpread = 0.5;
    /** Insta-sell conseille si le sell offer rapporte moins de x% de plus. */
    public double instantMaxPremium = 0.05;
    /** En dessous de cette valeur totale (coins) un item va dans la liste "autres". */
    public double minRowCoins = 1000;
    /** Variation de prix (entre deux mises a jour) a partir de laquelle un mouvement est note. */
    public double priceMovePct = 0.02;

    // ---- detection de manipulation de prix
    /** Ecart offre de vente / ordre d'achat (Bazaar) au-dela duquel le prix n'est pas confirme par des acheteurs. */
    public double riskSpread = 0.25;
    /** Achats instantanes par jour en dessous desquels un item du Bazaar est juge trop peu echange. */
    public double riskMinBzVolume = 100;
    /** Prix au-dessus de sa moyenne recente (24 h) de plus de x% = pic suspect. */
    public double riskSpikePct = 0.40;
    /** Ventes/jour a l'AH en dessous desquelles un item est juge trop peu echange. */
    public double riskMinAhSales = 2;
    /** Gain (en % du cout) au-dela duquel on previent que c'est inhabituel. */
    public double riskProfitPct = 1.0;
    /** Heures d'historique necessaires avant de comparer un prix a sa moyenne. */
    public double riskMinHistoryHours = 3;
    /** true = les items suspects sont caches (sinon : affiches avec un badge attention). */
    public boolean hideRisky = false;
    /** Marche affiche dans Vendre, Crafts, A farmer et Prix : "" = tous, "bz" ou "ah". */
    public String market = "";
    /** Menu : items en liste (true) ou en grille de tuiles (false). */
    public boolean listView = false;
    /** Ordre choisi dans chaque onglet : page -> cle de Ui.sorts. */
    public java.util.Map<String, String> sorts = new java.util.HashMap<>();
    /** Items blacklistes par le joueur : "page|ID" (page = sell). */
    public java.util.Set<String> blacklist = new java.util.LinkedHashSet<>();

    /** Recherche en cours (barre de recherche ; jamais sauvegardee). */
    public transient String search = "";

    /** Endroit exact ou le menu a ete ferme : il rouvre la, meme apres un redemarrage du jeu. */
    public Place place = new Place();
    public static final class Place {
        public String page = "sell", item = "", priceId = "", sack = "", back = "sell", using = "";
        public boolean fiche;
        public int kind, pricePage, range = 1;
        public double list, detail, steps, sacks;
        public java.util.Map<String, Boolean> collapsed = new java.util.HashMap<>();
    }

    // ---- forge
    /** Nombre de slots de forge utilises en parallele (pour limiter les quantites conseillees). */
    public int forgeSlots = 7;
    /** Duree max (jours) qu'on accepte de mobiliser la forge pour un lot. */
    public double forgeMaxDays = 2;

    // ---- A farmer : items que l'utilisateur ne veut plus voir proposes (ids)
    public java.util.Set<String> farmBlacklist = new java.util.LinkedHashSet<>();

    /** Page Prix : items masques par le joueur (ids). */
    public java.util.Set<String> priceBlacklist = new java.util.LinkedHashSet<>();
    /** A farmer : nombre de crafts choisi par item (id -> n ; Long.MAX_VALUE = le maximum possible avec le sac). Absent = automatique. */
    public java.util.Map<String, Long> farmCrafts = new java.util.LinkedHashMap<>();

    // ---- notifications (popups a l'ecran) et HUD
    public boolean nRise = true, nSuspect = true, nTax = true, nSacks = false, nSound = true;
    /** Position (part de l'ecran, coin haut-gauche des popups), taille (1.0 = normal) et duree d'affichage (s). */
    public double hudX = 0.62, hudY = 0.04, hudScale = 1.0;
    /** Opacite du FOND seulement (0 a 1). hudScale / goalScale = taille de la fenetre ET du texte (coins). Suivi A farmer regle separement. */
    public double hudAlpha = 1.0, goalScale = 1.0, goalAlpha = 1.0;
    /** Duree d'affichage des popups (secondes, 0,5 a 30), reglable dans l'onglet Notifications. */
    public double popupSec = 1.5;
    /** Son des notifications (numero dans SkyFlipClient.SOUNDS) et volume, de 0 a 1. */
    public int sound = 0;
    public double volume = 1.0;

    /** "Objectif atteint" : popup quand un suivi A farmer est complet. */
    public boolean nGoal = true;
    /** Position du suivi d'objectifs A farmer sur le HUD (part de l'ecran). */
    public double goalX = 0.02, goalY = 0.30;
    /** Une fenetre de suivi placee par le joueur : position (part de l'ecran), taille, opacite du fond. */
    public static final class Hud { public double x, y, scale = 1, alpha = 1; }
    /** Fenetres placees une par une : item suivi -> reglages. Les autres se rangent a partir de goalX, goalY. */
    public java.util.concurrent.ConcurrentMap<String, Hud> goalHud = new java.util.concurrent.ConcurrentHashMap<>();
    /** Epingles : "page|ID" (page = sell, craft, farm, alerts). */
    public java.util.List<String> pins = new java.util.ArrayList<>();
    /** Suivi HUD des crafts epingles : "page|ID" (craft ou farm) -> etapes. */
    public java.util.Map<String, Track> tracks = new java.util.LinkedHashMap<>();

    /** Baisse d'un item epingle, prix choisi atteint, silence pendant un donjon ou un boss. */
    public boolean nDrop = true, nTarget = true, nQuiet = true;
    /** Baisse signalee : ecart avec le prix moyen recent. */
    public double dropPct = 0.10;
    /** Alertes a un prix choisi : id -> prix (une seule par item, effacee quand elle sonne). */
    public java.util.Map<String, Target> targets = new java.util.LinkedHashMap<>();
    public static final class Target {
        public double price;
        /** true = previens au-dessus du prix, false = en dessous. */
        public boolean above;
        public Target() {}
        public Target(double price, boolean above) { this.price = price; this.above = above; }
        public boolean hit(double now) { return now > 0 && (above ? now >= price : now <= price); }
        public String text() { return (above ? "dépasse " : "descend sous ") + Fmt.unit(price); }
    }

    // ---- ouverture et petits PC
    /** Ouvre directement le menu, sans l'accueil. */
    public boolean skipSplash = false;
    /** Ni animations ni flou. */
    public boolean light = false;
    /** Compteur de farm affiche a l'ecran. */
    public boolean meter = false;
    /** Petit clic sonore dans le menu. */
    public boolean clicks = true;
    /** Taille du menu : -1 compact, 0 normal, 1 grand. */
    public int menuSize = 0;
    /** Opacite du fond du menu (0,6 a 1). */
    public double menuAlpha = 0.82;

    /** Valeur voisine de v dans une liste croissante (boutons - et +). */
    public static double next(double[] all, double v, int dir) {
        if (dir > 0) { for (double a : all) if (a > v + 1e-9) return a; return all[all.length - 1]; }
        for (int i = all.length - 1; i >= 0; i--) if (all[i] < v - 1e-9) return all[i];
        return all[0];
    }

    // ---- icones
    /** true = essaie les modeles d'items du resource pack Hypixel (sinon : icones Minecraft classiques). */
    public boolean useServerModels = false;
}
