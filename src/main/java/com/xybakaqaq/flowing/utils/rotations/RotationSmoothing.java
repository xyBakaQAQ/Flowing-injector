package com.xybakaqaq.flowing.utils.rotations;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

/** Shared rotation settings and LB's previous-velocity acceleration calculation. */
public final class RotationSmoothing {
    private final ModeSetting mode = new ModeSetting("AngleSmooth", "Linear", "Linear", "Acceleration");
    private final NumberSetting minYaw = new NumberSetting("MinYawAcceleration", 20, 1, 180, 1);
    private final NumberSetting maxYaw = new NumberSetting("MaxYawAcceleration", 25, 1, 180, 1);
    private final NumberSetting minPitch = new NumberSetting("MinPitchAcceleration", 20, 1, 180, 1);
    private final NumberSetting maxPitch = new NumberSetting("MaxPitchAcceleration", 25, 1, 180, 1);
    private final BooleanSetting dynamic = new BooleanSetting("DynamicAccel", false);
    private final NumberSetting distanceCoefficient = new NumberSetting("CoefDistance", -1.393, -2, 2, 0.001);
    private final NumberSetting minCrosshairYaw = new NumberSetting("MinYawCrosshairAccel", 17, 1, 180, 1);
    private final NumberSetting maxCrosshairYaw = new NumberSetting("MaxYawCrosshairAccel", 20, 1, 180, 1);
    private final NumberSetting minCrosshairPitch = new NumberSetting("MinPitchCrosshairAccel", 17, 1, 180, 1);
    private final NumberSetting maxCrosshairPitch = new NumberSetting("MaxPitchCrosshairAccel", 20, 1, 180, 1);
    private final BooleanSetting accelerationError = new BooleanSetting("AccelerationError", true);
    private final NumberSetting yawError = new NumberSetting("YawAccelError", 0.1, 0.01, 1, 0.01);
    private final NumberSetting pitchError = new NumberSetting("PitchAccelError", 0.1, 0.01, 1, 0.01);
    private final BooleanSetting constantError = new BooleanSetting("ConstantError", true);
    private final NumberSetting yawConstant = new NumberSetting("YawConstantError", 0.1, 0.01, 1, 0.01);
    private final NumberSetting pitchConstant = new NumberSetting("PitchConstantError", 0.1, 0.01, 1, 0.01);
    private final BooleanSetting deceleration = new BooleanSetting("SigmoidDeceleration", false);
    private final NumberSetting steepness = new NumberSetting("Steepness", 10, 0, 20, 0.1);
    private final NumberSetting midpoint = new NumberSetting("Midpoint", 0.3, 0, 1, 0.01);

    public RotationSmoothing(Consumer<Setting<?>> register, BooleanSupplier enabled, String group) {
        minYaw.linkMaximum(maxYaw);
        minPitch.linkMaximum(maxPitch);
        minCrosshairYaw.linkMaximum(maxCrosshairYaw);
        minCrosshairPitch.linkMaximum(maxCrosshairPitch);
        BooleanSupplier accelerated = () -> enabled.getAsBoolean() && mode.is("Acceleration");
        for (Setting<?> setting : List.of(mode, minYaw, maxYaw, minPitch, maxPitch, dynamic,
                distanceCoefficient, minCrosshairYaw, maxCrosshairYaw, minCrosshairPitch, maxCrosshairPitch,
                accelerationError, yawError, pitchError, constantError, yawConstant, pitchConstant,
                deceleration, steepness, midpoint)) {
            register.accept(setting);
            setting.inGroup(group).visibleWhen(accelerated);
        }
        mode.visibleWhen(enabled);
        for (Setting<?> setting : List.of(distanceCoefficient, minCrosshairYaw, maxCrosshairYaw,
                minCrosshairPitch, maxCrosshairPitch)) {
            setting.visibleWhen(() -> accelerated.getAsBoolean() && dynamic.isEnabled());
        }
        yawError.visibleWhen(() -> accelerated.getAsBoolean() && accelerationError.isEnabled());
        pitchError.visibleWhen(() -> accelerated.getAsBoolean() && accelerationError.isEnabled());
        yawConstant.visibleWhen(() -> accelerated.getAsBoolean() && constantError.isEnabled());
        pitchConstant.visibleWhen(() -> accelerated.getAsBoolean() && constantError.isEnabled());
        steepness.visibleWhen(() -> accelerated.getAsBoolean() && deceleration.isEnabled());
        midpoint.visibleWhen(() -> accelerated.getAsBoolean() && deceleration.isEnabled());
    }

    public String mode() { return mode.getValue(); }

    public void aim(Rotation target, float horizontalSpeed, float verticalSpeed, int priority, MovementFix fix) {
        aim(target, horizontalSpeed, verticalSpeed, priority, fix, null);
    }

    public void aim(Rotation target, float horizontalSpeed, float verticalSpeed, int priority,
                    MovementFix fix, Entity entity) {
        RotationManager.setTarget(target, horizontalSpeed, verticalSpeed, priority, fix, this, entity);
    }

    Rotation process(Rotation current, Rotation previous, Rotation target, float horizontalSpeed,
                     float verticalSpeed, float sensitivity, Entity entity) {
        if (mode.is("Linear")) return current.linearTo(target, horizontalSpeed, verticalSpeed, sensitivity);
        float yawDelta = Mth.wrapDegrees(target.yaw() - current.yaw());
        float pitchDelta = target.pitch() - current.pitch();
        float previousYaw = Mth.wrapDegrees(current.yaw() - previous.yaw());
        float previousPitch = current.pitch() - previous.pitch();
        float factor = deceleration.isEnabled() ? (float) (1 / (1 + Math.exp(-steepness.getValue()
                * (Math.hypot(yawDelta, pitchDelta) / 120 - midpoint.getValue())))) : 1;
        double distanceFactor = 0;
        boolean crosshair = false;
        Minecraft mc = Minecraft.getInstance();
        if (dynamic.isEnabled() && entity != null && mc.player != null) {
            Vec3 eyes = mc.player.getEyePosition();
            double distance = Math.sqrt(entity.getBoundingBox().distanceToSqr(eyes));
            distanceFactor = distanceCoefficient.getValue() * distance;
            Vec3 end = eyes.add(Vec3.directionFromRotation(current.pitch(), current.yaw()).scale(Math.max(3, distance)));
            crosshair = entity.getBoundingBox().contains(eyes) || entity.getBoundingBox().clip(eyes, end).isPresent();
        }
        float yawAccel = acceleration(yawDelta, previousYaw,
                crosshair ? minCrosshairYaw : minYaw, crosshair ? maxCrosshairYaw : maxYaw, distanceFactor) * factor;
        float pitchAccel = acceleration(pitchDelta, previousPitch,
                crosshair ? minCrosshairPitch : minPitch, crosshair ? maxCrosshairPitch : maxPitch, distanceFactor) * factor;
        float yaw = previousYaw + yawAccel + error(yawAccel, yawError, yawConstant);
        float pitch = previousPitch + pitchAccel + error(pitchAccel, pitchError, pitchConstant);
        return current.linearTo(new Rotation(current.yaw() + yaw, current.pitch() + pitch),
                horizontalSpeed, verticalSpeed, sensitivity);
    }

    private static float acceleration(float difference, float previous, NumberSetting min, NumberSetting max,
                                      double distanceFactor) {
        double low = -random(min.getValue(), max.getValue()) + distanceFactor;
        double high = random(min.getValue(), max.getValue()) + distanceFactor;
        return (float) Math.clamp(Mth.wrapDegrees(difference - previous), low, high);
    }

    private float error(float acceleration, NumberSetting proportional, NumberSetting constant) {
        return (float) ((accelerationError.isEnabled() ? acceleration * random(-proportional.getValue(), proportional.getValue()) : 0)
                + (constantError.isEnabled() ? random(-constant.getValue(), constant.getValue()) : 0));
    }

    private static double random(double min, double max) {
        return min == max ? min : ThreadLocalRandom.current().nextDouble(min, max);
    }
}
