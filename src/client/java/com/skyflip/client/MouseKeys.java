package com.skyflip.client;

import net.minecraft.client.Minecraft;

import java.lang.reflect.Method;

/**
 * Lit directement l'etat de la souris / du clavier via GLFW (par reflexion).
 * Pourquoi : les signatures de mouseClicked/keyPressed ont change entre versions de Minecraft ; ici rien ne depend d'elles.
 * Si GLFW est inaccessible, ready() = false et l'ecran utilise de simples boutons Minecraft.
 */
final class MouseKeys {
    private Method getMouse, getKey, getKeyName;
    private final boolean[] prevK = new boolean[349];   // GLFW_KEY_LAST = 348 : au-dela, GLFW ecrit une erreur dans le log
    private Object window;
    private boolean init = false, ok = false;
    private boolean prevMouse, prevLeft, prevRight;

    private void init() {
        if (init) return;
        init = true;
        try {
            Object w = Minecraft.class.getMethod("getWindow").invoke(Minecraft.getInstance());
            Method handle = null;
            for (Method m : w.getClass().getMethods())
                if (m.getParameterCount() == 0 && m.getReturnType() == long.class && (m.getName().equals("handle") || m.getName().equals("getWindow"))) { handle = m; break; }
            window = handle.invoke(w);
            Class<?> glfw = Class.forName("org.lwjgl.glfw.GLFW");
            getMouse = glfw.getMethod("glfwGetMouseButton", long.class, int.class);
            getKey = glfw.getMethod("glfwGetKey", long.class, int.class);
            try { getKeyName = glfw.getMethod("glfwGetKeyName", int.class, int.class); } catch (Throwable ignored) { }
            getMouse.invoke(null, window, 0);
            ok = true;
        } catch (Throwable t) {
            ok = false;
        }
    }

    boolean ready() { init(); return ok; }

    private boolean mouse(int b) {
        try { return ((Integer) getMouse.invoke(null, window, b)) == 1; } catch (Throwable t) { ok = false; return false; }
    }

    private boolean key(int k) {
        try { return ((Integer) getKey.invoke(null, window, k)) == 1; } catch (Throwable t) { return false; }
    }

    /** A appeler a l'ouverture : un bouton deja enfonce n'est pas un clic. */
    void reset() {
        init();
        if (!ok) return;
        prevMouse = mouse(0);
        prevLeft = key(263);
        prevRight = key(262);
        for (int k = 32; k < prevK.length; k++) prevK[k] = key(k);
    }

    /** true tant que le bouton gauche est maintenu (glisser-deposer). */
    boolean leftDown() { return ready() && mouse(0); }

    /** true une seule fois quand le bouton gauche vient d'etre enfonce. */
    boolean leftClicked() {
        if (!ready()) return false;
        boolean d = mouse(0);
        boolean c = d && !prevMouse;
        prevMouse = d;
        return c;
    }

    /** -1 = fleche gauche, +1 = fleche droite, 0 = rien (front montant). */
    int arrow() {
        if (!ready()) return 0;
        boolean l = key(263), r = key(262);
        int res = l && !prevLeft ? -1 : r && !prevRight ? 1 : 0;
        prevLeft = l; prevRight = r;
        return res;
    }

    /**
     * Caracteres tapes depuis le dernier appel. glfwGetKeyName donne la lettre selon la disposition reelle du clavier
     * (AZERTY compris) ; les chiffres de la rangee du haut demandent Maj en AZERTY.
     */
    String typed() {
        if (!ready()) return "";
        StringBuilder sb = new StringBuilder();
        boolean shift = key(340) || key(344);
        for (int k = 32; k <= 96; k++) {
            boolean d = key(k);
            if (d && !prevK[k]) {
                if (k == 32) sb.append(' ');
                else {
                    String n = null;
                    try { if (getKeyName != null) { Object o = getKeyName.invoke(null, k, 0); n = o == null ? null : o.toString(); } } catch (Throwable ignored) { }
                    if (n != null && n.length() == 1 && (Character.isLetterOrDigit(n.charAt(0)) || n.charAt(0) == ',' || n.charAt(0) == '.')) sb.append(Character.toLowerCase(n.charAt(0)));
                    else if (shift && k >= 48 && k <= 57) sb.append((char) k);
                }
            }
            prevK[k] = d;
        }
        // pave numerique : 320-329 = 0-9, 330 = point decimal (pratique en AZERTY, pas besoin de Maj)
        for (int k = 320; k <= 330; k++) {
            boolean d = key(k);
            if (d && !prevK[k]) sb.append(k == 330 ? '.' : (char) ('0' + k - 320));
            prevK[k] = d;
        }
        return sb.toString();
    }

    /** 1 = retour arriere, 2 = Entree (front montant). */
    int edit() {
        if (!ready()) return 0;
        boolean b = key(259), e = key(257);
        int r = b && !prevK[259] ? 1 : e && !prevK[257] ? 2 : 0;
        prevK[259] = b; prevK[257] = e;
        return r;
    }
}
