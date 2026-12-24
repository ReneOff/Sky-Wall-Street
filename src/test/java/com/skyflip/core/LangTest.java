package com.skyflip.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LangTest {
    @AfterEach void retourAuFrancais() { Lang.english = false; }

    @Test void francaisIntact() { assertEquals("Vendre", Lang.t("Vendre")); }

    @Test void anglais() {
        Lang.english = true;
        String[][] want = {{"Vendre", "Sell"}, {"Enchanted Coal", "Enchanted Coal"}, {"10 122 en stock", "10 122 in stock"},
                {"Mets un sell order au Bazaar. Tu gagnes 9.73M de plus, compte environ 9 h.", "Place a sell order on the Bazaar. You earn 9.73M more, takes about 9h."},
                {"2 étapes, forge 2 j 4 h", "2 steps, forge 2d 4h"}, {"Il n'existe pas", "Il n'existe pas"}, {"Sell", "Sell"}, {"Mr. X", "Mr. X"}, {"Prix habituel : 1.63M", "Usual price: 1.63M"},
                {"Temps pour en vendre 1 à 618 148", "Time to sell 1 at 618 148"}, {"Temps pour en vendre 20", "Time to sell 20"}, {"618 148, plus haut que d'habitude", "618 148, higher than usual"},
                {"Tu seras prévenu si le prix dépasse 5 000.", "You will be told if the price goes above 5 000."},
                {"Les acheteurs n'offrent que 1.0M. Peu de ventes : 16 par jour.", "Buyers only offer 1.0M. Few sales: 16 per day."},
                {"4. Forger 2 Golden Plate : 2 j 4 h par item, 5 slots : 12 h", "4. Forge 2 Golden Plate: 2d 4h per item, 5 slots: 12h"},
                {"Peu de ventes : 16 par jour. Les acheteurs n'offrent que 1.0M", "Few sales: 16 per day. Buyers only offer 1.0M"}};
        for (String[] w : want) assertEquals(w[1], Lang.t(w[0]));
    }
}
