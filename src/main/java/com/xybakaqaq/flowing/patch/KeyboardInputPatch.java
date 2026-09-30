package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;
import net.minecraft.client.player.ClientInput;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import java.util.function.Function;

/** Discrete WASD remapping based on LiquidBounce's MixinKeyboardInput.transformDirection. */
@Patch("net.minecraft.client.player.KeyboardInput")
public class KeyboardInputPatch extends ClientInput {
    public static boolean flowing$inputActive;
    public static float flowing$inputCameraYaw;
    public static float flowing$inputYaw;

    /** Woven into KeyboardInput, so only vanilla types are linked at runtime. */
    public boolean correctMovementInput() {
        if (flowing$inputActive) {
            // Explicit superclass access keeps vanilla fields out of synthetic-name remapping.
            Input original = super.keyPresses;
            int forward = (original.forward() ? 1 : 0) - (original.backward() ? 1 : 0);
            int sideways = (original.left() ? 1 : 0) - (original.right() ? 1 : 0);
            float angle = Mth.wrapDegrees(flowing$inputCameraYaw - flowing$inputYaw) * Mth.DEG_TO_RAD;
            float sin = Mth.sin(angle);
            float cos = Mth.cos(angle);
            int correctedSideways = Math.round(sideways * cos - forward * sin);
            int correctedForward = Math.round(forward * cos + sideways * sin);
            super.keyPresses = new Input(correctedForward > 0, correctedForward < 0,
                    correctedSideways > 0, correctedSideways < 0,
                    original.jump(), original.shift(), original.sprint());
            super.moveVector = new Vec2(Integer.signum(correctedSideways), Integer.signum(correctedForward)).normalized();
        }
        Object handler = System.getProperties().get("flowing.callback.inventoryInput");
        if (handler instanceof Function<?, ?>) {
            @SuppressWarnings("unchecked")
            Function<Object, Object> callback = (Function<Object, Object>) handler;
            super.moveVector = (Vec2) callback.apply(this);
        }
        return false;
    }

    @Inject(method = "tick", desc = "()V", at = Inject.At.RETURN,
            callback = ".correctMovementInput()Z", returnValue = "")
    public static void correctMovementInputHook() {
    }
}
