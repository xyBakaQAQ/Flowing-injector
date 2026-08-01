package com.xybakaqaq.flowing.modules.impl.movement;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;

public class Sprint extends Module {

    public Sprint() {
        super("Sprint", "Automatically sprints while moving forward", Category.MOVEMENT);
        setEnabled(true); // enabled by default
    }

    @Override
    public void onTick() {
        if (mc.player != null && mc.player.input.hasForwardImpulse()) {
            mc.player.setSprinting(true);
        }
    }
}
