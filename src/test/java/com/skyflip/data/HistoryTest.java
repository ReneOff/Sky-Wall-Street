package com.skyflip.data;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class HistoryTest {
    @Test void ventesAh() {
        assertEquals(72, History.salesPerDay("{\"min\":3999999,\"median\":5900000,\"volume\":144.0,\"max\":8450000}"));   // 2 jours de ventes
        assertEquals(0, History.salesPerDay("{\"volume\":0}"));
        for (String ko : new String[]{"", "null", "{}", "<html>", "{\"volume\":null}"}) assertEquals(-1, History.salesPerDay(ko));
    }
}
