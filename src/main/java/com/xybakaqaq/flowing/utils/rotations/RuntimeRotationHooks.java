package com.xybakaqaq.flowing.utils.rotations;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.Function;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.modules.impl.movement.Speed;
import com.xybakaqaq.flowing.modules.impl.movement.Sprint;
import com.xybakaqaq.flowing.modules.impl.combat.Velocity;
import com.xybakaqaq.flowing.modules.impl.combat.Criticals;
import com.xybakaqaq.flowing.modules.impl.combat.FakeLag;
import com.xybakaqaq.flowing.modules.impl.combat.SuperKnockback;
import com.xybakaqaq.flowing.modules.impl.combat.KillAura;
import com.xybakaqaq.flowing.modules.impl.player.InventoryHelper;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.Packet;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec2;

/** Client callbacks for schema-preserving hot patches; vanilla only sees JDK Function. */
public final class RuntimeRotationHooks {
    private static final String PLAYER = "net.minecraft.client.player.LocalPlayer";
    private static final String RENDERER = "net.minecraft.client.renderer.GameRenderer";
    private static final ThreadLocal<Deque<Snapshot>> MOTION = ThreadLocal.withInitial(ArrayDeque::new);
    private static final ThreadLocal<Deque<Snapshot>> PICK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final Snapshot INACTIVE_SNAPSHOT = new Snapshot(null, false);

    private RuntimeRotationHooks() {}

    public static void install() {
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
            Velocity.afterIncoming((Packet<?>) value);
            FakeLag.onIncoming((Packet<?>) value);
            return false;
        });
        bind("net.minecraft.client.multiplayer.ClientPacketListener", "observeIncoming", value -> {
            Velocity.afterIncoming((Packet<?>) value);
            FakeLag.onIncoming((Packet<?>) value);
            return false;
        });
        bind("net.minecraft.client.multiplayer.ClientPacketListener", "beforeWorldChange", value -> {
            FakeLag.beforeWorldChange();
            return false;
        });
        bind("net.minecraft.client.multiplayer.MultiPlayerGameMode", "observeAttack", value -> {
            SuperKnockback.onAttack((Entity) value);
            Criticals.onAttack((Entity) value);
            return false;
        });
        System.getProperties().put("flowing.callback.killaura.attack", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            return KillAura.skipLocalAttack((Player) arguments[0], (Entity) arguments[1]);
        });
        System.getProperties().put("flowing.callback.inventoryInput", (Function<Object, Object>) value -> {
            ClientInput input = (ClientInput) value;
            return finishInput(input, input.getMoveVector());
        });
        System.getProperties().put("flowing.callback.superknockback.sprintState", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            return SuperKnockback.synchronizeSprintCache((LocalPlayer) arguments[0], (Boolean) arguments[1]);
        });
        System.getProperties().put("flowing.callback.superknockback.canStart", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            return (Boolean) arguments[1] && (arguments[0] != Minecraft.getInstance().player
                    || !SuperKnockback.shouldPreventSprint());
        });
        System.getProperties().put("flowing.callback.superknockback.shouldStop", (Function<Object, Object>) value -> {
            Object[] arguments = (Object[]) value;
            return (Boolean) arguments[1] || arguments[0] == Minecraft.getInstance().player
                    && SuperKnockback.shouldPreventSprint();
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
        Snapshot saved = MOTION.get().peek();
        Rotation rotation = RotationManager.getSentRotation();
        if (saved == null || !saved.active || rotation == null
                || RotationManager.getActiveMovementFix() != MovementFix.SILENT) {
            return finishInput(input, input.getMoveVector());
        }
        Input keys = input.keyPresses;
        int forward = (keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0);
        int sideways = (keys.left() ? 1 : 0) - (keys.right() ? 1 : 0);
        float angle = Mth.wrapDegrees(saved.yaw - rotation.yaw()) * Mth.DEG_TO_RAD;
        float sin = Mth.sin(angle);
        float cos = Mth.cos(angle);
        int x = Math.round(sideways * cos - forward * sin);
        int z = Math.round(forward * cos + sideways * sin);
        input.keyPresses = new Input(z > 0, z < 0, x > 0, x < 0, keys.jump(), keys.shift(), keys.sprint());
        return finishInput(input, new Vec2(Integer.signum(x), Integer.signum(z)).normalized());
    }

    private static Vec2 finishInput(ClientInput input, Vec2 movement) {
        Vec2 corrected = InvMove.correctInput(input, movement);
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
