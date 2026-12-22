package com.skyflip.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HypixelApiTest {
    @Test void nomLisiblePourUnItemInconnu() {
        assertEquals("Livre Champion X", RecipeRepo.guessName("ENCHANTMENT_CHAMPION_10"));
        assertEquals("Livre Curse Of Vanishing", RecipeRepo.guessName("ENCHANTMENT_CURSE_OF_VANISHING_0"));
        assertEquals("Abyssal Lantern Shard", RecipeRepo.guessName("SHARD_ABYSSAL_LANTERN"));
        assertEquals("Balloon Hat 2025", RecipeRepo.guessName("BALLOON_HAT_2025"));
        RecipeRepo r = new RecipeRepo();
        r.mergeNames(java.util.Map.of("PET_SKIN_WOLF", "DarkWolf"));
        assertEquals("Dark Wolf Skin", r.displayName("PET_SKIN_WOLF"));
    }

    @Test void pauseApresUnRefus() {
        assertEquals(42, HypixelApi.pauseSec("42", 1), "Hypixel dit combien attendre");
        assertEquals(3600, HypixelApi.pauseSec("999999", 1), "jamais plus d'une heure");
        assertEquals(60, HypixelApi.pauseSec(null, 1));
        assertEquals(240, HypixelApi.pauseSec("Wed, 21 Oct 2026 07:28:00 GMT", 3), "date : attente qui double");
        assertEquals(1800, HypixelApi.pauseSec(null, 500), "30 min au plus, sans debordement");
    }
}
