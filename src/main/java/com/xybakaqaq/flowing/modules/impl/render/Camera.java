package com.xybakaqaq.flowing.modules.impl.render;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;

/**
 * Camera: visual camera tweaks. The ASM-backed toggles (NoClip/HurtCam/Nausea)
 * are gated on system properties that this module pushes every tick; the
 * overlay/fog toggles are handled in ClientEvents.
 */
public class Camera extends Module {
    public static final String PROP_NOCLIP = "flowing.camera.noclip";
    public static final String PROP_NOHURTCAM = "flowing.camera.nohurtcam";
    public static final String PROP_NONAUSEA = "flowing.camera.nonausea";
    public static final String PROP_NOVIGNETTE = "flowing.camera.novignette";

    private final BooleanSetting cameraNoClip = addSetting(new BooleanSetting("CameraNoClip", true));
    private final BooleanSetting noHurtCam = addSetting(new BooleanSetting("NoHurtCam", false));
    private final BooleanSetting lowFireOverlay = addSetting(new BooleanSetting("LowFireOverlay", true));
    private final BooleanSetting noBlindness = addSetting(new BooleanSetting("NoBlindness", true));
    private final BooleanSetting noNausea = addSetting(new BooleanSetting("NoNausea", true));
    private final BooleanSetting noPumpkinOverlay = addSetting(new BooleanSetting("NoPumpkinOverlay", true));
    private final BooleanSetting noVignette = addSetting(new BooleanSetting("NoVignette", true));

    public Camera() {
        super("Camera", "Camera and overlay tweaks", Category.RENDER);
        setEnabled(true); // enabled by default
    }

    @Override
    protected void onEnable() {
        pushProperties();
    }

    @Override
    protected void onDisable() {
        System.setProperty(PROP_NOCLIP, "false");
        System.setProperty(PROP_NOHURTCAM, "false");
        System.setProperty(PROP_NONAUSEA, "false");
        System.setProperty(PROP_NOVIGNETTE, "false");
    }

    @Override
    public void onTick() {
        pushProperties();
    }

    /** Mirrors the toggle state into the system properties the ASM patches read. */
    private void pushProperties() {
        System.setProperty(PROP_NOCLIP, Boolean.toString(cameraNoClip.isEnabled()));
        System.setProperty(PROP_NOHURTCAM, Boolean.toString(noHurtCam.isEnabled()));
        System.setProperty(PROP_NONAUSEA, Boolean.toString(noNausea.isEnabled()));
        System.setProperty(PROP_NOVIGNETTE, Boolean.toString(noVignette.isEnabled()));
    }

    public boolean lowFireOverlay() {
        return isEnabled() && lowFireOverlay.isEnabled();
    }

    public boolean noBlindness() {
        return isEnabled() && noBlindness.isEnabled();
    }

    public boolean noPumpkinOverlay() {
        return isEnabled() && noPumpkinOverlay.isEnabled();
    }
}
