package com.skyflip.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PriceBookTest {
    @Test void taxeBazaar() {
        PriceBook pb = new PriceBook();
        pb.putBz("X", new PriceBook.Bz(1000.1, 900, 1000, 1000));
        Config cfg = new Config();
        cfg.bzTax = 0.01125;
        assertEquals(988.75, pb.sell("X", cfg).netPerUnit(), 1e-6);   // 1000 - 1,125 %
        cfg.taxMult = 4;                                              // Derpy
        assertEquals(955, pb.sell("X", cfg).netPerUnit(), 1e-6);
    }

    @Test void suspectOuSeulementCalme() {
        PriceBook pb = new PriceBook();
        pb.putBz("SAIN", new PriceBook.Bz(1000, 900, 1e6, 1e6));
        pb.putBz("ECART", new PriceBook.Bz(1400, 1000, 1e6, 1e6));
        pb.putBz("CALME", new PriceBook.Bz(1000, 900, 1, 1));
        pb.putBz("LES_DEUX", new PriceBook.Bz(1400, 1000, 1, 1));
        pb.putBz("SANS_ACHETEUR", new PriceBook.Bz(1000, 0, 1e6, 1e6));
        Object[][] want = {{"SAIN", 0, false}, {"ECART", 1, false}, {"CALME", 1, false}, {"LES_DEUX", 2, true}, {"SANS_ACHETEUR", 1, true}};
        for (Object[] w : want) {
            var r = Risk.assess((String) w[0], pb, null, new Config(), 0);
            assertEquals(w[1], r.size(), (String) w[0]);
            assertEquals(w[2], Risk.suspect(r), (String) w[0]);
        }
    }

    @Test void taxesAh() {
        assertEquals(990_000 * 0.99, PriceBook.ahNet(990_000), 1e-6);
        assertEquals(5_000_000 * 0.98, PriceBook.ahNet(5_000_000), 1e-6);
        assertEquals(50_000_000 * 0.97, PriceBook.ahNet(50_000_000), 1e-6);
        assertEquals(5_000_000 * 0.95, PriceBook.ahNet(5_000_000, 4), 1e-6);
    }
}
