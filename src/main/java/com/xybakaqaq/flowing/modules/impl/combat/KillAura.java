package com.xybakaqaq.flowing.modules.impl.combat;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.Squid;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.impl.movement.Sprint;
import com.xybakaqaq.flowing.modules.impl.render.ClickGUI;
import com.xybakaqaq.flowing.modules.impl.player.Fucker;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.combat.TargetUtils;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;
import com.xybakaqaq.flowing.utils.rotations.MovementFix;
import com.xybakaqaq.flowing.utils.rotations.RotationSmoothing;

/**
 * KillAura, ported from OpenZen: silent-rotation
 * combat with target switching, 1.8/1.9 delay modes and keep-sprint.
 * Range prioritizes close targets; ScanRange also allows early attack attempts.
 * Every swing is gated on the active rotation's ray intersecting the hitbox. Attacks go
 * out on the pre-tick (Grim Post).
 */
public class KillAura extends Module {
    private final BooleanSetting players = addSetting(new BooleanSetting("Players", true));
    private final BooleanSetting mobs = addSetting(new BooleanSetting("Mobs", true));
    private final BooleanSetting animals = addSetting(new BooleanSetting("Animals", false));
    private final BooleanSetting invisible = addSetting(new BooleanSetting("Invisible", false));
    private final BooleanSetting throughWalls = addSetting(new BooleanSetting("ThroughWalls", false));
    private final NumberSetting range = addSetting(new NumberSetting("Range", 3.0, 1.0, 6.0, 0.1));
    private final NumberSetting scanRange = addSetting(new NumberSetting("ScanRange", 5.0, 1.0, 6.0, 0.1));
    private final ModeSetting delayMode = addSetting(new ModeSetting("DelayMode", "1.8", "1.8", "1.9"));
    private final NumberSetting minAps = addSetting(new NumberSetting("MinAPS", 9, 1, 20, 1));
    private final NumberSetting maxAps = addSetting(new NumberSetting("MaxAPS", 12, 1, 20, 1));
    private final ModeSetting priority = addSetting(new ModeSetting("Priority", "FoV", "FoV", "Distance", "Health"));
    private final NumberSetting switchSize = addSetting(new NumberSetting("SwitchSize", 1, 1, 5, 1));
    private final NumberSetting switchDelay = addSetting(new NumberSetting("SwitchDelay", 1, 1, 10, 1));
    private final BooleanSetting multiAttack = addSetting(new BooleanSetting("MultiAttack", false));
    private final BooleanSetting keepSprint = addSetting(new BooleanSetting("KeepSprint", true));
    private final BooleanSetting rotations = addSetting(new BooleanSetting("Rotations", true));
    private final NumberSetting horizontalTurnSpeed = addSetting(new NumberSetting("HorizontalTurnSpeed", 180, 1, 180, 1));
    private final NumberSetting verticalTurnSpeed = addSetting(new NumberSetting("VerticalTurnSpeed", 180, 1, 180, 1));
    private final ModeSetting movementFix = addSetting(new ModeSetting("MovementFix", "Silent", "Off", "Strict", "Silent"));
    private final NumberSetting hurtTime = addSetting(new NumberSetting("HurtTime", 10, 0, 10, 1));
    private final NumberSetting fov = addSetting(new NumberSetting("FOV", 360, 10, 360, 1));
    private final BooleanSetting moreParticles = addSetting(new BooleanSetting("MoreParticles", false));
    private final RotationSmoothing smoothing;

    private final List<Entity> targetList = new ArrayList<>();
    private Entity target;
    private Entity attackingTarget;
    private int targetIndex;
    private int attackTimes;
    private float attacks;

    public KillAura() {
        super("KillAura", "Automatically attacks nearby entities", Category.COMBAT);
        minAps.linkMaximum(maxAps);
        for (var setting : List.of(players, mobs, animals, invisible, throughWalls, range, scanRange, fov)) {
            setting.inGroup("Targets");
        }
        for (var setting : List.of(delayMode, minAps, maxAps, keepSprint, hurtTime)) {
            setting.inGroup("Attack");
        }
        for (var setting : List.of(rotations, horizontalTurnSpeed, verticalTurnSpeed, movementFix)) {
            setting.inGroup("Rotation");
        }
        horizontalTurnSpeed.visibleWhen(rotations::isEnabled);
        verticalTurnSpeed.visibleWhen(rotations::isEnabled);
        movementFix.visibleWhen(rotations::isEnabled);
        for (var setting : List.of(priority, switchSize, switchDelay, multiAttack)) {
            setting.inGroup("Switching");
        }
        moreParticles.inGroup("Extra");
        minAps.visibleWhen(() -> delayMode.is("1.8"));
        maxAps.visibleWhen(() -> delayMode.is("1.8"));
        switchDelay.visibleWhen(() -> switchSize.getValue() > 1);
        multiAttack.visibleWhen(() -> switchSize.getValue() > 1);
        smoothing = new RotationSmoothing(this::addSetting, rotations::isEnabled, "Rotation");
    }

    @Override
    public boolean runsBeforeTick() {
        return true; // attack packets must precede the movement packet (Grim "Post")
    }

    @Override
    protected void onEnable() {
        clearState();
    }

    @Override
    protected void onDisable() {
        clearState();
    }

    private void clearState() {
        targetList.clear();
        target = null;
        targetIndex = 0;
        attackTimes = 0;
        attacks = 1.0f; // first eligible hit must not wait for APS credit
    }

    /** Returns the selected target while it still satisfies the current targeting settings. */
    public LivingEntity getCurrentTarget() {
        if (!isEnabled() || Fucker.hasPriority() || mc.player == null || mc.level == null || mc.gameMode == null
                || mc.screen != null && !ClickGUI.ownsMovementInput() || mc.player.isHandsBusy()
                || !(target instanceof LivingEntity living)
                || living.level() != mc.level || mc.level.getEntity(living.getId()) != living) {
            return null;
        }
        return isValidTarget(living) ? living : null;
    }

    /** True only during this module's attack callback for a target outside Range. */
    public boolean isScanRangeAttack(Entity entity) {
        return entity != null && entity == attackingTarget && mc.player != null
                && reachDistance(entity) > range.getValue();
    }

    @Override
    public void onTick() {
        if (Fucker.hasPriority()) {
            clearState();
            RotationManager.release(smoothing);
            return;
        }
        if (mc.player == null || mc.level == null || mc.gameMode == null
                || mc.screen != null && !ClickGUI.ownsMovementInput()
                || mc.player.isHandsBusy()) {
            clearState();
            return;
        }

        updateTargets();
        if (targetList.isEmpty()) {
            clearState();
            return;
        }

        // switch to the next target after SwitchDelay attacks, or when the
        // current one drifted out of reach
        boolean hasCloseTarget = targetList.stream().anyMatch(e -> reachDistance(e) <= range.getValue());
        if (targetList.size() > 1
                && (attackTimes >= switchDelay.getValue().intValue()
                || hasCloseTarget && reachDistance(target) > range.getValue())) {
            attackTimes = 0;
            int nextIndex = (targetIndex + 1) % targetList.size();
            for (int i = 0; i < targetList.size(); i++) {
                int candidate = (targetIndex + 1 + i) % targetList.size();
                if (reachDistance(targetList.get(candidate)) <= range.getValue()) {
                    nextIndex = candidate;
                    break;
                }
            }
            targetIndex = nextIndex;
        }
        if (targetIndex > targetList.size() - 1) {
            targetIndex = 0;
        }
        target = targetList.get(targetIndex);

        // Select before aiming so acquisition and switching never rotate toward an old target.
        if (rotations.isEnabled()) {
            MovementFix correction = movementFix.is("Off") ? MovementFix.OFF
                    : movementFix.is("Strict") ? MovementFix.STRICT : MovementFix.SILENT;
            smoothing.aim(rotationToClosestPoint(target),
                    horizontalTurnSpeed.getValue().floatValue(), verticalTurnSpeed.getValue().floatValue(),
                    0, correction, target);
            RotationManager.advanceForAttack();
        }

        if (delayMode.is("1.8")) {
            float apsValue = maxAps.getValue().floatValue();
            float minApsValue = minAps.getValue().floatValue();
            attacks += (float) (minApsValue
                    + ThreadLocalRandom.current().nextDouble() * (apsValue - minApsValue)) / 20.0f;
            if (attacks >= 1.0f) {
                // Preserve fractional APS credit after a hit, but never queue a burst while blocked.
                attacks = doAttack() ? attacks - 1.0f : 1.0f;
            }
        } else if (mc.player.getAttackStrengthScale(0.5f) > 0.9f) {
            // Player.attack uses the same 0.5-tick sample for its strong-hit damage.
            doAttack();
        }
    }

    private boolean doAttack() {
        if (targetList.isEmpty()) {
            return false;
        }
        if (multiAttack.isEnabled()) {
            int attacked = 0;
            for (Entity entity : new ArrayList<>(targetList)) {
                if (attackEntity(entity) && ++attacked >= 2) {
                    break;
                }
            }
            return attacked > 0;
        } else {
            // The render-frame pick can still reference an old target or stop at vanilla reach.
            // Validate the current selection against this tick's rotation instead.
            return target != null && attackEntity(target);
        }
    }

    private boolean attackEntity(Entity entity) {
        if (mc.player == null || mc.level == null || mc.gameMode == null || !isValidTarget(entity)) {
            return false;
        }
        if (entity instanceof LivingEntity living && living.hurtTime > hurtTime.getValue().intValue()) {
            return false;
        }
        // MultiAttack's first hit resets the live cooldown before any subsequent target.
        if (delayMode.is("1.9") && mc.player.getAttackStrengthScale(0.5f) <= 0.9f) return false;
        Rotation rotation = attackRotation();
        if (rotation == null || !rotationHits(entity, rotation)) {
            return false;
        }
        if (Criticals.shouldWaitForCrit(entity)) return false;
        attackTimes++;
        float cameraYaw = mc.player.getYRot();
        Float movementYaw = RotationManager.getMovementYaw();
        boolean preserveSprint = keepSprint.isEnabled() && mc.player.isSprinting();
        Entity previousAttackTarget = attackingTarget;
        try {
            // Attack runs before LocalPlayer.tick's rotation swap. LB also corrects
            // attack knockback/sweep yaw when movement correction is enabled.
            if (movementYaw != null) mc.player.setYRot(movementYaw);
            // Keep vanilla attack prediction, including its horizontal slowdown.
            // Only restore the sprint state; retaining the pre-attack velocity
            // would disagree with the movement the server simulates.
            attackingTarget = entity;
            mc.gameMode.attack(mc.player, entity);
            if (preserveSprint && !Sprint.shouldPreventSprint()) mc.player.setSprinting(true);
        } finally {
            attackingTarget = previousAttackTarget;
            if (movementYaw != null) mc.player.setYRot(cameraYaw);
        }
        mc.player.swing(InteractionHand.MAIN_HAND);
        if (moreParticles.isEnabled() && entity instanceof LivingEntity) {
            mc.player.magicCrit(entity);
            mc.player.crit(entity);
        }
        return true;
    }

    private Rotation attackRotation() {
        return rotations.isEnabled() ? RotationManager.getSentRotation() : Rotation.player();
    }

    // ---- targeting ----

    private void updateTargets() {
        targetList.clear();
        List<Entity> possible = new ArrayList<>();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (isValidTarget(entity)) {
                possible.add(entity);
            }
        }
        if (priority.is("Distance")) {
            possible.sort(Comparator.comparingDouble(e -> e.distanceTo(mc.player)));
        } else if (priority.is("FoV")) {
            possible.sort(Comparator.comparingDouble(this::angleDiffToCamera));
        } else if (priority.is("Health")) {
            possible.sort(Comparator.comparingDouble(e -> e instanceof LivingEntity l ? l.getHealth() : 0.0));
        }
        // Stable sorting keeps the configured priority within each distance band.
        possible.sort(Comparator.comparingInt(e -> reachDistance(e) <= range.getValue() ? 0 : 1));
        int limit = (int) Math.min(possible.size(), switchSize.getValue().intValue());
        targetList.addAll(possible.subList(0, limit));
        int currentIndex = targetList.indexOf(target);
        if (currentIndex < 0) {
            attackTimes = 0;
            targetIndex = 0;
            target = targetList.isEmpty() ? null : targetList.get(0);
        } else {
            targetIndex = currentIndex;
        }
    }

    private boolean isValidTarget(Entity entity) {
        if (!TargetUtils.isValid(entity) || entity instanceof ArmorStand) {
            return false;
        }
        if (entity.isInvisible() && !invisible.isEnabled()) {
            return false;
        }
        if (entity instanceof Player player) {
            if (!players.isEnabled() || player.isSleeping() || entity.getBbWidth() < 0.5f) {
                return false;
            }
        } else if (entity instanceof Enemy) {
            if (!mobs.isEnabled()) {
                return false;
            }
        } else if (entity instanceof Animal || entity instanceof Squid || entity instanceof Villager) {
            if (!animals.isEnabled()) {
                return false;
            }
        }
        if (reachDistance(entity) > attackRange()) {
            return false;
        }
        if (!throughWalls.isEnabled()) {
            Vec3 eyes = mc.player.getEyePosition();
            if (!hasClearLine(eyes, closestPoint(eyes, entity.getBoundingBox()))) {
                return false;
            }
        }
        return Math.abs(angleDiffToCamera(entity)) <= fov.getValue().floatValue() / 2.0f;
    }

    /** Distance from the eyes to the closest point of the entity's hitbox. */
    private double reachDistance(Entity entity) {
        if (entity == null) {
            return Double.MAX_VALUE;
        }
        Vec3 eyes = mc.player.getEyePosition();
        return closestPoint(eyes, entity.getBoundingBox()).distanceTo(eyes);
    }

    private static Vec3 closestPoint(Vec3 point, AABB box) {
        return new Vec3(
                Mth.clamp(point.x, box.minX, box.maxX),
                Mth.clamp(point.y, box.minY, box.maxY),
                Mth.clamp(point.z, box.minZ, box.maxZ));
    }

    private Rotation rotationToClosestPoint(Entity entity) {
        Vec3 eyes = mc.player.getEyePosition();
        AABB box = entity.getBoundingBox();
        // Aim inside the hitbox: sensitivity snapping can miss a boundary/corner indefinitely.
        double inset = Math.min(0.1, Math.min(box.getXsize(), Math.min(box.getYsize(), box.getZsize())) * 0.25);
        return new Rotation(eyes, closestPoint(eyes, box.deflate(inset)));
    }

    private double attackRange() {
        return Math.max(range.getValue(), scanRange.getValue());
    }

    /** @return whether the attack ray reaches the hitbox within the configured visibility rules. */
    private boolean rotationHits(Entity entity, Rotation rotation) {
        Vec3 eyes = mc.player.getEyePosition();
        AABB box = entity.getBoundingBox();
        // clip only reports entry faces; a ray that starts inside has already hit at distance zero.
        if (box.contains(eyes)) return true;
        Vec3 direction = directionFrom(rotation);
        Vec3 end = eyes.add(direction.scale(attackRange() + 0.1));
        var hit = box.clip(eyes, end);
        return hit.isPresent() && (throughWalls.isEnabled() || hasClearLine(eyes, hit.get()));
    }

    private boolean hasClearLine(Vec3 eyes, Vec3 hit) {
        HitResult obstruction = mc.level.clip(new ClipContext(
                eyes, hit, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
        return obstruction.getType() == HitResult.Type.MISS
                || obstruction.getLocation().distanceToSqr(eyes) >= hit.distanceToSqr(eyes) - 1.0E-7;
    }

    /** Vanilla Entity.getViewVector math. */
    private static Vec3 directionFrom(Rotation rotation) {
        float yawRadians = -rotation.yaw() * ((float) Math.PI / 180.0f) - (float) Math.PI;
        float pitchRadians = -rotation.pitch() * ((float) Math.PI / 180.0f);
        double cosYaw = Math.cos(yawRadians);
        double sinYaw = Math.sin(yawRadians);
        double cosPitch = -Math.cos(pitchRadians);
        double sinPitch = Math.sin(pitchRadians);
        return new Vec3(sinYaw * cosPitch, sinPitch, cosYaw * cosPitch);
    }

    private double angleDiffToCamera(Entity entity) {
        double dx = entity.getX() - mc.player.getX();
        double dz = entity.getZ() - mc.player.getZ();
        float targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        return Math.abs(Mth.wrapDegrees(targetYaw - mc.player.getYRot()));
    }
}
