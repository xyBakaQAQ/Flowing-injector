/*
 * Ported from LiquidBounce's EspLegacy2DMode.kt and Legacy2DMarkerRenderer.kt
 * (https://github.com/CCBlueX/LiquidBounce).
 *
 * Copyright (c) 2015 - 2026 CCBlueX
 *
 * LiquidBounce is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * LiquidBounce is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with LiquidBounce. If not, see <https://www.gnu.org/licenses/>.
 */
package com.xybakaqaq.flowing.utils.render;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.ESP;

/** LiquidBounce's yaw-facing legacy corner markers, adapted to Minecraft 1.21.8's render buffers. */
public final class Lb2dEspRenderer {
    private static ByteBufferBuilder vertexBuffer;
    private static MultiBufferSource.BufferSource buffers;
    private static ClientLevel bufferLevel;

    /** Initialize graphics resources only after render() confirms that lb2d is enabled. */
    private static final class RenderResources {
        private static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                .withLocation(ResourceLocation.fromNamespaceAndPath("flowing", "pipeline/esp_lb2d"))
                .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
                .withDepthWrite(false)
                .withCull(false)
                .build();
        private static final RenderType RENDER_TYPE = RenderType.create(
                "flowing:esp_lb2d", 4096, PIPELINE,
                RenderType.CompositeState.builder().createCompositeState(false));
    }

    private record Rect(float x1, float y1, float x2, float y2) {
    }

    private static final Rect[] TOP_FOREGROUND_RECTS = {
            new Rect(-7f, 2f, -4f, 3f),
            new Rect(4f, 2f, 7f, 3f),
            new Rect(-7f, 0.5f, -6f, 3f),
            new Rect(6f, 0.5f, 7f, 3f)
    };
    private static final Rect[] TOP_BACKGROUND_RECTS = {
            new Rect(-7f, 3f, -4f, 3.3f),
            new Rect(4f, 3f, 7f, 3.3f),
            new Rect(-7.3f, 0.5f, -7f, 3.3f),
            new Rect(7f, 0.5f, 7.3f, 3.3f)
    };
    private static final Rect[] BOTTOM_FOREGROUND_RECTS = {
            new Rect(4f, -20f, 7f, -19f),
            new Rect(-7f, -20f, -4f, -19f),
            new Rect(6f, -20f, 7f, -17.5f),
            new Rect(-7f, -20f, -6f, -17.5f)
    };
    private static final Rect[] BOTTOM_BACKGROUND_RECTS = {
            new Rect(7f, -20f, 7.3f, -17.5f),
            new Rect(-7.3f, -20f, -7f, -17.5f),
            new Rect(4f, -20.3f, 7.3f, -20f),
            new Rect(-7.3f, -20.3f, -4f, -20f)
    };

    private Lb2dEspRenderer() {
    }

    /** Release the private native buffer when switching worlds, disabling ESP or returning to menus. */
    public static void beginFrame() {
        Minecraft mc = Minecraft.getInstance();
        ESP esp = ModuleManager.getInstance().getModule(ESP.class);
        if (mc.level != bufferLevel || mc.level == null || mc.player == null
                || esp == null || !esp.isEnabled() || !esp.isLb2d()) {
            buffers = null;
            bufferLevel = null;
            if (vertexBuffer != null) {
                vertexBuffer.close();
                vertexBuffer = null;
            }
        }
    }

    public static void render(RenderLevelStageEvent.AfterLevel event) {
        Minecraft mc = Minecraft.getInstance();
        ESP esp = ModuleManager.getInstance().getModule(ESP.class);
        if (esp == null || !esp.isEnabled() || !esp.isLb2d()
                || mc.player == null || mc.level == null || mc.options.hideGui) return;

        // AfterLevel has no PoseStack; reconstruct the world view from its camera matrix.
        PoseStack pose = new PoseStack();
        pose.mulPose(event.getModelViewMatrix());
        Vec3 camera = event.getCamera().getPosition();
        // Iris can replace the shared source with FullyBufferedMultiBufferSource,
        // whose endBatch(RenderType) is a no-op. Our camera-relative vertices must
        // draw now, before another frame or render stage changes the transforms.
        if (buffers == null) {
            vertexBuffer = new ByteBufferBuilder(4096);
            buffers = MultiBufferSource.immediate(vertexBuffer);
            bufferLevel = mc.level;
        }
        VertexConsumer vertices = buffers.getBuffer(RenderResources.RENDER_TYPE);
        float scale = esp.lb2dScale();
        int background = esp.lb2dBackgroundAlpha() << 24;

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!esp.shouldRender(entity)) continue;
            float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(
                    !mc.level.tickRateManager().isEntityFrozen(entity));
            Vec3 pos = entity.tickCount == 0 ? entity.position() : new Vec3(
                    Mth.lerp(partialTick, entity.xOld, entity.getX()),
                    Mth.lerp(partialTick, entity.yOld, entity.getY()),
                    Mth.lerp(partialTick, entity.zOld, entity.getZ()));

            pose.pushPose();
            try {
                pose.translate(pos.x - camera.x, pos.y + esp.lb2dYOffset() - camera.y, pos.z - camera.z);
                pose.mulPose(Axis.YP.rotationDegrees(-event.getCamera().getYRot()));
                pose.scale(-scale, -scale, scale);

                int foreground = ESP.entityColor(entity);
                drawRects(pose, vertices, foreground, TOP_FOREGROUND_RECTS);
                drawRects(pose, vertices, background, TOP_BACKGROUND_RECTS);
                pose.translate(0.0, 21.0 - entity.getBoundingBox().getYsize() * 12.0, 0.0);
                drawRects(pose, vertices, foreground, BOTTOM_FOREGROUND_RECTS);
                drawRects(pose, vertices, background, BOTTOM_BACKGROUND_RECTS);
            } finally {
                pose.popPose();
            }
        }
        buffers.endBatch(RenderResources.RENDER_TYPE);
    }

    private static void drawRects(PoseStack pose, VertexConsumer vertices, int color, Rect[] rects) {
        var matrix = pose.last().pose();
        for (Rect rect : rects) {
            vertices.addVertex(matrix, rect.x2, rect.y1, 0f).setColor(color);
            vertices.addVertex(matrix, rect.x1, rect.y1, 0f).setColor(color);
            vertices.addVertex(matrix, rect.x1, rect.y2, 0f).setColor(color);
            vertices.addVertex(matrix, rect.x2, rect.y2, 0f).setColor(color);
        }
    }
}
