package com.xybakaqaq.flowing.modules.impl.render;

import net.minecraft.client.renderer.entity.state.PlayerRenderState;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;

/** Hides the local player's armor models without changing the equipped items. */
public final class HideArmor extends Module {
    private final BooleanSetting helmet = addSetting(new BooleanSetting("Helmet", true));
    private final BooleanSetting chestplate = addSetting(new BooleanSetting("Chestplate", true));
    private final BooleanSetting leggings = addSetting(new BooleanSetting("Leggings", true));
    private final BooleanSetting boots = addSetting(new BooleanSetting("Boots", true));

    public HideArmor() {
        super("HideArmor", "Hide your armor while keeping your skin and elytra visible", Category.RENDER);
    }

    /** The renderer extracts fresh equipment copies for each player render. */
    public void apply(PlayerRenderState state) {
        if (!isEnabled() || mc.player == null || state.id != mc.player.getId()) return;
        if (helmet.isEnabled()) {
            state.headEquipment = ItemStack.EMPTY;
            // Skulls and other worn head items use CustomHeadLayer instead of the armor layer.
            state.headItem.clear();
            state.wornHeadType = null;
            state.wornHeadProfile = null;
            state.wornHeadAnimationPos = 0.0f;
        }
        if (leggings.isEnabled()) state.legsEquipment = ItemStack.EMPTY;
        if (boots.isEnabled()) state.feetEquipment = ItemStack.EMPTY;
        // WingsLayer shares the chest snapshot with HumanoidArmorLayer.
        if (chestplate.isEnabled() && !state.chestEquipment.has(DataComponents.GLIDER)) {
            state.chestEquipment = ItemStack.EMPTY;
        }
    }
}
