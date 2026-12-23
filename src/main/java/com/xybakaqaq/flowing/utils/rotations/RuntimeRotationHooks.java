package com.xybakaqaq.flowing.utils.rotations;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Function;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.modules.impl.movement.SafeWalk;
import com.xybakaqaq.flowing.modules.impl.movement.Speed;
import com.xybakaqaq.flowing.modules.impl.movement.Sprint;
import com.xybakaqaq.flowing.modules.impl.combat.Velocity;
import com.xybakaqaq.flowing.modules.impl.combat.KeepSprint;
import com.xybakaqaq.flowing.modules.impl.combat.Criticals;
import com.xybakaqaq.flowing.modules.impl.combat.FakeLag;
import com.xybakaqaq.flowing.modules.impl.combat.SuperKnockback;
import com.xybakaqaq.flowing.modules.impl.player.InventoryHelper;
import com.xybakaqaq.flowing.modules.impl.player.NoRotateSet;
import com.xybakaqaq.flowing.modules.impl.player.Fucker;
import com.xybakaqaq.flowing.modules.impl.player.Scaffold;
import com.xybakaqaq.flowing.modules.impl.player.GhostHand;
import com.xybakaqaq.flowing.modules.impl.player.Blink;
import com.xybakaqaq.flowing.modules.impl.player.PacketMine;
import com.xybakaqaq.flowing.modules.impl.movement.TargetStrafe;
import com.xybakaqaq.flowing.modules.impl.render.ClickGUI;
import com.xybakaqaq.flowing.modules.impl.render.FreeLook;
import com.xybakaqaq.flowing.utils.combat.CombatTarget;
import com.xybakaqaq.flowing.utils.EaseCation.PlayerAdapter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Camera;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerRotationPacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Client callbacks for schema-preserving hot patches; vanilla only sees JDK Function. */
public final class RuntimeRotationHooks {
    private static final String PLAYER = "net.minecraft.client.player.LocalPlayer";
    private static final String RENDERER = "net.minecraft.client.renderer.GameRenderer";
    private static final ThreadLocal<Deque<Snapshot>> MOTION = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<Snapshot>> PICK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final Snapshot INACTIVE_SNAPSHOT = new Snapshot(null, false);

    private RuntimeRotationHooks() {}

    public static void install() {
        bind("targetstrafe", "move", value -> {
            Object[] arguments = (Object[]) value;
            return TargetStrafe.move((LocalPlayer) arguments[0], (net.minecraft.world.entity.MoverType) arguments[2],
                    (Vec3) arguments[1]);
        });
        bind("speed", "jumpPower", value -> {
            Object[] arguments = (Object[]) value;
            return Speed.jumpPower((LivingEntity) arguments[0], ((Number) arguments[1]).floatValue());
        });
        bind("speed", "tickLength", value -> Speed.tickLength(((Number) ((Object[]) value)[1]).floatValue()));
        bind("ghosthand", "useHit", value -> {
            Object[] arguments = (Object[]) value;
            return GhostHand.useHit((net.minecraft.world.phys.HitResult) arguments[1]);
        });
        bind("sprint", "forwardImpulse", value -> {
            Object[] arguments = (Object[]) value;
            return Sprint.forwardImpulse((ClientInput) arguments[0], ((Number) arguments[1]).floatValue());
        });
        bind("sprint", "jumpYaw", value -> {
            Object[] arguments = (Object[]) value;
            return Sprint.jumpYaw((LivingEntity) arguments[0], ((Number) arguments[1]).floatValue());
        });
        bind("safewalk", "ground", value -> {
            Object[] arguments = (Object[]) value;
            return (Boolean) arguments[1] || SafeWalk.protects((Player) arguments[0]);
        });
        bind("ec", "playerName", value -> {
            Object[] arguments = (Object[]) value;
            return PlayerAdapter.resolveName((Player) arguments[0], (String) arguments[1]);
        });
        bind("ec", "playerDisplayName", value -> {
            Object[] arguments = (Object[]) value;
            return PlayerAdapter.resolveDisplayName((Player) arguments[0], (MutableComponent) arguments[1]);
        });
        bind("ec", "health", value -> {
            Object[] arguments = (Object[]) value;
            return PlayerAdapter.resolveHealth((LivingEntity) arguments[0], ((Number) arguments[1]).floatValue());
        });
        bind("ec", "maxHealth", value -> {
            Object[] arguments = (Object[]) value;
            return PlayerAdapter.resolveMaxHealth((LivingEntity) arguments[0], ((Number) arguments[1]).doubleValue());
        });
        bind("keepsprint", "beforeAttack", value -> {
            KeepSprint.beforeAttack((Player) ((Object[]) value)[0]);
            return false;
        });
        bind("keepsprint", "attackSprinting", value -> {
            Object[] arguments = (Object[]) value;
            return KeepSprint.attackSprinting((Player) arguments[0], (Boolean) arguments[1]);
        });
        bind("keepsprint", "attackMotion", value -> {
            Object[] arguments = (Object[]) value;
            return KeepSprint.attackMotion((Player) arguments[0], (Vec3) arguments[1]);
        });
        bind("keepsprint", "afterAttack", value -> {
            KeepSprint.afterAttack((Player) ((Object[]) value)[0]);
            return false;
        });
        FreeLook freeLook = ModuleManager.getInstance().getModule(FreeLook.class);
        bind("freelook", "turn", value -> {
            Object[] arguments = (Object[]) value;
            return freeLook.turnCamera((Entity) arguments[0],
                    ((Number) arguments[1]).doubleValue(), ((Number) arguments[2]).doubleValue());
        });
        bind("freelook", "detached", value -> {
            Object[] arguments = (Object[]) value;
            return freeLook.usesCamera((Camera) arguments[0]) ? true : arguments[1];
        });
        bind("freelook", "mirrored", value -> {
            Object[] arguments = (Object[]) value;
            return freeLook.usesCamera((Camera) arguments[0]) ? freeLook.isFrontView() : arguments[1];
        });
        bind("freelook", "yaw", value -> {
            Object[] arguments = (Object[]) value;
            return freeLook.usesCamera((Camera) arguments[0]) ? freeLook.getCameraYaw() : arguments[1];
        });
        bind("freelook", "pitch", value -> {
            Object[] arguments = (Object[]) value;
            return freeLook.usesCamera((Camera) arguments[0]) ? freeLook.getCameraPitch() : arguments[1];
        });
        bind("clickgui", "makeJump", value -> clearGuiInput((ClientInput) ((Object[]) value)[0]));
        bind("fucker", "continueAttack", value -> Fucker.handleBreaking()
                || PacketMine.suppressHeldAttack((Boolean) ((Object[]) value)[0]));
        bind("fucker", "afterGameModeTick", value -> {
            Minecraft mc = Minecraft.getInstance();
            // Container screens skip continueAttack; the held slot is synchronized here too.
            if (((Object[]) value)[0] != mc.gameMode) return false;
            if (mc.screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>) {
                Fucker.handleBreaking();
            }
            PacketMine.afterGameModeTick();
            return false;
        });
        bind("rotation", "positionBefore", value -> {
            Object[] arguments = (Object[]) value;
            Minecraft mc = Minecraft.getInstance();
            // Packet handlers first enter on Netty, then re-enter on the game thread.
            if (mc.isSameThread() && arguments[0] == mc.getConnection()) {
                Blink.onCorrection();
                Fucker.observePositionBefore((ClientboundPlayerPositionPacket) arguments[1]);
                NoRotateSet.beforeCorrection((Packet<?>) arguments[1]);
            }
            return false;
        });
        bind("rotation", "beforeCorrection", value -> {
            Object[] arguments = (Object[]) value;
            Minecraft mc = Minecraft.getInstance();
            if (mc.isSameThread() && arguments[0] == mc.getConnection()) NoRotateSet.beforeCorrection((Packet<?>) arguments[1]);
            return false;
        });
        bind("rotation", "sentYaw", value -> {
            Object[] arguments = (Object[]) value;
            return NoRotateSet.synchronizeSentAngle((LocalPlayer) arguments[0], ((Number) arguments[1]).floatValue(), true);
        });
        bind("rotation", "sentPitch", value -> {
            Object[] arguments = (Object[]) value;
            return NoRotateSet.synchronizeSentAngle((LocalPlayer) arguments[0], ((Number) arguments[1]).floatValue(), false);
        });
        bind("clickgui", "afterInputEvent", value -> {
            Object[] arguments = (Object[]) value;
            if (arguments[1] == Minecraft.getInstance().player) clearGuiInput((ClientInput) arguments[2]);
            return false;
        });
        bind("clickgui", "movementVector", value -> {
            Object[] arguments = (Object[]) value;
            ClientInput input = (ClientInput) arguments[0];
            if (!ClickGUI.blocksMovementInput(input) && !InvMove.isInputPaused(input)) return arguments[1];
            input.keyPresses = Input.EMPTY;
            return Vec2.ZERO;
        });
        bind(PLAYER, "preTick", RuntimeRotationHooks::preTick);
        bind(PLAYER, "postTick", RuntimeRotationHooks::postTick);
        bind(PLAYER, "preAiStep", value -> aiStep(value, true));
        bind(PLAYER, "postAiStep", value -> aiStep(value, false));
        bind(PLAYER, "postApplyInput", RuntimeRotationHooks::postApplyInput);
        bind(RENDERER, "prePick", RuntimeRotationHooks::prePick);
        bind(RENDERER, "postPick", RuntimeRotationHooks::postPick);
        bind("net.minecraft.client.player.KeyboardInput", "correctMovementInput", RuntimeRotationHooks::correctInput);
        bind("net.minecraft.client.multiplayer.ClientPacketListener", "observeMotion", value -> {
            Velocity.observeMotion((ClientboundSetEntityMotionPacket) value);
            Speed.observeMotion((ClientboundSetEntityMotionPacket) value);
            Velocity.afterIncoming((Packet<?>) value);
            FakeLag.onIncoming((Packet<?>) value);
            return false;
        });
        bind("net.minecraft.client.multiplayer.ClientPacketListener", "observeIncoming", value -> {
            if (value instanceof ClientboundPlayerPositionPacket || value instanceof ClientboundPlayerRotationPacket) {
                NoRotateSet.afterCorrection((Packet<?>) value);
            }
            Velocity.afterIncoming((Packet<?>) value);
            FakeLag.onIncoming((Packet<?>) value);
            return false;
        });
        bind("net.minecraft.client.multiplayer.ClientPacketListener", "beforeWorldChange", value -> {
            Blink.beforeWorldChange();
            FakeLag.beforeWorldChange();
            NoRotateSet.beforeWorldChange();
            return false;
        });
        bind("net.minecraft.client.multiplayer.MultiPlayerGameMode", "observeAttack", value -> {
            CombatTarget.onAttack((Entity) value);
            SuperKnockback.onAttack((Entity) value);
            Criticals.onAttack((Entity) value);
            return false;
        });
        System.getProperties().put("flowing.callback.inventoryInput", (Function<Object, Object>) value -> {
            ClientInput input = (ClientInput) value;
            return finishInput(input, input.getMoveVector());
        });
        System.getProperties().put("flowing.callback.superknockback.sprintState", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            return SuperKnockback.synchronizeSprintCache((LocalPlayer) arguments[0], (Boolean) arguments[1]);
        });
        System.getProperties().put("flowing.callback.sprint.canStart", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            return (Boolean) arguments[1] && (arguments[0] != Minecraft.getInstance().player
                    || !Sprint.shouldPreventSprint());
        });
        System.getProperties().put("flowing.callback.sprint.shouldStop", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            return (Boolean) arguments[1] || arguments[0] == Minecraft.getInstance().player
                    && Sprint.shouldPreventSprint();
        });
        System.getProperties().put("flowing.callback.inventory.contents", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            if (arguments[0] == Minecraft.getInstance().getConnection()) {
                InventoryHelper.observeContainerContent((ClientboundContainerSetContentPacket) arguments[1]);
            }
            return false;
        });
    }

    private static void bind(String type, String method, Function<Object, Object> callback) {
        System.getProperties().put("flowing.callback." + type + "." + method, callback);
    }

    private static boolean clearGuiInput(ClientInput input) {
        if (!ClickGUI.blocksMovementInput(input) && !InvMove.isInputPaused(input)) return false;
        input.keyPresses = Input.EMPTY;
        // The ClientInput field hook also writes ZERO back before movement is consumed.
        input.getMoveVector();
        return true;
    }

    private static Object preTick(Object value) {
        LocalPlayer player = (LocalPlayer) value;
        Rotation rotation = RotationManager.getSentRotation();
        Snapshot saved = rotation != null ? new Snapshot(player, true) : INACTIVE_SNAPSHOT;
        MOTION.get().push(saved);
        if (saved.active) setRotation(player, rotation);
        return false;
    }

    private static Object postTick(Object value) {
        Deque<Snapshot> stack = MOTION.get();
        if (!stack.isEmpty()) {
            Snapshot saved = stack.pop();
            if (saved.active) {
                saved.restore(false);
                // baseTick observed the physics rotation; camera history must
                // instead contain the real view at the beginning of this tick.
                saved.entity.yRotO = saved.yaw;
                saved.entity.xRotO = saved.pitch;
            }
        }
        return false;
    }

    private static Object aiStep(Object value, boolean before) {
        Snapshot saved = MOTION.get().peek();
        if (saved != null && saved.active && RotationManager.getActiveMovementFix() == MovementFix.OFF) {
            if (before) saved.restore(false);
            else {
                Rotation rotation = RotationManager.getSentRotation();
                if (rotation != null) setRotation((Entity) value, rotation);
            }
        }
        return false;
    }

    private static Object postApplyInput(Object value) {
        LocalPlayer player = (LocalPlayer) value;
        Snapshot saved = MOTION.get().peek();
        if (saved != null && saved.active && saved.entity == player
                && RotationManager.getActiveMovementFix() != MovementFix.OFF
                && Minecraft.getInstance().getCameraEntity() == player) {
            // Mirror vanilla hand sway using the camera, without changing the
            // yaw/pitch that jumping, travel and movement packets still need.
            player.xBob = player.xBobO + (saved.pitch - player.xBobO) * 0.5F;
            player.yBob = player.yBobO + (saved.yaw - player.yBobO) * 0.5F;
        }
        return false;
    }

    private static Object correctInput(Object value) {
        ClientInput input = (ClientInput) value;
        Input guiKeys = ClickGUI.movementInput(input);
        if (guiKeys != null) input.keyPresses = guiKeys;
        if (ClickGUI.blocksMovementInput(input)) return finishInput(input, Vec2.ZERO);
        input.keyPresses = Velocity.reduceInput(input, input.keyPresses);
        Snapshot saved = MOTION.get().peek();
        Rotation rotation = RotationManager.getSentRotation();
        LocalPlayer player = Minecraft.getInstance().player;
        float viewYaw = saved != null && saved.active ? saved.yaw : player != null ? player.getYRot() : 0f;
        Input keys = Scaffold.stabilizeInput(input, viewYaw);
        keys = TargetStrafe.correctInput(input, keys, viewYaw);
        input.keyPresses = keys;
        int forward = (keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0);
        int sideways = (keys.left() ? 1 : 0) - (keys.right() ? 1 : 0);
        if (saved == null || !saved.active || rotation == null
                || RotationManager.getActiveMovementFix() != MovementFix.SILENT) {
            return finishInput(input, new Vec2(sideways, forward).normalized());
        }
        float angle = Mth.wrapDegrees(viewYaw - rotation.yaw()) * Mth.DEG_TO_RAD;
        float sin = Mth.sin(angle);
        float cos = Mth.cos(angle);
        int x = Math.round(sideways * cos - forward * sin);
        int z = Math.round(forward * cos + sideways * sin);
        input.keyPresses = new Input(z > 0, z < 0, x > 0, x < 0, keys.jump(), keys.shift(), keys.sprint());
        return finishInput(input, new Vec2(Integer.signum(x), Integer.signum(z)).normalized());
    }

    private static Vec2 finishInput(ClientInput input, Vec2 movement) {
        // A queued close/click still needs its paused tick if ClickGUI has since opened.
        // This only drains existing actions; GUI movement keeps its own physical-key source.
        Vec2 corrected = InvMove.correctInput(input, movement);
        if (ClickGUI.blocksMovementInput(input)) {
            input.keyPresses = Input.EMPTY;
            return Vec2.ZERO;
        }
        if (InvMove.isInputPaused(input)) {
            input.keyPresses = Input.EMPTY;
            return Vec2.ZERO;
        }
        Criticals.correctInput(input);
        Speed.correctInput(input, corrected);
        Velocity.correctInput(input);
        Sprint.correctInput(input, corrected);
        return SuperKnockback.correctInput(input, corrected);
    }

    private static Object prePick(Object value) {
        Entity camera = Minecraft.getInstance().getCameraEntity();
        Rotation rotation = RotationManager.getSentRotation();
        boolean active = rotation != null && camera != null && camera == Minecraft.getInstance().player;
        Snapshot saved = active ? new Snapshot(camera, true) : INACTIVE_SNAPSHOT;
        PICK.get().push(saved);
        if (active) {
            Rotation previous = RotationManager.getPrevAnimationRotation();
            if (previous == null) previous = rotation;
            setRotation(camera, rotation);
            camera.yRotO = previous.yaw();
            camera.xRotO = previous.pitch();
        }
        return false;
    }

    private static Object postPick(Object value) {
        Deque<Snapshot> stack = PICK.get();
        if (!stack.isEmpty()) {
            Snapshot saved = stack.pop();
            if (saved.active) saved.restore(true);
        }
        return false;
    }

    private static void setRotation(Entity entity, Rotation rotation) {
        entity.setYRot(rotation.yaw());
        entity.setXRot(rotation.pitch());
    }

    private static final class Snapshot {
        final Entity entity;
        final boolean active;
        final float yaw, pitch, yawO, pitchO;

        Snapshot(Entity entity, boolean active) {
            this.entity = entity;
            this.active = active;
            yaw = entity != null ? entity.getYRot() : 0;
            pitch = entity != null ? entity.getXRot() : 0;
            yawO = entity != null ? entity.yRotO : 0;
            pitchO = entity != null ? entity.xRotO : 0;
        }

        void restore(boolean previous) {
            entity.setYRot(yaw);
            entity.setXRot(pitch);
            if (previous) {
                entity.yRotO = yawO;
                entity.xRotO = pitchO;
            }
        }
    }
}
