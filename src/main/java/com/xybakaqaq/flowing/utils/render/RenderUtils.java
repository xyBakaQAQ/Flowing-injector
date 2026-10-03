package com.xybakaqaq.flowing.utils.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.joml.Matrix4f;
import org.joml.Vector4f;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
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
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.client.event.FrameGraphSetupEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.ESP;
import com.xybakaqaq.flowing.utils.combat.TargetUtils;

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
            .build();
    public static final RenderType LINES_NO_DEPTH = RenderType.create(
            "flowing:lines_no_depth", 256, LINES_NO_DEPTH_PIPELINE,
            RenderType.CompositeState.builder().createCompositeState(false));

    /** Filled boxes (triangle strip) without depth testing. */
    public static final RenderPipeline FILLED_BOX_NO_DEPTH_PIPELINE = RenderPipeline.builder(RenderPipelines.DEBUG_FILLED_SNIPPET)
            .withLocation("pipeline/flowing_filled_box_no_depth")
            .withVertexFormat(DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.TRIANGLE_STRIP)
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .build();
    public static final RenderType FILLED_BOX_NO_DEPTH = RenderType.create(
            "flowing:filled_box_no_depth", 256, FILLED_BOX_NO_DEPTH_PIPELINE,
            RenderType.CompositeState.builder().createCompositeState(false));

    private RenderUtils() {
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
        Minecraft mc = Minecraft.getInstance();
        Vec3 cam = event.getCamera().getPosition();
        AABB box = new AABB(pos).inflate(0.002).move(-cam.x, -cam.y, -cam.z);
        float r = ((argb >> 16) & 0xFF) / 255f;
        float g = ((argb >> 8) & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;

        // AfterLevel passes a null PoseStack but provides the camera modelview
        // (rotation) matrix; rebuild the world transform from it
        PoseStack pose = new PoseStack();
        pose.mulPose(event.getModelViewMatrix());
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();

        RenderType lineType = throughWalls ? LINES_NO_DEPTH : RenderType.lines();
        ShapeRenderer.renderLineBox(pose, buffers.getBuffer(lineType), box, r, g, b, 1f);
        if (fill) {
            RenderType fillType = throughWalls ? FILLED_BOX_NO_DEPTH : RenderType.debugFilledBox();
            ShapeRenderer.addChainedFilledBoxVertices(pose, buffers.getBuffer(fillType),
                    box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, r, g, b, 0.25f);
        }
        buffers.endBatch();
    }

    // ---- ESP ----

    private static final double ESP_MAX_DISTANCE = 64.0;
    // entity-type colors (same defaults as the Crosshair module)
    private static final int ESP_PLAYER_COLOR = 0xFFFF4040;
    private static final int ESP_HOSTILE_COLOR = 0xFFFFA030;
    private static final int ESP_ANIMAL_COLOR = 0xFF54C85A;
    private static final int ESP_DEFAULT_COLOR = 0xFFFFFFFF;

    private record EspEntry(float x1, float y1, float x2, float y2, String name, float health, float maxHealth,
                            float distance, int color) {
    }

    private static final List<EspEntry> ESP_ENTRIES = new ArrayList<>();

    /** Computes boxes from the exact matrices used for this frame's world rendering. */
    public static void captureEsp(FrameGraphSetupEvent event) {
        ESP_ENTRIES.clear();
        Minecraft mc = Minecraft.getInstance();
        Module module = ModuleManager.getInstance().getModule(ESP.class);
        if (!(module instanceof ESP esp) || !module.isEnabled() || mc.level == null || mc.player == null) {
            return;
        }

        Camera camera = event.getCamera();
        Vec3 cam = camera.getPosition();
        // World projection already includes hurt tilt, view bobbing and portal/nausea distortion.
        // Copy before multiplying so the shared renderer matrices remain untouched.
        Matrix4f viewProjection = new Matrix4f(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        Vector4f projected = new Vector4f();
        int guiW = mc.getWindow().getGuiScaledWidth();
        int guiH = mc.getWindow().getGuiScaledHeight();

        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!TargetUtils.isValid(entity)) {
                continue; // alive, not self, not spectator, not a bot (AntiBots)
            }
            LivingEntity living = (LivingEntity) entity;
            if (living instanceof Player) {
                if (!esp.showPlayers()) {
                    continue;
                }
            } else if (living instanceof Enemy) {
                if (!esp.showHostiles()) {
                    continue;
                }
            } else if (living instanceof Animal) {
                if (!esp.showAnimals()) {
                    continue;
                }
            }
            double distanceSquared = living.distanceToSqr(mc.player);
            if (distanceSquared > ESP_MAX_DISTANCE * ESP_MAX_DISTANCE) {
                continue;
            }
            float distance = (float) Math.sqrt(distanceSquared);

            // Match EntityRenderer's interpolation, including frozen entities and their first frame.
            float partialTick = event.getDeltaTracker().getGameTimeDeltaPartialTick(
                    !mc.level.tickRateManager().isEntityFrozen(living));
            Vec3 interpolated = living.tickCount == 0 ? living.position() : new Vec3(
                    Mth.lerp(partialTick, living.xOld, living.getX()),
                    Mth.lerp(partialTick, living.yOld, living.getY()),
                    Mth.lerp(partialTick, living.zOld, living.getZ()));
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
                projected.set((float) (cx - cam.x), (float) (cy - cam.y), (float) (cz - cam.z), 1).mul(viewProjection);
                if (projected.w <= 0 || !projected.isFinite()) {
                    visible = false;
                    break;
                }
                float x = (projected.x / projected.w + 1f) * 0.5f * guiW;
                float y = (1f - projected.y / projected.w) * 0.5f * guiH;
                minX = Math.min(minX, x);
                minY = Math.min(minY, y);
                maxX = Math.max(maxX, x);
                maxY = Math.max(maxY, y);
            }
            if (visible && maxX > minX && maxY > minY) {
                ESP_ENTRIES.add(new EspEntry(minX, minY, maxX, maxY, living.getName().getString(),
                        living.getHealth(), living.getMaxHealth(), distance, espColor(living)));
            }
        }
    }

    /** Entity-type color, same defaults as the Crosshair module. */
    private static int espColor(LivingEntity entity) {
        if (entity instanceof Player) {
            return ESP_PLAYER_COLOR;
        }
        if (entity instanceof Enemy) {
            return ESP_HOSTILE_COLOR;
        }
        if (entity instanceof Animal) {
            return ESP_ANIMAL_COLOR;
        }
        return ESP_DEFAULT_COLOR;
    }

    /** Draws the captured ESP boxes. Called from the GUI render event. */
    public static void renderEsp(GuiGraphics g) {
        Module module = ModuleManager.getInstance().getModule(ESP.class);
        if (!(module instanceof ESP esp) || !module.isEnabled() || ESP_ENTRIES.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        for (EspEntry entry : ESP_ENTRIES) {
            int x1 = Math.round(entry.x1());
            int y1 = Math.round(entry.y1());
            int x2 = Math.round(entry.x2());
            int y2 = Math.round(entry.y2());
            int color = entry.color();

            if (esp.fill()) {
                g.fill(x1, y1, x2, y2, (color & 0xFFFFFF) | 0x33000000);
            }
            // outline
            g.fill(x1, y1, x2, y1 + 1, color);
            g.fill(x1, y2 - 1, x2, y2, color);
            g.fill(x1, y1, x1 + 1, y2, color);
            g.fill(x2 - 1, y1, x2, y2, color);

            // name above the box
            if (esp.showName()) {
                String name = entry.name();
                g.drawString(mc.font, name, x1 + (x2 - x1 - mc.font.width(name)) / 2,
                        y1 - mc.font.lineHeight - 2, color);
            }

            // health bar on the left
            int barX = x1 - 4;
            int barH = y2 - y1;
            float frac = Math.max(0f, Math.min(1f, entry.health() / Math.max(1f, entry.maxHealth())));
            if (esp.showHealthBar()) {
                g.fill(barX, y1, barX + 2, y2, 0x90000000);
                int filled = Math.round(barH * frac);
                g.fill(barX, y2 - filled, barX + 2, y2, lerpHealth(frac));
            }

            // health number below the bar (kept clear of the name)
            if (esp.showHealthText()) {
                String hp = String.valueOf((int) Math.ceil(entry.health()));
                g.drawString(mc.font, hp, barX + 1 - mc.font.width(hp) / 2, y2 + 2, 0xFFFFFFFF);
            }

            // distance below the box
            if (esp.showDistance()) {
                String dist = String.format(Locale.ROOT, "%.1fm", entry.distance());
                g.drawString(mc.font, dist, x1 + (x2 - x1 - mc.font.width(dist)) / 2, y2 + 2, 0xFF9A9AA2);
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
