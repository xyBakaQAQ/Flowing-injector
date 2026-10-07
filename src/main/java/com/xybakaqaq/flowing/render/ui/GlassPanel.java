package com.xybakaqaq.flowing.render.ui;

import java.nio.ByteBuffer;
import java.util.OptionalDouble;
import java.util.OptionalInt;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.platform.Window;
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
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.BlitRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3x2f;
import org.joml.Vector2f;
import org.lwjgl.system.MemoryStack;

import com.xybakaqaq.flowing.utils.system.FileLogger;

/**
 * A reusable frosted card. Its blur is rendered into private quarter-resolution targets,
 * shared by all cards submitted through the same frame's GuiGraphics. The game framebuffer
 * is only sampled; blur is composited inside each card instead of changing the world view.
 */
public final class GlassPanel {
    private static final int DOWNSAMPLE = 4;
    private static final ResourceLocation BLUR_TEXTURE = ResourceLocation.fromNamespaceAndPath("flowing", "ui/glass_blur");
    private static final ResourceLocation VERTEX_SHADER = ResourceLocation.fromNamespaceAndPath("flowing", "ui/glass_quad");
    private static final ResourceLocation FRAGMENT_SHADER = ResourceLocation.fromNamespaceAndPath("flowing", "ui/glass_blur");
    private static final RenderPipeline HORIZONTAL = pipeline("horizontal", true);
    private static final RenderPipeline VERTICAL = pipeline("vertical", false);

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
            layout(std140) uniform BlurInfo {
                vec4 BlurParameters;
            };
            in vec2 texCoord;
            out vec4 fragColor;
            void main() {
                vec2 size = vec2(textureSize(InSampler, 0));
            #ifdef HORIZONTAL
                vec2 stepSize = vec2(BlurParameters.x / size.x, 0.0);
            #else
                vec2 stepSize = vec2(0.0, BlurParameters.x * BlurParameters.y / size.y);
            #endif
                vec3 color = texture(InSampler, texCoord).rgb * 0.227027;
                color += texture(InSampler, texCoord + stepSize * 1.384615).rgb * 0.316216;
                color += texture(InSampler, texCoord - stepSize * 1.384615).rgb * 0.316216;
                color += texture(InSampler, texCoord + stepSize * 3.230769).rgb * 0.070270;
                color += texture(InSampler, texCoord - stepSize * 3.230769).rgb * 0.070270;
                fragColor = vec4(color, 1.0);
            }
            """;

    private static BlurTexture blur;
    private static GuiGraphics capturedFrame;
    private static boolean captured;
    private static boolean blurUnavailable;

    private GlassPanel() {
    }

    public static void draw(GuiGraphics g, int x, int y, int width, int height, float opacity, float strength) {
        float alpha = Math.max(0.0f, Math.min(1.0f, opacity));
        if (width <= 0 || height <= 0 || alpha <= 0.0f) {
            return;
        }
        int radius = UiShapes.clampRadius(width, height, 4);
        if (strength > 0.0f && Float.isFinite(strength) && capture(g, strength)) {
            drawBackdrop(g, x, y, width, height, radius, alpha);
        }
        UiShapes.roundedRect(g, x, y, width, height, radius, UiShapes.alpha(0xC0181818, alpha));
    }

    private static RenderPipeline pipeline(String name, boolean horizontal) {
        RenderPipeline.Builder builder = RenderPipeline.builder()
                .withLocation(ResourceLocation.fromNamespaceAndPath("flowing", "pipeline/glass_" + name))
                .withVertexShader(VERTEX_SHADER)
                .withFragmentShader(FRAGMENT_SHADER)
                .withSampler("InSampler")
                .withUniform("BlurInfo", UniformType.UNIFORM_BUFFER)
                .withVertexFormat(DefaultVertexFormat.POSITION, VertexFormat.Mode.QUADS)
                .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(false)
                .withCull(false);
        if (horizontal) {
            builder.withShaderDefine("HORIZONTAL");
        }
        return builder.build();
    }

    private static boolean capture(GuiGraphics g, float strength) {
        if (blurUnavailable) {
            return false;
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
            if (!device.precompilePipeline(HORIZONTAL, GlassPanel::shaderSource).isValid()
                    || !device.precompilePipeline(VERTICAL, GlassPanel::shaderSource).isValid()) {
                throw new IllegalStateException("Glass blur shader is unavailable");
            }
            int width = Math.max(1, (source.width + DOWNSAMPLE - 1) / DOWNSAMPLE);
            int height = Math.max(1, (source.height + DOWNSAMPLE - 1) / DOWNSAMPLE);
            if (blur == null) {
                blur = new BlurTexture(width, height);
                mc.getTextureManager().register(BLUR_TEXTURE, blur);
            } else {
                blur.resize(width, height);
            }
            blur.setStrength(strength);
            try {
                pass(HORIZONTAL, source.getColorTextureView(), blur.horizontal);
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
            pass.setUniform("BlurInfo", blur.parameters);
            pass.drawIndexed(0, 0, 6, 1);
        }
    }

    private static void drawBackdrop(GuiGraphics g, int x, int y, int width, int height, int radius, float opacity) {
        // GUI blits support tinted dynamic textures. Clip that same rectangle into
        // rounded strips so source UVs stay continuous across the corners.
        if (height > radius * 2) {
            backdropStrip(g, x, y, width, height, x, y + radius, width, height - radius * 2, opacity);
        }
        for (int row = 0; row < radius; row++) {
            int inset = UiShapes.cornerInset(radius, row);
            backdropStrip(g, x, y, width, height, x + inset, y + row, width - inset * 2, 1, opacity);
            backdropStrip(g, x, y, width, height, x + inset, y + height - row - 1, width - inset * 2, 1, opacity);
        }
    }

    private static void backdropStrip(GuiGraphics g, int x, int y, int width, int height,
                                      int clipX, int clipY, int clipWidth, int clipHeight, float opacity) {
        Vector2f topLeft = g.pose().transformPosition(x, y, new Vector2f());
        Vector2f bottomRight = g.pose().transformPosition(x + width, y + height, new Vector2f());
        Window window = Minecraft.getInstance().getWindow();
        // Match GuiRenderer's floating-point projection instead of its rounded GUI bounds.
        float projectionWidth = (float) window.getWidth() / window.getGuiScale();
        float projectionHeight = (float) window.getHeight() / window.getGuiScale();
        g.enableScissor(clipX, clipY, clipX + clipWidth, clipY + clipHeight);
        try {
            g.submitGuiElementRenderState(new BlitRenderState(RenderPipelines.GUI_TEXTURED,
                    TextureSetup.singleTexture(blur.getTextureView()), new Matrix3x2f(g.pose()),
                    x, y, x + width, y + height,
                    topLeft.x / projectionWidth, bottomRight.x / projectionWidth,
                    1.0f - topLeft.y / projectionHeight, 1.0f - bottomRight.y / projectionHeight,
                    UiShapes.alpha(0xFFFFFFFF, opacity), g.peekScissorStack()));
        } finally {
            g.disableScissor();
        }
    }

    /** TextureManager owns the targets and uniform buffer and releases them together. */
    private static final class BlurTexture extends AbstractTexture {
        private final TextureTarget horizontal;
        private final TextureTarget vertical;
        private final GpuBuffer parameters;
        private float lastStrength = Float.NaN;

        private BlurTexture(int width, int height) {
            horizontal = new TextureTarget("Flowing glass horizontal", width, height, false);
            vertical = new TextureTarget("Flowing glass vertical", width, height, false);
            horizontal.setFilterMode(FilterMode.LINEAR);
            vertical.setFilterMode(FilterMode.LINEAR);
            try {
                parameters = RenderSystem.getDevice().createBuffer(() -> "Flowing glass blur strength",
                        GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_COPY_DST, 16);
            } catch (RuntimeException exception) {
                horizontal.destroyBuffers();
                vertical.destroyBuffers();
                throw exception;
            }
            updateView();
        }

        private void setStrength(float strength) {
            if (strength == lastStrength) {
                return;
            }
            try (MemoryStack stack = MemoryStack.stackPush()) {
                ByteBuffer data = stack.malloc(16);
                data.putFloat(strength).putFloat(1.0f / DOWNSAMPLE).putFloat(0.0f).putFloat(0.0f).flip();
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
            parameters.close();
            horizontal.destroyBuffers();
            vertical.destroyBuffers();
            texture = null;
            textureView = null;
        }
    }
}
