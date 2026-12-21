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

    @Test void taxesAh() {
        assertEquals(990_000 * 0.99, PriceBook.ahNet(990_000), 1e-6);
        assertEquals(5_000_000 * 0.98, PriceBook.ahNet(5_000_000), 1e-6);
        assertEquals(50_000_000 * 0.97, PriceBook.ahNet(50_000_000), 1e-6);
        assertEquals(5_000_000 * 0.95, PriceBook.ahNet(5_000_000, 4), 1e-6);
    }
}
