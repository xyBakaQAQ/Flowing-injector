package com.xybakaqaq.flowing.patch;

import com.xybakaqaq.flowing.asm.annotation.Inject;
import com.xybakaqaq.flowing.asm.annotation.Patch;

/** KeepSprint only replaces local prediction; the game mode sends the attack and resets cooldown. */
@Patch("net.minecraft.world.entity.player.Player")
public class PlayerPatch {
    @Inject(method = "attack", desc = "(Lnet/minecraft/world/entity/Entity;)V",
            callback = "prop-this:flowing.callback.killaura.attack", returnValue = "")
    public static void attackHook() {}
}
