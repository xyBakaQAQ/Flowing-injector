package com.xybakaqaq.flowing.modules.impl.misc;

import java.util.List;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.StringSetting;
import com.xybakaqaq.flowing.patch.EaseCation.Cosmetics;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;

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
        super("EaseCation", "Control other players' cosmetics and wear loaded costumes locally", Category.MISC);
    }

    @Override
    public void onTick() {
        cosmetics.tick(costume.getValue());
    }

    @Override
    protected void onDisable() {
        clearRuntime();
    }

    public Object renderer(EntityRenderDispatcher dispatcher, Object original, Object subject) {
        return !isEnabled() ? original
                : cosmetics.renderer(dispatcher, original, subject, othersCosmetics.isEnabled(), costume.getValue());
    }

    public void clearRuntime() {
        cosmetics.clear();
    }
}
