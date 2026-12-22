package com.skyflip.core;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TrackTest {
    private final Map<String, Long> stock = new HashMap<>();

    private long q(String id) { return stock.getOrDefault(id, 0L); }

    private static Advisor.Step make(String kind, String item, long qty, Map<String, Long> in) { return new Advisor.Step(kind, item, qty, 0, 0, 0, 0, qty, kind.equals("FORGE") ? 3600 : 0, in); }

    /** 100 canne -> 10 papier (a la main), 10 papier + 5 griffe -> 1 livre (forge). */
    private Track livre() {
        return Track.of(List.of(make("CRAFT", "PAPIER", 10, Map.of("CANNE", 100L)), make("FORGE", "LIVRE", 1, Map.of("PAPIER", 10L, "GRIFFE", 5L, Ids.COIN, 900L))), this::q);
    }

    private static List<String> ids(List<Track.Step> s) { return s.stream().map(x -> x.item).toList(); }

    @Test void avanceSeulDUneEtapeALaSuivante() {
        stock.put("GRIFFE", 50L);
        Track t = livre();
        t.update(this::q, 1);
        assertEquals(List.of("CANNE"), ids(t.current()));                      // les griffes sont deja la, les coins ne comptent pas
        assertEquals("1/3", t.stage() + "/" + t.stages());
        assertEquals("PAPIER", t.next().item);
        stock.put("CANNE", 100L);
        assertTrue(t.update(this::q, 2));
        assertEquals(List.of("PAPIER"), ids(t.current()));
        assertEquals("2/3", t.stage() + "/" + t.stages());
        stock.remove("CANNE"); stock.put("PAPIER", 10L);
        t.update(this::q, 3);
        assertEquals(List.of("LIVRE"), ids(t.current()));
        assertNull(t.next());
        stock.remove("PAPIER"); stock.put("GRIFFE", 45L);                       // tout est dans la forge : on ne recule pas
        t.update(this::q, 4);
        assertEquals(List.of("LIVRE"), ids(t.current()));
        assertEquals(0, t.finishedAt);
        stock.put("LIVRE", 1L);
        t.update(this::q, 5);
        assertEquals(5, t.finishedAt);
        assertTrue(t.current().isEmpty());
        stock.remove("LIVRE");                                                  // vendu : reste fini
        assertFalse(t.update(this::q, 6));
    }

    @Test void parPetitsBouts() {
        stock.put("GRIFFE", 5L); stock.put("CANNE", 50L);
        Track t = livre();
        t.update(this::q, 1);
        assertEquals(50, t.have(t.steps.stream().filter(s -> s.item.equals("CANNE")).findFirst().orElseThrow(), this::q));
        stock.put("CANNE", 0L); stock.put("PAPIER", 5L);                        // moitie deja transformee : il ne reste que 50 cannes a trouver
        t.update(this::q, 2);
        assertEquals(50, t.need(t.steps.stream().filter(s -> s.item.equals("CANNE")).findFirst().orElseThrow()));
        stock.put("CANNE", 50L);
        t.update(this::q, 3);
        assertEquals(List.of("PAPIER"), ids(t.current()));
    }

    @Test void unItemDejaPossedeNeFinitPasLeSuivi() {
        stock.put("LIVRE", 3L);
        Track t = livre();
        t.update(this::q, 1);
        assertEquals(0, t.finishedAt);
        stock.put("LIVRE", 4L);
        t.update(this::q, 2);
        assertEquals(2, t.finishedAt);
    }

    @Test void rangements() {
        assertEquals("Ender Chest 2", Storage.boxOf("Ender Chest (2/9)"));
        assertEquals("Ender Chest 1", Storage.boxOf("Ender Chest"));
        assertEquals("Backpack 12", Storage.boxOf("\u00a78Jumbo Backpack (Slot #12)"));
        assertEquals("Backpack 3", Storage.boxOf("Greater Backpack \u2726 (Slot #3)"));
        assertNull(Storage.boxOf("Large Mining Sack"));
        assertEquals("Backpack 3", Storage.boxInMenu("Backpack Slot 3"));
        assertNull(Storage.boxInMenu("Empty Backpack Slot 4"));
        assertEquals("DAEDALUS_STICK", Storage.countedId("DAEDALUS_STICK", Set.of("id", "uuid"), Map.of()));
        assertEquals("", Storage.countedId("HYPERION", Set.of("id", "modifier"), Map.of()));
        assertEquals("ENCHANTMENT_SHARPNESS_5", Storage.countedId("ENCHANTED_BOOK", Set.of("id", "enchantments"), Map.of("sharpness", 5)));
        assertEquals("", Storage.countedId("ENCHANTED_BOOK", Set.of("id"), Map.of("sharpness", 5, "luck", 4)));
        SackState st = new SackState();
        st.set("COAL", 10);
        assertTrue(st.storage.put("Backpack 1", Map.of("COAL", 5L, "STICK", 1L), 7));
        assertFalse(st.storage.put("Backpack 1", Map.of("COAL", 5L, "STICK", 1L), 8));
        assertEquals(Map.of("COAL", 15L, "STICK", 1L), st.all());
        assertEquals(15L, st.copy().all().get("COAL"));
        st.storage.forget("Backpack 1");
        assertEquals(Map.of("COAL", 10L), st.all());
        st.storage.put("Ender Chest 1", Map.of("COAL", 1L), 9);
        assertTrue(st.storage.owned(Set.of("Backpack 2", "Backpack 3")));        // aucune page d'ender chest lue dans ce menu : on ne l'oublie pas
        assertEquals(Set.of("Ender Chest 1", "Backpack 2", "Backpack 3"), st.storage.owned);
        assertTrue(st.storage.owned(Set.of("Backpack 2", "Ender Chest 1")));
        assertEquals(Set.of("Ender Chest 1", "Backpack 2"), st.storage.owned);
        assertFalse(st.storage.owned(Set.of()));
    }
}
