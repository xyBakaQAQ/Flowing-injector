package com.xybakaqaq.flowing.modules.impl.combat;

import java.util.concurrent.ThreadLocalRandom;
import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.JumpResetState;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.world.entity.player.Input;

/** Reduces knockback by requesting a vanilla sprint jump on the damage input tick. */
public final class Velocity extends Module {
    private final ModeSetting mode = addSetting(new ModeSetting("Mode", "JumpReset", "JumpReset"));
    private final NumberSetting chance = addSetting(new NumberSetting("Chance", 100, 0, 100, 1));
    private final BooleanSetting byHits = addSetting(new BooleanSetting("JumpByReceivedHits", false));
    private final NumberSetting minHits = addSetting(new NumberSetting("MinHitsUntilJump", 2, 0, 10, 1));
    private final NumberSetting maxHits = addSetting(new NumberSetting("MaxHitsUntilJump", 2, 0, 10, 1));
    private final BooleanSetting byDelay = addSetting(new BooleanSetting("JumpByDelay", true));
    private final NumberSetting minTicks = addSetting(new NumberSetting("MinUntilJump", 2, 0, 20, 1));
    private final NumberSetting maxTicks = addSetting(new NumberSetting("MaxUntilJump", 2, 0, 20, 1));
    private final JumpResetState state = new JumpResetState();
    private LocalPlayer session;
    private int hitsUntilJump, ticksUntilJump;
    private int lastInputTick = Integer.MIN_VALUE;

    public Velocity() {
        super("Velocity", "Reduces knockback using sprint jump resets", Category.COMBAT);
        for (var setting : getSettings()) {
            if (setting != mode) setting.inGroup("JumpReset");
        }
        minHits.visibleWhen(byHits::isEnabled);
        maxHits.visibleWhen(byHits::isEnabled);
        minTicks.visibleWhen(() -> byDelay.isEnabled() && !byHits.isEnabled());
        maxTicks.visibleWhen(() -> byDelay.isEnabled() && !byHits.isEnabled());
    }

    @Override
    public String getPatchClass() {
        return "com.xybakaqaq.flowing.patch.ClientPacketListenerPatch";
    }

    @Override
    protected void onEnable() { reset(); }

    @Override
    protected void onDisable() { reset(); }

    private void reset() {
        session = mc.player;
        state.reset();
        lastInputTick = Integer.MIN_VALUE;
        randomizeCooldown();
    }

    private void randomizeCooldown() {
        hitsUntilJump = sample(minHits, maxHits);
        ticksUntilJump = sample(minTicks, maxTicks);
    }

    private static int sample(NumberSetting min, NumberSetting max) {
        int a = min.getValue().intValue(), b = max.getValue().intValue();
        return ThreadLocalRandom.current().nextInt(Math.min(a, b), Math.max(a, b) + 1);
    }

    /** Called after vanilla handles the motion packet, on the client thread. */
    public static void observeMotion(ClientboundSetEntityMotionPacket packet) {
        Velocity module = ModuleManager.getInstance().getModule(Velocity.class);
        if (module == null || !module.isEnabled() || mc.player == null || packet.getId() != mc.player.getId()) return;
        if (module.session != mc.player) module.reset();
        module.state.observeMotion(packet.getXa(), packet.getYa(), packet.getZa());
    }

    /** Runs after KeyboardInput.tick, before vanilla processes jumping. No key bindings are held. */
    public static void correctInput(ClientInput input) {
        Velocity module = ModuleManager.getInstance().getModule(Velocity.class);
        if (module == null || !module.isEnabled() || !module.mode.is("JumpReset")) return;
        if (module.session != mc.player) module.reset();
        if (mc.player == null || mc.level == null || input != mc.player.input) return;
        if (mc.screen != null || !mc.player.isAlive() || mc.player.isSpectator() || mc.player.isPassenger()
                || mc.player.getAbilities().flying || mc.player.isInWater() || mc.player.isInLava()
                || mc.player.isFallFlying()) {
            module.state.reset();
            return;
        }
        if (module.lastInputTick == mc.player.tickCount) return;
        module.lastInputTick = mc.player.tickCount;
        boolean jump = module.state.update(mc.player.hurtTime, mc.player.onGround(), mc.player.isSprinting(),
                module.byHits.isEnabled(), module.hitsUntilJump, module.byDelay.isEnabled(), module.ticksUntilJump,
                ThreadLocalRandom.current().nextDouble(100) < module.chance.getValue());
        if (jump) {
            Input keys = input.keyPresses;
            input.keyPresses = new Input(keys.forward(), keys.backward(), keys.left(), keys.right(),
                    true, keys.shift(), keys.sprint());
            module.randomizeCooldown();
        }
    }
}
