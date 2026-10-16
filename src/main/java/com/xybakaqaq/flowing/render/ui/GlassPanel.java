package com.xybakaqaq.flowing.render.ui;

import java.nio.ByteBuffer;
import java.util.OptionalDouble;
import java.util.OptionalInt;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.system.MemoryStack;

import com.xybakaqaq.flowing.utils.system.FileLogger;
import com.xybakaqaq.flowing.config.ClientSettings;

/**
 * A reusable frosted card. Its blur is rendered into private half-resolution targets,
 * shared by all cards submitted through the same frame's GuiGraphics. The game framebuffer
 * is only sampled; blur is composited inside each card instead of changing the world view.
 */
public final class GlassPanel {
    private static final int DOWNSAMPLE = 2;
    private static final ResourceLocation BLUR_TEXTURE = ResourceLocation.fromNamespaceAndPath("flowing", "ui/glass_blur");
    private static final ResourceLocation VERTEX_SHADER = ResourceLocation.fromNamespaceAndPath("flowing", "ui/glass_quad");
    private static final ResourceLocation FRAGMENT_SHADER = ResourceLocation.fromNamespaceAndPath("flowing", "ui/glass_blur");
    private static final RenderPipeline HORIZONTAL = pipeline("horizontal", true);
    private static final RenderPipeline VERTICAL = pipeline("vertical", false);
    private static final RenderPipeline PREFILTER = pipeline("prefilter", false);

    // The hot-injection archive is not a Minecraft resource pack. Supply the shader source
    // directly to the GPU pipeline cache, including after a resource reload clears that cache.
    private static final String VERTEX_SOURCE = """
            #version 150
            in vec3 Position;
            out vec2 texCoord;
            void main() {
                texCoord = Position.xy;
                gl_Position = vec4(Position.xy * 2.0 - 1.0, 0.0, 1.0);
            }
            """;
    private static final String FRAGMENT_SOURCE = """
            #version 150
            uniform sampler2D InSampler;
            #ifndef PREFILTER
            layout(std140) uniform BlurInfo {
                vec4 BlurParameters;
            };
            #endif
            in vec2 texCoord;
            out vec4 fragColor;
            vec3 sampleAt(vec2 uv) {
                vec2 halfTexel = 0.5 / vec2(textureSize(InSampler, 0));
                return texture(InSampler, clamp(uv, halfTexel, vec2(1.0) - halfTexel)).rgb;
            }
            void main() {
                vec2 size = vec2(textureSize(InSampler, 0));
            #ifdef PREFILTER
                // Average the source footprint before reducing resolution. This removes
                // shimmer from thin geometry even when the game target uses nearest filtering.
                vec2 offset = 0.5 / size;
                vec3 color = sampleAt(texCoord + vec2(-offset.x, -offset.y));
                color += sampleAt(texCoord + vec2(offset.x, -offset.y));
                color += sampleAt(texCoord + vec2(-offset.x, offset.y));
                color += sampleAt(texCoord + offset);
                color *= 0.25;
            #else
            #ifdef HORIZONTAL
                vec2 stepSize = vec2(BlurParameters.x / size.x, 0.0);
            #else
                vec2 stepSize = vec2(0.0, BlurParameters.x / size.y);
            #endif
                vec3 color = sampleAt(texCoord) * 0.227027;
                color += sampleAt(texCoord + stepSize * 1.384615) * 0.316216;
                color += sampleAt(texCoord - stepSize * 1.384615) * 0.316216;
                color += sampleAt(texCoord + stepSize * 3.230769) * 0.070270;
                color += sampleAt(texCoord - stepSize * 3.230769) * 0.070270;
            #endif
                fragColor = vec4(color, 1.0);
            }
            """;

    private static BlurTexture blur;
    private static GuiGraphics capturedFrame;
    private static boolean captured;
    private static boolean blurUnavailable;

    private GlassPanel() {
    }

    /** Release the private targets during client rollback or shutdown. */
    public static void close() {
        if (!RenderSystem.isOnRenderThread()) {
            Minecraft.getInstance().execute(GlassPanel::close);
            return;
        }
        capturedFrame = null;
        captured = false;
        blurUnavailable = false;
        if (blur != null) {
            blur = null;
            Minecraft.getInstance().getTextureManager().release(BLUR_TEXTURE);
        }
    }

    public static void draw(GuiGraphics g, int x, int y, int width, int height, float opacity, float strength) {
        draw(g, x, y, width, height, 6, opacity, strength);
    }

    public static void draw(GuiGraphics g, int x, int y, int width, int height, int radius,
                            float opacity, float strength) {
        if (!ClientSettings.getInstance().background()) return;
        float alpha = Math.max(0.0f, Math.min(1.0f, opacity));
        if (width <= 0 || height <= 0 || !Float.isFinite(alpha) || alpha <= 0.0f) {
            return;
        }
        int r = UiShapes.clampRadius(width, height, radius);
        UiShapes.roundedShadow(g, x, y + 1f, width, height, r, 2.5f, UiShapes.alpha(0x28000000, alpha));
        if (strength > 0.0f && Float.isFinite(strength) && capture(g, strength)) {
            // Blur, tint and rim share one coverage mask; layered masks darken the outer edge.
            if (RoundedUiRenderer.glass(g, blur.getTextureView(), x, y, width, height, r, alpha,
                    0xDE1A2029, 0xEC11151D)) {
                return;
            }
        }
        UiShapes.roundedGradient(g, x, y, width, height, r,
                UiShapes.alpha(0xDE1A2029, alpha), UiShapes.alpha(0xEC11151D, alpha));
        UiShapes.roundedOutlineGradient(g, x, y, width, height, r, 1f,
                UiShapes.alpha(0x30D4E3FF, alpha), UiShapes.alpha(0x10D4E3FF, alpha));
    }

    private static RenderPipeline pipeline(String name, boolean horizontal) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
                .withLocation(ResourceLocation.fromNamespaceAndPath("flowing", "pipeline/glass_" + name))
                .withVertexShader(VERTEX_SHADER)
                .withFragmentShader(FRAGMENT_SHADER)
                .withSampler("InSampler")
                .withVertexFormat(DefaultVertexFormat.POSITION, VertexFormat.Mode.QUADS)
                .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(false)
                .withCull(false);
        if (name.equals("prefilter")) {
            builder.withShaderDefine("PREFILTER");
        } else {
            builder.withUniform("BlurInfo", UniformType.UNIFORM_BUFFER);
        }
        if (horizontal) {
            builder.withShaderDefine("HORIZONTAL");
        }
        return builder.build();
    }

    private static boolean capture(GuiGraphics g, float strength) {
        if (blurUnavailable) {
            return false;
        }
        if (blur != null && blur.closed) {
            blur = null;
            capturedFrame = null;
            captured = false;
        }
        if (capturedFrame == g) {
            return captured;
        }
        capturedFrame = g;
        captured = false;
        Minecraft mc = Minecraft.getInstance();
        RenderTarget source = mc.getMainRenderTarget();
        if (source.getColorTextureView() == null || source.width <= 0 || source.height <= 0) {
            return false;
        }
        try {
            GpuDevice device = RenderSystem.getDevice();
            if (!device.precompilePipeline(PREFILTER, GlassPanel::shaderSource).isValid()
                    || !device.precompilePipeline(HORIZONTAL, GlassPanel::shaderSource).isValid()
                    || !device.precompilePipeline(VERTICAL, GlassPanel::shaderSource).isValid()) {
                throw new IllegalStateException("Glass blur shader is unavailable");
            }
            int width = Math.max(1, (source.width + DOWNSAMPLE - 1) / DOWNSAMPLE);
            int height = Math.max(1, (source.height + DOWNSAMPLE - 1) / DOWNSAMPLE);
            if (blur == null) {
                BlurTexture created = new BlurTexture(width, height);
                try {
                    mc.getTextureManager().register(BLUR_TEXTURE, created);
                    blur = created;
                } catch (RuntimeException | Error failure) {
                    created.close();
                    throw failure;
                }
            } else {
                blur.resize(width, height);
            }
            // Blur is measured in framebuffer pixels. GUI scale changes UI size, not the
            // world's sampling footprint; multiplying it made large-scale GUIs overblurred.
            blur.setStrength(Math.clamp(strength, 0f, 10f) / DOWNSAMPLE);
            try {
                pass(PREFILTER, source.getColorTextureView(), blur.vertical);
                pass(HORIZONTAL, blur.vertical.getColorTextureView(), blur.horizontal);
                pass(VERTICAL, blur.horizontal.getColorTextureView(), blur.vertical);
            } finally {
                // Restore the game's viewport without drawing or clearing it. Closing the
                // pass unbinds its framebuffer, as vanilla passes do between GUI submissions.
                try (RenderPass ignored = device.createCommandEncoder().createRenderPass(
                        () -> "Restore viewport after glass blur", source.getColorTextureView(), OptionalInt.empty(),
                        source.getDepthTextureView(), OptionalDouble.empty())) {
                }
            }
            captured = true;
        } catch (RuntimeException exception) {
            blurUnavailable = true;
            FileLogger.INSTANCE.warn("Glass blur disabled: {}", exception.toString());
        }
        return captured;
    }

    private static String shaderSource(ResourceLocation id, ShaderType type) {
        return type == ShaderType.VERTEX ? VERTEX_SOURCE : FRAGMENT_SOURCE;
    }

    private static void pass(RenderPipeline pipeline, GpuTextureView input, TextureTarget output) {
        RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
        GpuBuffer indexBuffer = indices.getBuffer(6);
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder()
                .createRenderPass(() -> "Flowing glass blur", output.getColorTextureView(), OptionalInt.empty())) {
            pass.setPipeline(pipeline);
            pass.setVertexBuffer(0, RenderSystem.getQuadVertexBuffer());
            pass.setIndexBuffer(indexBuffer, indices.type());
            pass.bindSampler("InSampler", input);
            if (pipeline != PREFILTER) {
                pass.setUniform("BlurInfo", blur.parameters);
            }
            pass.drawIndexed(0, 0, 6, 1);
        }
    }

    /** TextureManager owns the targets and uniform buffer and releases them together. */
    private static final class BlurTexture extends AbstractTexture {
        private final TextureTarget horizontal;
        private final TextureTarget vertical;
        private final GpuBuffer parameters;
        private float lastStrength = Float.NaN;
        private boolean closed;

        private BlurTexture(int width, int height) {
            horizontal = new TextureTarget("Flowing glass horizontal", width, height, false);
            try {
                vertical = new TextureTarget("Flowing glass vertical", width, height, false);
                try {
                    horizontal.setFilterMode(FilterMode.LINEAR);
                    vertical.setFilterMode(FilterMode.LINEAR);
                    parameters = RenderSystem.getDevice().createBuffer(() -> "Flowing glass blur strength",
                            GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, 16);
                } catch (RuntimeException | Error failure) {
                    vertical.destroyBuffers();
                    throw failure;
                }
            } catch (RuntimeException | Error failure) {
                horizontal.destroyBuffers();
                throw failure;
            }
            updateView();
        }

        private void setStrength(float strength) {
            if (strength == lastStrength) {
                return;
            }
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer data = stack.malloc(16);
                data.putFloat(strength).putFloat(0.0f).putFloat(0.0f).putFloat(0.0f).flip();
                RenderSystem.getDevice().createCommandEncoder().writeToBuffer(parameters.slice(), data);
            }
            lastStrength = strength;
        }

        private void resize(int width, int height) {
            if (vertical.width != width || vertical.height != height) {
                horizontal.resize(width, height);
                vertical.resize(width, height);
                horizontal.setFilterMode(FilterMode.LINEAR);
                vertical.setFilterMode(FilterMode.LINEAR);
                updateView();
            }
        }

        private void updateView() {
            texture = vertical.getColorTexture();
            textureView = vertical.getColorTextureView();
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            try {
                parameters.close();
            } finally {
                try {
                    horizontal.destroyBuffers();
                } finally {
                    vertical.destroyBuffers();
                    texture = null;
                    textureView = null;
                }
            }
        }
    }
}
