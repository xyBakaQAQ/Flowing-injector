package com.xybakaqaq.flowing.modules.impl.movement;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.combat.SuperKnockback;
import com.xybakaqaq.flowing.modules.impl.player.Scaffold;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import net.minecraft.client.player.ClientInput;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;

public class Sprint extends Module {
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Legit", "Legit", "Omnidirectional"));

    public Sprint() {
        super("Sprint", "Automatically sprints forward or in every direction", Category.MOVEMENT);
        setEnabled(true); // enabled by default
    }

    /** Shared by vanilla sprint eligibility and modules that would restore sprint after an attack. */
    public static boolean shouldPreventSprint() {
        return Scaffold.shouldDisableSprint() || InvMove.shouldDisableSprint() || SuperKnockback.shouldPreventSprint();
    }

    private static boolean shouldSprintOmnidirectional() {
        Sprint module = ModuleManager.getInstance().getModule(Sprint.class);
        return module != null && module.isEnabled() && module.mode.is("Omnidirectional") && !shouldPreventSprint();
    }

    /** Widen only vanilla's forward-input check; its other sprint conditions still apply. */
    public static float forwardImpulse(ClientInput input, float original) {
        if (mc.player == null || input != mc.player.input || !shouldSprintOmnidirectional()) return original;
        Vec2 movement = input.getMoveVector();
        return Math.max(Math.abs(movement.x), Math.abs(movement.y));
    }

    /** Direct the sprint-jump impulse along movement without changing the player's rotation. */
    public static float jumpYaw(LivingEntity entity, float original) {
        if (mc.player == null || entity != mc.player || !shouldSprintOmnidirectional()) return original;
        Vec2 movement = mc.player.input.getMoveVector();
        if (!isMoving(movement)) return original;
        return original + (float) Math.toDegrees(Math.atan2(-movement.x, movement.y));
    }

    private static boolean isMoving(Vec2 movement) {
        return Math.abs(movement.x) > 1.0E-5F || Math.abs(movement.y) > 1.0E-5F;
    }

    /** Apply restrictions even when automatic Sprint is disabled, so manual input obeys them too. */
    public static void correctInput(ClientInput input, Vec2 movement) {
        Sprint module = ModuleManager.getInstance().getModule(Sprint.class);
        if (mc.player == null || input != mc.player.input) return;
        boolean prevent = shouldPreventSprint();
        if (!prevent && (module == null || !module.isEnabled())) return;
        Input keys = input.keyPresses;
        boolean sprint = !prevent && (module.mode.is("Omnidirectional") ? isMoving(movement) : movement.y > 1.0E-5F);
        if (prevent) mc.player.setSprinting(false);
        if (keys.sprint() != sprint) {
            input.keyPresses = new Input(keys.forward(), keys.backward(), keys.left(), keys.right(),
                    keys.jump(), keys.shift(), sprint);
        }
    }
}
