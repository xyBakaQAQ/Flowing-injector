package com.xybakaqaq.flowing.modules.impl.player;

import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.LargeFireball;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.utils.rotations.MovementFix;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;
import com.xybakaqaq.flowing.utils.rotations.RotationSmoothing;

/** Punches incoming, visible fireballs using the server's last rotation. */
public final class AntiFireballs extends Module {
    private static final double[] SAMPLES = {0.2, 0.5, 0.8};
    private final NumberSetting range = addSetting(new NumberSetting("Range", 3, 1, 6, 0.1));
    private final NumberSetting minCps = addSetting(new NumberSetting("MinCPS", 8, 1, 20, 1));
    private final NumberSetting maxCps = addSetting(new NumberSetting("MaxCPS", 12, 1, 20, 1));
    private final BooleanSetting swing = addSetting(new BooleanSetting("Swing", true));
    private final BooleanSetting ignoreOpenInventory = addSetting(new BooleanSetting("IgnoreOpenInventory", true));
    private final BooleanSetting rotations = addSetting(new BooleanSetting("Rotations", true));
    private final NumberSetting horizontalSpeed = addSetting(new NumberSetting("HorizontalSpeed", 180, 1, 180, 1));
    private final NumberSetting verticalSpeed = addSetting(new NumberSetting("VerticalSpeed", 180, 1, 180, 1));
    private final ModeSetting movementFix = addSetting(new ModeSetting("MovementFix", "Silent", "Off", "Strict", "Silent"));
    private final RotationSmoothing smoothing;

    private LocalPlayer owner;
    private ClientLevel level;
    private long nextAttack;

    public AntiFireballs() {
        super("AntiFireballs", "Punch incoming fireballs away", Category.PLAYER);
        minCps.linkMaximum(maxCps);
        for (var setting : new Setting<?>[]{
                rotations, horizontalSpeed, verticalSpeed, movementFix}) setting.inGroup("Rotations");
        horizontalSpeed.visibleWhen(rotations::isEnabled);
        verticalSpeed.visibleWhen(rotations::isEnabled);
        movementFix.visibleWhen(rotations::isEnabled);
        smoothing = new RotationSmoothing(this::addSetting, rotations::isEnabled, "Rotations");
    }

    @Override
    public boolean runsBeforeTick() { return true; }

    @Override
    protected void onDisable() {
        owner = null;
        level = null;
        nextAttack = 0;
    }

    @Override
    public void onTick() {
        if (owner != mc.player || level != mc.level) {
            owner = mc.player;
            level = mc.level;
            nextAttack = 0;
        }
        if (owner == null || level == null || mc.gameMode == null || mc.getConnection() == null
                || !owner.isAlive() || owner.isSpectator() || owner.isHandsBusy() || mc.isPaused()
                || !mc.isWindowActive() || mc.getOverlay() != null) return;
        if (mc.screen != null && (!ignoreOpenInventory.isEnabled()
                || !(mc.screen instanceof AbstractContainerScreen<?>))) return;

        Vec3 eyes = owner.getEyePosition();
        Entity target = null;
        Vec3 point = null;
        double nearest = Double.POSITIVE_INFINITY;
        double reach = range.getValue();
        for (Entity entity : level.entitiesForRendering()) {
            if (!incoming(entity)) continue;
            AABB box = entity.getBoundingBox();
            Vec3 velocity = velocity(entity);
            if (box.move(velocity).distanceToSqr(eyes) > reach * reach) continue;
            double distance = box.distanceToSqr(eyes);
            if (distance > reach * reach || distance >= nearest) continue;
            Vec3 aim = aimPoint(box, eyes, reach);
            if (aim == null) continue;
            target = entity;
            point = aim;
            nearest = distance;
        }
        if (target == null) return;
        if (rotations.isEnabled()) {
            MovementFix correction = movementFix.is("Off") ? MovementFix.OFF
                    : movementFix.is("Strict") ? MovementFix.STRICT : MovementFix.SILENT;
            smoothing.aim(new Rotation(eyes, point), horizontalSpeed.getValue().floatValue(),
                    verticalSpeed.getValue().floatValue(), 200, correction, target);
            RotationManager.advanceForAttack();
        }
        Rotation attackRotation = rotations.isEnabled() ? RotationManager.getLastSentRotation() : Rotation.player();
        if (attackRotation == null || System.nanoTime() < nextAttack) return;
        Vec3 end = eyes.add(Vec3.directionFromRotation(attackRotation.pitch(), attackRotation.yaw()).scale(reach));
        AABB box = target.getBoundingBox();
        Vec3 hit = box.contains(eyes) ? eyes : box.clip(eyes, end).orElse(null);
        if (hit == null || !visible(eyes, hit)) return;

        float yaw = owner.getYRot();
        float pitch = owner.getXRot();
        try {
            // Vanilla deflection uses both angles of the attacking player.
            owner.setYRot(attackRotation.yaw());
            owner.setXRot(attackRotation.pitch());
            mc.gameMode.attack(owner, target);
        } finally {
            owner.setYRot(yaw);
            owner.setXRot(pitch);
        }
        if (swing.isEnabled()) owner.swing(InteractionHand.MAIN_HAND);
        double cps = minCps.getValue() + ThreadLocalRandom.current().nextDouble() * (maxCps.getValue() - minCps.getValue());
        nextAttack = System.nanoTime() + (long) (1_000_000_000.0 / cps);
    }

    private boolean incoming(Entity entity) {
        if (entity.isRemoved() || !entity.isAlive() || !level.getWorldBorder().isWithinBounds(entity.getBoundingBox())
                || !(entity instanceof LargeFireball)) return false;
        Vec3 velocity = velocity(entity);
        if (velocity.lengthSqr() < 1.0E-8) return false;
        Vec3 toPlayer = owner.getBoundingBox().getCenter().subtract(entity.position());
        boolean towards = toPlayer.dot(velocity) > 0.5 * toPlayer.length() * velocity.length();
        AABB danger = owner.getBoundingBox().inflate(entity.getBbWidth() / 2.0);
        boolean willHit = !danger.contains(entity.position())
                && danger.clip(entity.position(), entity.position().add(velocity.scale(20))).isPresent();
        return towards || willHit;
    }

    private static Vec3 velocity(Entity entity) {
        return entity.position().subtract(entity.xo, entity.yo, entity.zo);
    }

    private Vec3 aimPoint(AABB box, Vec3 eyes, double reach) {
        Vec3 center = box.getCenter();
        if (eyes.distanceToSqr(center) <= reach * reach && visible(eyes, center)) return center;
        for (double x : SAMPLES) for (double y : SAMPLES) for (double z : SAMPLES) {
            Vec3 point = new Vec3(Mth.lerp(x, box.minX, box.maxX), Mth.lerp(y, box.minY, box.maxY),
                    Mth.lerp(z, box.minZ, box.maxZ));
            if (eyes.distanceToSqr(point) <= reach * reach && visible(eyes, point)) return point;
        }
        Vec3 closest = new Vec3(Mth.clamp(eyes.x, box.minX, box.maxX), Mth.clamp(eyes.y, box.minY, box.maxY),
                Mth.clamp(eyes.z, box.minZ, box.maxZ));
        return visible(eyes, closest) ? closest : null;
    }

    private boolean visible(Vec3 eyes, Vec3 point) {
        HitResult obstruction = level.clip(new ClipContext(eyes, point,
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, owner));
        return obstruction.getType() == HitResult.Type.MISS
                || obstruction.getLocation().distanceToSqr(eyes) >= eyes.distanceToSqr(point) - 1.0E-7;
    }
}
