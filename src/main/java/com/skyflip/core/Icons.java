package com.skyflip.core;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Choix de l'icone d'un item (sans dependre de Minecraft : l'ecran transforme ensuite le nom en ItemStack).
 * Les donnees NEU donnent soit un modele moderne ("minecraft:coal", "hypixel_skyblock:item/..."), soit un ancien id 1.8 + damage.
 */
public final class Icons {
    private Icons() {}

    /** base = item Minecraft actuel (sans "minecraft:") ; model = modele d'item Hypixel eventuel ("" si aucun). */
    public record Spec(String base, String model) {}

    public static final Spec UNKNOWN = new Spec("paper", "");

    private static final String[] COLORS = {"white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black"};
    private static final String[] DYES = {"ink_sac", "red_dye", "green_dye", "cocoa_beans", "lapis_lazuli", "purple_dye", "cyan_dye",
            "light_gray_dye", "gray_dye", "pink_dye", "lime_dye", "yellow_dye", "light_blue_dye", "magenta_dye", "orange_dye", "bone_meal"};
    private static final String[] WOODS = {"oak", "spruce", "birch", "jungle", "acacia", "dark_oak"};
    private static final String[] FLOWERS = {"poppy", "blue_orchid", "allium", "azure_bluet", "red_tulip", "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy"};
    private static final String[] PLANTS = {"sunflower", "lilac", "tall_grass", "large_fern", "rose_bush", "peony"};
    private static final String[] STONES = {"stone", "granite", "polished_granite", "diorite", "polished_diorite", "andesite", "polished_andesite"};

    /** anciens noms 1.8 dont le nom a change (sans variante de damage). */
    private static final Map<String, String> RENAMED = new HashMap<>();
    static {
        String[] r = {"skull", "player_head", "reeds", "sugar_cane", "melon", "melon_slice", "melon_block", "melon",
                "speckled_melon", "glistering_melon_slice", "netherbrick", "nether_brick", "waterlily", "lily_pad", "web", "cobweb",
                "lit_pumpkin", "jack_o_lantern", "deadbush", "dead_bush", "tallgrass", "short_grass", "wooden_door", "oak_door",
                "fence", "oak_fence", "fence_gate", "oak_fence_gate", "trapdoor", "oak_trapdoor", "wooden_slab", "oak_slab",
                "wooden_button", "oak_button", "wooden_pressure_plate", "oak_pressure_plate", "sign", "oak_sign", "boat", "oak_boat",
                "bed", "red_bed", "golden_rail", "powered_rail", "noteblock", "note_block", "fireworks", "firework_rocket",
                "firework_charge", "firework_star", "quartz_ore", "nether_quartz_ore", "snow_layer", "snow", "snow", "snow_block",
                "hardened_clay", "terracotta", "monster_egg", "infested_stone", "stonebrick", "stone_bricks", "yellow_flower", "dandelion",
                "spawn_egg", "egg", "banner", "white_banner", "stone_slab", "smooth_stone_slab", "sulphur", "gunpowder",
                "mushroom_stew", "mushroom_stew", "golden_apple", "golden_apple", "boat", "oak_boat", "carrot", "carrot",
                "potato", "potato", "baked_potato", "baked_potato", "poisonous_potato", "poisonous_potato", "double_plant", "sunflower",
                "mob_spawner", "spawner"};
        for (int i = 0; i + 1 < r.length; i += 2) RENAMED.put(r[i], r[i + 1]);
    }

    private static String idx(String[] a, int i, String fallback) { return i >= 0 && i < a.length ? a[i] : fallback; }

    /** Ancien id 1.8 (+ damage) -> nom d'item actuel. */
    static String legacy(String itemid, int dmg) {
        String n = itemid == null ? "" : itemid.toLowerCase(Locale.ROOT).replace("minecraft:", "");
        switch (n) {
            case "wool": return idx(COLORS, dmg, "white") + "_wool";
            case "carpet": return idx(COLORS, dmg, "white") + "_carpet";
            case "stained_glass": return idx(COLORS, dmg, "white") + "_stained_glass";
            case "stained_glass_pane": return idx(COLORS, dmg, "white") + "_stained_glass_pane";
            case "stained_hardened_clay": return idx(COLORS, dmg, "white") + "_terracotta";
            case "dye": return idx(DYES, dmg, "ink_sac");
            case "log": return idx(WOODS, dmg & 3, "oak") + "_log";
            case "log2": return idx(WOODS, 4 + (dmg & 1), "acacia") + "_log";
            case "planks": return idx(WOODS, dmg, "oak") + "_planks";
            case "sapling": return idx(WOODS, dmg & 7, "oak") + "_sapling";
            case "leaves": return idx(WOODS, dmg & 3, "oak") + "_leaves";
            case "red_flower": return idx(FLOWERS, dmg, "poppy");
            case "double_plant": return idx(PLANTS, dmg, "sunflower");
            case "stone": return idx(STONES, dmg, "stone");
            case "coal": return dmg == 1 ? "charcoal" : "coal";
            case "golden_apple": return dmg == 1 ? "enchanted_golden_apple" : "golden_apple";
            case "fish": return dmg == 1 ? "salmon" : dmg == 2 ? "tropical_fish" : dmg == 3 ? "pufferfish" : "cod";
            case "cooked_fish": return dmg == 1 ? "cooked_salmon" : "cooked_cod";
            case "dirt": return dmg == 1 ? "coarse_dirt" : dmg == 2 ? "podzol" : "dirt";
            case "sand": return dmg == 1 ? "red_sand" : "sand";
            case "sponge": return dmg == 1 ? "wet_sponge" : "sponge";
            default: return RENAMED.getOrDefault(n, n);
        }
    }

    /**
     * itemid = champ NEU "itemid" (ex. "minecraft:skull"), damage = champ "damage",
     * itemModel = "ItemModel" du nbttag NEU (ex. "minecraft:coal" ou "hypixel_skyblock:item/uncategorized/hyperion").
     */
    public static Spec of(String itemid, int damage, String itemModel) {
        String model = itemModel == null ? "" : itemModel.trim();
        if (model.startsWith("minecraft:") && model.length() > 10) return new Spec(model.substring(10), "");
        String base = legacy(itemid, damage);
        if (base.isEmpty()) base = "paper";
        return new Spec(base, model.contains(":") ? model : "");
    }

    /** Icone d'un sack d'apres son nom. */
    public static String sack(String title) {
        String t = Ids.stripColor(title).toLowerCase(Locale.ROOT);
        String[][] m = {{"mining", "diamond_pickaxe"}, {"combat", "iron_sword"}, {"farming", "golden_hoe"}, {"agronomy", "wheat"},
                {"foraging", "iron_axe"}, {"fishing", "fishing_rod"}, {"dungeon", "wither_skeleton_skull"}, {"nether", "netherrack"},
                {"gemstone", "emerald"}, {"mushroom", "red_mushroom"}, {"slayer", "bone"}, {"jacob", "hay_block"}, {"rune", "amethyst_shard"},
                {"flower", "poppy"}, {"fuel", "coal"}, {"dwarven", "iron_ingot"}, {"crimson", "crimson_stem"}, {"glacite", "blue_ice"},
                {"enchant", "enchanted_book"}, {"pet", "bone"}, {"potion", "potion"}, {"ender chest", "ender_chest"}, {"backpack", "brown_bundle"}, {"inventaire", "crafting_table"}};
        for (String[] e : m) if (t.contains(e[0])) return e[1];
        return "chest";
    }
}
