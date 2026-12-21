package com.skyflip.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SackParseTest {
    @Test void quantiteExacteOuRien() {
        assertEquals(20160, SackParse.parseStored("§7Stored: §e20,160§7/60.4k"));
        assertEquals(-1, SackParse.parseStored("§7Stored: §e1.2k§7/60.4k"));   // abregee : jamais prise pour exacte
        assertEquals(1200, SackParse.parseStoredApprox("§7Stored: §e1.2k§7/60.4k"));
    }

    @Test void gemmes() {
        assertEquals(new SackParse.Gem("ROUGH_RUBY_GEM", 78999, true), SackParse.parseGem("❤ Ruby Gemstones", " Rough: 78,999 (78,999)", ""));
        assertEquals(new SackParse.Gem("FINE_JADE_GEM", 5968, true), SackParse.parseGem("☘ Jade Gemstones", "Amount: 5,968", "Fine"));
        assertNull(SackParse.parseGem("☘ Jade Gemstones", "Amount: 5,968", ""));
    }

    @Test void changementsDuChat() {
        var d = SackParse.parseDeltas("Added items:\n  +1,044 Mithril (Mining Sack)\n\nRemoved items:\n  -100 Coal (Mining Sack)");
        assertEquals(2, d.size());
        assertEquals(new SackParse.Delta("Mithril", 1044, "Mining Sack"), d.get(0));
        assertEquals(-100, d.get(1).qty());
    }

    @Test void pasDeDoubleCompte() {
        assertFalse(SackParse.applyDelta(90_000, 100_000, 30));   // menu relu pendant la periode du message
        assertTrue(SackParse.applyDelta(60_000, 100_000, 30));
    }

    @Test void sacksDifferents() {
        assertTrue(SackParse.sameSack("Large Mining Sack", "Mining Sack"));
        assertFalse(SackParse.sameSack("Lava Fishing Sack", "Fishing Sack"));
    }
}
