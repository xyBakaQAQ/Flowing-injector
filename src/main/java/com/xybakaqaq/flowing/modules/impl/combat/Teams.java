package com.xybakaqaq.flowing.modules.impl.combat;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.scores.Team;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.utils.EaseCation.PlayerAdapter;

/**
 * Teams: marks players as teammates so combat modules (and ESP) leave them
 * alone. Detection can use scoreboard teams, tab list colors or dyed armor.
 */
public class Teams extends Module {
    private static final int MAX_TAB_COLORS = 256;
    private final BooleanSetting scoreboard = addSetting(new BooleanSetting("Scoreboard", true));
    private final BooleanSetting tabColor = addSetting(new BooleanSetting("TabColor", true));
    private final BooleanSetting armorColor = addSetting(new BooleanSetting("ArmorColor", true));
    private final BooleanSetting helmet = addSetting(new BooleanSetting("Helmet", true));
    private final BooleanSetting chestplate = addSetting(new BooleanSetting("Chestplate", false));
    private final BooleanSetting leggings = addSetting(new BooleanSetting("Leggings", false));
    private final BooleanSetting boots = addSetting(new BooleanSetting("Boots", false));

    private final Map<UUID, TabColor> tabColors = new LinkedHashMap<>(32, 0.75F, true);
    private LocalPlayer colorOwner;
    private ClientLevel colorLevel;
    private ClientPacketListener colorConnection;
    private int colorTick = Integer.MIN_VALUE;

    public Teams() {
        super("Teams", "Don't target teammates", Category.COMBAT);
        for (BooleanSetting setting : new BooleanSetting[]{helmet, chestplate, leggings, boots}) {
            setting.inGroup("ArmorColor");
            setting.visibleWhen(armorColor::isEnabled);
        }
        setEnabled(true); // enabled by default
    }

    @Override
    public void onTick() { synchronizeTabColors(mc); }

    @Override
    protected void onDisable() {
        tabColors.clear();
        colorOwner = null;
        colorLevel = null;
        colorConnection = null;
        colorTick = Integer.MIN_VALUE;
    }

    private void synchronizeTabColors(Minecraft mc) {
        int tick = mc.player == null ? Integer.MIN_VALUE : mc.player.tickCount;
        if (colorOwner == mc.player && colorLevel == mc.level
                && colorConnection == mc.getConnection() && colorTick == tick) return;
        tabColors.clear();
        colorOwner = mc.player;
        colorLevel = mc.level;
        colorConnection = mc.getConnection();
        colorTick = tick;
    }

    /** @return whether the entity is a teammate of the local player. */
    public static boolean isTeammate(Entity entity) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || !(entity instanceof Player player) || entity == mc.player) {
            return false;
        }
        Teams module = ModuleManager.getInstance().getModule(Teams.class);
        if (module == null || !module.isEnabled()) {
            return false;
        }
        if (module.scoreboard.isEnabled() && sameTeam(mc, entity)) {
            return true;
        }
        if (module.tabColor.isEnabled() && module.sameTabColor(mc, entity)) {
            return true;
        }
        return module.armorColor.isEnabled() && module.sameArmorColor(mc.player, player);
    }

    /** Like LiquidBounce, any enabled slot with matching explicit dye colors counts. */
    private boolean sameArmorColor(Player self, Player other) {
        return (helmet.isEnabled() && sameArmorColor(self, other, EquipmentSlot.HEAD))
                || (chestplate.isEnabled() && sameArmorColor(self, other, EquipmentSlot.CHEST))
                || (leggings.isEnabled() && sameArmorColor(self, other, EquipmentSlot.LEGS))
                || (boots.isEnabled() && sameArmorColor(self, other, EquipmentSlot.FEET));
    }

    private static boolean sameArmorColor(Player self, Player other, EquipmentSlot slot) {
        ItemStack ownStack = self.getItemBySlot(slot);
        ItemStack otherStack = other.getItemBySlot(slot);
        if (ownStack.isEmpty() || otherStack.isEmpty()) {
            return false;
        }
        DyedItemColor ownColor = ownStack.get(DataComponents.DYED_COLOR);
        DyedItemColor otherColor = otherStack.get(DataComponents.DYED_COLOR);
        // Missing colors must not match: ordinary armor is not a team identifier.
        return ownColor != null && otherColor != null
                && (ownColor.rgb() & 0x00FFFFFF) == (otherColor.rgb() & 0x00FFFFFF);
    }

    private static boolean sameTeam(Minecraft mc, Entity entity) {
        Team self = null;
        if (mc.player != null) {
            self = PlayerAdapter.scoreboardTeam(mc.player);
        }
        Team other = entity instanceof Player player ? PlayerAdapter.scoreboardTeam(player) : entity.getTeam();
        return self != null && other != null && (self == other || self.isAlliedTo(other));
    }

    private boolean sameTabColor(Minecraft mc, Entity entity) {
        if (PlayerAdapter.isActive() && entity instanceof Player player) {
            Integer self = PlayerAdapter.teamColor(mc.player);
            Integer other = PlayerAdapter.teamColor(player);
            return self != null && self.equals(other);
        }
        Integer self = null;
        if (mc.player != null) {
            self = tabNameColor(mc, mc.player.getUUID());
        }
        Integer other = tabNameColor(mc, entity.getUUID());
        return self != null && self.equals(other);
    }

    /** @return the first text color of the player's tab list entry, or null. */
    private Integer tabNameColor(Minecraft mc, UUID uuid) {
        synchronizeTabColors(mc);
        if (mc.getConnection() == null) {
            return null;
        }
        PlayerInfo info = mc.getConnection().getPlayerInfo(uuid);
        if (info == null) {
            tabColors.remove(uuid);
            return null;
        }
        Component component = info.getTabListDisplayName();
        TabColor cached = tabColors.get(uuid);
        if (cached != null && cached.info() == info && cached.component() == component) return cached.color();
        Integer color = component == null ? null : firstColor(component);
        tabColors.put(uuid, new TabColor(info, component, color));
        if (tabColors.size() > MAX_TAB_COLORS) tabColors.remove(tabColors.keySet().iterator().next());
        return color;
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

    private record TabColor(PlayerInfo info, Component component, Integer color) {}
}
