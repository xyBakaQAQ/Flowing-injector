package com.xybakaqaq.flowing.utils.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.joml.Matrix4f;
import org.joml.Vector2f;
import org.joml.Vector4f;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShapeRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.client.event.FrameGraphSetupEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.ESP;
import com.xybakaqaq.flowing.modules.impl.render.NameTags;
import com.xybakaqaq.flowing.config.ClientSettings;

/**
 * Drawing helpers, custom render types and the shared rendering logic for
 * world-space features (BlockHighlight, ESP). Feature definitions (settings,
 * enable state) live in the modules; this class only does the mechanics.
 */
public final class RenderUtils {

    /**
     * Lines in POSITION_COLOR_NORMAL format without depth testing. Vanilla's debug line/box types
     * keep the depth test (and debugLineStrip has an incompatible vertex format), so through-walls
     * drawing needs its own pipelines.
     */
    public static final RenderPipeline LINES_NO_DEPTH_PIPELINE = RenderPipeline.builder(RenderPipelines.LINES_SNIPPET)
            .withLocation("pipeline/flowing_lines_no_depth")
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withDepthWrite(false)
            .build();
    public static final RenderType LINES_NO_DEPTH = RenderType.create(
            "flowing:lines_no_depth", 256, LINES_NO_DEPTH_PIPELINE,
            RenderType.CompositeState.builder().createCompositeState(false));

    /** Filled boxes (triangle strip) without depth testing. */
    public static final RenderPipeline FILLED_BOX_NO_DEPTH_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation("pipeline/flowing_filled_box_no_depth")
            .withVertexFormat(DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.TRIANGLE_STRIP)
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withDepthWrite(false)
            .build();
    public static final RenderType FILLED_BOX_NO_DEPTH = RenderType.create(
            "flowing:filled_box_no_depth", 256, FILLED_BOX_NO_DEPTH_PIPELINE,
            RenderType.CompositeState.builder().createCompositeState(false));

    private static final RenderType ESP_MARKERS = RenderType.create("flowing:esp_markers", 4096,
            RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
                    .withLocation("pipeline/flowing_esp_markers")
                    .withVertexFormat(DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS)
                    .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST).withDepthWrite(false).withCull(false).build(),
            RenderType.CompositeState.builder().createCompositeState(false));

    private RenderUtils() {
    }

    private static ByteBufferBuilder worldVertexBuffer;
    private static MultiBufferSource.BufferSource worldBuffers;
    private static ClientLevel bufferLevel;

    /** A private source flushes camera-relative geometry within the same render stage, including with Iris. */
    public static void beginFrame() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == bufferLevel && mc.level != null) return;
        worldBuffers = null;
        bufferLevel = null;
        if (worldVertexBuffer != null) {
            worldVertexBuffer.close();
            worldVertexBuffer = null;
        }
    }

    private static MultiBufferSource.BufferSource worldBuffers() {
        if (worldBuffers == null) {
            worldVertexBuffer = new ByteBufferBuilder(4096);
            worldBuffers = MultiBufferSource.immediate(worldVertexBuffer);
            bufferLevel = Minecraft.getInstance().level;
        }
        return worldBuffers;
    }

    /**
     * Draws a string (with shadow) so that its right edge sits at {@code rightX}.
     */
    public static void drawRightAlignedString(GuiGraphics graphics, Font font, String text, int rightX, int y,
                                              int color) {
        graphics.drawString(font, text, rightX - font.width(text), y, color);
    }

    // ---- BlockHighlight ----

    /** Draws the highlight box (outline + optional fill) around the given block. */
    public static void drawBlockHighlight(RenderLevelStageEvent.AfterLevel event, BlockPos pos, int argb,
                                          boolean fill, boolean throughWalls) {
        drawWorldBox(event, new AABB(pos), argb, throughWalls, 1, fill ? 0.25f : 0);
    }

    /** Bounds stay in world coordinates until the exact camera transform for this frame is applied. */
    public static void drawWorldBox(RenderLevelStageEvent.AfterLevel event, AABB bounds, int argb,
                                    boolean throughWalls, float fillFraction, float fillAlpha) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.options.hideGui) return;
        worldBuffers();
        Vec3 cam = event.getCamera().getPosition();
        AABB box = bounds.inflate(0.002).move(-cam.x, -cam.y, -cam.z);
        float r = ((argb >> 16) & 0xFF) / 255f;
        float g = ((argb >> 8) & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;
        float alpha = (argb >>> 24) / 255f;

        // AfterLevel passes a null PoseStack but provides the camera modelview
        // (rotation) matrix; rebuild the world transform from it
        PoseStack pose = new PoseStack();
        pose.mulPose(event.getModelViewMatrix());
        RenderType lineType = throughWalls ? LINES_NO_DEPTH : RenderType.lines();
        ShapeRenderer.renderLineBox(pose, worldBuffers.getBuffer(lineType), box, r, g, b, alpha);
        worldBuffers.endBatch(lineType);
        if (fillAlpha > 0 && fillFraction > 0) {
            RenderType fillType = throughWalls ? FILLED_BOX_NO_DEPTH : RenderType.debugFilledBox();
            double top = box.minY + box.getYsize() * Math.clamp(fillFraction, 0, 1);
            ShapeRenderer.addChainedFilledBoxVertices(pose, worldBuffers.getBuffer(fillType),
                    box.minX, box.minY, box.minZ, box.maxX, top, box.maxZ, r, g, b, fillAlpha * alpha);
            worldBuffers.endBatch(fillType);
        }
    }

    // ---- ESP ----

    /** The actual frame matrices, shared by screen boxes and independent name tags. */
    public static final class ScreenProjection {
        private final Matrix4f matrix;
        private final Vec3 camera;
        private final int width, height;
        private final Vector4f projected = new Vector4f();

        public ScreenProjection(FrameGraphSetupEvent event) {
            Minecraft mc = Minecraft.getInstance();
            matrix = new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
            camera = event.getCamera().getPosition();
            width = mc.getWindow().getGuiScaledWidth();
            height = mc.getWindow().getGuiScaledHeight();
        }

        public boolean project(double x, double y, double z, Vector2f screen) {
            projected.set((float) (x - camera.x), (float) (y - camera.y), (float) (z - camera.z), 1).mul(matrix);
            if (!projected.isFinite() || projected.w <= 0 || projected.z < -projected.w || projected.z > projected.w) return false;
            screen.set((projected.x / projected.w + 1) * 0.5f * width,
                    (1 - projected.y / projected.w) * 0.5f * height);
            return screen.isFinite();
        }
    }

    public static Vec3 interpolatedPosition(Entity entity, float partialTick) {
        return entity.tickCount == 0 ? entity.position() : new Vec3(
                Mth.lerp(partialTick, entity.xOld, entity.getX()),
                Mth.lerp(partialTick, entity.yOld, entity.getY()),
                Mth.lerp(partialTick, entity.zOld, entity.getZ()));
    }

    /* LiquidBounce Legacy2DMarkerRenderer.kt (CCBlueX, GPL-3.0-or-later):
       keep the original marker coordinates and yaw-only billboard transform. */
    private record MarkerRect(float x1, float y1, float x2, float y2) {}
    private static final MarkerRect[] LB_BOTTOM = {
            new MarkerRect(-7, 2, -4, 3), new MarkerRect(4, 2, 7, 3),
            new MarkerRect(-7, 0.5f, -6, 3), new MarkerRect(6, 0.5f, 7, 3)
    };
    private static final MarkerRect[] LB_BOTTOM_BORDER = {
            new MarkerRect(-7, 3, -4, 3.3f), new MarkerRect(4, 3, 7, 3.3f),
            new MarkerRect(-7.3f, 0.5f, -7, 3.3f), new MarkerRect(7, 0.5f, 7.3f, 3.3f)
    };
    private static final MarkerRect[] LB_TOP = {
            new MarkerRect(4, -20, 7, -19), new MarkerRect(-7, -20, -4, -19),
            new MarkerRect(6, -20, 7, -17.5f), new MarkerRect(-7, -20, -6, -17.5f)
    };
    private static final MarkerRect[] LB_TOP_BORDER = {
            new MarkerRect(7, -20, 7.3f, -17.5f), new MarkerRect(-7.3f, -20, -7, -17.5f),
            new MarkerRect(4, -20.3f, 7.3f, -20), new MarkerRect(-7.3f, -20.3f, -4, -20)
    };

    public static void renderEsp(RenderLevelStageEvent.AfterLevel event) {
        Minecraft mc = Minecraft.getInstance();
        ESP esp = ModuleManager.getInstance().getModule(ESP.class);
        if (esp == null || !esp.isEnabled() || !esp.lbStyle() || mc.player == null || mc.level == null || mc.options.hideGui) return;
        PoseStack pose = new PoseStack();
        pose.mulPose(event.getModelViewMatrix());
        Vec3 camera = event.getCamera().getPosition();
        MultiBufferSource.BufferSource source = worldBuffers();
        VertexConsumer vertices = source.getBuffer(ESP_MARKERS);
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!esp.shouldRender(entity)) continue;
            float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(!mc.level.tickRateManager().isEntityFrozen(entity));
            Vec3 position = interpolatedPosition(entity, partialTick);
            pose.pushPose();
            try {
                pose.translate(position.x - camera.x, position.y + esp.lbYOffset() - camera.y, position.z - camera.z);
                pose.mulPose(Axis.YP.rotationDegrees(-event.getCamera().getYRot()));
                float scale = esp.lbScale();
                pose.scale(-scale, -scale, scale);
                int color = ESP.entityColor(entity);
                int border = esp.lbBackgroundAlpha() << 24;
                markerRects(pose, vertices, color, LB_BOTTOM);
                markerRects(pose, vertices, border, LB_BOTTOM_BORDER);
                pose.translate(0, 21 - entity.getBoundingBox().getYsize() * 12, 0);
                markerRects(pose, vertices, color, LB_TOP);
                markerRects(pose, vertices, border, LB_TOP_BORDER);
            } finally {
                pose.popPose();
            }
        }
        source.endBatch(ESP_MARKERS);
    }

    private static void markerRects(PoseStack pose, VertexConsumer vertices, int color, MarkerRect[] rectangles) {
        if ((color >>> 24) == 0) return;
        for (MarkerRect rect : rectangles) {
            vertices.addVertex(pose.last(), rect.x2, rect.y1, 0).setColor(color);
            vertices.addVertex(pose.last(), rect.x1, rect.y1, 0).setColor(color);
            vertices.addVertex(pose.last(), rect.x1, rect.y2, 0).setColor(color);
            vertices.addVertex(pose.last(), rect.x2, rect.y2, 0).setColor(color);
        }
    }

    private record EspEntry(float x1, float y1, float x2, float y2, String name, float health, float maxHealth,
                            float distance, int color) {
    }

    private static final List<EspEntry> ESP_ENTRIES = new ArrayList<>();

    /** Computes boxes from the exact matrices used for this frame's world rendering. */
    public static void captureEsp(FrameGraphSetupEvent event) {
        ESP_ENTRIES.clear();
        Minecraft mc = Minecraft.getInstance();
        Module module = ModuleManager.getInstance().getModule(ESP.class);
        if (!(module instanceof ESP esp) || !module.isEnabled() || !esp.is2D() || esp.lbStyle() || mc.level == null
                || mc.player == null || mc.options.hideGui) {
            return;
        }

        ScreenProjection projection = new ScreenProjection(event);
        Vector2f projected = new Vector2f();

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!esp.shouldRender(entity)) {
                continue; // alive, not self, not spectator, not a bot (AntiBots)
            }
            LivingEntity living = (LivingEntity) entity;
            double distanceSquared = living.distanceToSqr(mc.player);
            float distance = (float) Math.sqrt(distanceSquared);

            // Match EntityRenderer's interpolation, including frozen entities and their first frame.
            float partialTick = event.getDeltaTracker().getGameTimeDeltaPartialTick(
                    !mc.level.tickRateManager().isEntityFrozen(living));
            Vec3 interpolated = interpolatedPosition(living, partialTick);
            AABB box = living.getBoundingBox().move(interpolated.subtract(living.position()));

            float minX = Float.MAX_VALUE;
            float minY = Float.MAX_VALUE;
            float maxX = -Float.MAX_VALUE;
            float maxY = -Float.MAX_VALUE;
            boolean visible = true;
            for (int corner = 0; corner < 8; corner++) {
                double cx = (corner & 1) == 0 ? box.minX : box.maxX;
                double cy = (corner & 2) == 0 ? box.minY : box.maxY;
                double cz = (corner & 4) == 0 ? box.minZ : box.maxZ;
                if (!projection.project(cx, cy, cz, projected)) {
                    visible = false;
                    break;
                }
                float x = projected.x;
                float y = projected.y;
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                maxX = Math.max(maxX, x);
                maxY = Math.max(maxY, y);
            }
            if (visible && maxX > minX && maxY > minY) {
                ESP_ENTRIES.add(new EspEntry(minX, minY, maxX, maxY, NameTags.replaces(living) ? "" : living.getName().getString(),
                        living.getHealth(), living.getMaxHealth(), distance, ESP.entityColor(living)));
            }
        }
    }

    /** Draws the captured ESP boxes. Called from the GUI render event. */
    public static void renderEsp(GuiGraphics g) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.options.hideGui) {
            ESP_ENTRIES.clear();
            return;
        }
        Module module = ModuleManager.getInstance().getModule(ESP.class);
        if (!(module instanceof ESP esp) || !module.isEnabled() || !esp.is2D() || esp.lbStyle() || ESP_ENTRIES.isEmpty()) {
            return;
        }
        Font font = ClientSettings.getInstance().font();
        for (EspEntry entry : ESP_ENTRIES) {
            int x1 = Math.round(entry.x1());
            int y1 = Math.round(entry.y1());
            int x2 = Math.round(entry.x2());
            int y2 = Math.round(entry.y2());
            int color = entry.color();

            if (esp.fill()) {
                g.fill(x1, y1, x2, y2, (color & 0xFFFFFF) | 0x33000000);
            }
            g.fill(x1, y1, x2, y1 + 1, color);
            g.fill(x1, y2 - 1, x2, y2, color);
            g.fill(x1, y1, x1 + 1, y2, color);
            g.fill(x2 - 1, y1, x2, y2, color);

            // name above the box
            if (esp.showName() && !entry.name().isBlank()) {
                String name = entry.name();
                g.drawString(font, name, x1 + (x2 - x1 - font.width(name)) / 2,
                        y1 - font.lineHeight - 2, color);
            }

            // health bar on the left
            int barX = x1 - 4;
            int barH = y2 - y1;
            float frac = Math.clamp(entry.health() / Math.max(1f, entry.maxHealth()), 0f, 1f);
            if (esp.showHealthBar()) {
                g.fill(barX, y1, barX + 2, y2, 0x90000000);
                int filled = Math.round(barH * frac);
                g.fill(barX, y2 - filled, barX + 2, y2, lerpHealth(frac));
            }

            // health number below the bar (kept clear of the name)
            if (esp.showHealthText()) {
                String hp = String.valueOf((int) Math.ceil(entry.health()));
                g.drawString(font, hp, barX + 1 - font.width(hp) / 2, y2 + 2, 0xFFFFFFFF);
            }

            // distance below the box
            if (esp.showDistance()) {
                String dist = String.format(Locale.ROOT, "%.1fm", entry.distance());
                g.drawString(font, dist, x1 + (x2 - x1 - font.width(dist)) / 2, y2 + 2, 0xFF9A9AA2);
            }
        }
    }

    private static int lerpHealth(float frac) {
        int r = Math.round(0xE5 + (0x6F - 0xE5) * frac);
        int g = Math.round(0x39 + (0xBF - 0x39) * frac);
        int b = Math.round(0x35 + (0x59 - 0x35) * frac);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}
