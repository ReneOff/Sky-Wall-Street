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
                {"Mets un ordre de vente au Bazaar. Tu gagnes 9.73M de plus, compte environ 9 h.", "Place a sell order on the Bazaar. You earn 9.73M more, allow about 9h."},
                {"2 étapes, forge 2 j 4 h", "2 steps, forge 2d 4h"}, {"Il n'existe pas", "Il n'existe pas"}, {"Sell", "Sell"}, {"Mr. X", "Mr. X"}, {"Prix 40% plus haut que d'habitude (1.63M), il peut retomber.", "Price 40% higher than usual (1.63M), it may drop."},
                {"Tu seras prévenu si le prix dépasse 5 000.", "You will be told if the price goes above 5 000."},
                {"Peu d'achats : 16 par jour. Vendu 5.0M mais les acheteurs n'offrent que 1.0M.", "Few buys: 16 per day. Listed at 5.0M but buyers only offer 1.0M."}};
        for (String[] w : want) assertEquals(w[1], Lang.t(w[0]));
    }
}
