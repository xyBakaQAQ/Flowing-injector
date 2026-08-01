package com.xybakaqaq.flowing;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.neoforged.fml.common.Mod;

import com.xybakaqaq.flowing.events.EventManager;

// The value here should match an entry in the META-INF/neoforge.mods.toml file
@Mod(Flowing.MODID)
public class Flowing {
    // Define mod id in a common place for everything to reference
    public static final String MODID = "flowing";
    // Directly reference a slf4j logger
    public static final Logger LOGGER = LogUtils.getLogger();

    // The constructor for the mod class is the first code that is run when your mod is loaded.
    public Flowing() {
        EventManager.register();
        LOGGER.info("Flowing loaded");
    }
}
