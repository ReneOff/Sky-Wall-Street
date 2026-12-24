package com.skyflip.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skyflip.core.Icons;
import com.skyflip.core.Ids;
import com.skyflip.core.PriceBook;
import com.skyflip.core.Recipe;
import com.skyflip.core.RecipeFilter;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Recettes + noms d'items depuis NotEnoughUpdates-REPO (items/*.json).
 * Le depot est verifie via son dernier commit : on ne retelecharge que s'il a change.
 * Les donnees sont construites a part puis echangees d'un coup : le thread du jeu peut les lire a tout moment.
 */
public final class RecipeRepo {
    private static final String ZIP_URL = "https://api.github.com/repos/NotEnoughUpdates/NotEnoughUpdates-REPO/zipball";
    private static final String COMMIT_URL = "https://api.github.com/repos/NotEnoughUpdates/NotEnoughUpdates-REPO/commits/HEAD";
    private static final long CHECK_MS = 3 * 86_400_000L;
    private static final String[] GRID = {"A1", "A2", "A3", "B1", "B2", "B3", "C1", "C2", "C3"};

    /** Recettes deja filtrees (voir RecipeFilter). */
    public volatile List<Recipe> recipes = List.of();
    /** nom affiche -> tous les IDs qui portent ce nom (plusieurs items SkyBlock partagent parfois un nom). */
    public final Map<String, List<String>> nameToIds = new ConcurrentHashMap<>();
    public final Map<String, String> idToName = new ConcurrentHashMap<>();
    /** Icone de chaque item (d'apres NEU) et couleur de rarite (premier code couleur du nom affiche : '9' = rare...). */
    public final Map<String, Icons.Spec> icons = new ConcurrentHashMap<>();
    public final Map<String, Character> nameColor = new ConcurrentHashMap<>();
    /** id -> texture de tete (base64) : donne la vraie image des ~5000 items qui sont des tetes. */
    public final Map<String, String> skulls = new ConcurrentHashMap<>();
    private static final Pattern SKULL = Pattern.compile("SkullOwner:\\{.*?Value:\"([A-Za-z0-9+/=]{20,})\"", Pattern.DOTALL);
    private static final Pattern MODEL = Pattern.compile("ItemModel:\"([^\"]+)\"");
    private static final Pattern BOOK = Pattern.compile("^([A-Z0-9_]+);(\\d+)$");

    /** Debut du nom d'un pet dans NEU. */
    private static final String PET = "[Lvl {LVL}] ";

    /** Ligne de description d'un livre qui porte le vrai nom du jeu : "Last Stand IV", "Turbo-Wheat IV". */
    private static final Pattern BOOK_LINE = Pattern.compile("[A-Z][A-Za-z' -]* [IVX]+");
    private static final String[] ROMAN = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

    /** ABYSSAL_LANTERN_4 -> "Abyssal Lantern 4". */
    private static String words(String id) {
        StringBuilder sb = new StringBuilder();
        for (String w : id.split("[_-]")) if (!w.isEmpty()) sb.append(sb.isEmpty() ? "" : " ").append(w.charAt(0)).append(w.substring(1).toLowerCase(Locale.ROOT));
        return sb.toString();
    }

    /** Nom lisible d'un item absent de NEU et de la liste officielle (livre, shard, item tout neuf), au lieu de son id. */
    static String guessName(String id) {
        if (id.startsWith("SHARD_")) return words(id.substring(6)) + " Shard";
        if (!id.startsWith("ENCHANTMENT_")) return id.contains("_") || id.contains("-") ? words(id) : id;
        String n = words(id.substring(12));
        int at = n.lastIndexOf(' ');
        try { return (n.substring(0, at + 1) + ROMAN[Integer.parseInt(n.substring(at + 1))]).trim() + " Book"; } catch (RuntimeException e) { return n + " Book"; }
    }

    /** Combien de recettes ont ete ecartees au dernier chargement. */
    public volatile int filteredOut = 0;
    /** Items qui peuvent etre dans un sack (NEU constants/sacks.json) : sert a lever les noms partages (Cactus / Builder's Cactus...). */
    public volatile Set<String> sackIds = Set.of();
    /** Debut du hash du dernier commit NEU utilise (ou "?"). */
    public volatile String neuVersion = "?";

    private static String fetchRemoteSha(HttpClient http) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(COMMIT_URL))
                    .timeout(Duration.ofSeconds(15)).header("User-Agent", "SkyWallStreet/1")
                    .header("Accept", "application/vnd.github.sha").GET().build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            String b = res.body() == null ? "" : res.body().trim();
            return res.statusCode() == 200 && b.matches("[0-9a-f]{40}") ? b : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Recharge NEU si son dernier commit a change, verifie au plus tous les 3 jours. */
    public void load(Path cacheZip) throws Exception {
        Path shaFile = cacheZip.resolveSibling("neu-sha.txt");
        HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(15)).build();
        // les recettes changent rarement, le fichier pese 24 Mo et GitHub limite les demandes : une verification tous les 3 jours
        boolean fresh = Files.exists(cacheZip) && System.currentTimeMillis() - Files.getLastModifiedTime(cacheZip).toMillis() < CHECK_MS;
        String remote = fresh ? null : fetchRemoteSha(http);
        String local = Files.exists(shaFile) ? Files.readString(shaFile).trim() : "";
        boolean need = !Files.exists(cacheZip)
                || (remote != null && !remote.equals(local));
        if (!need && remote != null) Files.setLastModifiedTime(cacheZip, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
        if (need) {
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(ZIP_URL)).timeout(Duration.ofSeconds(180))
                        .header("User-Agent", "SkyWallStreet/1").GET().build();
                Files.createDirectories(cacheZip.getParent());
                Path tmp = cacheZip.resolveSibling("neu-repo.zip.tmp");   // directement sur le disque : 24 Mo de moins en memoire
                HttpResponse<Path> res = http.send(req, HttpResponse.BodyHandlers.ofFile(tmp));
                if (res.statusCode() == 200 && Files.size(tmp) > 1_000_000) {
                    Files.move(tmp, cacheZip, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    if (remote != null) Files.writeString(shaFile, remote);
                } else if (!Files.exists(cacheZip)) {
                    throw new IllegalStateException("téléchargement NEU : HTTP " + res.statusCode());
                }
            } catch (Exception e) {
                if (!Files.exists(cacheZip)) throw e;
            }
        }
        String shown = Files.exists(shaFile) ? Files.readString(shaFile).trim() : "";

        // construction a part : rien n'est visible tant que tout n'est pas pret
        List<Recipe> rs = new ArrayList<>();
        Map<String, List<String>> n2i = new HashMap<>();
        Map<String, String> i2n = new HashMap<>();
        Map<String, Icons.Spec> ic = new HashMap<>();
        Map<String, Character> col = new HashMap<>();
        Map<String, String> sk = new HashMap<>();
        Set<String> sacks = new HashSet<>();
        Map<String, String> alias = new HashMap<>();   // id NEU -> id du Bazaar
        try (InputStream in = Files.newInputStream(cacheZip); ZipInputStream zip = new ZipInputStream(in)) {
            ZipEntry e;
            while ((e = zip.getNextEntry()) != null) {
                String n = e.getName();
                if (n.endsWith("/constants/sacks.json")) {
                    try {
                        JsonObject all = JsonParser.parseString(new String(zip.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonObject("sacks");
                        for (Map.Entry<String, JsonElement> sk0 : all.entrySet())
                            for (JsonElement c : sk0.getValue().getAsJsonObject().getAsJsonArray("contents")) sacks.add(Ids.norm(c.getAsString()));
                    } catch (Exception ignored) { }
                    continue;
                }
                if (n.endsWith("/constants/attribute_shards.json")) {   // NEU dit "ATTRIBUTE_SHARD_MANA_POOL;1", le Bazaar dit "SHARD_GROVE"
                    try {
                        for (JsonElement s : JsonParser.parseString(new String(zip.readAllBytes(), StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("attributes"))
                            alias.put(Ids.norm(s.getAsJsonObject().get("internalName").getAsString()), Ids.norm(s.getAsJsonObject().get("bazaarName").getAsString()));
                    } catch (Exception ignored) { }
                    continue;
                }
                if (e.isDirectory() || !n.contains("/items/") || !n.endsWith(".json")) continue;
                try {
                    String json = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                    parseItem(JsonParser.parseString(json).getAsJsonObject(), rs, n2i, i2n, ic, col, sk);
                } catch (Exception ignored) { }
            }
        }
        // livres enchantes : NEU dit "LUCK;4", le Bazaar dit "ENCHANTMENT_LUCK_4". Sans ca leurs crafts n'ont jamais de prix.
        for (Map.Entry<String, Icons.Spec> e : ic.entrySet()) {
            Matcher m = BOOK.matcher(e.getKey());
            if (e.getValue().base().equals("enchanted_book") && m.matches()) alias.put(e.getKey(), "ENCHANTMENT_" + m.group(1) + "_" + m.group(2));
        }
        alias.forEach((neu, bz) -> {
            if (!i2n.containsKey(neu)) return;
            i2n.put(bz, i2n.get(neu).equals("Enchanted Book") ? guessName(bz) : i2n.get(neu));
            if (ic.containsKey(neu)) ic.put(bz, ic.get(neu));
            if (col.containsKey(neu)) col.put(bz, col.get(neu));
            if (sk.containsKey(neu)) sk.put(bz, sk.get(neu));
            n2i.computeIfAbsent(Ids.nameKey(i2n.get(bz)), k -> new ArrayList<>()).add(0, bz);
        });
        rs.replaceAll(x -> {
            Map<String, Integer> ing = new LinkedHashMap<>();
            x.ingredients().forEach((k, v) -> ing.merge(alias.getOrDefault(k, k), v, Integer::sum));
            return new Recipe(alias.getOrDefault(x.output(), x.output()), x.outCount(), ing, x.note(), x.forgeSeconds());
        });
        RecipeFilter.Result r = RecipeFilter.filter(rs);
        filteredOut = rs.size() - r.kept().size();
        for (Map.Entry<String, List<String>> e : n2i.entrySet()) nameToIds.put(e.getKey(), new CopyOnWriteArrayList<>(e.getValue()));
        idToName.putAll(i2n);
        icons.putAll(ic);
        nameColor.putAll(col);
        skulls.putAll(sk);
        recipes = List.copyOf(r.kept());
        if (!sacks.isEmpty()) sackIds = Set.copyOf(sacks);
        neuVersion = shown.length() >= 7 ? shown.substring(0, 7) : "?";
    }

    private static void parseItem(JsonObject o, List<Recipe> rs, Map<String, List<String>> n2i, Map<String, String> i2n,
                                  Map<String, Icons.Spec> ic, Map<String, Character> col, Map<String, String> sk) {
        if (!o.has("internalname")) return;
        String id = Ids.norm(o.get("internalname").getAsString());
        if (o.has("displayname")) {
            String clean = Ids.stripColor(o.get("displayname").getAsString()).trim();
            if (clean.equals("Enchanted Book") && o.has("lore"))
                for (JsonElement l : o.getAsJsonArray("lore")) {
                    String t = Ids.stripColor(l.getAsString()).trim();
                    if (BOOK_LINE.matcher(t).matches()) { clean = t + " Book"; break; }
                }
            String raw = o.get("displayname").getAsString();
            if (clean.startsWith(PET)) { clean = clean.substring(PET.length()) + " Pet"; raw = raw.substring(raw.indexOf(']') + 1).trim(); }
            i2n.put(id, clean);
            n2i.computeIfAbsent(Ids.nameKey(clean), k -> new ArrayList<>()).add(id);
            if (raw.length() >= 2 && raw.charAt(0) == '\u00a7') col.put(id, raw.charAt(1));
        }
        try {
            String itemid = o.has("itemid") ? o.get("itemid").getAsString() : "";
            int dmg = o.has("damage") && !o.get("damage").isJsonNull() ? (int) o.get("damage").getAsDouble() : 0;
            String nbt = o.has("nbttag") && !o.get("nbttag").isJsonNull() ? o.get("nbttag").getAsString() : "";
            Matcher sm = SKULL.matcher(nbt);
            if (sm.find()) sk.put(id, sm.group(1));
            Matcher m = MODEL.matcher(nbt);
            ic.put(id, Icons.of(itemid, dmg, m.find() ? m.group(1) : ""));
        } catch (Exception ignored) { }
        parseForge(o, id, rs);
        // Crafts : l'ancien champ "recipe" ET les entrees "recipes" de type crafting (841 items n'ont QUE ce format dans NEU).
        Set<String> seen = new HashSet<>();
        if (o.has("recipe") && o.get("recipe").isJsonObject()) parseGrid(o.getAsJsonObject("recipe"), id, o, rs, seen);
        if (o.has("recipes") && o.get("recipes").isJsonArray())
            for (JsonElement el : o.getAsJsonArray("recipes")) {
                if (!el.isJsonObject()) continue;
                JsonObject r = el.getAsJsonObject();
                if (r.has("type") && "crafting".equals(r.get("type").getAsString())) {
                    String out = r.has("overrideOutputId") && !r.get("overrideOutputId").isJsonNull() ? Ids.norm(r.get("overrideOutputId").getAsString()) : id;
                    parseGrid(r, out, o, rs, seen);
                }
            }
    }

    /** Une grille 3x3 (A1..C3 = "ID:quantite") -> recette. Les doublons exacts (meme sortie, quantite, ingredients) sont ignores. */
    private static void parseGrid(JsonObject r, String id, JsonObject item, List<Recipe> rs, Set<String> seen) {
        Map<String, Integer> ing = new LinkedHashMap<>();
        for (String slot : GRID) {
            JsonElement el = r.get(slot);
            if (el == null || el.isJsonNull()) continue;
            String s = el.getAsString();
            if (s.isEmpty()) continue;
            String iid = s;
            int cnt = 1;
            int idx = s.lastIndexOf(':');
            if (idx > 0) {
                try { cnt = Integer.parseInt(s.substring(idx + 1)); iid = s.substring(0, idx); }
                catch (NumberFormatException ex) { /* ex. INK_SACK:3 sans quantite */ }
            }
            ing.merge(Ids.norm(iid), cnt, Integer::sum);
        }
        if (ing.isEmpty()) return;
        int out = r.has("count") ? Math.max(1, r.get("count").getAsInt()) : 1;
        if (!seen.add(id + "|" + out + "|" + new TreeMap<>(ing))) return;
        String note = item.has("crafttext") && !item.get("crafttext").isJsonNull() ? Ids.stripColor(item.get("crafttext").getAsString()).trim() : "";
        rs.add(new Recipe(id, out, ing, note));
    }

    /** Recettes de la Forge ("recipes" -> type forge) : inputs "ID:qty", duree de base en secondes. */
    private static void parseForge(JsonObject o, String id, List<Recipe> rs) {
        if (!o.has("recipes") || !o.get("recipes").isJsonArray()) return;
        for (JsonElement el : o.getAsJsonArray("recipes")) {
            try {
                if (!el.isJsonObject()) continue;
                JsonObject r = el.getAsJsonObject();
                if (!r.has("type") || !"forge".equals(r.get("type").getAsString())) continue;
                int dur = r.has("duration") ? (int) r.get("duration").getAsDouble() : 0;
                if (dur <= 0 || !r.has("inputs")) continue;
                Map<String, Integer> ing = new LinkedHashMap<>();
                for (JsonElement in : r.getAsJsonArray("inputs")) {
                    String s = in.getAsString();
                    int idx = s.lastIndexOf(':');
                    String iid = idx > 0 ? s.substring(0, idx) : s;
                    int cnt = idx > 0 ? (int) Math.round(Double.parseDouble(s.substring(idx + 1))) : 1;
                    if (cnt > 0) ing.merge(Ids.norm(iid), cnt, Integer::sum);
                }
                if (ing.isEmpty()) continue;
                String out = r.has("overrideOutputId") && !r.get("overrideOutputId").isJsonNull() ? Ids.norm(r.get("overrideOutputId").getAsString()) : id;
                int count = r.has("count") ? Math.max(1, (int) Math.round(r.get("count").getAsDouble())) : 1;
                rs.add(new Recipe(out, count, ing, "", dur));
            } catch (Exception ignored) { }
        }
    }

    /** Ajoute les noms officiels (plus a jour que NEU) : ils prennent le dessus pour l'affichage et la reconnaissance. */
    public void mergeNames(Map<String, String> official) {
        for (Map.Entry<String, String> e : official.entrySet()) {
            String id = Ids.norm(e.getKey());
            String name = e.getValue();
            if (name == null || name.isEmpty()) continue;
            if (id.startsWith("PET_SKIN_") && !name.contains("Skin")) name = idToName.getOrDefault(id, name.replaceAll("(?<=[a-z])(?=[A-Z])", " ") + " Skin");   // "DarkWolf" : l'API colle les mots
            idToName.put(id, name);
            List<String> l = nameToIds.computeIfAbsent(Ids.nameKey(name), k -> new CopyOnWriteArrayList<>());
            if (!l.contains(id)) l.add(id);
        }
    }

    public String displayName(String id) {
        String n = idToName.get(Ids.norm(id));
        if (n != null) return n;
        if (Ids.norm(id).equals(Ids.COIN)) return "Coins";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^([A-Z0-9_]+)_RUNE;(\\d)$").matcher(Ids.norm(id));
        if (m.matches()) {   // runes : BLOOD_RUNE;2 -> Blood Rune II
            return words(m.group(1)) + " Rune " + ROMAN[Integer.parseInt(m.group(2))];
        }
        return guessName(Ids.norm(id));
    }

    /** Trouve l'ID d'un item a partir de son nom affiche : prefere l'ID qui a un prix de marche. null si inconnu. */
    /** Noms vus dans un GUI avec leur vrai id (custom_data) : le chat s'en sert ensuite. */
    private final java.util.Map<String, String> learned = new java.util.concurrent.ConcurrentHashMap<>();

    public void learn(String displayName, String id) {
        if (id != null && !id.isEmpty()) learned.put(Ids.nameKey(displayName), Ids.norm(id));
    }

    /** Comme resolve, mais pour un nom lu dans un sack : entre deux items du meme nom, prend celui qui peut etre dans un sack. */
    public String resolveSack(String displayName0, PriceBook pb) {
        String displayName = com.skyflip.core.SackParse.stripSacks(displayName0);
        String known = learned.get(Ids.nameKey(displayName));
        if (known != null) return known;
        List<String> cands = nameToIds.get(Ids.nameKey(displayName));
        if (cands != null) for (String id : cands) if (sackIds.contains(id)) return id;
        return resolve(displayName0, pb);
    }

    public String resolve(String displayName0, PriceBook pb) {
        String displayName = com.skyflip.core.SackParse.stripSacks(displayName0);
        String known = learned.get(Ids.nameKey(displayName));
        if (known != null) return known;
        List<String> cands = nameToIds.get(Ids.nameKey(displayName));
        if (cands != null && !cands.isEmpty()) {
            if (pb != null) {
                for (String id : cands) if (pb.hasBz(id)) return id;
                for (String id : cands) if (pb.ahBin(id) != null) return id;
            }
            return cands.get(0);
        }
        String guess = Ids.norm(Ids.stripColor(displayName).trim().replace(' ', '_').replace("'", ""));
        if (pb != null && (pb.hasBz(guess) || pb.ahBin(guess) != null)) return guess;
        // Jamais "non reconnu" : un nom propre donne un id probable (item sans prix, mais compte quand meme).
        return guess.matches("[A-Z0-9_]{2,60}") ? guess : null;
    }
}
