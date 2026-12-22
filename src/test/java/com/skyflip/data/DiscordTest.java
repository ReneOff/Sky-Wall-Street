package com.skyflip.data;

import com.skyflip.core.GameText;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class DiscordTest {
    private static String url(int n) { return "https://discord.com/api/webhooks/10000000000000000" + n + "/" + "a".repeat(68); }

    @Test void seulementDiscord() {
        assertTrue(Discord.valid(url(1)));
        for (String bad : List.of("", "http" + url(1).substring(5), url(1).replace("discord.com", "discord.com.evil.net"), url(1).replace("https://", "https://x@"), url(1) + "/../x", url(1) + "?wait=true"))
            assertFalse(Discord.valid(bad), bad);
    }

    @Test void unWebhookParJoueurEtParCategorie() {
        Discord d = new Discord();
        assertEquals("", d.set("moi", "bz", " " + url(1) + "\n"));
        assertEquals("", d.set("moi", "bz", url(1)));
        assertFalse(d.set("moi", "ah", url(1)).isEmpty());
        assertFalse(d.set("ami", "bz", url(1).replace("discord.com", "ptb.discord.com")).isEmpty());
        assertEquals("", d.set("ami", "bz", url(2)));
        assertEquals("", d.url("ami", "ah"));
        assertEquals(url(1), d.url("moi", "bz"));
    }

    private static Discord.Job job(String item, long end) { Discord.Job j = new Discord.Job(); j.item = item; j.end = end; return j; }

    @Test void forgeAnnonceeUneFois() {
        Discord d = new Discord();
        assertTrue(d.forge("moi", Map.of(1, job("Plate", 100_000), 2, job("Drill", 900_000)), Set.of(), 0));
        assertFalse(d.forge("moi", Map.of(1, job("Plate", 101_000), 2, job("Drill", 900_000)), Set.of(), 0), "relecture du menu");
        assertTrue(d.finished("moi", 50_000).isEmpty());
        d.forge("moi", Map.of(2, job("Drill", 900_000)), Set.of(1), 90_000);   // prete un peu plus tot que prevu
        List<GameText.Done> l = d.finished("moi", 90_000);
        assertEquals(1, l.size());
        assertEquals("Plate", l.get(0).body());
        assertTrue(d.finished("moi", 95_000).isEmpty());
        d.forge("moi", Map.of(), Set.of(), 200_000);          // retiree du menu : plus rien a annoncer
        assertTrue(d.finished("moi", 1_000_000).isEmpty());
    }
}
