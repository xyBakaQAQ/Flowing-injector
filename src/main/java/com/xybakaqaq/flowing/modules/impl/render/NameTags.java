package com.xybakaqaq.flowing.modules.impl.render;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.combat.AntiBots;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ColorSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.settings.Setting;
import com.xybakaqaq.flowing.utils.EaseCation.PlayerAdapter;
import com.xybakaqaq.flowing.utils.render.NameTagsRenderer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

/** Independent name tags; rendering and frame data live with the other render helpers. */
public final class NameTags extends Module {
    private final BooleanSetting health = addSetting(new BooleanSetting("Health", true));
    private final BooleanSetting distance = addSetting(new BooleanSetting("Distance", true));
    private final BooleanSetting ping = addSetting(new BooleanSetting("Ping", true));
    private final BooleanSetting gameMode = addSetting(new BooleanSetting("GameMode", true));
    private final BooleanSetting armor = addSetting(new BooleanSetting("Armor", true));
    private final BooleanSetting hands = addSetting(new BooleanSetting("Hands", true));
    private final BooleanSetting itemInfo = addSetting(new BooleanSetting("ItemInfo", true));
    private final BooleanSetting enchantments = addSetting(new BooleanSetting("Enchantments", true));
    private final BooleanSetting autoScale = addSetting(new BooleanSetting("AutoScale", true));
    private final NumberSetting scale = addSetting(new NumberSetting("Scale", 1, 0.5, 2, 0.05));
    private final NumberSetting range = addSetting(new NumberSetting("Range", 64, 8, 128, 1));
    private final NumberSetting radius = addSetting(new NumberSetting("BackgroundRadius", 2, 0, 6, 0.5));
    private final ColorSetting background = addSetting(new ColorSetting("Background", 0x90000000));
    private final ColorSetting textColor = addSetting(new ColorSetting("TextColor", 0xFFFFFFFF));
    private final BooleanSetting teamColor = addSetting(new BooleanSetting("TeamColor", true));
    private final BooleanSetting players = addSetting(new BooleanSetting("Players", true));
    private final BooleanSetting hostiles = addSetting(new BooleanSetting("Hostiles", false));
    private final BooleanSetting animals = addSetting(new BooleanSetting("Animals", false));

    public NameTags() {
        super("NameTags", "Readable names, health and equipment above entities", Category.RENDER);
        for (Setting<?> setting : new Setting<?>[]{health, distance, ping, gameMode}) setting.inGroup("Text");
        for (Setting<?> setting : new Setting<?>[]{armor, hands, itemInfo, enchantments}) setting.inGroup("Equipment");
        for (Setting<?> setting : new Setting<?>[]{autoScale, scale, radius, background, textColor, teamColor}) setting.inGroup("Appearance");
        for (Setting<?> setting : new Setting<?>[]{players, hostiles, animals, range}) setting.inGroup("Targets");
        itemInfo.visibleWhen(() -> armor.isEnabled() || hands.isEnabled());
        enchantments.visibleWhen(() -> armor.isEnabled() || hands.isEnabled());
        scale.visibleWhen(() -> !autoScale.isEnabled());
    }

    public boolean shouldRender(Entity entity) {
        if (!isEnabled() || mc.player == null || mc.level == null || !(entity instanceof LivingEntity living)
                || entity == mc.player || entity == mc.getCameraEntity() || entity.level() != mc.level
                || !living.isAlive() || entity.isRemoved() || AntiBots.isBot(entity)
                || entity.distanceToSqr(mc.player) > range.getValue() * range.getValue()) return false;
        // Visual labels remain useful on teammates and creative players, too.
        if (entity instanceof Player player) return players.isEnabled() && !player.isSpectator();
        if (entity instanceof Enemy) return hostiles.isEnabled();
        return entity instanceof Animal && animals.isEnabled();
    }

    public static boolean replaces(Entity entity) {
        NameTags module = ModuleManager.getInstance().getModule(NameTags.class);
        return module != null && !mc.options.hideGui && module.shouldRender(entity);
    }

    public int nameColor(Entity entity) {
        if (teamColor.isEnabled() && entity instanceof Player player) {
            Integer color = PlayerAdapter.teamColor(player);
            if (color != null) return 0xFF000000 | (color & 0xFFFFFF);
        }
        return textColor.getColor();
    }

    public boolean showHealth() { return health.isEnabled(); }
    public boolean showDistance() { return distance.isEnabled(); }
    public boolean showPing() { return ping.isEnabled(); }
    public boolean showGameMode() { return gameMode.isEnabled(); }
    public boolean showArmor() { return armor.isEnabled(); }
    public boolean showHands() { return hands.isEnabled(); }
    public boolean showItemInfo() { return itemInfo.isEnabled(); }
    public boolean showEnchantments() { return enchantments.isEnabled(); }
    public float scale(double cameraDistance) {
        if (!autoScale.isEnabled()) return scale.getValue().floatValue();
        // A gentle distance falloff keeps nearby labels legible without letting distant tags fill the screen.
        return (float) Math.clamp(Math.sqrt(16 / Math.max(1, cameraDistance)), 0.65, 1.35);
    }
    public float radius() { return radius.getValue().floatValue(); }
    public int backgroundColor() { return background.getColor(); }

    @Override
    protected void onDisable() { NameTagsRenderer.clear(); }
}
