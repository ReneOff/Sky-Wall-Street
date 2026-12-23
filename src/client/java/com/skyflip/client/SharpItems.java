package com.skyflip.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.GuiItemAtlas;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3x2f;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.Map;

/**
 * Items dessines a la taille exacte de l'ecran, quelle que soit l'echelle d'interface. Le jeu fabrique ses images d'items a
 * 16 x echelle pixels : les agrandir ou les reduire donne des pixels inegaux. Ici, chaque taille a sa propre planche, deux fois
 * plus fine que l'affichage : reduite de moitie pile, elle donne des bords lisses et des pixels reguliers.
 */
final class SharpItems {
    private static final class Sheet { GuiItemAtlas atlas; int side; boolean full; long used; }

    private static final Map<Integer, Sheet> sheets = new HashMap<>();
    /** Une version du jeu ou un mod de rendu incompatible : on revient au dessin normal. */
    private static boolean broken;

    /** Une fois par image, avant tout dessin : aucune planche liberee ici ne sert encore. */
    static void frame() {
        long old = System.nanoTime() - 10_000_000_000L;
        sheets.values().removeIf(s -> {
            if (s.full || s.used < old) { s.atlas.close(); return !s.full; }
            s.atlas.endFrame();
            return false;
        });
        sheets.forEach((px, s) -> {
            if (!s.full) return;
            s.side = Math.min(s.side * 2, px > 64 ? 4096 : 2048);   // au maximum : la planche repart vide
            s.atlas = sheet(px, s.side);
            s.full = false;
        });
    }

    /** Fenetre fermee : rend la memoire de la carte graphique. */
    static void clear() {
        sheets.values().forEach(s -> s.atlas.close());
        sheets.clear();
    }

    private static GuiItemAtlas sheet(int px, int side) {
        return new GuiItemAtlas(Minecraft.getInstance().gameRenderer.featureRenderDispatcher(), side, px * 2);
    }

    /** Dessine l'item dans un carre de px pixels ; faux s'il faut passer par le dessin normal. */
    static boolean draw(GuiGraphicsExtractor g, ItemStack st, int x, int y, int px, double alpha) {
        if (broken || st == null || st.isEmpty()) return false;
        int a = (int) Math.round(255 * alpha);
        try {
            Minecraft mc = Minecraft.getInstance();
            TrackingItemStackRenderState state = new TrackingItemStackRenderState();
            mc.getItemModelResolver().updateForTopItem(state, st, ItemDisplayContext.GUI, mc.level, mc.player, 0);
            if (state.isOversizedInGui()) return false;
            Sheet s = sheets.get(px);
            if (s == null) {
                s = new Sheet();
                s.side = Math.max(1024, Integer.highestOneBit(px * 2 * 8 - 1) * 2);
                s.atlas = sheet(px, s.side);
                sheets.put(px, s);
            }
            s.used = System.nanoTime();
            GuiItemAtlas.SlotView v = s.atlas.getOrUpdate(state);
            if (v == null) { s.full = true; return false; }
            g.guiRenderState.addGuiElement(new BlitRenderState(RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA,
                    TextureSetup.singleTexture(v.textureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)),
                    new Matrix3x2f(g.pose()), x, y, x + px, y + px, v.u0(), v.u1(), v.v0(), v.v1(), a << 24 | a << 16 | a << 8 | a, g.scissorStack.peek()));
            return true;
        } catch (Throwable t) {
            broken = true;
            RenderSystem.outputColorTextureOverride = null;   // sinon une erreur en plein dessin detournerait le reste de l'image
            RenderSystem.outputDepthTextureOverride = null;
            LoggerFactory.getLogger("skyflip").warn("Items nets indisponibles, dessin normal : {}", t.toString());
            return false;
        }
    }
}
