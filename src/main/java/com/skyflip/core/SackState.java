package com.skyflip.core;

import java.util.*;

/** Contenu connu des sacks. Recale sur le GUI (quantites exactes), mis a jour en direct par le chat. */
public final class SackState {
    public static final class GuiInfo {
        public long ts;
        public int items;
        public int unresolved;
        public int approx;
        /** Pages deja lues et nombre total de pages du sack (1 si une seule). */
        public java.util.Set<Integer> pagesSeen = new java.util.TreeSet<>();
        public int pagesTotal = 1;
        public boolean complete() { return pagesSeen.isEmpty() || pagesSeen.size() >= pagesTotal; }
        /** Contenu lu dans ce sack : id -> quantite (les items non reconnus sont notes "?nom"). */
        public Map<String, Long> contents = new LinkedHashMap<>();
    }

    public Map<String, Long> items = new HashMap<>();
    /** IDs dont la quantite lue etait abregee (ex. "1.2k") : valeur approximative. */
    public Set<String> approx = new HashSet<>();
    /** Items lus dans un sack mais absents de la base d'IDs : nom affiche -> quantite. Rien n'est cache. */
    public Map<String, Long> unknown = new HashMap<>();
    /** Menus de sacks deja lus : titre -> infos. */
    public Map<String, GuiInfo> guis = new LinkedHashMap<>();
    public long lastGuiSync = 0;
    /** Noms des sacks vus dans "Sack of Sacks" (pour signaler ceux jamais ouverts). */
    public Set<String> sackNames = new TreeSet<>();

    /** Inventaire, ender chest et backpacks. */
    public Storage storage = new Storage();

    /** Sacks (titre du menu) et rangements verrouilles : le joueur garde leur contenu, il ne compte plus. */
    public Set<String> locked = new TreeSet<>();

    public boolean locked(String name) {
        return locked.contains(name) || !locked.isEmpty() && guis.containsKey(name) && locked.stream().anyMatch(l -> SackParse.sameSack(l, name));   // le titre change quand le sack est agrandi
    }

    public void toggleLock(String name) {
        if (locked(name)) locked.removeIf(l -> l.equals(name) || guis.containsKey(name) && SackParse.sameSack(l, name)); else locked.add(name);
    }

    /** Quantite dans les sacks non verrouilles. */
    public long free(String id) {
        String k = Ids.norm(id);
        if (!locked.isEmpty()) for (Map.Entry<String, GuiInfo> g : guis.entrySet()) if (g.getValue().contents.containsKey(k) && locked(g.getKey())) return 0;
        return get(k);
    }

    /** Ce que le mod peut proposer : sacks et rangements, sauf ce qui est verrouille. */
    public Map<String, Long> all() {
        Map<String, Long> m = new HashMap<>();
        for (String id : items.keySet()) { long n = free(id); if (n > 0) m.put(id, n); }
        storage.addTo(m, locked);
        return m;
    }

    /** Tout ce que possede le joueur, verrouille ou non. */
    public Map<String, Long> everything() {
        Map<String, Long> m = new HashMap<>(items);
        storage.addTo(m, Set.of());
        return m;
    }
    /** Copie independante (pour calculer sans bloquer le jeu). */
    public SackState copy() {
        SackState c = new SackState();
        c.items.putAll(items);
        c.approx.addAll(approx);
        c.unknown.putAll(unknown);
        for (Map.Entry<String, GuiInfo> e : guis.entrySet()) {
            GuiInfo g = new GuiInfo();
            g.pagesSeen.addAll(e.getValue().pagesSeen); g.pagesTotal = e.getValue().pagesTotal; g.ts = e.getValue().ts; g.items = e.getValue().items; g.unresolved = e.getValue().unresolved; g.approx = e.getValue().approx;
            g.contents.putAll(e.getValue().contents);
            c.guis.put(e.getKey(), g);
        }
        c.lastGuiSync = lastGuiSync;
        c.sackNames.addAll(sackNames);
        c.locked.addAll(locked);
        c.storage = storage.copy();
        return c;
    }

    /** Nom (dans "Sack of Sacks") du sack que possede le joueur pour ce menu, ou null. */
    public String ownedName(String guiTitle) {
        for (String n : sackNames) if (SackParse.sameSack(n, guiTitle)) return n;
        return null;
    }

    /** Sacks du joueur dont aucun menu n'a ete lu, ou dont il manque des pages. */
    public java.util.List<String> toOpen() {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String n : sackNames) {
            GuiInfo found = null;
            for (java.util.Map.Entry<String, GuiInfo> g : guis.entrySet()) if (SackParse.sameSack(n, g.getKey())) found = g.getValue();
            if (found == null) out.add(n);
            else if (!found.complete()) out.add(n + " (page " + (found.pagesSeen.size() + 1) + "/" + found.pagesTotal + ")");
        }
        return out;
    }

    public void set(String id, long qty) {
        String k = Ids.norm(id);
        approx.remove(k);
        if (qty <= 0) items.remove(k); else items.put(k, qty);
    }

    public void setApprox(String id, long qty) {
        set(id, qty);
        if (qty > 0) approx.add(Ids.norm(id));
    }

    public long get(String id) { return items.getOrDefault(Ids.norm(id), 0L); }

    public void apply(String id, long delta) {
        String k = Ids.norm(id);
        boolean wasApprox = approx.contains(k);
        set(id, Math.max(0, get(id) + delta));
        if (wasApprox && items.containsKey(k)) approx.add(k);
    }

    /**
     * Reporte la quantite actuelle d'un item dans le contenu lu du menu de son sack (page Sacks), apres un changement
     * venu du chat. Sinon la page Sacks gardait la quantite du dernier passage dans le menu.
     * Sack trouve par le contenu deja lu, sinon par le nom donne dans le message ("Mining Sack").
     */
    public void syncGui(String id, String sackName) {
        String k = Ids.norm(id);
        long q = get(k);
        List<GuiInfo> targets = new ArrayList<>();   // un item peut etre dans plusieurs sacks (ex. bonbons : Spooky et Events), quantite commune
        for (GuiInfo g : guis.values()) if (g.contents.containsKey(k)) targets.add(g);
        if (targets.isEmpty() && q > 0 && sackName != null && !sackName.isEmpty())
            for (Map.Entry<String, GuiInfo> e : guis.entrySet()) if (SackParse.sameSack(e.getKey(), sackName)) { targets.add(e.getValue()); break; }
        for (GuiInfo target : targets) {
            if (q > 0) target.contents.put(k, q); else target.contents.remove(k);
            target.items = target.contents.size();
        }
    }

    public void setUnknown(String name, long qty) {
        if (qty <= 0) unknown.remove(name); else unknown.put(name, qty);
    }

    public void applyUnknown(String name, long delta) {
        setUnknown(name, Math.max(0, unknown.getOrDefault(name, 0L) + delta));
    }
}
