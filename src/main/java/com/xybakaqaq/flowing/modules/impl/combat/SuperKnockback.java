package com.xybakaqaq.flowing.modules.impl.combat;

import java.util.concurrent.ThreadLocalRandom;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.modules.impl.player.Scaffold;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.utils.combat.TargetUtils;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec2;

/** LiquidBounce's sprint reset modes, adapted to vanilla attack and movement input. */
public final class SuperKnockback extends Module {
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Packet", "Packet", "SprintTap", "WTap"));
    private final NumberSetting hurtTime = addSetting(new NumberSetting("HurtTime", 10, 0, 10, 1));
    private final NumberSetting chance = addSetting(new NumberSetting("Chance", 100, 0, 100, 1));
    private final BooleanSetting onlyFacing = addSetting(new BooleanSetting("OnlyFacing", false));
    private final BooleanSetting onlyOnGround = addSetting(new BooleanSetting("OnlyOnGround", false));
    private final BooleanSetting notInWater = addSetting(new BooleanSetting("NotInWater", true));
    private final BooleanSetting onlyOnMove = addSetting(new BooleanSetting("OnlyOnMove", true));
    private final BooleanSetting onlyForward = addSetting(new BooleanSetting("OnlyForward", true));
    private final NumberSetting reSprintMin = addSetting(new NumberSetting("ReSprintMin", 0, 0, 10, 1));
    private final NumberSetting reSprintMax = addSetting(new NumberSetting("ReSprintMax", 1, 0, 10, 1));
    private final NumberSetting movementBlockMin = addSetting(new NumberSetting("UntilMovementBlockMin", 0, 0, 10, 1));
    private final NumberSetting movementBlockMax = addSetting(new NumberSetting("UntilMovementBlockMax", 1, 0, 10, 1));
    private final NumberSetting allowedMovementMin = addSetting(new NumberSetting("UntilAllowedMovementMin", 0, 0, 10, 1));
    private final NumberSetting allowedMovementMax = addSetting(new NumberSetting("UntilAllowedMovementMax", 1, 0, 10, 1));

    private enum Stage { IDLE, SPRINT_STOP, SPRINT_WAIT, MOVEMENT_WAIT, MOVEMENT_BLOCK }

    private LocalPlayer owner;
    private ClientLevel level;
    private ClientPacketListener connection;
    private String activeMode;
    private Stage stage = Stage.IDLE;
    private long inputTick;
    private long resumeAt;
    private boolean movementBlockObserved;
    private boolean hasSprintState;
    private boolean wasSprinting;
    private boolean pendingSprintState;

    public SuperKnockback() {
        super("SuperKnockback", "Reset sprint on attack using Packet, SprintTap or WTap", Category.COMBAT);
        reSprintMin.linkMaximum(reSprintMax);
        movementBlockMin.linkMaximum(movementBlockMax);
        allowedMovementMin.linkMaximum(allowedMovementMax);
        group("General", mode, hurtTime, chance);
        group("Conditions", onlyFacing, onlyOnGround, notInWater);
        group("Movement", onlyOnMove, onlyForward);
        onlyForward.visibleWhen(onlyOnMove::isEnabled);
        group("SprintTap", reSprintMin, reSprintMax);
        reSprintMin.visibleWhen(() -> mode.is("SprintTap"));
        reSprintMax.visibleWhen(() -> mode.is("SprintTap"));
        group("WTap", movementBlockMin, movementBlockMax, allowedMovementMin, allowedMovementMax);
        for (Setting<?> setting : new Setting<?>[]{movementBlockMin, movementBlockMax,
                allowedMovementMin, allowedMovementMax}) setting.visibleWhen(() -> mode.is("WTap"));
    }

    private void group(String name, Setting<?>... settings) {
        for (Setting<?> setting : settings) setting.inGroup(name);
    }

    private static SuperKnockback get() {
        return ModuleManager.getInstance().getModule(SuperKnockback.class);
    }

    @Override
    protected void onEnable() { clearSequence(); }

    @Override
    protected void onDisable() {
        clearSequence();
        // A Packet pulse already queued on the connection must still update
        // vanilla's cache even if the module is disabled before sendPosition.
    }

    @Override
    public void onTick() { active(); }

    private void clearSequence() {
        stage = Stage.IDLE;
        resumeAt = 0;
        movementBlockObserved = false;
    }

    private void updateContext() {
        if (owner != mc.player || level != mc.level || connection != mc.getConnection()) {
            clearSequence();
            owner = mc.player;
            level = mc.level;
            connection = mc.getConnection();
            inputTick = 0;
            hasSprintState = false;
            wasSprinting = false;
            pendingSprintState = false;
        }
        if (!mode.getValue().equals(activeMode)) {
            clearSequence();
            activeMode = mode.getValue();
        }
    }

    private boolean active() {
        updateContext();
        if (!isEnabled() || owner == null || level == null || connection == null
                || !owner.isAlive() || owner.isSpectator() || owner.isPassenger() || mc.screen != null) {
            clearSequence();
            return false;
        }
        return true;
    }

    /** Runs before vanilla sends the attack and resets attack strength. */
    public static void onAttack(Entity target) {
        KillAura aura = ModuleManager.getInstance().getModule(KillAura.class);
        if (aura != null && aura.isScanRangeAttack(target)) return;
        SuperKnockback module = get();
        if (module == null || !module.active() || module.stage != Stage.IDLE
                || Scaffold.shouldDisableSprint() || InvMove.shouldDisableSprint()
                || !(target instanceof LivingEntity living) || !TargetUtils.isValid(target)
                || living.hurtTime > module.hurtTime.getValue().intValue()
                || !module.shouldOperate(target) || Criticals.wouldDoCriticalHit()
                || ThreadLocalRandom.current().nextDouble(100.0) >= module.chance.getValue()) return;

        if (module.mode.is("Packet")) {
            if (module.owner.isSprinting()) module.sendSprint(false);
            module.sendSprint(true);
            module.sendSprint(false);
            module.sendSprint(true);
            module.owner.setSprinting(true);
            module.wasSprinting = true;
            module.hasSprintState = true;
            module.pendingSprintState = true;
        } else if (module.owner.isSprinting() && module.hasSprintState && module.wasSprinting) {
            if (module.mode.is("SprintTap")) {
                module.stage = Stage.SPRINT_STOP;
            } else if (module.mode.is("WTap")) {
                int delay = randomTicks(module.movementBlockMin, module.movementBlockMax);
                module.stage = delay == 0 ? Stage.MOVEMENT_BLOCK : Stage.MOVEMENT_WAIT;
                module.resumeAt = module.inputTick + delay + 1;
                module.movementBlockObserved = false;
            }
        }
    }

    private boolean shouldOperate(Entity target) {
        Vec2 movement = owner.input.getMoveVector();
        if (onlyOnMove.isEnabled() && (movement.x == 0.0F && movement.y == 0.0F
                || onlyForward.isEnabled() && (movement.y <= 0.0F || movement.x != 0.0F))) return false;
        return (!onlyFacing.isEnabled() || target.getLookAngle().dot(owner.position().subtract(target.position())) < 0.0)
                && (!onlyOnGround.isEnabled() || owner.onGround())
                && (!notInWater.isEnabled() || !owner.isInWater()
                && !owner.getInBlockState().is(Blocks.BUBBLE_COLUMN));
    }

    private void sendSprint(boolean sprint) {
        // Preserve normal packet interception and FakeLag's queue order.
        connection.send(new ServerboundPlayerCommandPacket(owner, sprint
                ? ServerboundPlayerCommandPacket.Action.START_SPRINTING
                : ServerboundPlayerCommandPacket.Action.STOP_SPRINTING));
    }

    private static int randomTicks(NumberSetting first, NumberSetting second) {
        int a = first.getValue().intValue();
        int b = second.getValue().intValue();
        return ThreadLocalRandom.current().nextInt(Math.min(a, b), Math.max(a, b) + 1);
    }

    /** Applied after Sprint, keeping key state and movement vector consistent. */
    public static Vec2 correctInput(ClientInput input, Vec2 movement) {
        SuperKnockback module = get();
        if (module == null || !module.active() || input != module.owner.input) return movement;
        if (Scaffold.shouldDisableSprint() || InvMove.shouldDisableSprint()) {
            module.clearSequence();
            return movement;
        }
        module.inputTick++;
        if (module.stage == Stage.SPRINT_STOP && !module.owner.isSprinting()
                && module.hasSprintState && !module.wasSprinting) {
            module.stage = Stage.SPRINT_WAIT;
            module.resumeAt = module.inputTick + randomTicks(module.reSprintMin, module.reSprintMax);
        }
        if (module.stage == Stage.SPRINT_WAIT && module.inputTick >= module.resumeAt) module.clearSequence();
        if (module.stage == Stage.MOVEMENT_WAIT && module.inputTick >= module.resumeAt) {
            module.stage = Stage.MOVEMENT_BLOCK;
        }
        if (module.stage == Stage.MOVEMENT_BLOCK) {
            if (!module.movementBlockObserved) {
                // Keep at least one complete zero-input physics tick even for a zero delay.
                module.movementBlockObserved = true;
                module.resumeAt = module.inputTick + 1 + randomTicks(module.allowedMovementMin, module.allowedMovementMax);
            } else if (module.inputTick >= module.resumeAt) {
                module.clearSequence();
            }
        }
        Input keys = input.keyPresses;
        if (module.stage == Stage.MOVEMENT_BLOCK) {
            input.keyPresses = new Input(false, false, false, false, keys.jump(), keys.shift(), false);
            return Vec2.ZERO;
        }
        if (module.preventsSprint()) {
            input.keyPresses = new Input(keys.forward(), keys.backward(), keys.left(), keys.right(),
                    keys.jump(), keys.shift(), false);
        }
        return movement;
    }

    private boolean preventsSprint() {
        return stage == Stage.SPRINT_STOP || stage == Stage.SPRINT_WAIT || stage == Stage.MOVEMENT_BLOCK;
    }

    /** Included in Sprint's shared start/stop and attack-restoration restrictions. */
    public static boolean shouldPreventSprint() {
        SuperKnockback module = get();
        return module != null && module.active() && module.preventsSprint();
    }

    /** The field callback writes this returned cache value before vanilla compares sprint state. */
    public static boolean synchronizeSprintCache(LocalPlayer player, boolean original) {
        SuperKnockback module = get();
        if (module == null) return original;
        module.updateContext();
        if (player != module.owner) return original;
        boolean cached = module.pendingSprintState || original;
        module.pendingSprintState = false;
        module.hasSprintState = true;
        // Vanilla immediately sends any difference and updates its cache to this
        // flag. Record that final state so SprintTap can resume on the next input.
        module.wasSprinting = player.isSprinting();
        return cached;
    }
}
