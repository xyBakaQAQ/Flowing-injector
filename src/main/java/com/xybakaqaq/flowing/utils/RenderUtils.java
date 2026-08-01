package com.xybakaqaq.flowing.utils;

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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.ESP;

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

    // latest FOV from ViewportEvent.ComputeFov (exact, including sprint/zoom modifiers)
    private static float lastFov = 70f;

    /** Records the real FOV each frame. Called from ClientEvents (ViewportEvent.ComputeFov). */
    public static void updateFov(float fov) {
        lastFov = fov;
    }

    /** Computes screen-space boxes for all valid targets. Called from AfterLevel. */
    public static void captureEsp(RenderLevelStageEvent.AfterLevel event) {
        ESP_ENTRIES.clear();
        Minecraft mc = Minecraft.getInstance();
        Module module = ModuleManager.getInstance().getModule(ESP.class);
        if (!(module instanceof ESP esp) || !module.isEnabled() || mc.level == null || mc.player == null) {
            return;
        }

        Camera camera = event.getCamera();
        Vec3 cam = camera.getPosition();
        Matrix4f modelView = event.getModelViewMatrix();
        Matrix4f projection = mc.gameRenderer.getProjectionMatrix(lastFov);
        int guiW = mc.getWindow().getGuiScaledWidth();
        int guiH = mc.getWindow().getGuiScaledHeight();
        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(true);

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
            float distance = living.distanceTo(mc.player);
            if (distance > ESP_MAX_DISTANCE) {
                continue;
            }

            Vec3 interpolated = living.getPosition(partialTick);
            AABB box = living.getBoundingBox().move(interpolated.subtract(living.position()));

            float minX = Float.MAX_VALUE;
            float minY = Float.MAX_VALUE;
            float maxX = -Float.MAX_VALUE;
            float maxY = -Float.MAX_VALUE;
            boolean visible = true;
            for (double cx : new double[]{box.minX, box.maxX}) {
                for (double cy : new double[]{box.minY, box.maxY}) {
                    for (double cz : new double[]{box.minZ, box.maxZ}) {
                        float[] screen = project(cx, cy, cz, cam, modelView, projection, guiW, guiH);
                        if (screen == null) {
                            visible = false;
                            break;
                        }
                        minX = Math.min(minX, screen[0]);
                        minY = Math.min(minY, screen[1]);
                        maxX = Math.max(maxX, screen[0]);
                        maxY = Math.max(maxY, screen[1]);
                    }
                }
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

    /** Projects a world position to GUI pixels, or returns null when behind the camera. */
    private static float[] project(double x, double y, double z, Vec3 cam, Matrix4f modelView,
                                   Matrix4f projection, int guiW, int guiH) {
        Vector4f v = new Vector4f((float) (x - cam.x), (float) (y - cam.y), (float) (z - cam.z), 1.0f);
        v.mul(modelView);
        v.mul(projection);
        if (v.w <= 0.0f) {
            return null;
        }
        float nx = v.x / v.w;
        float ny = v.y / v.w;
        return new float[]{(nx + 1f) / 2f * guiW, (1f - ny) / 2f * guiH};
    }

    private static int lerpHealth(float frac) {
        int r = Math.round(0xE5 + (0x6F - 0xE5) * frac);
        int g = Math.round(0x39 + (0xBF - 0x39) * frac);
        int b = Math.round(0x35 + (0x59 - 0x35) * frac);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}
