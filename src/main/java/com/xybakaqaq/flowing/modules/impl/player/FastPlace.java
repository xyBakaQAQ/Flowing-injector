package com.xybakaqaq.flowing.modules.impl.player;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.BlockItem;

/** Shortens vanilla's repeat-use timer without issuing additional interactions. */
public final class FastPlace extends Module {
    private final NumberSetting delay = addSetting(new NumberSetting("Delay", 0, 0, 4, 1));
    private final BooleanSetting blocksOnly = addSetting(new BooleanSetting("BlocksOnly", true));

    public FastPlace() {
        super("FastPlace", "Reduces the delay between right-click placements", Category.PLAYER);
    }

    public static int placementDelay(int configured) {
        FastPlace module = ModuleManager.getInstance().getModule(FastPlace.class);
        return module != null && module.isEnabled() ? Math.min(configured, module.delay.getValue().intValue()) : configured;
    }

    public static int placementBudget() {
        FastPlace module = ModuleManager.getInstance().getModule(FastPlace.class);
        return module != null && module.isEnabled() && module.delay.getValue() == 0 ? 3 : 1;
    }

    /** Wrap the timer reads immediately before vanilla's once-per-tick decrement. */
    public static int useDelay(Minecraft client, int original) {
        FastPlace module = ModuleManager.getInstance().getModule(FastPlace.class);
        if (client != mc || module == null || !module.isEnabled() || original <= 0
                || mc.player == null || mc.level == null || mc.gameMode == null
                || mc.screen != null || mc.getOverlay() != null || mc.isPaused()
                || !mc.isWindowActive() || !mc.player.isAlive() || mc.player.isSpectator()) return original;
        if (module.blocksOnly.isEnabled()
                && !(mc.player.getMainHandItem().getItem() instanceof BlockItem)
                && !(mc.player.getOffhandItem().getItem() instanceof BlockItem)) return original;

        // Zero must still enter vanilla's decrement branch so it writes zero back to the timer.
        return Math.min(original, Math.max(1, module.delay.getValue().intValue()));
    }
}
