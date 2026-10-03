package com.xybakaqaq.flowing;

import com.xybakaqaq.flowing.utils.system.FileLogger;

import net.neoforged.fml.common.Mod;

import com.xybakaqaq.flowing.events.EventManager;

// The value here should match an entry in the META-INF/neoforge.mods.toml file
@Mod(Flowing.MODID)
public class Flowing {
    // Define mod id in a common place for everything to reference
    public static final String MODID = "flowing";
    public static final FileLogger LOGGER = FileLogger.INSTANCE;

    // The constructor for the mod class is the first code that is run when your mod is loaded.
    public Flowing() {
        EventManager.register();
        LOGGER.info("Flowing loaded");
    }
}
