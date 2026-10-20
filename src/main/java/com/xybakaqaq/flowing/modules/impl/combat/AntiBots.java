package com.xybakaqaq.flowing.modules.impl.combat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.utils.EaseCation.PlayerAdapter;

/**
 * Filters out fake player entities (bots) so combat modules ignore them.
 * Tab mode: only entities present in the player tab list count as real.
 */
public class AntiBots extends Module {
    private final BooleanSetting tab = addSetting(new BooleanSetting("Tab", true));

    public AntiBots() {
        super("AntiBots", "Ignores fake player entities (bots)", Category.COMBAT);
        setEnabled(true); // enabled by default
    }

    public boolean tab() {
        return tab.isEnabled();
    }

    /** @return whether the entity is a bot and should be ignored by combat modules. */
    public static boolean isBot(Entity entity) {
        // Only players can be bots; mobs are always real targets
        if (!(entity instanceof Player player)) {
            return false;
        }
        Minecraft mc = Minecraft.getInstance();
        if (entity == mc.player) {
            return false;
        }
        AntiBots module = ModuleManager.getInstance().getModule(AntiBots.class);
        if (module == null || !module.isEnabled()) {
            return false;
        }
        if (module.tab()) {
            if (mc.getConnection() == null) {
                return false;
            }
            PlayerInfo info = mc.getConnection().getPlayerInfo(entity.getUUID());
            return PlayerAdapter.isBot(player, info == null);
        }
        return false;
    }
}
