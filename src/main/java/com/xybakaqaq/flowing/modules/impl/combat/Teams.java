package com.xybakaqaq.flowing.modules.impl.combat;

import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.scores.Team;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;

/**
 * Teams: marks players as teammates so combat modules (and ESP) leave them
 * alone. Detection can use the scoreboard team and/or the tab list name color.
 */
public class Teams extends Module {
    private final BooleanSetting scoreboard = addSetting(new BooleanSetting("Scoreboard", true));
    private final BooleanSetting tabColor = addSetting(new BooleanSetting("TabColor", true));

    public Teams() {
        super("Teams", "Don't target teammates", Category.COMBAT);
        setEnabled(true); // enabled by default
    }

    /** @return whether the entity is a teammate of the local player. */
    public static boolean isTeammate(Entity entity) {
        Minecraft mc = Minecraft.getInstance();
        if (!(entity instanceof Player) || entity == mc.player) {
            return false;
        }
        Teams module = ModuleManager.getInstance().getModule(Teams.class);
        if (module == null || !module.isEnabled()) {
            return false;
        }
        if (module.scoreboard.isEnabled() && sameTeam(mc, entity)) {
            return true;
        }
        return module.tabColor.isEnabled() && sameTabColor(mc, entity);
    }

    private static boolean sameTeam(Minecraft mc, Entity entity) {
        Team self = mc.player.getTeam();
        Team other = entity.getTeam();
        return self != null && other != null && (self == other || self.isAlliedTo(other));
    }

    private static boolean sameTabColor(Minecraft mc, Entity entity) {
        Integer self = tabNameColor(mc, mc.player.getUUID());
        Integer other = tabNameColor(mc, entity.getUUID());
        return self != null && self.equals(other);
    }

    /** @return the first text color of the player's tab list entry, or null. */
    private static Integer tabNameColor(Minecraft mc, UUID uuid) {
        if (mc.getConnection() == null) {
            return null;
        }
        PlayerInfo info = mc.getConnection().getPlayerInfo(uuid);
        if (info == null || info.getTabListDisplayName() == null) {
            return null;
        }
        return firstColor(info.getTabListDisplayName());
    }

    private static Integer firstColor(Component component) {
        TextColor color = component.getStyle().getColor();
        if (color != null) {
            return color.getValue() & 0x00FFFFFF;
        }
        for (Component sibling : component.getSiblings()) {
            Integer found = firstColor(sibling);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
