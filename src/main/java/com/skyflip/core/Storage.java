package com.skyflip.core;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ce qui est range hors des sacks : inventaire (suivi en direct), pages d'ender chest et backpacks (lus quand le joueur les ouvre). */
public final class Storage {
    public static final String INVENTORY = "Inventaire";

    public static final class Box {
        public long ts;
        public Map<String, Long> items = new LinkedHashMap<>();
    }

    public Map<String, Box> boxes = new LinkedHashMap<>();
    /** Rangements vus dans le menu Storage : chaque joueur n'a pas le meme nombre. */
    public Set<String> owned = new TreeSet<>();

    private static final Pattern CHEST = Pattern.compile("Ender Chest(?: \\((?:Page )?(\\d+)/\\d+\\))?"), PACK = Pattern.compile(".*Backpack.*\\(Slot #(\\d+)\\)"),
            MENU = Pattern.compile("(Ender Chest Page|Backpack Slot) (\\d+)");

    private static String name(boolean chest, String n) { return (chest ? "Ender Chest " : "Backpack ") + (n == null ? "1" : n); }

    /** Titre du menu ouvert : "Ender Chest (2/9)" -> "Ender Chest 2", "Jumbo Backpack (Slot #3)" -> "Backpack 3" ; null si ce n'est pas un rangement. */
    public static String boxOf(String title) {
        String t = Ids.stripColor(title).trim();
        Matcher m = CHEST.matcher(t);
        if (m.matches()) return name(true, m.group(1));
        m = PACK.matcher(t);
        return m.matches() ? name(false, m.group(1)) : null;
    }

    /** Bouton du menu Storage ("Ender Chest Page 2", "Backpack Slot 3") -> nom du rangement, sinon null. */
    public static String boxInMenu(String display) {
        Matcher m = MENU.matcher(Ids.stripColor(display).trim());
        return m.matches() ? name(m.group(1).startsWith("Ender"), m.group(2)) : null;
    }

    private static final Set<String> MODIFIED = Set.of("enchantments", "modifier", "rarity_upgrades", "hot_potato_count", "gems", "runes", "petInfo",
            "upgrade_level", "dungeon_item_level", "attributes", "ability_scroll", "talisman_enrichment", "backpack_color", "drill_part_engine", "winning_bid");

    /**
     * Id a compter pour un item range, ou "" : un equipement enchante ou ameliore n'est jamais propose a la vente ni a la fonte dans un craft.
     * Un livre qui porte un seul enchantement prend l'id du Bazaar (ENCHANTMENT_SHARPNESS_5).
     */
    public static String countedId(String id, Collection<String> tags, Map<String, Integer> enchants) {
        String n = Ids.norm(id);
        if (n.isEmpty() || n.equals("SKYBLOCK_MENU")) return "";
        if (n.equals("ENCHANTED_BOOK")) {
            if (enchants.size() != 1) return "";
            Map.Entry<String, Integer> e = enchants.entrySet().iterator().next();
            return Ids.norm("ENCHANTMENT_" + e.getKey() + "_" + e.getValue());
        }
        for (String t : tags) if (MODIFIED.contains(t)) return "";
        return n;
    }

    /** Nouveau contenu d'un rangement ; vrai si quelque chose a change. */
    public boolean put(String box, Map<String, Long> items, long now) {
        Box b = boxes.get(box);
        boolean change = b == null || !b.items.equals(items);
        if (b == null) boxes.put(box, b = new Box());
        b.ts = now;
        if (change) b.items = new LinkedHashMap<>(items);
        if (!box.equals(INVENTORY)) owned.add(box);
        return change;
    }

    public void forget(String box) { boxes.remove(box); owned.remove(box); }

    /** Rangements vus dans le menu Storage. Un backpack ou une page disparus sont oublies ; vrai si la liste change. */
    public boolean owned(Set<String> found) {
        boolean change = owned.addAll(found);
        for (String kind : new String[]{"Ender Chest", "Backpack"}) {
            if (found.stream().noneMatch(f -> f.startsWith(kind))) continue;   // rien lu de ce type : menu pas encore charge
            for (String o : new TreeSet<>(owned)) if (o.startsWith(kind) && !found.contains(o)) { forget(o); change = true; }
        }
        return change;
    }

    /** skip = rangements a ne pas compter. */
    public long get(String id, Set<String> skip) {
        String k = Ids.norm(id);
        long n = 0;
        for (Map.Entry<String, Box> b : boxes.entrySet()) if (!skip.contains(b.getKey())) n += b.getValue().items.getOrDefault(k, 0L);
        return n;
    }

    public void addTo(Map<String, Long> into, Set<String> skip) {
        boxes.forEach((name, b) -> { if (!skip.contains(name)) b.items.forEach((k, v) -> into.merge(k, v, Long::sum)); });
    }

    public Storage copy() {
        Storage s = new Storage();
        boxes.forEach((k, v) -> { Box b = new Box(); b.ts = v.ts; b.items.putAll(v.items); s.boxes.put(k, b); });
        s.owned.addAll(owned);
        return s;
    }
}
