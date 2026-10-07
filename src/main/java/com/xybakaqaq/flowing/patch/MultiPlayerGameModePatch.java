package com.xybakaqaq.flowing.patch;

import java.util.function.Function;
import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;
import net.minecraft.world.entity.Entity;

/** Observe attacks before their interaction packet and cooldown reset, through a JDK callback. */
@Patch("net.minecraft.client.multiplayer.MultiPlayerGameMode")
public class MultiPlayerGameModePatch {
    public boolean observeAttack(Entity target) {
        Object handler = System.getProperties().get(
                "flowing.callback.net.minecraft.client.multiplayer.MultiPlayerGameMode.observeAttack");
        if (handler instanceof Function<?, ?>) {
            @SuppressWarnings("unchecked")
            Function<Object, Object> callback = (Function<Object, Object>) handler;
            callback.apply(target);
        }
        return false;
    }

    @Inject(method = "attack",
            desc = "(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;)V",
            callback = ".observeAttack(Lnet/minecraft/world/entity/Entity;)Z",
            callbackArg = 1, returnValue = "")
    public static void attackHook() {}

    @Inject(method = "ensureHasSentCarriedItem", desc = "()V",
            invoke = "net/minecraft/world/entity/player/Inventory.getSelectedSlot()I",
            callback = "prop-value:flowing.callback.hotbar.carriedSlot", returnValue = "")
    public static void carriedSlotHook() {}

    @Inject(method = "continueDestroyBlock",
            desc = "(Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;)Z",
            callback = "prop-observe:flowing.callback.hotbar.mine", returnValue = "")
    public static void miningHook() {}
}
