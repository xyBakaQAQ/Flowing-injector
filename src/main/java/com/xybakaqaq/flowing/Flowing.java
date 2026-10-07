package com.xybakaqaq.flowing;

import com.xybakaqaq.flowing.utils.system.FileLogger;

/** Shared client identity and logging for the injected runtime. */
public final class Flowing {
    public static final String MODID = "flowing";
    public static final FileLogger LOGGER = FileLogger.INSTANCE;

    private Flowing() {}
}
