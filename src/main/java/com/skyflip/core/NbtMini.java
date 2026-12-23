package com.skyflip.core;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Lecteur NBT minimal pour decoder item_bytes (base64 + gzip) renvoye par l'API des encheres. */
public final class NbtMini {
    private NbtMini() {}

    public static Map<String, Object> parseGzip(byte[] gz) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(new ByteArrayInputStream(gz))))) {
            return parse(in);
        }
    }

    public static Map<String, Object> parse(DataInputStream in) throws IOException {
        int type = in.readUnsignedByte();
        if (type != 10) throw new IOException("racine NBT inattendue");
        in.readUTF();
        @SuppressWarnings("unchecked")
        Map<String, Object> m = (Map<String, Object>) readPayload(10, in);
        return m;
    }

    private static Object readPayload(int type, DataInputStream in) throws IOException {
        switch (type) {
            case 1: return in.readByte();
            case 2: return in.readShort();
            case 3: return in.readInt();
            case 4: return in.readLong();
            case 5: return in.readFloat();
            case 6: return in.readDouble();
            case 7: { byte[] b = new byte[in.readInt()]; in.readFully(b); return b; }
            case 8: return in.readUTF();
            case 9: {
                int t = in.readUnsignedByte();
                int n = in.readInt();
                List<Object> l = new ArrayList<>(Math.max(0, Math.min(n, 4096)));
                for (int i = 0; i < n; i++) l.add(readPayload(t, in));
                return l;
            }
            case 10: {
                Map<String, Object> m = new LinkedHashMap<>();
                while (true) {
                    int t = in.readUnsignedByte();
                    if (t == 0) break;
                    String name = in.readUTF();
                    m.put(name, readPayload(t, in));
                }
                return m;
            }
            case 11: { int n = in.readInt(); int[] a = new int[n]; for (int i = 0; i < n; i++) a[i] = in.readInt(); return a; }
            case 12: { int n = in.readInt(); long[] a = new long[n]; for (int i = 0; i < n; i++) a[i] = in.readLong(); return a; }
            default: throw new IOException("type NBT inconnu " + type);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> child(Map<String, Object> m, String key) {
        Object o = m.get(key);
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> extraAttributes(Map<String, Object> root) {
        Object i = root.get("i");
        if (!(i instanceof List<?> l) || l.isEmpty() || !(l.get(0) instanceof Map)) return null;
        Map<String, Object> tag = child((Map<String, Object>) l.get(0), "tag");
        return tag == null ? null : child(tag, "ExtraAttributes");
    }

    /** Nombre d'items dans la pile vendue (1 si absent) : le prix d'une enchere est celui de TOUTE la pile. */
    public static int count(Map<String, Object> root) {
        return root.get("i") instanceof List<?> l && !l.isEmpty() && l.get(0) instanceof Map<?, ?> m && m.get("Count") instanceof Number n ? Math.max(1, n.intValue()) : 1;
    }

    public static String skyblockId(Map<String, Object> extra) {
        return extra != null && extra.get("id") instanceof String s ? s : null;
    }

    private static final Set<String> DIRTY = Set.of("enchantments", "upgrade_level", "dungeon_item_level",
            "rarity_upgrades", "hot_potato_count", "gems", "art_of_war_count", "wood_singularity_count",
            "farming_for_dummies_count", "ability_scroll", "runes", "petInfo", "skin", "dye_item", "power_ability_scroll",
            "attributes", "talisman_enrichment", "ethermerge", "tuned_transmission", "booster_tiers", "mana_disintegrator_count",
            "drill_part_upgrade_module", "drill_part_engine", "drill_part_fuel_tank", "winning_bid");

    /** Item "propre" (sans enchants, etoiles, gemmes...) ; pets exclus. */
    public static boolean isClean(Map<String, Object> extra) {
        if (extra == null) return false;
        String id = skyblockId(extra);
        if (id == null || id.equals("PET")) return false;
        for (String k : DIRTY) {
            Object v = extra.get(k);
            if (v == null) continue;
            if (v instanceof Number n && n.intValue() == 0) continue;
            if (v instanceof Map<?, ?> m && m.isEmpty()) continue;
            return false;
        }
        return true;
    }
}
