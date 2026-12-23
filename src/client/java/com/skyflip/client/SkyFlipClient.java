package com.skyflip.client;

import com.skyflip.core.Advisor;
import com.skyflip.core.AhVolume;
import com.skyflip.core.Config;
import com.skyflip.core.Risk;
import com.skyflip.core.Fmt;
import com.skyflip.core.GameText;
import com.skyflip.core.Icons;
import com.skyflip.core.Ids;
import com.skyflip.core.Portfolio;
import com.skyflip.core.PriceBook;
import com.skyflip.core.PriceHistory;
import com.skyflip.core.PriceWatch;
import com.skyflip.core.RecipeFilter;
import com.skyflip.core.SackParse;
import com.skyflip.core.SackState;
import com.skyflip.core.Storage;
import com.skyflip.core.Track;
import com.skyflip.core.Ui;
import com.skyflip.core.Views;
import com.skyflip.core.Visits;
import com.skyflip.data.HypixelApi;
import com.skyflip.data.OfficialItems;
import com.skyflip.data.RecipeRepo;
import com.skyflip.data.Store;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Sky Wall Street (SWS) : analyse des sacks SkyBlock (ventes, crafts, farm, alertes de prix) avec interface en jeu.
 * Les points marques [API MC] dependent des noms de classes Minecraft 26.2 : a ajuster si le compilateur proteste.
 */
public final class SkyFlipClient implements ClientModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("skyflip");

    private final Object lock = new Object();
    private Store store;
    private Path dir;
    private Config cfg;
    private Portfolio portfolio;
    private AhVolume ahVol;
    private SackState sack;
    private final PriceWatch watch = new PriceWatch();
    private PriceHistory hist = new PriceHistory();
    private final ItemIcons icons = new ItemIcons();
    private volatile Set<String> relevant = new HashSet<>();
    private final RecipeRepo repo = new RecipeRepo();
    private final OfficialItems official = new OfficialItems();
    private final HypixelApi api = new HypixelApi();
    private volatile PriceBook prices;
    private volatile Advisor advisor;
    private volatile Map<String, double[][]> ahSnapshot = new HashMap<>();
    private volatile String recipeInfo = "recettes : chargement...";
    private volatile String status = "démarrage...";
    private volatile long pricesAt = 0;
    private volatile long bazaarAt = 0;   // lastUpdated du dernier carnet Bazaar recu
    private volatile Map<String, Ui.Page> pages = new java.util.concurrent.ConcurrentHashMap<>();
    private final AtomicLong version = new AtomicLong();
    private final AtomicBoolean dirty = new AtomicBoolean(true);
    /** Contenu des sacks modifie depuis la derniere ecriture de sack.json (sauvegarde rapide, voir saveSackIfDirty). */
    private final AtomicBoolean sackDirty = new AtomicBoolean(false);
    /** Derniere lecture exacte de chaque item dans un menu de sack (ms) : evite de compter deux fois un changement [Sacks]. */
    private final Map<String, Long> readAt = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<String, String> lastReported = new HashMap<>();
    private final ScheduledExecutorService ex = Executors.newScheduledThreadPool(3, r -> {
        Thread t = new Thread(r, "skyflip-worker");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);   // le jeu passe toujours avant les calculs du mod
        return t;
    });
    final Toasts toasts = new Toasts();
    final com.skyflip.core.Curves curves = new com.skyflip.core.Curves();
    private int tick = 0;
    /** Touche pour ouvrir le mod : reglable dans les controles de Minecraft. [API MC] */
    private KeyMapping openKey;
    private Visits visits;
    /** Le stock par rapport a la derniere visite, ou null. */
    volatile Visits.Change visit;
    /** Ticks avant d'ouvrir l'accueil : laisse le chat se fermer. */
    private volatile int openIn = 0;
    private volatile boolean openHud;   // /sws hud : l'editeur au lieu du mod

    @Override
    public void onInitializeClient() {
        Thread.ofPlatform().daemon().name("sws-police").start(Canvas::warm);
        dir = FabricLoader.getInstance().getConfigDir().resolve("skyflip");
        store = new Store(dir);
        cfg = store.config();
        if (cfg.forgeSlots == 2) cfg.forgeSlots = 7;   // ancien defaut : la forge a 7 slots au maximum
        portfolio = store.portfolio();
        ahVol = store.ahVolume();
        sack = store.load("sack.json", SackState.class, new SackState());
        hist = store.load("price_history.json", PriceHistory.class, new PriceHistory());
        visits = store.load("visits.json", Visits.class, new Visits());
        log.addAll(List.of(store.load("notifs.json", Note[].class, new Note[0])));
        openKey = net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.registerKeyMapping(new KeyMapping("key.skyflip.open", org.lwjgl.glfw.GLFW.GLFW_KEY_Y,
                KeyMapping.Category.register(net.minecraft.resources.Identifier.fromNamespaceAndPath("skyflip", "main"))));

        curves.load(dir.resolve("curves.bin"));
        toasts.screen = () -> currentScreen(Minecraft.getInstance());
        toasts.goals = this::goalsView;
        toasts.icons = icons;
        toasts.stacks = id -> SkyFlipScreen.stackFor(this, "item", id);
        toasts.register(cfg);
        // [API Fabric] /sws enregistree comme une vraie commande du jeu (client uniquement, rien n'est envoye
        // au serveur) : reconnue (pas de rouge), proposee dans la liste et autocompletee avec Tab.
        net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal("sws")
                    .executes(ctx -> { handleCommand(""); return 1; })
                    .then(net.fabricmc.fabric.api.client.command.v2.ClientCommands
                            .argument("args", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                            .suggests((ctx, b) -> suggest(b))
                            .executes(ctx -> { handleCommand(com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "args").trim()); return 1; })));
        });
        // [API MC] messages de chat [Sacks]
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) onChat(message);
        });
        // [API MC] scan du GUI des sacks + ouverture differee de l'interface
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (openKey.consumeClick()) { openIn = 1; openHud = false; }   // [API MC] ne compte pas pendant qu'un menu ou le chat est ouvert
            if (openIn > 0 && --openIn == 0) mc.gui.setScreen(openHud ? SkyFlipScreen.hud(this) : cfg.skipSplash ? new SkyFlipScreen(this, cfg.place.page) : new SplashScreen(this)); // [API MC] documente pour 26.2
            if (++tick % 10 != 0) return;
            Canvas.language(!mc.options.languageCode.startsWith("fr")); // [API MC] la langue du jeu
            if (tick % 20 == 0) try { fighting = inFight(mc); } catch (Throwable t) { fighting = false; }
            if (currentScreen(mc) instanceof AbstractContainerScreen<?> acs) {
                try { harvestScreen(acs); } catch (Throwable t) { LOG.debug("harvest : {}", t.toString()); }
                if (acs.getTitle().getString().contains("Sack")) scanGui(acs);
            }
            try { scanStorage(mc); } catch (Throwable t) { LOG.debug("rangements : {}", t.toString()); }
        });

        safeLater(this::loadData, 1, 24 * 3600);                // recettes et items officiels : gardes sur le disque
        // Hypixel demande de garder ses reponses 60 s (Cache-Control: max-age=60) : jamais plus vite.
        online(this::refreshBazaar, 60);
        online(this::refreshBins, 120);
        online(this::pollEnded, 45);                            // liste des 60 dernieres secondes : 45 s pour n'en rater aucune (sans nouveaute : quelques octets)
        online(this::checkMayor, 600);
        safeLater(this::checkAlerts, 40, 60);
        safeLater(this::rebuildIfDirty, 6, 2);
        safeLater(this::saveAll, 300, 300);
        safeLater(this::saveSackIfDirty, 10, 10);              // sacks : ecrits ~10 s apres un changement (survit a un arret force du jeu)
        safeLater(() -> curves.save(dir.resolve("curves.bin")), 600, 600);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> { saveAll(); curves.save(dir.resolve("curves.bin")); }));
    }

    /** Une tache planifiee qui lance une exception s'arreterait silencieusement : on les attrape toutes. */
    private interface Task { void run() throws Exception; }

    private void safeLater(Task r, long initialSec, long periodSec) {
        ex.scheduleWithFixedDelay(() -> {
            try { r.run(); }
            catch (HypixelApi.Paused p) { LOG.debug("{}", p.getMessage()); }
            catch (Throwable t) { LOG.warn("Tache : {}", t.toString()); }
        }, initialSec, periodSec, TimeUnit.SECONDS);
    }

    /** Requete aux prix : seulement quand elle sert (sur Hypixel, ou menu du mod ouvert), et tout de suite a l'arrivee. */
    private void online(Task r, long periodSec) {
        long[] next = {0};
        safeLater(() -> {
            long now = System.currentTimeMillis();
            if (now < next[0] || !inUse()) return;
            next[0] = now + periodSec * 1000;
            r.run();
        }, 5, 5);
    }

    private boolean inUse() {
        Minecraft mc = Minecraft.getInstance();
        Object scr = currentScreen(mc);
        if (scr instanceof SkyFlipScreen || scr instanceof SplashScreen) return true;
        var con = mc.getConnection(); // [API MC]
        if (con == null) return false;
        var server = mc.getCurrentServer(); // [API MC]
        return (con.serverBrand() + " " + (server == null ? "" : server.ip)).toLowerCase(Locale.ROOT).contains("hypixel");
    }

    // ---------------------------------------------------------------- acces pour l'ecran

    public Ui.Page page(String id) {
        if (id.equals("hist")) return histPage();
        Ui.Page p = pages.get(id);
        if (p != null) return p;
        String title = id;
        for (String[][] l : new String[][][]{Ui.TABS, Ui.SETTINGS}) for (String[] t : l) if (t[0].equals(id)) title = t[1];
        return new Ui.Page(id, title, switch (id) {
                    case "hud" -> "";
                    case "notifs" -> "";
                    case "prefs" -> "";
                    case "calc" -> "";
                    default -> status;
                }, new String[]{"", "", "", ""}, new int[]{40, 20, 20, 20}, List.of(),
                "Chargement (" + status + "). Reviens dans quelques secondes.");
    }

    /** Farmer montre les crafts possibles avec cet item ; "" = la page normale. */
    private volatile String using = "";

    String using() { return using; }

    /** Calcule la page « uses » en arriere-plan, et la garde a jour avec les prix. */
    void use(String id) {
        using = Ids.norm(id);
        synchronized (usesLock) { pages.remove("uses"); }
        if (!using.isEmpty()) ex.execute(() -> { buildUses(); version.incrementAndGet(); });
    }

    private final Object usesLock = new Object();

    private void buildUses() {
        String id = using;
        if (id.isEmpty() || advisor == null || prices == null) return;
        Ui.Page p = Views.uses(ctx(), id);
        synchronized (usesLock) { if (id.equals(using)) pages.put("uses", p); }
    }

    /** Recherche en cours dans Farmer, "" sinon. */
    private volatile String finding = "";

    /** Calcule en arriere-plan la page « find » : tous les crafts qui portent ce nom. */
    void find(String query) {
        if (query.equals(finding)) return;
        finding = query;
        if (query.isEmpty()) synchronized (usesLock) { pages.remove("find"); }   // sinon l'ancienne liste reste le temps de calculer
        else ex.execute(() -> { if (query.equals(finding)) { buildFind(); version.incrementAndGet(); } });
    }

    private void buildFind() {
        String q = finding;
        if (q.isEmpty() || advisor == null || prices == null) return;
        Ui.Page p = Views.find(ctx(), q);
        synchronized (usesLock) { if (q.equals(finding)) pages.put("find", p); }
    }

    /** Matiere premiere : elle se farme, elle ne se fabrique pas. */
    boolean raw(String id) { Advisor a = advisor; return a != null && a.raw(Ids.norm(id)); }

    /** L'item sert dans au moins un craft. */
    boolean hasUses(String id) { Advisor a = advisor; return a != null && a.hasUses(Ids.norm(id)); }

    /** Items a fabriquer, ou qui servent a fabriquer, dont le nom correspond a ce que le joueur tape. */
    List<String> suggest(String query) {
        Advisor a = advisor;
        return a == null ? List.of() : Ui.suggest(a.items(), this::itemName, query, 7);
    }

    /** Les donnees de cette page sont arrivees. */
    boolean ready(String id) { return id.equals("hist") || pages.containsKey(id); }

    /** Aucun sack ni rangement lu : le joueur decouvre le mod. */
    boolean newcomer() { synchronized (lock) { return sack.guis.isEmpty() && sack.items.isEmpty() && sack.storage.boxes.isEmpty(); } }

    String status() { return status; }

    /** Prix a mettre pour passer devant les autres vendeurs : 0,1 de moins au Bazaar, 1 de moins a l'AH ; 0 si inconnu. */
    double sellPrice(String id) {
        PriceBook p = prices;
        PriceBook.Bz b = p == null ? null : p.bz(id);
        if (b != null) return b.lowestAsk() > 0.2 ? Math.round((b.lowestAsk() - 0.1) * 10) / 10.0 : 0;
        Double bin = p == null ? null : p.ahBin(id);
        return bin == null || bin < 2 ? 0 : Math.floor(bin) - 1;
    }

    /** Petit son du menu. */
    void click() {
        if (cfg.clicks) Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(), 1.15F, 0.12F)); // [API MC]
    }

    /** Page avec les filtres de tranche de prix / prix suspects appliques (c'est ce que voit le joueur). */
    public Ui.Page filteredPage(String id) { return Ui.sorted(Ui.filter(Ui.market(page(id), cfg, prices), cfg), cfg); }

    /** L'item est visible avec le filtre Bazaar / AH choisi. */
    boolean inMarket(String id) { PriceBook p = prices; return cfg.market.isEmpty() || p == null || cfg.market.equals(p.market(id)); }

    public Config config() { return cfg; }

    /** Un reglage a change depuis l'interface : on sauvegarde (hors thread du jeu). */
    public void configChanged() { ex.execute(this::saveConfig); }

    ItemIcons icons() { return icons; }

    /** true quand un vrai item Hypixel (modele hypixel_skyblock) a ete vu : le pack de ressources du serveur est donc charge. */
    private volatile boolean packSeen = false;

    boolean useModels() { return cfg.useServerModels || packSeen || hypixelPackLoaded(); }

    private volatile boolean packLoaded;
    private volatile long packCheckAt;

    /**
     * Le resource pack Hypixel est-il charge ? (namespace "hypixel_skyblock" present). Avant, on ne le savait qu'apres avoir
     * ouvert un menu dans la session : au lancement, les ~1450 items a modele Hypixel s'affichaient en initiales.
     * Verifie au plus toutes les 3 s (le pack arrive / part avec le serveur).
     */
    private boolean hypixelPackLoaded() {
        long now = System.currentTimeMillis();
        if (now - packCheckAt > 3000) {
            packCheckAt = now;
            try { packLoaded = Minecraft.getInstance().getResourceManager().getNamespaces().contains("hypixel_skyblock"); } // [API MC]
            catch (Throwable t) { packLoaded = false; }
        }
        return packLoaded;
    }

    void setFarmCrafts(String id, long n) {
        if (cfg.farmCrafts == null) cfg.farmCrafts = new java.util.LinkedHashMap<>();
        synchronized (lock) { if (n <= 0) cfg.farmCrafts.remove(Ids.norm(id)); else cfg.farmCrafts.put(Ids.norm(id), n); }
        if (cfg.tracks.containsKey(pinKey("farm", id))) trackRefresh.add(pinKey("farm", id));   // le suivi HUD prendra les nouvelles quantites
        dirty.set(true);
        configChanged();
    }

    long farmCrafts(String id) { return cfg.farmCrafts == null ? 0 : cfg.farmCrafts.getOrDefault(Ids.norm(id), 0L); }

    boolean isPriceBlacklisted(String id) { return cfg.priceBlacklist != null && cfg.priceBlacklist.contains(Ids.norm(id)); }

    /** Masque / remet un item dans la page Prix. */
    void togglePriceBlacklist(String id) {
        String n = Ids.norm(id);
        if (cfg.priceBlacklist == null) cfg.priceBlacklist = new java.util.LinkedHashSet<>();
        synchronized (lock) { if (!cfg.priceBlacklist.remove(n)) cfg.priceBlacklist.add(n); }
        dirty.set(true);
        configChanged();
    }

    String skullTexture(String id) { return repo.skulls.get(Ids.norm(id)); }

    private final Map<String, String> sackItems = new HashMap<>();

    /** Id de l'item du sack ("Fishing Sack" -> LARGE_FISHING_SACK) pour afficher sa vraie image, ou null. Thread du jeu seulement. */
    String sackItem(String title) {
        String hit = sackItems.get(title);
        if (hit != null || repo.idToName.isEmpty()) return hit == null || hit.isEmpty() ? null : hit;
        String best = "";
        for (Map.Entry<String, String> e : repo.idToName.entrySet())
            if (e.getKey().endsWith("_SACK") && SackParse.sameSack(e.getValue(), title) && (best.isEmpty() || e.getKey().startsWith("LARGE_"))) best = e.getKey();
        sackItems.put(title, best);
        return best.isEmpty() ? null : best;
    }

    /** Nom affiche d'un item (NEU), ou l'id si inconnu. */
    String itemName(String id) { String n = repo.displayName(id); return n == null || n.isEmpty() ? id : n; }

    boolean isBlacklisted(String id) { return cfg.farmBlacklist != null && cfg.farmBlacklist.contains(Ids.norm(id)); }

    /** Ajoute / retire un item de la black list de "A farmer" puis reconstruit les pages. */
    // ---- epingles, suivi d'objectifs (A farmer)
    private static String pinKey(String page, String id) { return page + "|" + Ids.norm(id); }
    boolean isPinned(String page, String id) { return cfg.pins.contains(pinKey(page, id)); }

    /** Le suivi a-t-il sa fenetre a l'ecran ? Seulement ce qui reste a farmer, sauf si le joueur l'a cache. */
    private static boolean onHud(String key, Track t) { return key.startsWith("farm|") && !t.hidden; }

    boolean onHud(String page, String id) { Track t = track(page, id); return t != null && onHud(pinKey(page, id), t); }

    /** Affiche ou cache la fenetre d'un suivi, sans l'arreter. */
    void toggleHud(String page, String id) {
        Track t = track(page, id);
        if (t == null) return;
        t.hidden = !t.hidden;
        dirty.set(true);
    }

    /** Epingler = suivre : les etapes d'un craft avancent seules (Track). */
    void togglePin(String page, Ui.Card card) {
        String k = pinKey(page, card.id());
        synchronized (lock) {   // le HUD et la sauvegarde parcourent ces listes
            if (cfg.pins.remove(k)) cfg.tracks.remove(k);
            else {
                cfg.pins.add(k);
                if (!card.steps().isEmpty()) {
                    Track t = Track.of(card.steps(), this::owned);
                    String via = using.isEmpty() ? finding.isEmpty() ? "" : Views.raw(advisor, this::itemName, finding) : using;
                    if (page.equals("farm") && !card.id().equals(via) && card.steps().stream().anyMatch(s -> s.item().equals(via))) t.via = via;
                    cfg.tracks.put(k, t);
                }
            }
        }
        dirty.set(true);
        configChanged();
    }

    /** Quantite possedee, sacks et rangements compris. */
    long owned(String id) { synchronized (lock) { return sack.get(id) + sack.storage.get(id); } }

    Track track(String page, String id) { synchronized (lock) { return cfg.tracks.get(pinKey(page, id)); } }

    private long lastCommand;

    /** Clic du joueur : ouvre le menu du jeu qui correspond (recette, Bazaar ou recherche AH). */
    void run(String command) {
        Minecraft mc = Minecraft.getInstance();
        mc.gui.setScreen(null);
        long now = System.currentTimeMillis();
        if (mc.getConnection() == null || now - lastCommand < 1000) return;   // un clic = une commande, jamais une rafale
        lastCommand = now;
        mc.getConnection().sendCommand(command); // [API MC]
    }

    void openRecipe(String id) { run("viewrecipe " + Ids.norm(id).replaceFirst("-(\\d+)$", ":$1")); }

    boolean onBazaar(String id) { PriceBook p = prices; return p != null && p.hasBz(id); }

    void openMarket(String id) {
        String n = Ids.stripColor(itemName(id)).replaceAll("[^\\x20-\\x7E]", "").trim();
        if (n.startsWith("Livre ")) n = n.substring(6).replaceFirst(" [IVX]+$", "");   // le jeu ne connait que le nom de l'enchantement
        run((onBazaar(id) ? "bz " : "ahs ") + n);
    }
    boolean isHidden(String page, String id) { return cfg.blacklist != null && cfg.blacklist.contains(page + "|" + Ids.norm(id)); }

    /** Blackliste / remet un item dans une page. */
    void toggleHidden(String page, String id) {
        String k = page + "|" + Ids.norm(id);
        synchronized (lock) {
            if (cfg.blacklist == null) cfg.blacklist = new java.util.LinkedHashSet<>();
            if (!cfg.blacklist.remove(k)) cfg.blacklist.add(k);
        }
        configChanged();
    }

    /** Suivis a l'ecran : ce qu'il reste a farmer pour chaque craft epingle dans Farmer. Un suivi fini s'efface au bout d'une minute. */
    List<Toasts.Goal> goalsView() {
        List<Toasts.Goal> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        if (cfg.meter && !meter.idle(now)) {
            double h = meter.perHour();
            List<Toasts.GoalRow> rows = new ArrayList<>();
            for (var e : meter.top(3)) rows.add(new Toasts.GoalRow(e.getKey(), itemName(e.getKey()), "+" + Toasts.num(e.getValue()), false));
            out.add(new Toasts.Goal("farm", "Farm", (meter.coins() < 0 ? "" : "+") + Fmt.coins(meter.coins()), Double.isNaN(h) ? "Calcul du gain par heure..." : Fmt.coins(h) + " par heure, depuis " + Fmt.duration(meter.activeMs() / 1000), rows, "", false));
        }
        synchronized (lock) {
            for (Map.Entry<String, Track> e : cfg.tracks.entrySet()) {
                Track t = e.getValue();
                if (!onHud(e.getKey(), t) || t.finishedAt > 0 && now - t.finishedAt > 60_000) continue;
                List<Toasts.GoalRow> rows = new ArrayList<>();
                for (Track.Step s : t.current()) {
                    long have = t.have(s, this::owned), need = t.need(s);
                    rows.add(new Toasts.GoalRow(s.item, itemName(s.item), Toasts.num(have) + " / " + Toasts.num(need), have >= need));
                }
                Track.Step next = t.next();
                String id = e.getKey().substring(e.getKey().indexOf('|') + 1);
                out.add(new Toasts.Goal(id, itemName(id), t.stage() + " / " + t.stages(), stageName(t), rows,
                        next == null ? "" : "Ensuite : " + (next.kind.equals("FORGE") ? "forger " : "fabriquer ") + itemName(next.item), t.finishedAt > 0));
            }
        }
        return out;
    }

    /** "À farmer", "À fabriquer" ou "À forger" : ce que demande l'etape en cours. */
    static String stageName(Track t) {
        List<Track.Step> cur = t.current();
        return cur.isEmpty() ? "" : cur.get(0).get() ? "À farmer" : cur.get(0).kind.equals("FORGE") ? "À forger" + (cur.get(0).seconds > 0 ? " (" + Fmt.duration(cur.get(0).seconds) + ")" : "") : "À fabriquer";
    }
    /** Items epingles dont le nombre de crafts vient de changer : leur suivi est recalcule a la prochaine reconstruction. */
    private final Set<String> trackRefresh = java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Un craft epingle sans suivi (ex. avant la mise a jour), ou dont le nombre de crafts a change, reprend les etapes de sa
     * carte. Si la carte n'est plus proposee, l'ancien suivi reste.
     */
    private void syncTracks() {
        synchronized (lock) { if (!sack.storage.boxes.containsKey(Storage.INVENTORY)) return; }   // sinon ce qu'il a deja sur lui passerait pour fabrique
        for (String key : new ArrayList<>(cfg.pins)) {
            String page = key.substring(0, key.indexOf('|'));
            if (!page.equals("farm") && !page.equals("craft") || cfg.tracks.containsKey(key) && !trackRefresh.contains(key)) continue;
            Track old = track(page, key.substring(page.length() + 1));
            boolean via = page.equals("farm") && old != null;   // trouve par une recherche : sa carte n'est peut-etre pas dans Farmer
            Ui.Page p = pages.get(via ? "pins" : page);
            if (p == null) continue;
            for (Ui.Section sec : p.sections()) for (Ui.Card c : sec.cards()) {
                if (c.steps().isEmpty() || !pinKey(page, c.id()).equals(key)) continue;
                synchronized (lock) { if (cfg.pins.contains(key) && (trackRefresh.remove(key) || !cfg.tracks.containsKey(key))) {
                    Track t = Track.of(c.steps(), this::owned);
                    if (via) { t.via = old.via; t.hidden = old.hidden; }
                    cfg.tracks.put(key, t);
                } }
            }
        }
    }
    private boolean tracksSeeded = false;

    /** Un craft suivi depuis Farmer dont tout est reuni devient un suivi de Fabriquer (appele sous le verrou). */
    private void moveReady() {
        for (String k : new ArrayList<>(cfg.tracks.keySet())) {
            Track t = cfg.tracks.get(k);
            if (!k.startsWith("farm|") || !t.gets().stream().allMatch(s -> s.done)) continue;
            String to = "craft|" + k.substring(5);
            int at = cfg.pins.indexOf(k);
            cfg.tracks.remove(k);
            if (cfg.pins.contains(to)) { cfg.pins.remove(k); continue; }
            cfg.tracks.put(to, t);
            if (at >= 0) cfg.pins.set(at, to);
            dirty.set(true);
        }
    }

    /** Fait avancer les suivis avec ce que le joueur possede maintenant ; previent quand une etape se finit. */
    private void updateTracks() {
        List<Runnable> say = new ArrayList<>();
        boolean first = !tracksSeeded;   // avance pendant que le jeu etait ferme : pas de popup
        tracksSeeded = true;
        synchronized (lock) {
            for (Map.Entry<String, Track> e : cfg.tracks.entrySet()) {
                Track t = e.getValue();
                int before = t.stage();
                boolean was = t.finishedAt > 0;
                t.update(this::owned, System.currentTimeMillis());
                String name = itemName(e.getKey().substring(e.getKey().indexOf('|') + 1));
                if (t.finishedAt > 0 && !was) say.add(() -> notify(cfg.nGoal, "\u2713 " + name, "Terminé, tu peux le vendre.", Toasts.GOOD));
                else if (t.stage() > before) {
                    String next = stageName(t) + " : " + itemName(t.current().get(0).item);
                    say.add(() -> notify(cfg.nGoal, name, next, Toasts.GOOD));
                }
            }
            moveReady();
        }
        if (!first) say.forEach(Runnable::run);
    }
    void toggleBlacklist(String id) {
        String n = Ids.norm(id);
        if (cfg.farmBlacklist == null) cfg.farmBlacklist = new java.util.LinkedHashSet<>();
        synchronized (lock) { if (!cfg.farmBlacklist.remove(n)) cfg.farmBlacklist.add(n); }
        dirty.set(true);
        configChanged();
    }

    /** Vrais ItemStacks vus dans tes menus (sacks, coffres, inventaire) : ce sont eux qui donnent les bonnes images. */
    private final Map<String, ItemStack> harvest = new java.util.concurrent.ConcurrentHashMap<>();

    ItemStack harvested(String id) { return harvest.get(Ids.norm(id)); }

    int harvestedCount() { return harvest.size(); }

    private void harvestStack(String id, ItemStack st) {
        if (id == null || st == null || st.isEmpty()) return;
        if (!packSeen) {
            try { Object m = st.get(DataComponents.ITEM_MODEL); if (m != null && m.toString().contains("hypixel_skyblock")) packSeen = true; } catch (Throwable ignored) { }
        }
        if (harvest.size() > 4000) return;
        if (harvest.containsKey(id)) return;
        try { harvest.put(id, st.copy()); } catch (Throwable ignored) { }
    }

    /** Lit la taxe Bazaar du joueur ("Your Tax Rate") dans les menus ouverts. */
    private void readLore(ItemStack st) {
        ItemLore lore = st.get(DataComponents.LORE); // [API MC]
        if (lore == null) return;
        List<String> lines = new ArrayList<>();
        for (Component l : lore.lines()) lines.add(l.getString());
        for (String l : lines) {
            double r = SackParse.parseTaxRate(l);
            if (r > 0 && (Math.abs(r - cfg.bzTax) > 1e-9 || !cfg.bzTaxDetected)) {
                cfg.bzTax = r; cfg.bzTaxDetected = true;
                dirty.set(true); configChanged();
                notify(cfg.nTax, "Taxe Bazaar lue dans ton jeu", String.format(java.util.Locale.ROOT, "%.3f", r * 100) + " %", Toasts.INFO);
            }
        }
    }

    private void harvestScreen(AbstractContainerScreen<?> acs) {
        for (Slot s : acs.getMenu().slots) { // [API MC]
            ItemStack st = s.getItem();
            if (st.isEmpty()) continue;
            readLore(st);
            CustomData cd = st.get(DataComponents.CUSTOM_DATA); // [API MC]
            if (cd == null) continue;
            String id = cd.copyTag().getStringOr("id", ""); // [API MC]
            if (!id.isEmpty()) harvestStack(Ids.norm(id), st);
        }
    }

    // ---------------------------------------------------------------- rangements : inventaire, ender chest, backpacks

    private AbstractContainerScreen<?> boxScreen;
    /** L'inventaire a change : les pages suivront a la prochaine mise a jour des prix, ou tout de suite si le menu est ouvert. */
    private volatile boolean inventoryDirty;

    /** Lit l'inventaire et le rangement ouvert, puis fait avancer les suivis. Toutes les 10 ticks, dans le thread du jeu. */
    private void scanStorage(Minecraft mc) {
        if (mc.player == null) return;
        AbstractContainerScreen<?> now = currentScreen(mc) instanceof AbstractContainerScreen<?> acs ? acs : null;
        if (boxScreen != null && boxScreen != now) scanBox(boxScreen);   // derniere lecture : ce qui a bouge juste avant la fermeture
        boxScreen = now != null && Storage.boxOf(now.getTitle().getString()) != null ? now : null;
        if (boxScreen != null) scanBox(boxScreen);
        else if (now != null && Ids.stripColor(now.getTitle().getString()).trim().equals("Storage")) scanStorageMenu(now);
        Map<String, Long> in = new java.util.LinkedHashMap<>();
        boolean skyblock = false;   // sans item SkyBlock (lobby, changement de serveur), on garde la derniere lecture
        for (int i = 0; i < 36; i++) skyblock |= count(mc.player.getInventory().getItem(i), in); // [API MC]
        if (skyblock) synchronized (lock) { if (sack.storage.put(Storage.INVENTORY, in, System.currentTimeMillis())) inventoryDirty = true; }
        updateTracks();
    }

    /** Ajoute un item a la liste ; faux si ce n'est pas un item SkyBlock. */
    private boolean count(ItemStack st, Map<String, Long> into) {
        CustomData cd = st.isEmpty() ? null : st.get(DataComponents.CUSTOM_DATA); // [API MC]
        if (cd == null) return false;
        net.minecraft.nbt.CompoundTag t = cd.copyTag();
        String id = t.getStringOr("id", "");
        if (id.isEmpty()) return false;
        Map<String, Integer> ench = new HashMap<>();
        net.minecraft.nbt.CompoundTag en = t.getCompoundOrEmpty("enchantments"); // [API MC]
        for (String k : en.keySet()) ench.put(k, en.getIntOr(k, 1));
        String n = Storage.countedId(id, t.keySet(), ench);
        ItemLore lore = st.get(DataComponents.LORE);
        if (!n.isEmpty() && lore != null) for (Component l : lore.lines()) if (l.getString().contains("Soulbound")) n = "";   // invendable
        if (!n.isEmpty()) into.merge(n, (long) st.getCount(), Long::sum);
        return true;
    }

    private void scanBox(AbstractContainerScreen<?> acs) {
        String box = Storage.boxOf(acs.getTitle().getString());
        Map<String, Long> in = new java.util.LinkedHashMap<>();
        boolean loaded = false;   // a l'ouverture, le menu est vide le temps que le serveur envoie son contenu
        for (Slot s : acs.getMenu().slots) {
            if (s.container instanceof net.minecraft.world.entity.player.Inventory) continue; // [API MC]
            loaded |= s.hasItem();
            count(s.getItem(), in);
        }
        if (!loaded) return;
        synchronized (lock) {
            if (!sack.storage.boxes.containsKey(box))   // jamais lu : son contenu etait deja la, il ne vient pas d'etre fabrique
                for (Track t : cfg.tracks.values()) for (Track.Step s : t.crafts()) s.base += in.getOrDefault(s.item, 0L);
            if (!sack.storage.put(box, in, System.currentTimeMillis())) return;
        }
        dirty.set(true);
        sackDirty.set(true);
    }

    /** Menu Storage : quels rangements possede le joueur. Oublie ceux qui n'y sont plus. */
    private void scanStorageMenu(AbstractContainerScreen<?> acs) {
        Set<String> found = new java.util.TreeSet<>();
        for (Slot s : acs.getMenu().slots) {
            ItemStack st = s.getItem();
            if (st.isEmpty() || st.getItem().toString().endsWith("stained_glass_pane")) continue;   // vitre = emplacement verrouille
            String box = Storage.boxInMenu(st.getHoverName().getString());
            if (box != null) found.add(box);
        }
        synchronized (lock) { if (!sack.storage.owned(found)) return; }
        dirty.set(true);
        sackDirty.set(true);
    }

    Icons.Spec iconSpec(String id) {
        Icons.Spec s = repo.icons.get(Ids.norm(id));
        return s != null ? s : Ids.norm(id).startsWith("ENCHANTMENT_") ? Icons.of("minecraft:enchanted_book", 0, "") : Icons.UNKNOWN;
    }

    /** Couleur de rarite (ARGB) d'apres le nom affiche NEU, ou 0 pour un item commun / inconnu. */
    int rarityArgb(String id) {
        Character c = repo.nameColor.get(Ids.norm(id));
        if (c == null) return 0;
        return switch (c) {
            case 'a' -> 0xFF55FF55; case '9' -> 0xFF5555FF; case '5' -> 0xFFAA00AA; case '6' -> 0xFFFFAA00;
            case 'd' -> 0xFFFF55FF; case 'b' -> 0xFF55FFFF; case 'c' -> 0xFFFF5555; case 'e' -> 0xFFFFFF55;
            case '3' -> 0xFF00AAAA; case '2' -> 0xFF00AA00; case '4' -> 0xFFAA0000;
            default -> 0;
        };
    }

    public long version() { return version.get(); }

    public long pricesAgeSec() { return pricesAt == 0 ? -1 : (System.currentTimeMillis() - pricesAt) / 1000; }

    // ---------------------------------------------------------------- donnees

    private void loadData() {
        boolean off = official.load(dir.resolve("official-items.json"));
        try {
            repo.load(dir.resolve("neu-repo.zip"));
            if (off) repo.mergeNames(official.idToName);
            status = "NEU " + repo.neuVersion + " | items officiels : " + (off ? official.ids.size() + " (v" + official.version + ")" : "indisponibles")
                    + " | " + repo.recipes.size() + " recettes (" + repo.filteredOut + " impossibles écartées)";
        } catch (Exception e) {
            status = "recettes indisponibles : " + e.getMessage();
            LOG.warn("Recettes", e);
            ex.schedule(this::loadData, 60, TimeUnit.SECONDS);   // sinon rien avant 6 h (ex. pas de reseau au lancement)
        }
        rebuildAdvisor();
        dirty.set(true);
    }

    /** Prix habituel d'un item : le plus bas entre sa moyenne sur 24 h et ce que les joueurs paient vraiment a l'AH. NaN si aucun des deux n'est connu. */
    private double usualPrice(String id) {
        double avg = hist.baseline(id, System.currentTimeMillis(), cfg.riskMinHistoryHours), paid;
        synchronized (ahVol) { paid = ahVol.usualPaid(id); }
        return Double.isNaN(avg) ? paid : Double.isNaN(paid) ? avg : Math.min(avg, paid);
    }

    private PriceBook newBook() {
        PriceBook p = new PriceBook();
        p.setNpc(official.npc);
        Map<String, Double> known = new java.util.concurrent.ConcurrentHashMap<>();   // demande des milliers de fois par calcul ; refait a chaque Bazaar
        p.setAhSalesSource(id -> known.computeIfAbsent(id, k -> {
            synchronized (ahVol) { return ahVol.salesPerDay(k, System.currentTimeMillis()); }
        }));
        Map<String, Double> usual = new java.util.concurrent.ConcurrentHashMap<>();
        p.setUsualSource(id -> usual.computeIfAbsent(id, this::usualPrice));
        return p;
    }

    /** Recree le moteur : recettes validees contre la liste officielle + IDs du Bazaar. */
    private void rebuildAdvisor() {
        PriceBook p = prices;
        if (p == null || repo.recipes.isEmpty()) return;
        p.setNpc(official.npc);
        List<com.skyflip.core.Recipe> list = new ArrayList<>(repo.recipes);
        String info = list.size() + " recettes";
        if (!official.ids.isEmpty()) {
            Set<String> known = new HashSet<>(official.ids);
            known.addAll(p.bzIds());
            known.addAll(p.ahIds());   // pets craftes, Charcoal : en vente, mais absents de la liste officielle
            RecipeFilter.Validation v = RecipeFilter.validate(list, known);
            if (v.applied()) {
                list = v.kept();
                info = list.size() + " recettes valides (" + v.removed().size() + " obsolètes retirées)";
            } else {
                info = list.size() + " recettes (validation ignorée : " + v.reason() + ")";
            }
        }
        recipeInfo = info;
        advisor = new Advisor(p, cfg, list);
        Set<String> rel = new HashSet<>();
        for (com.skyflip.core.Recipe r : list) {
            rel.add(Ids.norm(r.output()));
            for (String ing : r.ingredients().keySet()) rel.add(Ids.norm(ing));
        }
        relevant = rel;
    }

    private void refreshBazaar() throws Exception {
        PriceBook fresh = newBook();
        long hyAt = api.loadBazaar(fresh);
        if (hyAt < 0 || hyAt > 0 && hyAt == bazaarAt) return;   // Hypixel n'a pas encore publie de nouveaux prix : rien de neuf (pas de faux point de courbe)
        bazaarAt = hyAt;
        ahSnapshot.forEach(fresh::putAhOffers);
        prices = fresh;
        rebuildAdvisor();
        long now = System.currentTimeMillis();
        for (String id : fresh.bzIds()) {
            PriceBook.Bz b = fresh.bz(id);
            if (b != null) { hist.observe(id, b.lowestAsk(), now); curves.observe(id, b.lowestAsk(), b.highestBid(), now); }   // moyenne (pics) + courbes
        }
        pricesAt = hyAt > 0 ? Math.min(hyAt, now) : now;   // age affiche = age reel des donnees Hypixel
        Map<String, Double> uv = new HashMap<>();
        synchronized (lock) {
            Set<String> ids = new HashSet<>(sack.items.keySet());
            ids.addAll(portfolio.lots.keySet());
            for (String id : ids) {
                PriceBook.Valuation v = fresh.sell(id, cfg);
                if (v != null) uv.put(id, v.netPerUnit());
            }
        }
        watch.update(uv, now, cfg.priceMovePct);
        dirty.set(true);
    }

    private void refreshBins() throws Exception {
        Map<String, double[][]> snap = api.lowestBins();
        if (snap == null) return;
        ahSnapshot = snap;
        long nowBin = System.currentTimeMillis();
        Set<String> rel = new HashSet<>(relevant);
        synchronized (lock) { rel.addAll(sack.items.keySet()); rel.addAll(portfolio.lots.keySet()); }
        for (String id : rel) {
            double[][] v = snap.get(id);
            if (v != null && v[0][0] > 0 && !(prices != null && prices.hasBz(id))) hist.observe(id, v[0][0], nowBin);
        }
        PriceBook cur = prices;
        if (cur != null) snap.forEach(cur::putAhOffers);
        dirty.set(true);
    }

    /** Derpy maire = taxes x4 : les gains affiches doivent en tenir compte. API injoignable : on garde la derniere valeur. */
    private void checkMayor() throws Exception {
        Boolean quad = api.quadTaxes();
        if (quad == null) return;
        double m = quad ? 4 : 1;
        if (m == cfg.taxMult) return;
        cfg.taxMult = m;
        dirty.set(true);
    }

    private void pollEnded() throws Exception {
        List<HypixelApi.Sale> sold = api.fetchEnded(); // reseau, hors verrou
        long now = System.currentTimeMillis();
        synchronized (ahVol) {
            for (HypixelApi.Sale s : sold) ahVol.recordSale(s.item(), s.price(), now);
            ahVol.observe(now);
        }
    }

    private void saveSackIfDirty() {
        if (!sackDirty.getAndSet(false)) return;
        synchronized (saving) {
            String s;
            synchronized (lock) { s = store.json(sack); }
            store.write("sack.json", s);
        }
    }

    /** Une seule ecriture a la fois. Pris AVANT `lock`, que le jeu attend a chaque image : jamais d'acces au disque sous `lock`. */
    private final Object saving = new Object();

    private void saveConfig() {
        synchronized (saving) {
            String c;
            synchronized (lock) { c = store.json(cfg); }
            store.write("config.json", c);
        }
    }

    private void saveAll() {
        saveConfig();
        synchronized (saving) {
            String p, s, a;
            synchronized (lock) { p = store.json(portfolio); s = store.json(sack); }
            synchronized (ahVol) { a = store.json(ahVol); }
            store.write("portfolio.json", p);
            store.write("sack.json", s);
            store.write("ah_volume.json", a);
            store.save("price_history.json", hist.copy());
            synchronized (log) { a = store.json(log); }
            store.write("notifs.json", a);
        }
    }

    // ---------------------------------------------------------------- derniere visite

    private boolean menuOpen;

    void menuOpened() {
        ex.execute(() -> { if (!menuOpen) { menuOpen = true; visits.open(System.currentTimeMillis()); dirty.set(true); } });
    }

    void menuClosed() {
        ex.execute(() -> {
            menuOpen = false;
            Map<String, double[]> now = prices == null ? Map.of() : stockValues(ctx());
            if (now.isEmpty()) return;                          // prix ou sacks pas encore la : on garde la visite d'avant
            visits.close(new Visits.Snap(System.currentTimeMillis(), now));
            synchronized (saving) { store.save("visits.json", visits); }
        });
    }

    /** id -> {quantite, valeur a l'unite} ; 0 pour un item jamais vendu a l'AH : son prix n'est pas sur. */
    private Map<String, double[]> stockValues(Views.Ctx c) {
        Map<String, double[]> m = new HashMap<>();
        if (ahSnapshot.isEmpty()) return m;                     // sans les prix de l'AH, la moitie du stock manquerait
        c.sack().forEach((id, q) -> {
            PriceBook.Valuation v = c.pb().sell(id, cfg);
            if (q > 0) m.put(id, new double[]{q, v == null || !v.volumeKnown() ? 0 : v.netPerUnit()});
        });
        return m;
    }

    // ---------------------------------------------------------------- tendance des prix

    private final Map<String, Double> trends = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile PriceBook trendsOf;

    /** Evolution du prix depuis environ une heure (0.03 = +3 %), NaN si pas encore mesuree. Calculee une fois par mise a jour des prix. */
    double trend(String id) {
        PriceBook p = prices;
        if (p == null) return Double.NaN;
        if (trendsOf != p) { trends.clear(); trendsOf = p; }
        return trends.computeIfAbsent(Ids.norm(id), k -> {
            PriceBook.Bz b = p.bz(k);
            double[] then = b == null || b.lowestAsk() <= 0 ? null : curves.askThen(k, 3600_000L, System.currentTimeMillis());
            return then == null ? Double.NaN : b.lowestAsk() / then[0] - 1;
        });
    }

    double priceNow(String id) { return Views.priceNow(prices, id); }

    /** price <= 0 : retire l'alerte. Le sens est deduit du prix actuel. */
    void setTarget(String id, double price) {
        synchronized (lock) {
            if (price <= 0) cfg.targets.remove(Ids.norm(id)); else cfg.targets.put(Ids.norm(id), new Config.Target(price, price >= priceNow(id)));
        }
        dirty.set(true);
        configChanged();
    }

    /** Donjon, Kuudra ou boss en cours, d'apres le tableau de score. */
    private volatile boolean fighting;

    private static boolean inFight(Minecraft mc) {
        if (mc.level == null) return false;
        var sb = mc.level.getScoreboard(); // [API MC]
        var side = sb.getDisplayObjective(net.minecraft.world.scores.DisplaySlot.SIDEBAR);
        if (side == null) return false;
        for (var e : sb.listPlayerScores(side))
            if (GameText.fight(net.minecraft.world.scores.PlayerTeam.formatNameForTeam(sb.getPlayersTeam(e.owner()), e.ownerName()).getString())) return true;
        return false;
    }

    // ---------------------------------------------------------------- pages (recalculees des que quelque chose change)

    /** Photo des donnees prise sous verrou (rapide) : les calculs lourds se font ensuite SANS bloquer le jeu. */
    private Views.Ctx ctx() {
        synchronized (lock) {
            SackState st = sack.copy();
            return new Views.Ctx(cfg, prices, advisor, st.all(), st, portfolio.copy(), watch,
                    id -> repo.displayName(id), System.currentTimeMillis(), status + " | " + recipeInfo, hist, curves, List.copyOf(cfg.tracks.values()));
        }
    }

    private long rebuiltAt;

    /** Menu ouvert : tout de suite. Ferme : au plus toutes les 30 s (un farm envoie sans arret des messages [Sacks]). */
    private void rebuildIfDirty() {
        Object scr = currentScreen(Minecraft.getInstance());
        boolean open = scr instanceof SkyFlipScreen || scr instanceof SplashScreen;
        if (open ? dirty.get() || inventoryDirty : dirty.get() && System.currentTimeMillis() - rebuiltAt > 30_000) rebuildPages();
    }

    private void rebuildPages() {
        if (prices == null) return;
        dirty.set(false);
        inventoryDirty = false;
        rebuiltAt = System.currentTimeMillis();
        try {
            Views.Ctx c = ctx();
            Map<String, Ui.Page> all = new java.util.concurrent.ConcurrentHashMap<>(Views.buildAll(c));
            synchronized (usesLock) { for (String k : List.of("uses", "find")) if (pages.containsKey(k)) all.put(k, pages.get(k)); pages = all; }
            buildUses();
            buildFind();
            visit = visits.base == null || ahSnapshot.isEmpty() ? null : visits.change(stockValues(c));
        }
        catch (RuntimeException e) { dirty.set(true); throw e; }   // on reessaie au prochain passage au lieu de rester sur d'anciennes pages
        syncTracks();
        version.incrementAndGet();
    }

    // ---------------------------------------------------------------- sacks : GUI

    private double unitValue(String id) {
        PriceBook p = prices;
        if (p == null) return 0;
        PriceBook.Valuation v = p.sell(id, cfg);
        return v == null ? 0 : v.netPerUnit();
    }

    private String idOf(ItemStack st, String displayName) {
        CustomData cd = st.get(DataComponents.CUSTOM_DATA); // [API MC]
        if (cd != null) {
            String id = cd.copyTag().getStringOr("id", ""); // [API MC]
            // COMMON_HOOK : Hypixel met cet id sur d'autres items du sack ; leur nom, lui, est juste
            if (!id.isEmpty() && !id.equals("COMMON_HOOK")) return Ids.norm(id);
        }
        return repo.resolveSack(displayName, prices);
    }

    private void scanGui(AbstractContainerScreen<?> acs) {
        String title = Ids.stripColor(acs.getTitle().getString()).trim();
        if (dumpArmed > 0 && acs != lastDumpScreen) {
            lastDumpScreen = acs;
            doDump(acs);
            dumpArmed--;
        }
        final String base = SackParse.baseTitle(title);
        final int[] pageInfo = SackParse.pageOf(title);
        final boolean sacksMenu = base.equalsIgnoreCase("Sack of Sacks");
        java.util.Set<String> ownedNames = new java.util.TreeSet<>();
        long now = System.currentTimeMillis();
        int items = 0, unknown = 0, approxN = 0;
        boolean anyChange = false;   // rien n'a bouge : on ne reconstruit pas les pages (economie de CPU)
        Map<String, Long> seen = new java.util.LinkedHashMap<>(); // contenu lu dans ce menu (id -> quantite)
        String gemFilter = "";
        if (base.startsWith("Gemstone")) for (Slot s : acs.getMenu().slots) {   // [API MC]
            ItemLore l = s.getItem().get(DataComponents.LORE);
            if (l != null) for (Component line : l.lines()) { String f = SackParse.gemFilter(line.getString()); if (!f.isEmpty()) gemFilter = f; }
        }
        for (Slot s : acs.getMenu().slots) { // [API MC]
            ItemStack st = s.getItem();
            if (st.isEmpty()) continue;
            ItemLore lore = st.get(DataComponents.LORE); // [API MC]
            if (lore == null) continue;
            long exact = -1, approx = -1;
            for (Component line : lore.lines()) {
                String t = line.getString();
                long e = SackParse.parseStored(t);
                if (e >= 0) { exact = e; break; }
                long a = SackParse.parseStoredApprox(t);
                if (a >= 0 && approx < 0) approx = a;
            }
            String display = Ids.stripColor(st.getHoverName().getString()).trim();
            CustomData cdSack = st.get(DataComponents.CUSTOM_DATA); // [API MC]
            if (sacksMenu && cdSack != null && cdSack.copyTag().getStringOr("id", "").endsWith("_SACK")) ownedNames.add(display);
            if (exact < 0 && approx < 0 && display.contains("Rune")) {   // Rune Sack : "I: 192/192", "II: 2/192"... une quantite par niveau
                boolean any = false;
                for (Component line : lore.lines()) {
                    long[] rt = SackParse.parseRuneTier(line.getString());
                    if (rt == null) continue;
                    any = true;
                    String rid = SackParse.runeId(display, (int) rt[0]);
                    items++;
                    seen.put(rid, rt[1]);
                    synchronized (lock) { if (sack.get(rid) != rt[1]) anyChange = true; sack.set(rid, rt[1]); }
                    readAt.put(Ids.norm(rid), now);
                }
                if (any) continue;
            }
            if (exact < 0 && approx < 0 && display.contains("Gemstone")) {   // Gemstones Sack : "Rough: 78,999 (78,999)", une ligne par qualite
                for (Component line : lore.lines()) {
                    SackParse.Gem gem = SackParse.parseGem(display, line.getString(), gemFilter);
                    if (gem == null) continue;
                    items++;
                    seen.put(gem.id(), gem.qty());
                    synchronized (lock) {
                        if (sack.get(gem.id()) != gem.qty()) anyChange = true;
                        if (gem.exact()) {
                            sack.set(gem.id(), gem.qty());
                            readAt.put(gem.id(), now);
                            portfolio.sync(gem.id(), gem.qty(), unitValue(gem.id()), now);
                        } else { sack.setApprox(gem.id(), gem.qty()); approxN++; }
                    }
                }
                continue;
            }
            if (exact < 0 && approx < 0) continue;
            long qty = exact >= 0 ? exact : approx;
            String id = idOf(st, display);
            if (id != null) repo.learn(display, id);
            harvestStack(id, st);
            items++;
            if (id == null) {
                unknown++;
                synchronized (lock) { sack.setUnknown(display, qty); }
                seen.put("?" + display, qty);
                continue;
            }
            seen.put(id, qty);
            seen.put("!" + display, 0L); // marqueur : si ce nom etait "non reconnu" avant, on l'enleve du sack
            synchronized (lock) {
                if (sack.unknown.remove(display) != null || sack.get(id) != qty) anyChange = true;
                if (exact >= 0) {
                    sack.set(id, exact);
                    readAt.put(Ids.norm(id), now);
                    portfolio.sync(id, exact, unitValue(id), now);
                } else {
                    sack.setApprox(id, approx);
                    approxN++;
                }
            }
        }
        if (sacksMenu && !ownedNames.isEmpty()) synchronized (lock) { sack.sackNames.clear(); sack.sackNames.addAll(ownedNames); }
        synchronized (lock) { sack.unknown.keySet().removeIf(n -> repo.resolveSack(n, prices) != null); }
        if (items == 0) return;
        boolean changed;
        synchronized (lock) {
            SackState.GuiInfo gi = sack.guis.computeIfAbsent(base, k -> new SackState.GuiInfo());
            gi.pagesSeen.add(pageInfo == null ? 1 : pageInfo[0]);
            gi.pagesTotal = Math.max(gi.pagesTotal, pageInfo == null ? 1 : pageInfo[1]);
            for (Map.Entry<String, Long> e : seen.entrySet()) { // une page de sack s'ajoute aux precedentes
                if (e.getKey().startsWith("!")) gi.contents.remove("?" + e.getKey().substring(1));
                else if (e.getValue() > 0) gi.contents.put(e.getKey(), e.getValue());
                else gi.contents.remove(e.getKey());
            }
            changed = gi.items != gi.contents.size() || gi.unresolved != unknown;
            gi.ts = now; gi.items = gi.contents.size(); gi.unresolved = (int) gi.contents.keySet().stream().filter(k -> k.startsWith("?")).count(); gi.approx = approxN;
            sack.lastGuiSync = now;
        }
        if (anyChange || changed) { dirty.set(true); sackDirty.set(true); }
        String sig = items + "/" + unknown;
        if (!sig.equals(lastReported.get(base))) {
            lastReported.put(base, sig);
            notify(cfg.nSacks, base + " lu", items + " items" + (unknown > 0 ? ", " + unknown + " non reconnus" : " (tous reconnus)"), Toasts.GOOD);
        }
    }

    // ---------------------------------------------------------------- sacks : chat

    /**
     * Textes de survol du message, chacun UNE seule fois : quand plusieurs morceaux du message portent le meme survol
     * (ex. "+44" et " items"), le lire a chaque fois comptait les changements en double.
     */
    private void collectHover(Component c, StringBuilder sb, java.util.Set<String> seen) {
        HoverEvent he = c.getStyle().getHoverEvent(); // [API MC]
        if (he instanceof HoverEvent.ShowText st) {
            String t = st.value().getString(); // [API MC]
            if (seen.add(t)) sb.append(t).append('\n');
        }
        for (Component sib : c.getSiblings()) collectHover(sib, sb, seen);
    }

    final com.skyflip.core.FarmMeter meter = new com.skyflip.core.FarmMeter();

    private void onChat(Component message) {
        String plain = Ids.stripColor(message.getString());
        if (!plain.startsWith("[Sacks]")) return;
        StringBuilder hover = new StringBuilder();
        collectHover(message, hover, new java.util.HashSet<>());
        long now = System.currentTimeMillis();
        int window = SackParse.windowSec(plain);
        List<com.skyflip.core.FarmMeter.Gain> got = new ArrayList<>();
        for (SackParse.Delta d : SackParse.parseDeltas(hover.toString())) {
            String id = repo.resolveSack(d.name(), prices);
            if (id != null) got.add(new com.skyflip.core.FarmMeter.Gain(id, d.qty(), unitValue(id)));
            if (id != null && !SackParse.applyDelta(readAt.getOrDefault(Ids.norm(id), 0L), now, window)) continue;   // deja compte par le menu
            synchronized (lock) {
                if (id == null) {
                    sack.applyUnknown(d.name(), d.qty());
                } else {
                    sack.apply(id, d.qty());
                    sack.syncGui(id, d.sack());   // la page Sacks suit aussi, sans rouvrir le menu
                    if (d.qty() > 0) {
                        double uv = unitValue(id);
                        if (uv > 0) portfolio.add(id, d.qty(), uv, now);
                    } else {
                        portfolio.remove(id, -d.qty());
                    }
                }
            }
        }
        meter.add(got, now, window);
        dirty.set(true);
        sackDirty.set(true);
    }

    // ---------------------------------------------------------------- pings

    /** Dernier prix annonce en baisse par item epingle. */
    private final Map<String, Double> dropped = new HashMap<>();

    /** Items epingles en baisse et prix choisis atteints. */
    private void checkPrices(PriceBook p) {
        Set<String> pinned = new LinkedHashSet<>();
        Map<String, Config.Target> hit = new HashMap<>();
        synchronized (lock) {
            for (String k : cfg.pins) pinned.add(k.substring(k.indexOf('|') + 1));
            cfg.targets.entrySet().removeIf(e -> e.getValue().hit(Views.priceNow(p, e.getKey())) && hit.put(e.getKey(), e.getValue()) == null);
        }
        hit.forEach((id, t) -> notify(cfg.nTarget, id, itemName(id) + " : prix atteint", "Il " + t.text() + " : " + Fmt.unit(Views.priceNow(p, id)) + " coins maintenant.", Toasts.WARN));
        if (!hit.isEmpty()) { saveConfig(); dirty.set(true); }
        for (String id : pinned) {
            double now = Views.priceNow(p, id), usual = hist.baseline(id, System.currentTimeMillis(), cfg.riskMinHistoryHours);
            if (now <= 0 || !(usual > 0)) continue;
            if (now > usual * (1 - cfg.dropPct / 2)) dropped.remove(id);
            else if (now <= usual * (1 - cfg.dropPct) && now <= dropped.getOrDefault(id, Double.MAX_VALUE) * 0.95) {
                dropped.put(id, now);
                notify(cfg.nDrop, id, itemName(id) + " en baisse, " + Math.round((now / usual - 1) * 100) + "%", Fmt.unit(now) + " coins au lieu de " + Fmt.unit(usual) + ".", Toasts.INFO);
            }
        }
    }

    private void checkAlerts() {
        PriceBook p = prices;
        if (p == null) return;
        checkPrices(p);
        List<Portfolio.Alert> alerts = new ArrayList<>();
        synchronized (lock) {
            for (String id : new ArrayList<>(portfolio.lots.keySet())) {
                PriceBook.Valuation v = p.sell(id, cfg);
                if (v == null) continue;
                Portfolio.Alert a = portfolio.check(id, v.netPerUnit(), cfg);
                if (a != null) alerts.add(a);
            }
        }
        for (Portfolio.Alert a : alerts) {
            PriceBook.Valuation v = p.sell(a.item(), cfg);
            double perDay = v == null || v.demandPerDay() < 0 ? -1 : v.demandPerDay() * (v.bazaar() ? cfg.fillShare : cfg.ahFillShare);
            String advice;
            if (perDay < 0) advice = "§eVolume inconnu : vérifie le marché avant de vendre.";
            else {
                double days = a.qty() / Math.max(perDay, 1e-9);
                advice = days <= cfg.maxDaysToSell
                        ? "§aConseil : vends maintenant " + (v.bazaar() ? "en sell offer" : "en BIN") + " (écoulement : " + Fmt.days(days) + ")."
                        : "§eConseil : vends par tranches d'environ " + Fmt.exact((long) perDay) + "/jour (tout écouler = " + Fmt.days(days) + ").";
            }
            String risk = riskNote(a.item());
            notify(cfg.nRise, a.item(), repo.displayName(a.item()) + " en hausse, +" + Math.round(a.risePct() * 100) + "%",
                    Fmt.coins(a.basis()) + " -> " + Fmt.coins(a.current()) + " l'unité, " + Fmt.exact(a.qty()) + " en stock\nGain potentiel : " + Fmt.coinsExact(a.gain())
                    + "\n" + Ids.stripColor(advice), Toasts.WARN);
            if (risk != null) notify(cfg.nSuspect, a.item(), repo.displayName(a.item()) + " : prix suspect", risk, Toasts.BAD);
        }
        if (!alerts.isEmpty()) dirty.set(true);
    }

    private String riskNote(String id) {
        try {
            PriceBook p = prices;
            if (p == null) return null;
            var r = Risk.assess(id, p, hist, cfg, System.currentTimeMillis());
            return Risk.suspect(r) ? Risk.text(r) : null;
        } catch (Throwable t) { return null; }
    }

    // ---------------------------------------------------------------- sortie

    /** Notification automatique : popup a l'ecran (position / taille dans l'onglet HUD) ; chat seulement si le HUD n'est pas disponible. */
    void notify(boolean enabled, String title, String body, int accent) { notify(enabled, "", title, body, accent); }

    /** id = item montre dans le popup ("" = aucun). */
    void notify(boolean enabled, String id, String title, String body, int accent) {
        if (!enabled) return;
        remember(title, body);
        if (cfg.nQuiet && fighting) return;                    // a relire dans l'historique
        if (toasts.hudOk) toasts.push(id, title, body, accent);
        else say("§6" + title + " §f" + body.replace("\n", " §7| §f"));
        if (cfg.nSound) ping();
    }

    /** Une notification passee. */
    public static final class Note { public long ts; public String title = "", body = ""; }

    private final java.util.ArrayDeque<Note> log = new java.util.ArrayDeque<>();

    private void remember(String title, String body) {
        Note n = new Note();
        n.ts = System.currentTimeMillis();
        n.title = title;
        n.body = body == null ? "" : body;
        synchronized (log) { log.addFirst(n); while (log.size() > 100) log.removeLast(); }
        version.incrementAndGet();
    }

    /** Les 100 dernieres notifications, par jour, la plus recente en haut. */
    private Ui.Page histPage() {
        List<Ui.Section> days = new ArrayList<>();
        java.time.ZoneId z = java.time.ZoneId.systemDefault();
        java.time.LocalDate today = java.time.LocalDate.now(z), day = null;
        synchronized (log) {
            for (Note n : log) {
                var t = java.time.Instant.ofEpochMilli(n.ts).atZone(z);
                if (!t.toLocalDate().equals(day)) {
                    day = t.toLocalDate();
                    days.add(new Ui.Section(day.equals(today) ? "Aujourd'hui" : day.equals(today.minusDays(1)) ? "Hier" : t.format(java.time.format.DateTimeFormatter.ofPattern("d MMMM", Locale.FRENCH)), "", false, false, new ArrayList<>()));
                }
                days.get(days.size() - 1).rows().add(Ui.Row.of(t.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")) + "   " + n.title.replace("\u25B2 ", "").replace("\u2713 ", ""), n.body.replace("\n", ", "), "", "", Ui.Tone.NORMAL, ""));
            }
        }
        return new Ui.Page("hist", "Historique", "", new String[]{"", ""}, new int[]{38, 62}, days, "Aucune notification pour l'instant.");
    }

    /** Touche qui ouvre le mod, "" si aucune. */
    String openKeyName() { return openKey.isUnbound() ? "" : openKey.getTranslatedKeyMessage().getString(); } // [API MC]

    Views.Ctx viewCtx() { return ctx(); }

    /** Fiche d'un item du Bazaar (clic sur Prix). */
    Ui.Card priceCard(String id) { return Views.priceCard(ctx(), id); }


    private void say(String text) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player == null) return;
            if (!sendChat(mc, Component.literal(com.skyflip.core.Lang.t(text)))) LOG.info(text);
        });
    }

    /** Message dans le chat local. Le nom de la methode a change (displayClientMessage -> sendSystemMessage en 26.x) : recherche par reflexion. */
    private static boolean sendChat(Minecraft mc, Component c) {
        try {
            Object player = mc.player;
            for (String name : new String[]{"sendSystemMessage", "displayClientMessage"}) {
                for (java.lang.reflect.Method m : player.getClass().getMethods()) {
                    if (!m.getName().equals(name)) continue;
                    Class<?>[] pt = m.getParameterTypes();
                    if (pt.length == 2 && pt[0].isAssignableFrom(c.getClass()) && pt[1] == boolean.class) {
                        m.invoke(player, c, false);
                        return true;
                    }
                    if (pt.length == 1 && pt[0].isAssignableFrom(c.getClass())) {
                        m.invoke(player, c);
                        return true;
                    }
                }
            }
            for (java.lang.reflect.Field f : Minecraft.class.getDeclaredFields()) {
                if (!f.getType().getSimpleName().equals("Gui")) continue;
                f.setAccessible(true);
                Object gui = f.get(mc);
                Object chat = gui.getClass().getMethod("getChat").invoke(gui);
                chat.getClass().getMethod("addMessage", Component.class).invoke(chat, c);
                return true;
            }
        } catch (Throwable t) {
            LOG.warn("Chat : {}", t.toString());
        }
        return false;
    }

    private java.lang.reflect.Field screenField;
    private java.lang.reflect.Field screenOwnerField;

    /** Ecran ouvert actuellement. Le champ a change de place selon les versions : on le retrouve par son type. */
    private Object currentScreen(Minecraft mc) {
        try {
            if (screenField == null) {
                for (java.lang.reflect.Field f : Minecraft.class.getDeclaredFields()) {
                    if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) continue;
                    if (f.getType().getName().equals("net.minecraft.client.gui.screens.Screen")) {
                        f.setAccessible(true);
                        screenField = f;
                        screenOwnerField = null;
                        break;
                    }
                }
                if (screenField == null) {
                    for (java.lang.reflect.Field g : Minecraft.class.getDeclaredFields()) {
                        if (!g.getType().getSimpleName().equals("Gui")) continue;
                        g.setAccessible(true);
                        Object gui = g.get(mc);
                        if (gui == null) continue;
                        for (java.lang.reflect.Field f : gui.getClass().getDeclaredFields()) {
                            if (f.getType().getName().equals("net.minecraft.client.gui.screens.Screen")) {
                                f.setAccessible(true);
                                screenField = f;
                                screenOwnerField = g;
                                break;
                            }
                        }
                        if (screenField != null) break;
                    }
                }
                if (screenField == null) return null;
            }
            Object owner = screenOwnerField == null ? mc : screenOwnerField.get(mc);
            return owner == null ? null : screenField.get(owner);
        } catch (Throwable t) {
            return null;
        }
    }

    static final String[] SOUNDS = {"Bip", "Cloche", "Carillon", "Cristal", "Clic"};

    void ping() {
        Minecraft mc = Minecraft.getInstance();
        var s = switch (cfg.sound) {
            case 1 -> SoundEvents.NOTE_BLOCK_BELL.value();
            case 2 -> SoundEvents.NOTE_BLOCK_CHIME.value();
            case 3 -> SoundEvents.AMETHYST_BLOCK_CHIME;
            case 4 -> SoundEvents.UI_BUTTON_CLICK.value();
            default -> SoundEvents.EXPERIENCE_ORB_PICKUP;
        };
        mc.execute(() -> mc.getSoundManager().play(SimpleSoundInstance.forUI(s, 1.0F, (float) (0.25 * cfg.volume)))); // [API MC] 0,25 : volume habituel d'un son d'interface
    }

    /** Un reglage de calcul a change : conseils et pages sont refaits. */
    void calcChanged() { ex.execute(() -> { rebuildAdvisor(); dirty.set(true); saveConfig(); }); }

    // ---------------------------------------------------------------- commandes

    /** Sous-commandes proposees avec Tab apres "/sws " : seulement ce que le menu ne sait pas faire. */
    static final String[] SUBS = {"hud", "tax", "icons", "config", "dump"};

    /** Autocompletion : 1er mot = sous-commande ; puis cles de reglage (config). */
    private java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggest(com.mojang.brigadier.suggestion.SuggestionsBuilder b) {
        String rem = b.getRemaining();
        int sp = rem.lastIndexOf(' ');
        String last = rem.substring(sp + 1).toLowerCase(Locale.ROOT);
        com.mojang.brigadier.suggestion.SuggestionsBuilder o = b.createOffset(b.getStart() + sp + 1);
        String[] w = rem.trim().isEmpty() ? new String[0] : rem.trim().split("\\s+");
        String first = w.length == 0 ? "" : w[0].toLowerCase(Locale.ROOT);
        if (sp < 0) {
            for (String x : SUBS) if (x.startsWith(last)) o.suggest(x);
        } else if (w.length <= 2 && first.equals("config")) {
            for (java.lang.reflect.Field f : Config.class.getFields())
                if (!java.lang.reflect.Modifier.isStatic(f.getModifiers()) && f.getName().toLowerCase(Locale.ROOT).startsWith(last)) o.suggest(f.getName());
        }
        return o.buildFuture();
    }

    private void handleCommand(String args) {
        String[] p = args.isEmpty() ? new String[0] : args.split("\\s+");
        String sub = p.length == 0 ? "" : p[0].toLowerCase(Locale.ROOT);
        try {
            switch (sub) {
                case "tax" -> {
                    if (p.length > 1) {
                        double v;
                        try { v = Double.parseDouble(p[1].replace(',', '.').replace("%", "")); } catch (NumberFormatException e) { say("§cUtilise : /sws tax 1.125"); return; }
                        if (v > 0.1) v /= 100;   // "1.125" = pourcent, "0.01125" = fraction
                        if (!(v > 0 && v <= 0.0125)) { say("§cLa taxe Bazaar va de 0 à 1.25 % (1.25 % = sans amélioration)."); return; }
                        cfg.bzTax = v; cfg.bzTaxDetected = true; dirty.set(true); configChanged();
                    }
                    say("§eTaxe Bazaar : §f" + String.format(java.util.Locale.ROOT, "%.3f", cfg.bzTax * 100) + " %" + (cfg.bzTaxDetected ? " §7(lue dans ton jeu / fixée)" : " §7(par defaut, la plus haute : ouvre Elizabeth > Bazaar Flipper pour que je lise la tienne, ou /sws tax 1.125)"));
                }
                case "icons" -> {
                    cfg.useServerModels = !cfg.useServerModels;
                    configChanged();
                    say("§7Icônes du resource pack Hypixel : " + (useModels() ? "§aACTIVÉES §7(si les icônes deviennent violettes/noires, retape /sws icons)" : "§eDÉSACTIVÉES §7(icônes Minecraft classiques)")
                            + " §8| pack Hypixel détecté : " + packSeen + " §8| état du dessin : " + icons.status + " §8| têtes : " + icons.headStatus + " §8| vrais items capturés : " + harvest.size() + " (ouvre tes sacks / coffres pour en capter plus)");
                }
                case "config" -> configCmd(p);
                case "dump" -> dump();
                default -> { openHud = sub.equals("hud"); openIn = 2; }
            }
        } catch (Exception e) {
            say("§cErreur : " + e);
            LOG.warn("commande", e);
        }
    }

    private int dumpArmed = 0;
    private Object lastDumpScreen = null;

    /** /sws dump : arme l'ecriture des 3 prochains menus de sack ouverts dans config/skyflip/dump.txt (le chat doit etre ferme pour ouvrir un sack). */
    private void dump() {
        dumpArmed = 3;
        lastDumpScreen = null;
        try {
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("dump.txt"), "");
        } catch (Exception ignored) { }
        say("§aDump armé : ouvre maintenant un sack (et change de page si tu veux). Les 3 prochains menus lus sont écrits dans §f"
                + dir.resolve("dump.txt").toAbsolutePath() + " §a: envoie-moi ce fichier.");
    }

    private void doDump(AbstractContainerScreen<?> acs) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("===== Menu : ").append(acs.getTitle().getString()).append('\n');
            int i = 0;
            for (Slot s : acs.getMenu().slots) { // [API MC]
                ItemStack st = s.getItem();
                i++;
                if (st.isEmpty()) continue;
                sb.append("--- slot ").append(i).append(" : ").append(st.getHoverName().getString()).append(" x").append(st.getCount()).append('\n');
                CustomData cd = st.get(DataComponents.CUSTOM_DATA); // [API MC]
                if (cd != null) sb.append("  custom_data : ").append(cd.copyTag()).append('\n');
                ItemLore lore = st.get(DataComponents.LORE); // [API MC]
                if (lore != null) for (Component l : lore.lines()) sb.append("  lore : ").append(l.getString()).append('\n');
            }
            Files.createDirectories(dir);
            Files.writeString(dir.resolve("dump.txt"), sb.toString(), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            say("§aMenu enregistré (" + (3 - dumpArmed + 1) + "/3) : §f" + acs.getTitle().getString());
        } catch (Exception e) {
            say("§cDump impossible : " + e);
        }
    }

    private void configCmd(String[] p) {
        if (p.length < 3) {
            StringBuilder sb = new StringBuilder("§7");
            try {
                for (java.lang.reflect.Field f : Config.class.getFields()) sb.append(f.getName()).append('=').append(f.get(cfg)).append("  ");
            } catch (Exception ignored) { }
            say(sb.toString());
            say("§7Modifier : /sws config <clé> <valeur>   ex : /sws config bzTax 0.01");
            return;
        }
        try {
            var f = Config.class.getField(p[1]);
            Object v = f.getType() == boolean.class ? (Object) Boolean.parseBoolean(p[2])
                    : f.getType() == int.class ? (Object) Integer.parseInt(p[2]) : (Object) Double.parseDouble(p[2]);
            f.set(cfg, v);
            rebuildAdvisor();
            dirty.set(true);
            configChanged();
            say("§a" + p[1] + " = " + p[2]);
        } catch (NoSuchFieldException e) {
            say("§cClé inconnue : " + p[1]);
        } catch (Exception e) {
            say("§cValeur invalide.");
        }
    }

}
