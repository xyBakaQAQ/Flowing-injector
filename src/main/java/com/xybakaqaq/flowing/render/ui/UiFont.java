package com.xybakaqaq.flowing.render.ui;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.GlyphVector;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.mojang.blaze3d.font.GlyphInfo;
import com.mojang.blaze3d.font.GlyphProvider;
import com.mojang.blaze3d.font.SheetGlyphInfo;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.font.FontTexture;
import net.minecraft.client.gui.font.GlyphRenderTypes;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.font.glyphs.SpecialGlyphs;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;

/** A local TrueType font for UI widgets, using vanilla text measurement and rendering. */
public final class UiFont {
    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath("flowing", "ui/font/smooth");
    private static final float SIZE = 9.0f;
    private static final int OVERSAMPLE = 4;
    private static final int PADDING = 2;
    // Shared UI/chat cache: allow common CJK vocabularies while allocating pages only as needed.
    private static final int MAX_GLYPHS = 8192;
    // A 256x256 RGBA8 page is 256 KiB; this caps atlas texture storage at 64 MiB.
    private static final int MAX_ATLAS_PAGES = 256;
    private static final Font FONT = new Font(ignored -> fontSet(), false);
    private static SmoothFontSet current;
    private static int generation;

    private UiFont() {}

    /** Stable across reloads, so EditBox measurement, caret positions and drawing stay in sync. */
    public static Font get() {
        return FONT;
    }

    /** Validate atlas ownership once before drawing, rather than for every measured glyph. */
    public static void beginFrame() {
        RenderSystem.assertOnRenderThread();
        if (current != null && !current.isOpen()) close();
    }

    /** Release only this font's atlases. Call between frames during client cleanup. */
    public static void close() {
        if (!RenderSystem.isOnRenderThread()) {
            Minecraft.getInstance().execute(UiFont::close);
            return;
        }
        SmoothFontSet previous = current;
        current = null;
        if (previous != null) previous.close();
    }

    private static FontSet fontSet() {
        RenderSystem.assertOnRenderThread();
        if (current != null && current.closed) current = null;
        if (current == null) {
            current = new SmoothFontSet(Minecraft.getInstance().getTextureManager(), ++generation);
        }
        return current;
    }

    /** FontManager does not own this set; resource packs cannot replace its glyphs or atlases. */
    private static final class SmoothFontSet extends FontSet {
        private final TextureManager textures;
        private final int generation;
        private final AwtProvider provider = new AwtProvider();
        private final List<AtlasPage> pages = new ArrayList<>();
        private final Map<GlyphInfo, BakedGlyph> baked = new IdentityHashMap<>();
        private BakedGlyph missing;
        private BakedGlyph white;
        private boolean closed;

        SmoothFontSet(TextureManager textures, int generation) {
            super(textures, ID);
            this.textures = textures;
            this.generation = generation;
        }

        boolean isOpen() {
            if (closed) return false;
            for (AtlasPage page : pages) {
                try {
                    if (page.texture().getTexture().isClosed() || page.texture().getTextureView().isClosed()) return false;
                } catch (IllegalStateException disposed) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public GlyphInfo getGlyphInfo(int character, boolean filterFishyGlyphs) {
            return provider.getGlyph(character);
        }

        @Override
        public BakedGlyph getGlyph(int character) {
            // Reserve an actual TrueType replacement before the bounded atlas can fill up.
            BakedGlyph fallback = missingGlyph();
            whiteGlyph();
            GlyphInfo info = provider.getGlyph(character);
            if (info == provider.replacement()) return fallback;
            return baked.computeIfAbsent(info, glyph -> glyph.bake(this::stitch));
        }

        @Override
        public BakedGlyph getRandomGlyph(GlyphInfo glyph) {
            return getGlyph('?');
        }

        @Override
        public BakedGlyph whiteGlyph() {
            missingGlyph();
            if (white == null) white = SpecialGlyphs.WHITE.bake(this::stitch);
            return white;
        }

        private BakedGlyph stitch(SheetGlyphInfo glyph) {
            RenderSystem.assertOnRenderThread();
            for (AtlasPage page : pages) {
                BakedGlyph result = page.texture().add(glyph);
                if (result != null) return result;
            }
            if (pages.size() >= MAX_ATLAS_PAGES || glyph.getPixelWidth() > 256 || glyph.getPixelHeight() > 256) {
                return missingGlyph();
            }
            ResourceLocation id = ID.withSuffix("/" + generation + "/" + pages.size());
            FontTexture texture = new FontTexture(id::toString, GlyphRenderTypes.createForColorTexture(id), true);
            boolean registered = false;
            try {
                texture.setFilter(true, false);
                texture.setClamp(true);
                textures.register(id, texture);
                registered = true;
                pages.add(new AtlasPage(id, texture));
                BakedGlyph result = texture.add(glyph);
                if (result == null) throw new IllegalStateException("UI glyph does not fit an empty atlas");
                return result;
            } catch (RuntimeException | Error failure) {
                pages.removeIf(page -> page.texture() == texture);
                if (registered) textures.release(id);
                else texture.close();
                throw failure;
            }
        }

        private BakedGlyph missingGlyph() {
            if (missing == null) missing = provider.replacement().bake(this::stitch);
            return missing;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            for (AtlasPage page : pages) textures.release(page.id());
            pages.clear();
            baked.clear();
            provider.close();
            missing = null;
            white = null;
        }
    }

    private record AtlasPage(ResourceLocation id, FontTexture texture) {}

    /** Glyph metrics are cached lazily; raster images exist only while uploading a new glyph. */
    private static final class AwtProvider implements GlyphProvider {
        private static final FontRenderContext CONTEXT = new FontRenderContext(new AffineTransform(), true, true);
        private static final GlyphInfo.SpaceGlyphInfo EMPTY = () -> 0.0f;
        private final java.awt.Font[] fonts = {
                font("Segoe UI"), font("Microsoft YaHei UI"), font(java.awt.Font.SANS_SERIF)
        };
        private final Map<Integer, GlyphInfo> glyphs = new LinkedHashMap<>();
        private final IntSet supported = new IntOpenHashSet();
        private final GlyphInfo replacement = createGlyph(0xFFFD);

        private static java.awt.Font font(String family) {
            return new java.awt.Font(family, java.awt.Font.PLAIN, 1).deriveFont(SIZE * OVERSAMPLE);
        }

        @Override
        public GlyphInfo getGlyph(int character) {
            if (Character.isISOControl(character) || character == 0x200B || character == 0xFEFF) return EMPTY;
            if (!Character.isValidCodePoint(character) || character >= 0xD800 && character <= 0xDFFF) return replacement;
            GlyphInfo cached = glyphs.get(character);
            if (cached != null) return cached;
            if (glyphs.size() >= MAX_GLYPHS) return replacement;
            GlyphInfo info = createGlyph(character);
            glyphs.put(character, info);
            supported.add(character);
            return info;
        }

        GlyphInfo replacement() {
            return replacement;
        }

        private GlyphInfo createGlyph(int character) {
            java.awt.Font selected = fonts[fonts.length - 1];
            for (java.awt.Font candidate : fonts) {
                if (candidate.canDisplay(character)) {
                    selected = candidate;
                    break;
                }
            }
            String text = new String(Character.toChars(character));
            char[] characters = text.toCharArray();
            GlyphVector vector = selected.layoutGlyphVector(CONTEXT, characters, 0, characters.length,
                    java.awt.Font.LAYOUT_LEFT_TO_RIGHT);
            float advance = (float) vector.getGlyphPosition(vector.getNumGlyphs()).getX() / OVERSAMPLE;
            Rectangle bounds = vector.getPixelBounds(CONTEXT, 0, 0);
            if (bounds.isEmpty()) return (GlyphInfo.SpaceGlyphInfo) () -> advance;
            return new AwtGlyph(vector, bounds, advance);
        }

        @Override
        public IntSet getSupportedGlyphs() {
            // This private provider is queried directly rather than pre-enumerated by FontSet.reload.
            return supported;
        }

        @Override
        public void close() {
            glyphs.clear();
            supported.clear();
        }
    }

    private record AwtGlyph(GlyphVector vector, Rectangle bounds, float advance) implements GlyphInfo {
        @Override
        public float getAdvance() {
            return advance;
        }

        @Override
        public float getBoldOffset() {
            return 0.5f;
        }

        @Override
        public BakedGlyph bake(Function<SheetGlyphInfo, BakedGlyph> baker) {
            return baker.apply(new SheetGlyphInfo() {
                @Override
                public int getPixelWidth() {
                    return bounds.width + PADDING * 2;
                }

                @Override
                public int getPixelHeight() {
                    return bounds.height + PADDING * 2;
                }

                @Override
                public float getOversample() {
                    return OVERSAMPLE;
                }

                @Override
                public float getBearingLeft() {
                    return (bounds.x - PADDING) / (float) OVERSAMPLE;
                }

                @Override
                public float getBearingTop() {
                    return (PADDING - bounds.y) / (float) OVERSAMPLE;
                }

                @Override
                public boolean isColored() {
                    return true;
                }

                @Override
                public void upload(int x, int y, GpuTexture texture) {
                    BufferedImage image = new BufferedImage(getPixelWidth(), getPixelHeight(), BufferedImage.TYPE_INT_ARGB);
                    Graphics2D graphics = image.createGraphics();
                    try {
                        graphics.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                        graphics.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
                        graphics.setColor(Color.WHITE);
                        graphics.drawGlyphVector(vector, PADDING - bounds.x, PADDING - bounds.y);
                    } finally {
                        graphics.dispose();
                    }
                    try (NativeImage pixels = new NativeImage(getPixelWidth(), getPixelHeight(), false)) {
                        for (int row = 0; row < getPixelHeight(); row++) {
                            for (int column = 0; column < getPixelWidth(); column++) {
                                // Transparent white padding keeps LINEAR sampling free of dark fringes.
                                pixels.setPixel(column, row, (image.getRGB(column, row) & 0xFF000000) | 0x00FFFFFF);
                            }
                        }
                        RenderSystem.getDevice().createCommandEncoder().writeToTexture(texture, pixels,
                                0, 0, x, y, getPixelWidth(), getPixelHeight(), 0, 0);
                    } finally {
                        image.flush();
                    }
                }
            });
        }
    }
}
