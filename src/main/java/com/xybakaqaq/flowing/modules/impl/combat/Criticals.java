package com.xybakaqaq.flowing.modules.impl.combat;

import java.util.List;

import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.WebBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.combat.TargetUtils;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;

/** LiquidBounce's Jump and Packet critical modes, adapted to the shared input and attack hooks. */
public final class Criticals extends Module {
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Jump", "Jump", "Packet"));
    private final NumberSetting height = addSetting(new NumberSetting("Height", 0.42, 0.1, 0.42, 0.01));
    private final NumberSetting range = addSetting(new NumberSetting("Range", 4.0, 1.0, 6.0, 0.1));
    private final BooleanSetting optimizeForCooldown = addSetting(new BooleanSetting("OptimizeForCooldown", true));
    private final BooleanSetting checkKillAura = addSetting(new BooleanSetting("CheckKillAura", false));
    private final BooleanSetting checkTrigger = addSetting(new BooleanSetting("CheckTrigger", false));
    private final BooleanSetting canBeSeen = addSetting(new BooleanSetting("CanBeSeen", true));
    private final ModeSetting packetMode = addSetting(new ModeSetting("PacketMode", "NoCheatPlus",
            "Vanilla", "NoCheatPlus", "Falling", "Low", "Down", "Grim", "BlocksMC"));
    private final ModeSetting packetType = addSetting(new ModeSetting("PacketType", "Full",
            "Full", "PositionAndOnGround", "LookAndOnGround", "OnGroundOnly"));
    private final BooleanSetting players = addSetting(new BooleanSetting("Players", true));
    private final BooleanSetting hostiles = addSetting(new BooleanSetting("Hostiles", true));
    private final BooleanSetting animals = addSetting(new BooleanSetting("Animals", false));

    private LocalPlayer jumpOwner;
    private int jumpTick = -1;

    public Criticals() {
        super("Criticals", "Jump and packet critical hits based on LiquidBounce", Category.COMBAT);
        for (var setting : List.of(height, range, optimizeForCooldown, checkKillAura, checkTrigger, canBeSeen)) {
            setting.inGroup("Jump").visibleWhen(() -> mode.is("Jump"));
        }
        packetMode.inGroup("Packet").visibleWhen(() -> mode.is("Packet"));
        packetType.inGroup("Packet").visibleWhen(() -> mode.is("Packet") && !packetMode.is("Grim"));
        for (var setting : List.of(players, hostiles, animals)) {
            setting.inGroup("Targets").visibleWhen(() -> mode.is("Jump"));
        }
    }

    @Override
    protected void onEnable() {
        clearJump();
    }

    @Override
    protected void onDisable() {
        clearJump();
    }

    private static Criticals get() {
        return ModuleManager.getInstance().getModule(Criticals.class);
    }

    private void clearJump() {
        jumpOwner = null;
        jumpTick = -1;
    }

    /** Request a normal vanilla jump only while an eligible enemy is nearby. */
    public static void correctInput(ClientInput input) {
        Criticals module = get();
        if (module == null) return;
        // A request belongs to this input tick, not to a later jump after a screen or world change.
        module.clearJump();
        if (!module.jumpActive() || mc.player == null || mc.level == null || input != mc.player.input
                || mc.screen != null || !mc.player.onGround() || !allowsCriticalHit(true)) return;

        Input keys = input.keyPresses;
        if (keys.jump() || keys.shift() || mc.player.isShiftKeyDown()) return;
        if (module.optimizeForCooldown.isEnabled() && module.shouldWaitForJump()) return;
        double rangeSquared = module.range.getValue() * module.range.getValue();
        Vec3 eyes = mc.player.getEyePosition();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!module.acceptsTarget(entity) || entity.getBoundingBox().distanceToSqr(eyes) > rangeSquared
                    || module.canBeSeen.isEnabled() && !mc.player.hasLineOfSight(entity)) continue;
            input.keyPresses = new Input(keys.forward(), keys.backward(), keys.left(), keys.right(),
                    true, keys.shift(), keys.sprint());
            module.jumpOwner = mc.player;
            module.jumpTick = mc.player.tickCount;
            return;
        }
    }

    /** Called after LivingEntity.jumpFromGround, preserving manual jumps, honey and jump boosts. */
    public static void afterJump(LivingEntity entity) {
        Criticals module = get();
        if (module == null || entity != module.jumpOwner) return;
        boolean requested = module.jumpTick == entity.tickCount && entity == mc.player && module.jumpActive();
        module.clearJump();
        if (!requested) return;
        Vec3 velocity = entity.getDeltaMovement();
        // Vanilla writes the float jump power as a double, before sprint's horizontal impulse.
        if (Double.compare(velocity.y, (double) 0.42F) == 0) {
            entity.setDeltaMovement(velocity.x, module.height.getValue().floatValue(), velocity.z);
        }
    }

    /** Runs before attack strength resets and before the attack packet is sent. */
    public static void onAttack(Entity target) {
        Criticals module = get();
        if (module == null || !module.isEnabled() || !module.mode.is("Packet")
                || mc.player == null || mc.level == null || mc.getConnection() == null
                || !TargetUtils.isValid(target) || !allowsCriticalHit(true)
                || mc.player.getAttackStrengthScale(0.5F) <= 0.9F || mc.player.isSprinting()) return;

        switch (module.packetMode.getValue()) {
            case "Vanilla" -> {
                module.sendOffset(0.2, false);
                module.sendOffset(0.01, false);
            }
            case "NoCheatPlus" -> {
                module.sendOffset(0.11, false);
                module.sendOffset(0.1100013579, false);
                module.sendOffset(0.0000013579, false);
            }
            case "Falling" -> {
                module.sendOffset(0.0625, false);
                module.sendOffset(0.0625013579, false);
                module.sendOffset(0.0000013579, false);
            }
            case "Low" -> {
                module.sendOffset(1.0E-9, false);
                module.sendOffset(0.0, false);
            }
            case "Down" -> module.sendOffset(-1.0E-9, false);
            case "Grim" -> {
                if (!mc.player.onGround()) module.sendOffset(-0.000001, false);
            }
            case "BlocksMC" -> {
                if (mc.player.tickCount % 4 == 0) {
                    module.sendOffset(0.0011, true);
                    module.sendOffset(0.0, false);
                }
            }
            default -> { }
        }
    }

    private void sendOffset(double offset, boolean onGround) {
        Vec3 position = mc.player.position().add(0.0, offset, 0.0);
        // These custom packets can be created before LocalPlayer.tick swaps the
        // camera. Set their aim here rather than rewriting every movement packet.
        Rotation rotation = RotationManager.getSentRotation();
        if (rotation == null) rotation = Rotation.player();
        // Grim requires Full packets. Normal connection.send also preserves FakeLag ordering.
        ServerboundMovePlayerPacket packet = switch (packetMode.is("Grim") ? "Full" : packetType.getValue()) {
            case "PositionAndOnGround" -> new ServerboundMovePlayerPacket.Pos(position, onGround, mc.player.horizontalCollision);
            case "LookAndOnGround" -> new ServerboundMovePlayerPacket.Rot(rotation.yaw(), rotation.pitch(),
                    onGround, mc.player.horizontalCollision);
            case "OnGroundOnly" -> new ServerboundMovePlayerPacket.StatusOnly(onGround, mc.player.horizontalCollision);
            default -> new ServerboundMovePlayerPacket.PosRot(position, rotation.yaw(), rotation.pitch(),
                    onGround, mc.player.horizontalCollision);
        };
        mc.getConnection().send(packet);
    }

    /** Let automatic attacks wait near a jump's apex only when the damage tradeoff is worthwhile. */
    public static boolean shouldWaitForCrit(Entity target) {
        Criticals module = get();
        if (module == null || !module.jumpActive() || mc.player == null || mc.level == null
                || !TargetUtils.isValid(target) || !allowsCriticalHit(false) || mc.player.isSprinting()
                || mc.player.getDeltaMovement().y < -0.08) return false;
        float delay = mc.player.getCurrentItemAttackStrengthDelay();
        if (!Float.isFinite(delay) || delay <= 0.0F) return false;
        double ticksTillCrit = Math.max(ticksUntilCrit(), Math.max(0.0, mc.player.getDeltaMovement().y / 0.08));
        if (ticksTillCrit * 1.3 > 32) return false;
        double cooldownFactor = Math.min(1.0, 0.2 + Math.pow((ticksTillCrit + 0.5) / delay, 2.0) * 0.8);
        // LB weighs the extra 50% critical damage against a 75% chance of the hit connecting.
        return 0.5 * 0.75 > cooldownFactor && firstCollisionTick(mc.player.getDeltaMovement().y,
                (int) (ticksTillCrit * 1.3)) < 0;
    }

    private boolean jumpActive() {
        if (!isEnabled() || !mode.is("Jump")) return false;
        if (!checkKillAura.isEnabled() && !checkTrigger.isEnabled()) return true;
        KillAura aura = ModuleManager.getInstance().getModule(KillAura.class);
        Trigger trigger = ModuleManager.getInstance().getModule(Trigger.class);
        return checkKillAura.isEnabled() && aura != null && aura.isEnabled()
                || checkTrigger.isEnabled() && trigger != null && trigger.isEnabled();
    }

    private boolean acceptsTarget(Entity entity) {
        if (!TargetUtils.isValid(entity) || entity instanceof ArmorStand || entity.isInvisible()) return false;
        if (entity instanceof Player player) return players.isEnabled() && !player.isSleeping();
        if (entity instanceof Enemy) return hostiles.isEnabled();
        return entity instanceof Animal && animals.isEnabled();
    }

    public static boolean wouldDoCriticalHit() {
        return allowsCriticalHit(false) && mc.player.fallDistance > 0.0 && !mc.player.isSprinting()
                && mc.player.getAttackStrengthScale(0.5F) > 0.9F;
    }

    private static boolean allowsCriticalHit(boolean ignoreOnGround) {
        if (mc.player == null || mc.level == null || !mc.player.isAlive() || mc.player.isSpectator()
                || mc.player.isInLiquid() || mc.player.isPassenger() || mc.player.onClimbable()
                || mc.player.isNoGravity() || mc.player.isHandsBusy() || mc.player.getAbilities().flying
                || mc.player.isFallFlying() || !ignoreOnGround && mc.player.onGround()
                || mc.player.hasEffect(MobEffects.LEVITATION) || mc.player.hasEffect(MobEffects.BLINDNESS)
                || mc.player.hasEffect(MobEffects.SLOW_FALLING)) return false;
        return mc.level.getBlockStates(mc.player.getBoundingBox().deflate(1.0E-7))
                .noneMatch(state -> state.getBlock() instanceof WebBlock);
    }

    private static float ticksUntilCrit() {
        float delay = mc.player.getCurrentItemAttackStrengthDelay();
        if (!Float.isFinite(delay) || delay <= 0.0F) return 0.0F;
        // Equivalent to LB's ticker calculation without accessing LivingEntity's protected ticker.
        return Math.max(0.0F, (0.9F - mc.player.getAttackStrengthScale(0.0F)) * delay - 0.5F);
    }

    private boolean shouldWaitForJump() {
        float ticksTillFall = height.getValue().floatValue() / 0.08F;
        float nextCrit = ticksUntilCrit();
        int landing = firstCollisionTick(Math.max(mc.player.getDeltaMovement().y, height.getValue().floatValue()),
                (int) (ticksTillFall * 3.0F));
        if (landing < 0) landing = (int) ticksTillFall * 2;
        if (landing + ticksTillFall < nextCrit) return false;
        return ticksTillFall + 1.0F < nextCrit;
    }

    /** Bounded free-fall prediction using LB's gravity, air drag and swept collision boxes. */
    private static int firstCollisionTick(double motionY, int ticks) {
        AABB box = mc.player.getBoundingBox();
        Vec3 motion = mc.player.getDeltaMovement();
        double motionX = motion.x;
        double motionZ = motion.z;
        Input keys = mc.player.input.keyPresses;
        Vec2 input = new Vec2((keys.left() ? 1 : 0) - (keys.right() ? 1 : 0),
                (keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0)).normalized();
        Float movementYaw = RotationManager.getMovementYaw();
        float yaw = (movementYaw != null ? movementYaw : mc.player.getYRot()) * Mth.DEG_TO_RAD;
        double speed = mc.player.getSpeed() * 0.1F;
        double sideways = input.x * 0.98;
        double forward = input.y * 0.98;
        double length = Math.max(1.0, Math.sqrt(sideways * sideways + forward * forward));
        double accelerationX = (sideways * Mth.cos(yaw) - forward * Mth.sin(yaw)) * speed / length;
        double accelerationZ = (forward * Mth.cos(yaw) + sideways * Mth.sin(yaw)) * speed / length;
        for (int tick = 0; tick < Math.min(ticks, 32); tick++) {
            motionX = (motionX + accelerationX) * 0.91;
            motionY = (motionY - mc.player.getGravity()) * 0.98;
            motionZ = (motionZ + accelerationZ) * 0.91;
            Vec3 step = new Vec3(motionX, motionY, motionZ);
            if (mc.level.findSupportingBlock(mc.player, box.expandTowards(step).deflate(1.0E-7)).isPresent()) {
                return tick;
            }
            box = box.move(step);
        }
        return -1;
    }
}
