package com.skyflip.client;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CanvasTest {
    @Test
    void tailleSelonLEcran() {
        assertEquals(1, Canvas.step(1920, 1080));
        assertEquals(0.75, Canvas.step(1280, 720));
        assertEquals(4 / 3.0, Canvas.step(2560, 1440), 1e-9);
        assertEquals(2, Canvas.step(3840, 2160));
        assertEquals(0.5, Canvas.step(300, 200));   // jamais plus petit
    }

    @Test
    void fenetreLaisseVoirLeJeu() {
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[]{1574, 907}, Canvas.window(1920, 1080));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[]{1540, 880}, Canvas.window(1707, 960));   // 1280x720 : tout doit encore tenir
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[]{960, 560}, Canvas.window(1000, 600));    // tres petit : jamais plus grand que l'ecran
    }

    @Test
    void pagesDePrix() {
        int[] h = {60, 38, 38, 38, 60, 38};
        boolean[] t = {true, false, false, false, true, false};
        List<int[]> p = SkyFlipScreen.paginate(h, t, 240);
        assertEquals(2, p.size());                                           // le titre suivant part avec sa premiere ligne
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[]{0, 4}, p.get(0));
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[]{4, 6}, p.get(1));
        assertEquals(1, SkyFlipScreen.paginate(h, t, 1000).size());
    }

    @Test
    void nombresALaFrancaise() {
        assertEquals("145,11 M", Canvas.clean("145.11M"));
        assertEquals("+1,2 k", Canvas.clean("+1.2k"));
        assertEquals("0%", Canvas.clean("-0.0%"));
        assertEquals("-0,1%", Canvas.clean("-0.1%"));
        assertEquals("15 Minecart", Canvas.clean("15 Minecart"));
    }

    @Test
    void texteLisse() {
        java.awt.image.BufferedImage im = Canvas.raster("Mythic 3 / 5 \u2605", 12, true, 0.04, -1, -1);   // l'etoile n'est pas dans la police
        java.util.Set<Integer> alphas = new java.util.HashSet<>();
        for (int x = 0; x < im.getWidth(); x++) for (int y = 0; y < im.getHeight(); y++) alphas.add(im.getRGB(x, y) >>> 24);
        org.junit.jupiter.api.Assertions.assertTrue(alphas.contains(0) && alphas.contains(255) && alphas.size() > 40, "bords adoucis");
    }

    @Test
    void bordsArrondisTransparents() {
        Canvas.Fill f = Canvas.Fill.flat(0xFF102030, 0);
        assertEquals(0xFF102030, Canvas.pixel(0, 0, 50, 20, 20, 1, f, 1, 0, 100));
        assertEquals(0, Canvas.pixel(49.5, 19.5, 50, 20, 20, 1, f, 1, 0, 100));   // le coin est vide
    }

    @Test
    void parallaxe() {
        double a = Canvas.ease(-1, 1, 100, 180), b = -1;
        for (int i = 0; i < 24; i++) b = Canvas.ease(b, 1, 100 / 24.0, 180);
        assertEquals(a, b, 1e-9);                                            // 10 ou 240 images par seconde : meme endroit
        assertEquals(1, Canvas.ease(-1, 1, 5000, 180), 1e-9);
        assertEquals(0.5, Canvas.ease(Double.NaN, 0.5, 16, 180), 1e-9);        // a l'ouverture : deja en place
        assertEquals(3, Canvas.inner(450), 1e-9);
        assertEquals(Canvas.inner(5), Canvas.inner(902), 1e-9);
        for (double y = 3.5; y < 32; y++) org.junit.jupiter.api.Assertions.assertTrue(Canvas.inner(y) >= 3 && Canvas.inner(y) < 32);
    }
}
