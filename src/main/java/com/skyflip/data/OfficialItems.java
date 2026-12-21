package com.skyflip.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.skyflip.core.Ids;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Liste officielle des items SkyBlock (API Hypixel /resources/skyblock/items, sans cle) : IDs et noms a jour.
 * Rafraichie toutes les 6 h, avec cache disque si l'API est injoignable.
 */
public final class OfficialItems {
    private static final String URL = "https://api.hypixel.net/v2/resources/skyblock/items";

    /** Remplaces d'un coup (jamais modifies sur place) : lisibles depuis n'importe quel thread. */
    public volatile Set<String> ids = Set.of();
    public volatile Map<String, String> idToName = Map.of();
    public volatile String version = "";

    /** @return true si une liste exploitable (>= 1000 items) est chargee. */
    public boolean load(Path cache) {
        try {
            boolean stale = !Files.exists(cache)
                    || System.currentTimeMillis() - Files.getLastModifiedTime(cache).toMillis() > 6L * 3600 * 1000;
            if (stale) {
                try {
                    HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                            .followRedirects(HttpClient.Redirect.NORMAL).build();
                    HttpRequest req = HttpRequest.newBuilder(URI.create(URL)).timeout(Duration.ofSeconds(30))
                            .header("User-Agent", "SkyWallStreet/1").GET().build();
                    HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
                    if (res.statusCode() == 200 && res.body().contains("\"items\"")) {
                        Files.createDirectories(cache.getParent());
                        Files.writeString(cache, res.body());
                    }
                } catch (Exception ignored) { /* on retombe sur le cache */ }
            }
            if (!Files.exists(cache)) return false;
            JsonObject root = JsonParser.parseString(Files.readString(cache)).getAsJsonObject();
            JsonArray arr = root.getAsJsonArray("items");
            Set<String> newIds = new HashSet<>();
            Map<String, String> newNames = new HashMap<>();
            for (JsonElement el : arr) {
                JsonObject o = el.getAsJsonObject();
                if (!o.has("id")) continue;
                String id = Ids.norm(o.get("id").getAsString());
                newIds.add(id);
                if (o.has("name") && !o.get("name").isJsonNull())
                    newNames.put(id, Ids.stripColor(o.get("name").getAsString()).trim());
            }
            if (newIds.size() < 1000) return false;
            ids = Set.copyOf(newIds);
            idToName = Map.copyOf(newNames);
            version = root.has("version") && !root.get("version").isJsonNull() ? root.get("version").getAsString() : "";
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
