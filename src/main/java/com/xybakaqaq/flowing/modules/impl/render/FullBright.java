package com.xybakaqaq.flowing.modules.impl.render;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;

/**
 * Forces a fully bright lightmap. The ASM patch (LightTexturePatch) replaces
 * the gamma read in {@code LightTexture.updateLightTexture()} with 15.0;
 * toggling this module applies/reverts the patch automatically.
 */
public class FullBright extends Module {

    public FullBright() {
        super("FullBright", "Forces a fully bright lightmap", Category.RENDER);
        setEnabled(true); // enabled by default
    }

    @Override
    public String getPatchClass() {
        return "com.xybakaqaq.flowing.patch.LightTexturePatch";
    }
}
