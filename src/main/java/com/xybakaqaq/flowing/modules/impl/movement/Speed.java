package com.xybakaqaq.flowing.modules.impl.movement;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.player.Scaffold;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.utils.movement.SpeedAntiCornerBump;
import net.minecraft.client.player.ClientInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;

/** LiquidBounce's LegitHop: request vanilla jumping through the movement input. */
public final class Speed extends Module {
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "Legit", "Legit"));
    private final BooleanSetting avoidEdgeBump = addSetting(new BooleanSetting("AvoidEdgeBump", true));
    private final BooleanSetting duringScaffold = addSetting(new BooleanSetting("DuringScaffold", true));
    private final BooleanSetting whileUsingItem = addSetting(new BooleanSetting("WhileUsingItem", false));
    private final BooleanSetting whileSneaking = addSetting(new BooleanSetting("WhileSneaking", false));
    private final BooleanSetting isFallFlying = addSetting(new BooleanSetting("IsFallFlying", false));
    private final BooleanSetting isInLiquid = addSetting(new BooleanSetting("IsInLiquid", false));

    public Speed() {
        super("Speed", "Vanilla bunny hopping based on LiquidBounce LegitHop", Category.MOVEMENT);
        avoidEdgeBump.inGroup("Legit");
        duringScaffold.inGroup("Not");
        whileUsingItem.inGroup("Not");
        whileSneaking.inGroup("Not");
        isFallFlying.inGroup("Not");
        isInLiquid.inGroup("Not");
    }

    /** Runs after input correction and InvMove pauses, before vanilla processes jumping. */
    public static void correctInput(ClientInput input, Vec2 movement) {
        Speed module = ModuleManager.getInstance().getModule(Speed.class);
        if (module == null || !module.isEnabled() || !module.mode.is("Legit")
                || mc.player == null || mc.level == null || input != mc.player.input
                || !mc.player.isAlive() || mc.player.isSpectator() || mc.player.isPassenger()
                || mc.player.getAbilities().flying || !mc.player.onGround()
                || movement.x * movement.x + movement.y * movement.y < 1.0E-7F) return;

        Input keys = input.keyPresses;
        if (module.duringScaffold.isEnabled() && Scaffold.isActive()
                || module.whileUsingItem.isEnabled() && mc.player.isUsingItem()
                || module.whileSneaking.isEnabled() && (keys.shift() || mc.player.isShiftKeyDown())
                || module.isFallFlying.isEnabled() && mc.player.isFallFlying()
                || module.isInLiquid.isEnabled() && (mc.player.isInWater() || mc.player.isInLava())) return;

        // A manual jump remains a manual jump, even if automatic hopping is delayed.
        if (keys.jump()) return;
        if (module.avoidEdgeBump.isEnabled()
                && SpeedAntiCornerBump.shouldDelayJump(mc.player, movement, keys.shift())) return;

        input.keyPresses = new Input(keys.forward(), keys.backward(), keys.left(), keys.right(),
                true, keys.shift(), keys.sprint());
    }
}
