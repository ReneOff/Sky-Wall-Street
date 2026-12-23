package com.skyflip.client;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.GuiItemAtlas;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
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
 * Rien n'est dessine pendant extractRenderState : avec un shader, Iris y inverse la profondeur et les items sortiraient a l'envers.
 */
final class SharpItems {
    /** atlas : null tant que rien n'y est dessine. */
    private static final class Sheet { GuiItemAtlas atlas; int side; boolean full; long used; }

    private static final Map<Integer, Sheet> sheets = new HashMap<>();
    /** Une version du jeu ou un mod de rendu incompatible : on revient au dessin normal. */
    private static boolean broken;

    /** Une fois par image, avant tout dessin : aucune planche liberee ici ne sert encore. */
    static void frame() {
        long old = System.nanoTime() - 10_000_000_000L;
        sheets.entrySet().removeIf(e -> {
            Sheet s = e.getValue();
            if (s.atlas == null) return s.used < old;
            if (!s.full && s.used >= old) { s.atlas.endFrame(); return false; }
            s.atlas.close();
            s.atlas = null;
            if (!s.full) return true;
            s.side = Math.min(s.side * 2, e.getKey() > 64 ? 4096 : 2048);   // au maximum : la planche repart vide
            s.full = false;
            return false;
        });
    }

    /** Fenetre fermee : rend la memoire de la carte graphique. */
    static void clear() {
        sheets.values().forEach(s -> { if (s.atlas != null) s.atlas.close(); });
        sheets.clear();
    }

    /** Un item a l'ecran. Son image est faite quand le jeu dessine l'interface, au premier appel de textureSetup. */
    private static final class Item implements GuiElementRenderState {
        private final Sheet sheet;
        private final TrackingItemStackRenderState state;
        private final Matrix3x2f pose;
        private final int x, y, px, color;
        private final ScreenRectangle scissor, bounds;
        private BlitRenderState blit;

        Item(Sheet sheet, TrackingItemStackRenderState state, Matrix3x2f pose, int x, int y, int px, int color, ScreenRectangle scissor) {
            this.sheet = sheet; this.state = state; this.pose = pose; this.x = x; this.y = y; this.px = px; this.color = color; this.scissor = scissor;
            ScreenRectangle r = new ScreenRectangle(x, y, px, px).transformMaxBounds(pose);
            bounds = scissor == null ? r : scissor.intersection(r);
        }

        private BlitRenderState blit() {
            if (blit != null) return blit;
            GuiItemAtlas.SlotView v = null;
            if (!broken) try {
                if (sheet.atlas == null) sheet.atlas = new GuiItemAtlas(Minecraft.getInstance().gameRenderer.featureRenderDispatcher(), sheet.side, px * 2);
                v = sheet.atlas.getOrUpdate(state);
                if (v == null) sheet.full = true;
            } catch (Throwable t) { fail(t); }
            // planche pleine ou erreur : rien pour cette image, la suivante a une planche plus grande ou le dessin normal
            return blit = v == null ? new BlitRenderState(RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA, TextureSetup.singleTexture(Minecraft.getInstance().getTextureManager().getTexture(Canvas.ICONS).getTextureView(), sampler()),
                    pose, x, y, x, y, 0, 0, 0, 0, 0, scissor)
                    : new BlitRenderState(RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA, TextureSetup.singleTexture(v.textureView(), sampler()), pose, x, y, x + px, y + px, v.u0(), v.u1(), v.v0(), v.v1(), color, scissor);
        }

        private static GpuSampler sampler() { return RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR); }

        @Override public void buildVertices(VertexConsumer c) { blit().buildVertices(c); }
        @Override public RenderPipeline pipeline() { return RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA; }
        @Override public TextureSetup textureSetup() { return blit().textureSetup(); }
        @Override public ScreenRectangle scissorArea() { return scissor; }
        @Override public ScreenRectangle bounds() { return bounds; }
    }

    private static void fail(Throwable t) {
        broken = true;
        RenderSystem.outputColorTextureOverride = null;   // sinon une erreur en plein dessin detournerait le reste de l'image
        RenderSystem.outputDepthTextureOverride = null;
        LoggerFactory.getLogger("skyflip").warn("Items nets indisponibles, dessin normal : {}", t.toString());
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
                sheets.put(px, s);
            }
            s.used = System.nanoTime();
            g.guiRenderState.addGuiElement(new Item(s, state, new Matrix3x2f(g.pose()), x, y, px, a << 24 | a << 16 | a << 8 | a, g.scissorStack.peek()));
            return true;
        } catch (Throwable t) {
            fail(t);
            return false;
        }
    }
}
