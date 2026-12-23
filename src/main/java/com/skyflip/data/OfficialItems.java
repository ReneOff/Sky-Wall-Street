package com.skyflip.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skyflip.core.Ids;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Liste officielle des items SkyBlock (API Hypixel /resources/skyblock/items, sans cle) : IDs et noms a jour.
 * Rafraichie une fois par jour, avec cache disque si l'API est injoignable.
 */
public final class OfficialItems {
    private static final String URL = "https://api.hypixel.net/v2/resources/skyblock/items";

    /** Remplaces d'un coup (jamais modifies sur place) : lisibles depuis n'importe quel thread. */
    public volatile Set<String> ids = Set.of();
    public volatile Map<String, String> idToName = Map.of();
    /** Prix de vente a un marchand (PNJ), sans taxe. */
    public volatile Map<String, Double> npc = Map.of();
    public volatile String version = "";

    /** @return true si une liste exploitable (>= 1000 items) est chargee. */
    public boolean load(Path cache) {
        try {
            boolean stale = !Files.exists(cache)
                    || System.currentTimeMillis() - Files.getLastModifiedTime(cache).toMillis() > 24L * 3600 * 1000;
            if (stale) {
                try {
                    String body;
                    try (java.io.Reader r = HypixelApi.open(URL, false)) {
                        java.io.StringWriter w = new java.io.StringWriter();
                        r.transferTo(w);
                        body = w.toString();
                    }
                    if (body.contains("\"items\"")) {
                        Files.createDirectories(cache.getParent());
                        Files.writeString(cache, body);
                    }
                } catch (Exception ignored) { /* on retombe sur le cache */ }
            }
            if (!Files.exists(cache)) return false;
            JsonObject root;
            try (java.io.Reader r = Files.newBufferedReader(cache)) { root = JsonParser.parseReader(r).getAsJsonObject(); }
            JsonArray arr = root.getAsJsonArray("items");
            Set<String> newIds = new HashSet<>();
            Map<String, String> newNames = new HashMap<>();
            Map<String, Double> newNpc = new HashMap<>();
            for (JsonElement el : arr) {
                JsonObject o = el.getAsJsonObject();
                if (!o.has("id")) continue;
                String id = Ids.norm(o.get("id").getAsString());
                newIds.add(id);
                if (o.has("name") && !o.get("name").isJsonNull())
                    newNames.put(id, Ids.stripColor(o.get("name").getAsString().replaceAll("%%\\w+%%", "")).trim());
                if (o.has("npc_sell_price") && o.get("npc_sell_price").getAsDouble() > 0) newNpc.put(id, o.get("npc_sell_price").getAsDouble());
            }
            if (newIds.size() < 1000) return false;
            ids = Set.copyOf(newIds);
            idToName = Map.copyOf(newNames);
            npc = Map.copyOf(newNpc);
            version = root.has("version") && !root.get("version").isJsonNull() ? root.get("version").getAsString() : "";
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
