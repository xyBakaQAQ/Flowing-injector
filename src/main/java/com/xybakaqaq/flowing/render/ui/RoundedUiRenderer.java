package com.xybakaqaq.flowing.render.ui;

import javax.annotation.Nullable;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexFormatElement;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.GuiElementRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3x2f;

import com.xybakaqaq.flowing.utils.system.FileLogger;

/** Rounded surfaces batched by the GUI renderer, with coverage computed in screen pixels. */
final class RoundedUiRenderer {
    // Reuse the attributes BufferBuilder can write. UV1/UV2 are integer attributes;
    // shape data travels with every quad rather than mutable per-draw uniforms.
    private static final VertexFormat FORMAT = VertexFormat.builder()
            .add("Position", VertexFormatElement.POSITION)
            .add("Color", VertexFormatElement.COLOR)
            .add("UV0", VertexFormatElement.UV0)
            .add("UV1", VertexFormatElement.UV1)
            .add("UV2", VertexFormatElement.UV2)
            .build();
    private static final ResourceLocation VERTEX = id("ui/rounded_surface");
    private static final ResourceLocation FRAGMENT = id("ui/rounded_material");
    private static final RenderPipeline FILL = pipeline("fill", "FILL");
    private static final RenderPipeline OUTLINE = pipeline("outline", "OUTLINE");
    private static final RenderPipeline SHADOW = pipeline("shadow", "SHADOW");
    private static final RenderPipeline GLASS = pipeline("glass", "GLASS");
    private static final RenderPipeline COLOR_SQUARE = pipeline("color_square", "COLOR_SQUARE");
    private static final RenderPipeline HUE_STRIP = pipeline("hue_strip", "HUE_STRIP");
    private static boolean unavailable;

    // Inline sources also work for the hot-injection archive, without a resource pack.
    private static final String VERTEX_SOURCE = """
            #version 150
            layout(std140) uniform DynamicTransforms {
                mat4 ModelViewMat;
                vec4 ColorModulator;
                vec3 ModelOffset;
                mat4 TextureMat;
                float LineWidth;
            };
            layout(std140) uniform Projection {
                mat4 ProjMat;
            };
            in vec3 Position;
            in vec4 Color;
            in vec2 UV0;
            in ivec2 UV1;
            in ivec2 UV2;
            out vec2 localPosition;
            out vec2 screenUv;
            out vec4 vertexColor;
            flat out vec2 shapeSize;
            flat out vec2 shapeParameters;
            void main() {
                gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
                localPosition = UV0;
                // GUI y=0 projects to NDC +1. Framebuffer textures also have their top at
                // v=1, so this matches the old backdrop's 1-y mapping without another flip.
                screenUv = gl_Position.xy / gl_Position.w * 0.5 + 0.5;
                vertexColor = Color * ColorModulator;
                shapeSize = vec2(UV1 & ivec2(65535)) / 16.0;
                shapeParameters = vec2(UV2 & ivec2(65535)) / vec2(32.0, 512.0);
            }
            """;
    private static final String FRAGMENT_SOURCE = """
            #version 150
            #ifdef GLASS
            uniform sampler2D Sampler0;
            #endif
            in vec2 localPosition;
            in vec2 screenUv;
            in vec4 vertexColor;
            flat in vec2 shapeSize;
            flat in vec2 shapeParameters;
            out vec4 fragColor;
            #if defined(COLOR_SQUARE) || defined(HUE_STRIP)
            vec3 hsvRgb(float hue, float saturation, float value) {
                vec3 channels = abs(fract(vec3(hue) + vec3(0.0, 2.0 / 3.0, 1.0 / 3.0)) * 6.0 - 3.0);
                return value * mix(vec3(1.0), clamp(channels - 1.0, 0.0, 1.0), saturation);
            }
            #endif
            void main() {
                vec2 halfSize = shapeSize * 0.5;
                float radius = min(shapeParameters.x, min(halfSize.x, halfSize.y));
                vec2 q = abs(localPosition - halfSize) - halfSize + radius;
                float distance = length(max(q, vec2(0.0))) + min(max(q.x, q.y), 0.0) - radius;
                // Pixel coverage uses the square fragment footprint. The Euclidean derivative
                // undersamples diagonal edges; smoothstep also sharpens that already narrow ramp.
                float aa = max(fwidth(distance), 0.0001);
                float coverage = clamp(0.5 - distance / aa, 0.0, 1.0);
                vec4 color = vertexColor;
            #ifdef COLOR_SQUARE
                vec2 colorPosition = clamp(localPosition / shapeSize, 0.0, 1.0);
                color = vec4(hsvRgb(shapeParameters.y, colorPosition.x, 1.0 - colorPosition.y), 1.0);
            #endif
            #ifdef HUE_STRIP
                float hue = clamp(localPosition.x / shapeSize.x, 0.0, 1.0);
                color = vec4(hsvRgb(hue, 1.0, 1.0), 1.0);
            #endif
            #ifdef OUTLINE
                float inner = clamp(0.5 - (distance + shapeParameters.y) / aa, 0.0, 1.0);
                coverage = max(0.0, coverage - inner);
            #endif
            #ifdef SHADOW
                float outside = max(distance, 0.0) / max(shapeParameters.y, 0.001);
                coverage = exp(-0.5 * outside * outside);
            #endif
            #ifdef GLASS
                vec2 halfTexel = 0.5 / vec2(textureSize(Sampler0, 0));
                vec3 backdrop = texture(Sampler0, clamp(screenUv, halfTexel, vec2(1.0) - halfTexel)).rgb;
                float luminance = dot(backdrop, vec3(0.2126, 0.7152, 0.0722));
                backdrop = mix(vec3(luminance), backdrop, 0.88);
                color.rgb = mix(backdrop, vertexColor.rgb, vertexColor.a);
                float rim = coverage - clamp(0.5 - (distance + 1.0) / aa, 0.0, 1.0);
                float light = mix(0.16, 0.055, clamp(localPosition.y / shapeSize.y, 0.0, 1.0));
                color.rgb = mix(color.rgb, vec3(0.83, 0.89, 1.0), light * max(rim, 0.0));
                color.a = shapeParameters.y;
            #endif
                color.a *= coverage;
                if (color.a < 0.001) discard;
                fragColor = color;
            }
            """;

    private RoundedUiRenderer() {
    }

    static boolean fill(GuiGraphics g, float x, float y, float width, float height, float radius,
                        int top, int bottom) {
        return submit(g, FILL, TextureSetup.noTexture(), x, y, width, height, radius, 0f, 1f, top, bottom);
    }

    static boolean capsule(GuiGraphics g, float length, float thickness, int color) {
        float radius = thickness * 0.5f;
        return submit(g, FILL, TextureSetup.noTexture(), -radius, -radius, length + thickness,
                thickness, radius, 0f, 1f, color, color, false);
    }

    static boolean colorSquare(GuiGraphics g, float x, float y, float width, float height,
                               float radius, float hue) {
        return submit(g, COLOR_SQUARE, TextureSetup.noTexture(), x, y, width, height, radius,
                hue, 1f, 0xFFFFFFFF, 0xFFFFFFFF);
    }

    static boolean hueStrip(GuiGraphics g, float x, float y, float width, float height, float radius) {
        return submit(g, HUE_STRIP, TextureSetup.noTexture(), x, y, width, height, radius,
                0f, 1f, 0xFFFFFFFF, 0xFFFFFFFF);
    }

    static boolean outline(GuiGraphics g, float x, float y, float width, float height, float radius,
                           float thickness, int top, int bottom) {
        return submit(g, OUTLINE, TextureSetup.noTexture(), x, y, width, height, radius, thickness, 1f, top, bottom);
    }

    static void shadow(GuiGraphics g, float x, float y, float width, float height, float radius,
                       float softness, int color) {
        submit(g, SHADOW, TextureSetup.noTexture(), x, y, width, height, radius, softness,
                softness * 3f + 1f, color, color);
    }

    static boolean glass(GuiGraphics g, GpuTextureView backdrop, float x, float y, float width, float height,
                         float radius, float opacity, int top, int bottom) {
        return submit(g, GLASS, TextureSetup.singleTexture(backdrop), x, y, width, height, radius, opacity,
                1f, top, bottom);
    }

    private static boolean submit(GuiGraphics g, RenderPipeline pipeline, TextureSetup textures,
                                  float x, float y, float width, float height, float radius,
                                  float parameter, float padding, int top, int bottom) {
        return submit(g, pipeline, textures, x, y, width, height, radius, parameter, padding, top, bottom, true);
    }

    private static boolean submit(GuiGraphics g, RenderPipeline pipeline, TextureSetup textures,
                                  float x, float y, float width, float height, float radius,
                                  float parameter, float padding, int top, int bottom, boolean snapEdges) {
        if (unavailable || width > 4095f || height > 4095f) {
            return false;
        }
        try {
            // Re-populate the cache after a resource reload, before GuiRenderer uses it.
            if (!RenderSystem.getDevice().precompilePipeline(pipeline,
                    (id, type) -> type == ShaderType.VERTEX ? VERTEX_SOURCE : FRAGMENT_SOURCE).isValid()) {
                throw new IllegalStateException("Rounded UI shader is unavailable");
            }
            Matrix3x2f pose = new Matrix3x2f(g.pose());
            // Keep straight UI borders on physical pixel boundaries, including fractional
            // layout coordinates. Rotated/sheared shapes retain their continuous geometry.
            if (snapEdges && pipeline != SHADOW
                    && Math.abs(pose.m01()) < 0.00001f && Math.abs(pose.m10()) < 0.00001f
                    && Math.abs(pose.m00()) > 0.00001f && Math.abs(pose.m11()) > 0.00001f) {
                float scale = Minecraft.getInstance().getWindow().getGuiScale();
                float rightX = snap(x + width, pose.m00(), pose.m20(), scale);
                float bottomY = snap(y + height, pose.m11(), pose.m21(), scale);
                x = snap(x, pose.m00(), pose.m20(), scale);
                y = snap(y, pose.m11(), pose.m21(), scale);
                width = rightX - x;
                height = bottomY - y;
                if (width <= 0f || height <= 0f) return true;
                if (pipeline == OUTLINE) {
                    float pixelsPerUnit = scale * Math.min(Math.abs(pose.m00()), Math.abs(pose.m11()));
                    parameter = Math.max(1f, Math.round(parameter * pixelsPerUnit)) / pixelsPerUnit;
                    parameter = Math.min(parameter, Math.min(width, height) * 0.5f);
                }
            }
            int left = (int) Math.floor(x - padding);
            int topY = (int) Math.floor(y - padding);
            int right = (int) Math.ceil(x + width + padding);
            int bottomY = (int) Math.ceil(y + height + padding);
            ScreenRectangle bounds = new ScreenRectangle(left, topY, right - left, bottomY - topY)
                    .transformMaxBounds(pose);
            ScreenRectangle scissor = g.peekScissorStack();
            if (scissor != null) {
                bounds = bounds.intersection(scissor);
            }
            g.submitGuiElementRenderState(new RoundedState(pipeline, textures, pose, x, y, width, height,
                    Math.max(0f, Math.min(radius, Math.min(width, height) * 0.5f)), parameter, padding,
                    top, bottom, scissor, bounds));
            return true;
        } catch (RuntimeException exception) {
            unavailable = true;
            FileLogger.INSTANCE.warn("Rounded UI shader disabled: {}", exception.toString());
            return false;
        }
    }

    private static RenderPipeline pipeline(String name, String define) {
        RenderPipeline.Builder builder = RenderPipeline.builder(RenderPipelines.GUI_SNIPPET)
                .withLocation(id("pipeline/rounded_" + name))
                .withVertexShader(VERTEX)
                .withFragmentShader(FRAGMENT)
                .withShaderDefine(define)
                .withVertexFormat(FORMAT, VertexFormat.Mode.QUADS)
                .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(false)
                .withCull(false);
        if (define.equals("GLASS")) {
            builder.withSampler("Sampler0");
        }
        return builder.build();
    }

    private static float snap(float coordinate, float poseScale, float offset, float guiScale) {
        return (Math.round((coordinate * poseScale + offset) * guiScale) / guiScale - offset) / poseScale;
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("flowing", path);
    }

    private record RoundedState(RenderPipeline pipeline, TextureSetup textureSetup, Matrix3x2f pose,
                                float x, float y, float width, float height, float radius, float parameter,
                                float padding, int top, int bottom, @Nullable ScreenRectangle scissorArea,
                                @Nullable ScreenRectangle bounds) implements GuiElementRenderState {
        @Override
        public void buildVertices(VertexConsumer consumer, float z) {
            vertex(consumer, -padding, -padding, z, top);
            vertex(consumer, -padding, height + padding, z, bottom);
            vertex(consumer, width + padding, height + padding, z, bottom);
            vertex(consumer, width + padding, -padding, z, top);
        }

        private void vertex(VertexConsumer consumer, float localX, float localY, float z, int color) {
            consumer.addVertexWith2DPose(pose, x + localX, y + localY, z)
                    .setColor(color).setUv(localX, localY)
                    // UV1/UV2 store shorts. Decode them unsigned to double subpixel precision
                    // while retaining the existing 4095-GUI-pixel size range.
                    .setUv1(Math.min(65535, Math.round(width * 16f)), Math.min(65535, Math.round(height * 16f)))
                    .setUv2(Math.min(65535, Math.round(radius * 32f)), Math.min(65535, Math.round(parameter * 512f)));
        }
    }
}
