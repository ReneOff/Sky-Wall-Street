package com.skyflip.client;

import org.junit.jupiter.api.Test;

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
    void nombresALaFrancaise() {
        assertEquals("145,11 M", Canvas.clean("145.11M"));
        assertEquals("+1,2 k", Canvas.clean("+1.2k"));
        assertEquals("0%", Canvas.clean("-0.0%"));
        assertEquals("-0,1%", Canvas.clean("-0.1%"));
        assertEquals("15 Minecart", Canvas.clean("15 Minecart"));
    }

    @Test
    void bordsArrondisTransparents() {
        Canvas.Fill f = Canvas.Fill.flat(0xFF102030, 0);
        assertEquals(0xFF102030, Canvas.pixel(0, 0, 50, 20, 20, 1, f, 1, 0, 100));
        assertEquals(0, Canvas.pixel(49.5, 19.5, 50, 20, 20, 1, f, 1, 0, 100));   // le coin est vide
    }
}
