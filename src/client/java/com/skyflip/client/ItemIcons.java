package com.skyflip.client;

import com.skyflip.core.Icons;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Icones d'items pour l'interface. Tout passe par la reflexion : si un nom de classe/methode de Minecraft 26.2
 * differe de ce que j'attends, l'ecran retombe simplement sur des tuiles colorees avec les initiales (rien ne plante).
 */
final class ItemIcons {
    private static final Logger LOG = LoggerFactory.getLogger("skyflip");

    private final Map<String, ItemStack> cache = new HashMap<>();
    private final Map<String, Boolean> missing = new HashMap<>();
    private Object itemRegistry;
    private Method parseId;      // Identifier.parse(String)
    private Method getValue;     // Registry.getValue(Identifier)
    private Object airItem;
    private Object itemModelType; // DataComponents.ITEM_MODEL
    private Method stackSet;     // ItemStack.set(type, value)
    private Method drawItem;     // GuiGraphicsExtractor.item(ItemStack, int, int)
    private boolean initDone = false;
    private boolean drawBroken = false;
    String status = "non initialise";

    private static Class<?> cls(String... names) {
        for (String n : names) {
            try { return Class.forName(n); } catch (Throwable ignored) { }
        }
        return null;
    }

    private void init() {
        if (initDone) return;
        initDone = true;
        try {
            Class<?> reg = cls("net.minecraft.core.registries.BuiltInRegistries");
            itemRegistry = reg.getField("ITEM").get(null);
            Class<?> idc = cls("net.minecraft.resources.Identifier", "net.minecraft.resources.ResourceLocation");
            parseId = idc.getMethod("parse", String.class);
            for (Method m : itemRegistry.getClass().getMethods()) {
                if ((m.getName().equals("getValue") || m.getName().equals("get")) && m.getParameterCount() == 1
                        && m.getParameterTypes()[0].isAssignableFrom(idc)) { getValue = m; if (m.getName().equals("getValue")) break; }
            }
            airItem = unwrap(getValue.invoke(itemRegistry, parseId.invoke(null, "minecraft:air")));
            try {
                Class<?> dc = cls("net.minecraft.core.component.DataComponents");
                itemModelType = dc.getField("ITEM_MODEL").get(null);
                for (Method m : ItemStack.class.getMethods())
                    if (m.getName().equals("set") && m.getParameterCount() == 2) { stackSet = m; break; }
            } catch (Throwable t) { itemModelType = null; }
            for (Method m : GuiGraphicsExtractor.class.getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (m.getName().equals("item") && p.length == 3 && p[0] == ItemStack.class && p[1] == int.class && p[2] == int.class) { drawItem = m; break; }
            }
            status = drawItem == null ? "dessin d'items introuvable (tuiles colorees)" : "ok";
        } catch (Throwable t) {
            status = "indisponible (" + t + ")";
            LOG.warn("Icones : {}", t.toString());
        }
    }

    private static Object unwrap(Object o) {
        if (o instanceof Optional<?> opt) return opt.orElse(null);
        return o;
    }

    private ItemStack make(String base, String model, boolean useModel) {
        try {
            Object item = unwrap(getValue.invoke(itemRegistry, parseId.invoke(null, "minecraft:" + base)));
            if (item == null || (item == airItem && !base.equals("air"))) return null;
            ItemStack st = null;
            for (Constructor<?> c : ItemStack.class.getConstructors())
                if (c.getParameterCount() == 1 && c.getParameterTypes()[0].isInstance(item)) { st = (ItemStack) c.newInstance(item); break; }
            if (st == null) return null;
            if (useModel && !model.isEmpty() && itemModelType != null && stackSet != null) {
                try { stackSet.invoke(st, itemModelType, parseId.invoke(null, model)); } catch (Throwable ignored) { }
            }
            return st;
        } catch (Throwable t) {
            return null;
        }
    }

    /** ItemStack pour une icone, ou null (-> tuile coloree). */
    ItemStack stack(Icons.Spec spec, boolean useModels) {
        init();
        if (getValue == null) return null;
        String key = spec.base() + "|" + (useModels ? spec.model() : "");
        ItemStack st = cache.get(key);
        if (st != null) return st;
        if (missing.containsKey(key)) return null;
        st = make(spec.base(), spec.model(), useModels);
        if (st == null) st = make("paper", "", false);
        if (st == null) { missing.put(key, true); return null; }
        cache.put(key, st);
        return st;
    }

    // ---- tetes (textures NEU) : reflexion, plusieurs variantes de l'API ; rien ne plante si ca ne marche pas
    private final Map<String, ItemStack> heads = new HashMap<>();
    private boolean headInit = false;
    private Class<?> gpClass, propClass, rpClass;
    private Object profileType;
    String headStatus = "pas essaye";
    private int headOk = 0, headFail = 0;

    private void headInit() {
        if (headInit) return;
        headInit = true;
        try {
            gpClass = Class.forName("com.mojang.authlib.GameProfile");
            propClass = Class.forName("com.mojang.authlib.properties.Property");
            rpClass = cls("net.minecraft.world.item.component.ResolvableProfile");
            Class<?> dc = cls("net.minecraft.core.component.DataComponents");
            profileType = dc.getField("PROFILE").get(null);
            if (stackSet == null) for (Method m : ItemStack.class.getMethods())
                if (m.getName().equals("set") && m.getParameterCount() == 2) { stackSet = m; break; }
            headStatus = "initialise";
        } catch (Throwable t) {
            headStatus = "indisponible (" + t + ")";
        }
    }

    private Object makeProfile(String texture) throws Exception {
        java.util.UUID uuid = java.util.UUID.nameUUIDFromBytes(texture.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Object prop = propClass.getConstructor(String.class, String.class).newInstance("textures", texture);
        // variante recente : GameProfile(UUID, String, PropertyMap) avec PropertyMap(Multimap)
        for (Constructor<?> c : gpClass.getConstructors()) {
            Class<?>[] p = c.getParameterTypes();
            if (p.length == 3 && p[0] == java.util.UUID.class && p[1] == String.class) {
                try {
                    Object mm = Class.forName("com.google.common.collect.ImmutableMultimap").getMethod("of", Object.class, Object.class).invoke(null, "textures", prop);
                    Object pm = p[2].getConstructor(Class.forName("com.google.common.collect.Multimap")).newInstance(mm);
                    return c.newInstance(uuid, "skyflip", pm);
                } catch (Throwable ignored) { }
            }
        }
        // variante ancienne : GameProfile(UUID, String) puis getProperties().put(...)
        Object gp = gpClass.getConstructor(java.util.UUID.class, String.class).newInstance(uuid, "skyflip");
        Object props = gpClass.getMethod("getProperties").invoke(gp);
        props.getClass().getMethod("put", Object.class, Object.class).invoke(props, "textures", prop);
        return gp;
    }

    /** Tete avec texture (ou null). */
    ItemStack head(String texture) {
        init();
        headInit();
        if (profileType == null || stackSet == null || texture == null || texture.isEmpty()) return null;
        ItemStack st = heads.get(texture);
        if (st != null) return st;
        if (heads.containsKey(texture)) return null;
        try {
            st = make("player_head", "", false);
            Object gp = makeProfile(texture);
            Object rp = null;
            for (Method m : rpClass.getMethods())
                if (java.lang.reflect.Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 1 && m.getParameterTypes()[0] == gpClass
                        && rpClass.isAssignableFrom(m.getReturnType())) { rp = m.invoke(null, gp); break; }
            if (rp == null) for (Constructor<?> c : rpClass.getConstructors())
                if (c.getParameterCount() == 1 && c.getParameterTypes()[0] == gpClass) { rp = c.newInstance(gp); break; }
            if (rp == null) throw new IllegalStateException("ResolvableProfile introuvable");
            stackSet.invoke(st, profileType, rp);
            heads.put(texture, st);
            headOk++;
            headStatus = "ok (" + headOk + " tetes, " + headFail + " echecs)";
            return st;
        } catch (Throwable t) {
            heads.put(texture, null);
            headFail++;
            headStatus = "echec : " + (t.getCause() != null ? t.getCause() : t) + " (" + headOk + " ok, " + headFail + " echecs)";
            return null;
        }
    }

    ItemStack ofBase(String base) { return stack(new Icons.Spec(base, ""), false); }

    boolean canDraw() { init(); return drawItem != null && !drawBroken; }

    /** Dessine l'item (16x16). false si ca n'a pas marche (l'appelant dessine alors une tuile coloree). */
    boolean draw(GuiGraphicsExtractor g, ItemStack st, int x, int y) {
        if (st == null || !canDraw()) return false;
        try {
            drawItem.invoke(g, st, x, y);
            return true;
        } catch (Throwable t) {
            drawBroken = true;
            status = "echec dessin : " + t;
            LOG.warn("Dessin d'item : {}", t.toString());
            return false;
        }
    }
}
