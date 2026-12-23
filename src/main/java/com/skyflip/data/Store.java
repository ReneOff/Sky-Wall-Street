package com.skyflip.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.skyflip.core.AhVolume;
import com.skyflip.core.Config;
import com.skyflip.core.Portfolio;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Sauvegarde JSON locale (config, suivi des prix d'obtention, volumes AH). */
public final class Store {
    private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
    private final Path dir;

    public Store(Path dir) { this.dir = dir; }

    /** Dossier du mod dans config. Les versions 2.x l'appelaient skyflip : il est renomme, le joueur garde tout. */
    public static Path folder(Path config) {
        Path dir = config.resolve("SkyWallStreet"), old = config.resolve("skyflip");
        if (Files.exists(dir) || !Files.isDirectory(old)) return dir;
        try { return Files.move(old, dir); } catch (IOException e) { return old; }   // dossier ouvert ailleurs : nouvel essai au prochain lancement
    }

    public <T> T load(String file, Class<T> type, T fallback) {
        try {
            Path p = dir.resolve(file);
            if (!Files.exists(p)) return fallback;
            T v = gson.fromJson(Files.readString(p), type);
            return v != null ? v : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    /** Texte JSON d'un objet : rapide, a faire sous le verrou de l'objet. L'ecriture (write), lente, se fait ensuite sans verrou. */
    public String json(Object o) { return gson.toJson(o); }

    public void save(String file, Object o) { write(file, json(o)); }

    public void write(String file, String json) {
        try {
            Files.createDirectories(dir);
            Path tmp = dir.resolve(file + ".tmp");
            Files.writeString(tmp, json);
            Files.move(tmp, dir.resolve(file), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) { }
    }

    public Config config() { return load("config.json", Config.class, new Config()); }
    public Portfolio portfolio() { return load("portfolio.json", Portfolio.class, new Portfolio()); }
    public AhVolume ahVolume() { return load("ah_volume.json", AhVolume.class, new AhVolume()); }
}
