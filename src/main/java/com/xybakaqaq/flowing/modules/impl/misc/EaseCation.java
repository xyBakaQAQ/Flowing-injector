package com.xybakaqaq.flowing.modules.impl.misc;

import java.util.List;
import java.util.UUID;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.StringSetting;
import com.xybakaqaq.flowing.patch.EaseCation.Cosmetics;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.resources.PlayerSkin;

/** Client-only cosmetic controls for EC's already loaded ViaBedrock resources. */
public final class EaseCation extends Module {
    private final Cosmetics cosmetics = new Cosmetics();
    private final BooleanSetting othersCosmetics = addSetting(new BooleanSetting("OthersCosmetics", true));
    private final StringSetting search = addSetting(new StringSetting("Search", "", 96));
    private final ModeSetting costume = addSetting(new ModeSetting("Costume", "Off", "Off") {
        @Override
        public List<String> getModes() {
            return cosmetics.choices(search.getValue(), getValue());
        }

        @Override
        public String getDisplayName(String value) {
            return cosmetics.displayName(value);
        }

        @Override
        public boolean isValid(String value) {
            return Cosmetics.isValidChoice(value);
        }
    });

    public EaseCation() {
        super("EaseCation", "Hide other players' cosmetics and wear loaded costumes locally", Category.MISC);
    }

    @Override
    public void onTick() {
        cosmetics.tick(costume.getValue());
    }

    @Override
    protected void onDisable() {
        clearRuntime();
    }

    public Object renderer(EntityRenderDispatcher dispatcher, Object original, Object subject, boolean nicknameSkin) {
        return !isEnabled() && !nicknameSkin ? original
                : cosmetics.renderer(dispatcher, original, subject, hidesOthers(),
                        isEnabled() ? costume.getValue() : "Off", nicknameSkin);
    }

    public PlayerSkin baseSkin(PlayerInfo info, PlayerSkin original) {
        if (hidesOthers()) cosmetics.rememberSkin(info.getProfile().getId(), original);
        return original;
    }

    public PlayerSkin skin(UUID uuid, PlayerSkin original) {
        return hidesOthers() ? cosmetics.skin(uuid, original) : original;
    }

    private boolean hidesOthers() {
        return isEnabled() && othersCosmetics.isEnabled();
    }

    public void clearRuntime() {
        cosmetics.clear();
    }
}
