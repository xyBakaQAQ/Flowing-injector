package com.xybakaqaq.flowing.modules.impl.movement;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.combat.KillAura;
import com.xybakaqaq.flowing.modules.impl.player.Fucker;
import com.xybakaqaq.flowing.modules.impl.player.Scaffold;
import com.xybakaqaq.flowing.modules.impl.render.ClickGUI;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.combat.TargetUtils;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Shared orbit planner for vanilla input steering and speed-preserving motion steering. */
public final class TargetStrafe extends Module {
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Motion", "Motion", "Input"));
    private final NumberSetting range = addSetting(new NumberSetting("Range", 2.95, 0, 8, 0.05) {
        @Override
        public void setValue(Double value) {
            super.setValue(value);
            if (followRange != null && followRange.getValue() < getValue()) followRange.setNumber(getValue());
        }
    });
    private final NumberSetting followRange = addSetting(new NumberSetting("FollowRange", 4, 0, 10, 0.05) {
        @Override
        public void setValue(Double value) { super.setValue(Math.max(range.getValue(), value)); }
    });
    private final BooleanSetting players = addSetting(new BooleanSetting("Players", true));
    private final BooleanSetting mobs = addSetting(new BooleanSetting("Mobs", false));
    private final BooleanSetting space = addSetting(new BooleanSetting("Space", false));
    private final BooleanSetting requireSpeed = addSetting(new BooleanSetting("Speed", false));
    private final BooleanSetting requireAura = addSetting(new BooleanSetting("KillAura", false));
    private final BooleanSetting ground = addSetting(new BooleanSetting("Ground", false));
    private final BooleanSetting controlDirection = addSetting(new BooleanSetting("ControlDirection", true));
    private final BooleanSetting edgeCheck = addSetting(new BooleanSetting("EdgeCheck", true));
    private final NumberSetting maxFallHeight = addSetting(new NumberSetting("MaxFallHeight", 1.2, 0.1, 4, 0.1));
    private final BooleanSetting voidCheck = addSetting(new BooleanSetting("VoidCheck", true));
    private final NumberSetting safetyExpand = addSetting(new NumberSetting("SafetyExpand", 0.1, 0, 1, 0.05));
    private final BooleanSetting adaptiveRange = addSetting(new BooleanSetting("AdaptiveRange", false));
    private final NumberSetting maxRange = addSetting(new NumberSetting("MaxRange", 4, 1, 5, 0.1));
    private final NumberSetting rangeStep = addSetting(new NumberSetting("RangeStep", 0.5, 0.1, 1, 0.1));
    private LocalPlayer owner;
    private ClientLevel level;
    private Input controls = Input.EMPTY;
    private int inputTick = Integer.MIN_VALUE;
    private int directionTick = Integer.MIN_VALUE;
    private int reversedTick = Integer.MIN_VALUE;
    private int direction = 1;
    private boolean wasColliding;

    public TargetStrafe() {
        super("TargetStrafe", "Strafe around a target with collision and edge-aware planning", Category.MOVEMENT);
        for (var setting : new com.xybakaqaq.flowing.modules.settings.Setting<?>[]{range, followRange, players, mobs})
            setting.inGroup("Targets");
        for (var setting : new BooleanSetting[]{space, requireSpeed, requireAura, ground}) setting.inGroup("Requirements");
        controlDirection.inGroup("Planner");
        edgeCheck.inGroup("Validation");
        maxFallHeight.inGroup("Validation").visibleWhen(edgeCheck::isEnabled);
        voidCheck.inGroup("Validation");
        safetyExpand.inGroup("Validation").visibleWhen(voidCheck::isEnabled);
        adaptiveRange.inGroup("Planner");
        maxRange.inGroup("Planner").visibleWhen(adaptiveRange::isEnabled);
        rangeStep.inGroup("Planner").visibleWhen(adaptiveRange::isEnabled);
    }

    @Override
    protected void onDisable() { reset(); }

    @Override
    public void onTick() {
        if (owner != mc.player || level != mc.level || !eligible()) reset();
    }

    private void reset() {
        owner = mc.player;
        level = mc.level;
        controls = Input.EMPTY;
        inputTick = directionTick = reversedTick = Integer.MIN_VALUE;
        direction = 1;
        wasColliding = false;
    }

    private boolean eligible() {
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.isPaused()
                || !mc.isWindowActive() || mc.getOverlay() != null
                || mc.screen != null && !ClickGUI.ownsMovementInput()
                || ClickGUI.blocksMovementInput(mc.player.input) || InvMove.isInputPaused(mc.player.input)
                || !mc.player.isAlive() || mc.player.isSpectator() || mc.player.isPassenger()
                || mc.player.getAbilities().flying || mc.player.isFallFlying()
                || mc.player.isInWater() || mc.player.isInLava() || Scaffold.isActive() || Fucker.hasPriority()) return false;
        Speed speed = ModuleManager.getInstance().getModule(Speed.class);
        KillAura aura = ModuleManager.getInstance().getModule(KillAura.class);
        return (!space.isEnabled() || controls.jump())
                && (!requireSpeed.isEnabled() || speed != null && speed.isEnabled())
                && (!requireAura.isEnabled() || aura != null && aura.isEnabled())
                && (!ground.isEnabled() || mc.player.onGround());
    }

    /** Capture the real keys before silent rotation correction; Input mode returns view-relative keys. */
    public static Input correctInput(ClientInput input, Input keys, float viewYaw) {
        TargetStrafe module = ModuleManager.getInstance().getModule(TargetStrafe.class);
        if (module == null || !module.isEnabled() || mc.player == null || input != mc.player.input) return keys;
        if (module.owner != mc.player || module.level != mc.level) module.reset();
        module.controls = keys;
        module.inputTick = mc.player.tickCount;
        if (!module.mode.is("Input") || !module.eligible() || !moving(keys)) return keys;
        double speed = Math.max(0.1, mc.player.getDeltaMovement().horizontalDistance());
        Plan plan = module.plan(speed);
        if (plan == null || !plan.valid) return keys;
        double yaw = Math.toRadians(viewYaw);
        Vec3 unit = plan.step.normalize();
        int sideways = (int) Math.round(unit.x * Math.cos(yaw) + unit.z * Math.sin(yaw));
        int forward = (int) Math.round(unit.z * Math.cos(yaw) - unit.x * Math.sin(yaw));
        Vec2 local = new Vec2(sideways, forward).normalized();
        Vec3 actual = new Vec3(local.x * Math.cos(yaw) - local.y * Math.sin(yaw), 0,
                local.y * Math.cos(yaw) + local.x * Math.sin(yaw)).scale(speed);
        // Validate the actual eight-direction input as well as the continuous orbit plan.
        if (!module.safe(actual)) return keys;
        return new Input(forward > 0, forward < 0, sideways > 0, sideways < 0, keys.jump(), keys.shift(), keys.sprint());
    }

    /** Runs at LocalPlayer.move, after acceleration and jumping, before vanilla collision clipping. */
    public static Vec3 move(LocalPlayer player, MoverType type, Vec3 movement) {
        TargetStrafe module = ModuleManager.getInstance().getModule(TargetStrafe.class);
        if (player != mc.player || type != MoverType.SELF || module == null || !module.isEnabled()
                || !module.mode.is("Motion") || !module.eligible() || module.owner != player || module.level != mc.level
                || module.inputTick != player.tickCount || !moving(module.controls)) return movement;
        double speed = movement.horizontalDistance();
        if (speed < 1.0E-7) return movement;
        Plan plan = module.plan(speed);
        if (plan == null || !plan.valid) return movement;
        Vec3 velocity = player.getDeltaMovement();
        player.setDeltaMovement(plan.step.x, velocity.y, plan.step.z);
        return new Vec3(plan.step.x, movement.y, plan.step.z);
    }

    private static boolean moving(Input keys) {
        return keys.forward() != keys.backward() || keys.left() != keys.right();
    }

    private LivingEntity target() {
        KillAura aura = ModuleManager.getInstance().getModule(KillAura.class);
        LivingEntity target = aura == null ? null : aura.getCurrentTarget();
        double limit = followRange.getValue() * followRange.getValue();
        if (target != null && mc.player.distanceToSqr(target) <= limit) return target;
        LivingEntity nearest = null;
        double nearestDistance = limit;
        for (var entity : mc.level.entitiesForRendering()) {
            if (!(entity instanceof LivingEntity living) || entity instanceof ArmorStand || !TargetUtils.isValid(entity)
                    || (entity instanceof Player ? !players.isEnabled() : !mobs.isEnabled())
                    || !mc.player.hasLineOfSight(entity)) continue;
            double distance = mc.player.distanceToSqr(entity);
            if (distance <= nearestDistance) { nearest = living; nearestDistance = distance; }
        }
        return nearest;
    }

    private Plan plan(double speed) {
        LivingEntity target = target();
        if (target == null) return null;
        if (directionTick != mc.player.tickCount) {
            directionTick = mc.player.tickCount;
            if (controlDirection.isEnabled() && controls.left() != controls.right()) direction = controls.left() ? -1 : 1;
            if (mc.player.horizontalCollision && !wasColliding) direction = -direction;
            wasColliding = mc.player.horizontalCollision;
        }
        Vec3 delta = target.position().subtract(mc.player.position()).multiply(1, 0, 1);
        if (delta.horizontalDistanceSqr() < 1.0E-8) delta = new Vec3(0, 0, 1);
        Plan result = createPlan(delta, speed, range.getValue());
        if (!result.valid && adaptiveRange.isEnabled()) {
            for (double radius = rangeStep.getValue(); radius <= maxRange.getValue() + 1.0E-7; radius += rangeStep.getValue()) {
                result = createPlan(delta, speed, radius);
                if (result.valid) return result;
            }
        }
        if (!result.valid && reversedTick != mc.player.tickCount) {
            reversedTick = mc.player.tickCount;
            direction = -direction;
            result = createPlan(delta, speed, range.getValue());
        }
        return result;
    }

    private Plan createPlan(Vec3 delta, double speed, double radius) {
        double distance = delta.horizontalDistance();
        Vec3 inward = delta.scale(1 / distance);
        double correction = Math.max(-speed, distance - radius);
        Vec3 step = inward.scale(correction).add(-inward.z * speed * direction, 0, inward.x * speed * direction)
                .normalize().scale(speed);
        return new Plan(step, safe(step));
    }

    private boolean safe(Vec3 step) {
        Vec3 point = mc.player.position().add(step);
        AABB box = mc.player.getBoundingBox().move(step);
        if (!mc.level.hasChunkAt(BlockPos.containing(point)) || !mc.level.getWorldBorder().isWithinBounds(box)
                || !mc.level.noCollision(mc.player, mc.player.getBoundingBox().expandTowards(step).deflate(1.0E-5))) return false;
        if (edgeCheck.isEnabled()) {
            AABB support = new AABB(box.minX + 0.05, Math.floor(point.y) - maxFallHeight.getValue(), box.minZ + 0.05,
                    box.maxX - 0.05, box.minY - 0.001, box.maxZ - 0.05);
            if (mc.level.noCollision(mc.player, support)) return false;
        }
        if (voidCheck.isEnabled()) {
            double expand = safetyExpand.getValue();
            AABB column = new AABB(box.minX - expand, mc.level.getMinY(), box.minZ - expand,
                    box.maxX + expand, box.minY - 0.001, box.maxZ + expand);
            if (mc.level.noCollision(mc.player, column)) return false;
        }
        return true;
    }

    private record Plan(Vec3 step, boolean valid) {}
}
