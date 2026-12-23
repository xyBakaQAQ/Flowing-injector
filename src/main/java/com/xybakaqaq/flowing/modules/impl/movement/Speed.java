package com.xybakaqaq.flowing.modules.impl.movement;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.player.Scaffold;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.movement.SpeedAntiCornerBump;
import net.minecraft.client.player.ClientInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;

/** LiquidBounce's LegitHop: request vanilla jumping through the movement input. */
public final class Speed extends Module {
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Legit", "Legit", "Custom"));
    private final BooleanSetting horizontal = addSetting(new BooleanSetting("HorizontalModification", true));
    private final NumberSetting acceleration = addSetting(new NumberSetting("HorizontalAcceleration", 0, -0.1, 0.2, 0.01));
    private final NumberSetting jumpOff = addSetting(new NumberSetting("HorizontalJumpOff", 0, -0.5, 1, 0.01));
    private final NumberSetting boostDelay = addSetting(new NumberSetting("TicksToBoostOff", 0, 0, 20, 1));
    private final BooleanSetting vertical = addSetting(new BooleanSetting("VerticalModification", true));
    private final NumberSetting jumpHeight = addSetting(new NumberSetting("JumpHeight", 0.42, 0, 3, 0.01));
    private final NumberSetting pullDown = addSetting(new NumberSetting("Pulldown", 0, 0, 1, 0.01));
    private final NumberSetting fallPullDown = addSetting(new NumberSetting("PullDownDuringFall", 0, 0, 1, 0.01));
    private final BooleanSetting strafe = addSetting(new BooleanSetting("Strafe", true));
    private final NumberSetting strength = addSetting(new NumberSetting("Strength", 1, 0.1, 1, 0.05));
    private final BooleanSetting customSpeed = addSetting(new BooleanSetting("CustomSpeed", false));
    private final NumberSetting speed = addSetting(new NumberSetting("Speed", 1, 0.1, 10, 0.05));
    private final NumberSetting velocityTimeout = addSetting(new NumberSetting("VelocityTimeout", 0, 0, 20, 1));
    private final BooleanSetting strafeKnock = addSetting(new BooleanSetting("StrafeKnock", false));
    private final NumberSetting timerSpeed = addSetting(new NumberSetting("TimerSpeed", 1, 0.1, 10, 0.05));
    private final BooleanSetting avoidEdgeBump = addSetting(new BooleanSetting("AvoidEdgeBump", true));
    private final BooleanSetting duringScaffold = addSetting(new BooleanSetting("DuringScaffold", true));
    private final BooleanSetting whileUsingItem = addSetting(new BooleanSetting("WhileUsingItem", false));
    private final BooleanSetting whileSneaking = addSetting(new BooleanSetting("WhileSneaking", false));
    private final BooleanSetting isFallFlying = addSetting(new BooleanSetting("IsFallFlying", false));
    private final BooleanSetting isInLiquid = addSetting(new BooleanSetting("IsInLiquid", false));
    private LocalPlayer owner;
    private ClientLevel level;
    private int modifiedTick = Integer.MIN_VALUE;
    private int boostAt = -1;
    private int velocityUntil;
    private int knockAt = -1;

    public Speed() {
        super("Speed", "LiquidBounce LegitHop and adjustable Custom movement", Category.MOVEMENT);
        for (var setting : getSettings()) {
            if (setting != mode) { setting.inGroup("Custom"); setting.visibleWhen(() -> mode.is("Custom")); }
        }
        acceleration.visibleWhen(() -> mode.is("Custom") && horizontal.isEnabled());
        jumpOff.visibleWhen(() -> mode.is("Custom") && horizontal.isEnabled());
        boostDelay.visibleWhen(() -> mode.is("Custom") && horizontal.isEnabled());
        for (var setting : new NumberSetting[]{jumpHeight, pullDown, fallPullDown})
            setting.visibleWhen(() -> mode.is("Custom") && vertical.isEnabled());
        strength.visibleWhen(() -> mode.is("Custom") && strafe.isEnabled());
        customSpeed.visibleWhen(() -> mode.is("Custom") && strafe.isEnabled());
        speed.visibleWhen(() -> mode.is("Custom") && strafe.isEnabled() && customSpeed.isEnabled());
        velocityTimeout.visibleWhen(() -> mode.is("Custom") && strafe.isEnabled());
        strafeKnock.visibleWhen(() -> mode.is("Custom") && strafe.isEnabled());
        avoidEdgeBump.inGroup("Jump").visibleWhen(() -> true);
        duringScaffold.inGroup("Not");
        whileUsingItem.inGroup("Not");
        whileSneaking.inGroup("Not");
        isFallFlying.inGroup("Not");
        isInLiquid.inGroup("Not");
        for (var setting : new BooleanSetting[]{duringScaffold, whileUsingItem, whileSneaking, isFallFlying, isInLiquid})
            setting.visibleWhen(() -> true);
    }

    @Override
    protected void onDisable() { clearRuntime(); }

    private void clearRuntime() {
        owner = mc.player;
        level = mc.level;
        modifiedTick = Integer.MIN_VALUE;
        boostAt = knockAt = -1;
        velocityUntil = 0;
    }

    private boolean eligible() {
        return mc.player != null && mc.level != null && mc.player.isAlive() && !mc.player.isSpectator()
                && !mc.player.isPassenger() && !mc.player.getAbilities().flying && !mc.isPaused()
                && !(duringScaffold.isEnabled() && Scaffold.isActive())
                && !(whileUsingItem.isEnabled() && mc.player.isUsingItem())
                && !(whileSneaking.isEnabled() && mc.player.isShiftKeyDown())
                && !(isFallFlying.isEnabled() && mc.player.isFallFlying())
                && !(isInLiquid.isEnabled() && (mc.player.isInWater() || mc.player.isInLava()));
    }

    /** Runs after input correction and InvMove pauses, before vanilla processes jumping. */
    public static void correctInput(ClientInput input, Vec2 movement) {
        Speed module = ModuleManager.getInstance().getModule(Speed.class);
        if (module == null || !module.isEnabled() || !module.eligible() || input != mc.player.input
                || movement.x * movement.x + movement.y * movement.y < 1.0E-7F) return;
        if (module.owner != mc.player || module.level != mc.level) module.clearRuntime();
        Input keys = input.keyPresses;
        if (module.whileSneaking.isEnabled() && keys.shift()) return;
        if (module.mode.is("Custom") && module.modifiedTick != mc.player.tickCount) {
            module.modifiedTick = mc.player.tickCount;
            module.modifyMovement(movement);
        }
        if (!mc.player.onGround() || Scaffold.controlsJump()) return;

        // A manual jump remains a manual jump, even if automatic hopping is delayed.
        if (keys.jump()) return;
        if (module.avoidEdgeBump.isEnabled()
                && SpeedAntiCornerBump.shouldDelayJump(mc.player, movement, keys.shift())) return;

        input.keyPresses = new Input(keys.forward(), keys.backward(), keys.left(), keys.right(),
                true, keys.shift(), keys.sprint());
    }

    private void modifyMovement(Vec2 movement) {
        Vec3 motion = mc.player.getDeltaMovement();
        if (horizontal.isEnabled()) {
            motion = motion.multiply(1 + acceleration.getValue(), 1, 1 + acceleration.getValue());
            if (boostAt >= 0 && mc.player.tickCount >= boostAt) {
                motion = motion.multiply(1 + jumpOff.getValue(), 1, 1 + jumpOff.getValue());
                boostAt = -1;
            }
        }
        if (vertical.isEnabled() && !mc.player.onGround())
            motion = motion.add(0, -(motion.y <= 0 ? fallPullDown.getValue() : pullDown.getValue()), 0);
        boolean knock = knockAt >= 0 && mc.player.tickCount >= knockAt;
        if (strafe.isEnabled() && (mc.player.tickCount >= velocityUntil || knock)) {
            Float yaw = RotationManager.getMovementYaw();
            double angle = Math.toRadians(yaw == null ? mc.player.getYRot() : yaw);
            Vec3 direction = new Vec3(movement.x * Math.cos(angle) - movement.y * Math.sin(angle), 0,
                    movement.y * Math.cos(angle) + movement.x * Math.sin(angle)).normalize();
            double velocity = customSpeed.isEnabled() ? speed.getValue() : motion.horizontalDistance();
            double blend = knock ? 1 : strength.getValue();
            motion = new Vec3(motion.x * (1 - blend) + direction.x * velocity * blend, motion.y,
                    motion.z * (1 - blend) + direction.z * velocity * blend);
            if (knock) knockAt = -1;
        }
        mc.player.setDeltaMovement(motion);
    }

    public static float jumpPower(LivingEntity entity, float original) {
        Speed module = ModuleManager.getInstance().getModule(Speed.class);
        return entity == mc.player && module != null && module.isEnabled() && module.mode.is("Custom")
                && module.eligible() && module.vertical.isEnabled() && Math.abs(module.jumpHeight.getValue() - 0.42) > 1.0E-6
                ? module.jumpHeight.getValue().floatValue() : original;
    }

    public static void afterJump(LivingEntity entity) {
        Speed module = ModuleManager.getInstance().getModule(Speed.class);
        if (entity != mc.player || module == null || !module.isEnabled() || !module.mode.is("Custom") || !module.eligible()) return;
        if (module.owner != mc.player || module.level != mc.level) module.clearRuntime();
        if (!module.horizontal.isEnabled() || module.jumpOff.getValue() == 0) return;
        int delay = module.boostDelay.getValue().intValue();
        if (delay == 0) mc.player.setDeltaMovement(mc.player.getDeltaMovement().multiply(
                1 + module.jumpOff.getValue(), 1, 1 + module.jumpOff.getValue()));
        else module.boostAt = mc.player.tickCount + delay;
    }

    public static void observeMotion(ClientboundSetEntityMotionPacket packet) {
        Speed module = ModuleManager.getInstance().getModule(Speed.class);
        if (mc.player == null || module == null || !module.isEnabled() || !module.mode.is("Custom") || packet.getId() != mc.player.getId()) return;
        if (module.owner != mc.player || module.level != mc.level) module.clearRuntime();
        module.velocityUntil = mc.player.tickCount + module.velocityTimeout.getValue().intValue();
        if (module.strafeKnock.isEnabled()) module.knockAt = mc.player.tickCount + 1;
    }

    public static float tickLength(float original) {
        Speed module = ModuleManager.getInstance().getModule(Speed.class);
        return module != null && module.isEnabled() && module.mode.is("Custom") && module.eligible()
                && mc.screen == null && mc.player.input.getMoveVector().lengthSquared() > 1.0E-7F
                ? original / module.timerSpeed.getValue().floatValue() : original;
    }
}
