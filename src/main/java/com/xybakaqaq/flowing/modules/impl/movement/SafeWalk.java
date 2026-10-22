package com.xybakaqaq.flowing.modules.impl.movement;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.player.Scaffold;
import net.minecraft.world.entity.player.Player;

/** Uses vanilla's edge clipping while retaining normal movement input and standing pose. */
public final class SafeWalk extends Module {
    public SafeWalk() {
        super("SafeWalk", "Prevent walking off block edges", Category.MOVEMENT);
    }

    public static boolean protects(Player player) {
        if (player == null || player != mc.player || mc.level == null || player.level() != mc.level
                || player.isSpectator() || player.getAbilities().flying) return false;
        SafeWalk module = ModuleManager.getInstance().getModule(SafeWalk.class);
        return module != null && module.isEnabled() || Scaffold.protectsEdges(player);
    }
}
