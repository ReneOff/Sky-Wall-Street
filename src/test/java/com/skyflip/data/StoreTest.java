package com.skyflip.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class StoreTest {
    @Test void ancienDossierRepris(@TempDir Path config) throws Exception {
        assertEquals(config.resolve("SkyWallStreet"), Store.folder(config), "premiere installation");
        Files.createDirectories(config.resolve("skyflip/repo"));
        Files.writeString(config.resolve("skyflip/sack.json"), "x");
        Path dir = Store.folder(config);
        assertEquals("SkyWallStreet", dir.getFileName().toString());
        assertEquals("x", Files.readString(dir.resolve("sack.json")));
        assertFalse(Files.exists(config.resolve("skyflip")));
        Files.createDirectories(config.resolve("skyflip"));
        assertEquals(dir, Store.folder(config), "deja passe : l'ancien dossier ne remplace rien");
        assertEquals("x", Files.readString(dir.resolve("sack.json")));
    }
}
