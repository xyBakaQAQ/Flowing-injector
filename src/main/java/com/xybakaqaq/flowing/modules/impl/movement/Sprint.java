package com.xybakaqaq.flowing.modules.impl.movement;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import net.minecraft.client.player.ClientInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;

public class Sprint extends Module {

    public Sprint() {
        super("Sprint", "Automatically sprints while moving forward", Category.MOVEMENT);
        setEnabled(true); // enabled by default
    }

    /** Request sprint through this tick's corrected input; vanilla decides whether it can start or continue. */
    public static void correctInput(ClientInput input, Vec2 movement) {
        Sprint module = ModuleManager.getInstance().getModule(Sprint.class);
        if (module == null || !module.isEnabled() || mc.player == null || input != mc.player.input) return;
        Input keys = input.keyPresses;
        boolean sprint = movement.y > 1.0E-5F && !InvMove.shouldDisableSprint();
        if (keys.sprint() != sprint) {
            input.keyPresses = new Input(keys.forward(), keys.backward(), keys.left(), keys.right(),
                    keys.jump(), keys.shift(), sprint);
        }
    }
}
