package com.xybakaqaq.flowing.modules.impl.render;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.CameraType;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.client.event.ViewportEvent;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;

/** Turns the third-person camera independently while keeping the player's rotation untouched. */
public final class FreeLook extends Module {
    private final ModeSetting perspective = addSetting(new ModeSetting("Perspective", "Back", "Back", "Front"));
    private final NumberSetting sensitivity = addSetting(new NumberSetting("Sensitivity", 1.0, 0.1, 2.0, 0.1));
    private final BooleanSetting noPitchLimit = addSetting(new BooleanSetting("NoPitchLimit", false));
    private final ViewState view = new ViewState();

    public FreeLook() {
        super("FreeLook", "Look around without changing your movement direction", Category.RENDER,
                GLFW.GLFW_KEY_LEFT_ALT, BindMode.HOLD);
    }

    /** Restores perspective during client shutdown or bootstrap rollback. */
    public static void clearRuntime() {
        FreeLook module = instance();
        if (module == null) return;
        module.view.restore();
    }

    /** NeoForge fires this before camera collision and third-person positioning are computed. */
    public static void applyCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        FreeLook module = instance();
        if (module == null || event.getCamera() != mc.gameRenderer.getMainCamera()
                || !module.updateView() || event.getCamera().getEntity() != module.view.player) return;
        event.setYaw(module.view.yaw);
        event.setPitch(module.view.pitch);
    }

    @Override
    protected void onEnable() {
        updateView();
    }

    @Override
    protected void onDisable() {
        view.restore();
    }

    @Override
    public void onTick() {
        updateView();
    }

    @Override
    public boolean runsBeforeTick() {
        return true;
    }

    private static FreeLook instance() {
        return ModuleManager.getInstance().getModule(FreeLook.class);
    }

    private boolean updateView() {
        if (!isEnabled()) {
            view.restore();
            return false;
        }
        if (view.player != null && (mc.player != view.player || mc.level != view.level
                || mc.getCameraEntity() != view.player || !view.player.isAlive() || view.player.isRemoved())) {
            // A replacement player or world must never inherit the previous session's camera.
            setEnabled(false);
            return false;
        }
        if (mc.player == null || mc.level == null || mc.getCameraEntity() != mc.player
                || !mc.player.isAlive() || mc.player.isRemoved()) return false;
        if (view.player == null) view.capture();
        view.usePerspective(perspective.is("Front") ? CameraType.THIRD_PERSON_FRONT : CameraType.THIRD_PERSON_BACK);
        if (!noPitchLimit.isEnabled()) view.pitch = Mth.clamp(view.pitch, -90.0f, 90.0f);
        return true;
    }

    public boolean turnCamera(Entity entity, double dx, double dy) {
        if (entity != mc.player || mc.screen != null || !mc.isWindowActive()
                || !mc.mouseHandler.isMouseGrabbed() || !updateView()) return false;
        if (Double.isFinite(dx) && Double.isFinite(dy)) {
            // Entity.turn applies this factor after vanilla sensitivity, smooth camera and invert-Y.
            float scale = sensitivity.getValue().floatValue() * 0.15f;
            view.yaw = Mth.wrapDegrees(view.yaw + (float) dx * scale);
            view.pitch += (float) dy * scale;
            view.pitch = noPitchLimit.isEnabled() ? Mth.wrapDegrees(view.pitch)
                    : Mth.clamp(view.pitch, -90.0f, 90.0f);
        }
        return true;
    }

    public boolean usesCamera(net.minecraft.client.Camera camera) {
        return camera == mc.gameRenderer.getMainCamera() && updateView();
    }

    public boolean isFrontView() {
        return perspective.is("Front");
    }

    public float getCameraYaw() {
        return view.yaw;
    }

    public float getCameraPitch() {
        return view.pitch;
    }

    private static final class ViewState {
        private LocalPlayer player;
        private ClientLevel level;
        private CameraType originalPerspective;
        private float yaw;
        private float pitch;

        private void capture() {
            player = mc.player;
            level = mc.level;
            originalPerspective = mc.options.getCameraType();
            yaw = player.getYRot();
            pitch = player.getXRot();
        }

        private void usePerspective(CameraType type) {
            if (mc.options.getCameraType() == type) return;
            mc.options.setCameraType(type);
            mc.gameRenderer.checkEntityPostEffect(type.isFirstPerson() ? mc.getCameraEntity() : null);
            mc.levelRenderer.needsUpdate();
        }

        private void restore() {
            CameraType saved = originalPerspective;
            player = null;
            level = null;
            originalPerspective = null;
            if (saved != null) usePerspective(saved);
        }
    }
}
