package com.xybakaqaq.flowing.modules.impl.player;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.utils.inventory.InventoryUtils;
import com.xybakaqaq.flowing.utils.inventory.SilentHotbar;
import com.xybakaqaq.flowing.utils.render.RenderUtils;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** Click once to mine one block; progress is still governed by its hardness and the held tool. */
public final class PacketMine extends Module {
    private final BooleanSetting autoTool = addSetting(new BooleanSetting("AutoTool", true));
    private final BooleanSetting render = addSetting(new BooleanSetting("Render", true));
    private final PacketMining mining = new PacketMining();
    private LocalPlayer player;
    private ClientLevel level;
    private ClientPacketListener listener;
    private BlockHitResult target;
    private BlockState block;
    private long ticks;

    public PacketMine() {
        super("PacketMine", "Left-click a block to mine it without holding the attack key", Category.PLAYER);
    }

    @Override
    public boolean runsBeforeTick() { return true; }

    @Override
    protected void onDisable() { clear(); }

    @Override
    public void onTick() {
        ticks++;
        if (target == null) return;
        if (!validTarget() || Fucker.hasPriority() || Scaffold.isPlacing() || BlockIn.isPlacing()) {
            clear();
            return;
        }
        selectTool();
    }

    /** Runs only for the initial attack press, before vanilla starts its own block break. */
    public static boolean onAttackClick() {
        PacketMine module = instance();
        if (module == null || !module.isEnabled() || !canOperate()
                || !(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return false;
        if (Fucker.hasPriority() || Scaffold.isPlacing() || BlockIn.isPlacing()) return true;
        if (!mineable(hit.getBlockPos()) || !module.mining.available(mc.level)) return false;
        if (module.target != null && module.target.getBlockPos().equals(hit.getBlockPos()) && module.validTarget())
            return true;
        module.clear();
        module.player = mc.player;
        module.level = mc.level;
        module.listener = mc.getConnection();
        module.target = hit;
        module.block = mc.level.getBlockState(hit.getBlockPos());
        module.selectTool();
        // Initial press occurs after gameMode.tick(), once the slot for this tick has already been sent.
        // Wait for the next gameMode.tick() before issuing START with the newly chosen tool.
        return true;
    }

    /** Called after gameMode.tick syncs the held slot. */
    public static void afterGameModeTick() {
        PacketMine module = instance();
        if (module == null || !module.isEnabled() || module.target == null) return;
        if (!module.validTarget() || Fucker.hasPriority() || Scaffold.isPlacing() || BlockIn.isPlacing()) {
            module.clear();
            return;
        }
        BlockPos pos = module.target.getBlockPos();
        if (!module.mining.tick(mc, pos, module.target, module.ticks)) module.clear();
    }

    public static boolean suppressHeldAttack(boolean leftClick) {
        PacketMine module = instance();
        if (module == null || !module.isEnabled() || !leftClick || module.target == null || !module.validTarget()) return false;
        return mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK;
    }

    static void yieldToFucker() {
        PacketMine module = instance();
        if (module != null && module.target != null) module.clear();
    }

    private static PacketMine instance() { return ModuleManager.getInstance().getModule(PacketMine.class); }

    private static boolean canOperate() {
        return mc.player != null && mc.level != null && mc.gameMode != null && mc.getConnection() != null
                && mc.player.isAlive() && !mc.player.isSpectator() && !mc.player.isHandsBusy()
                && mc.screen == null && !mc.isPaused() && mc.isWindowActive() && mc.getOverlay() == null;
    }

    private static boolean mineable(BlockPos pos) {
        if (!mc.level.hasChunkAt(pos) || mc.level.isOutsideBuildHeight(pos) || !mc.level.getWorldBorder().isWithinBounds(pos)
                || !mc.player.canInteractWithBlock(pos, 0) || mc.player.blockActionRestricted(mc.level, pos, mc.gameMode.getPlayerMode()))
            return false;
        BlockState state = mc.level.getBlockState(pos);
        return !state.isAir() && state.getDestroySpeed(mc.level, pos) >= 0;
    }

    private boolean validTarget() {
        if (!sameSession() || !canOperate() || !mineable(target.getBlockPos())) return false;
        return level.getBlockState(target.getBlockPos()) == block;
    }

    private boolean sameSession() {
        return listener != null && listener == mc.getConnection() && player == mc.player && level == mc.level
                && listener.getConnection().isConnected();
    }

    private void selectTool() {
        if (autoTool.isEnabled()) SilentHotbar.select(this, InventoryUtils.getBestToolSlot(player, block, false), 2);
        else SilentHotbar.reset(this);
    }

    private void clear() {
        mining.cancel(mc, sameSession());
        SilentHotbar.reset(this);
        target = null;
        block = null;
        player = null;
        level = null;
        listener = null;
    }

    public static void render(RenderLevelStageEvent.AfterLevel event) {
        PacketMine module = instance();
        if (module == null || !module.isEnabled() || !module.render.isEnabled() || module.target == null
                || mc.options.hideGui || !module.validTarget()) return;
        BlockPos pos = module.target.getBlockPos();
        var shape = module.block.getShape(module.level, pos, CollisionContext.of(module.player));
        if (shape.isEmpty()) return;
        RenderUtils.drawWorldBox(event, shape.bounds().move(pos), 0xFF78ACFF, true,
                Math.max(0.05F, module.mining.progress()), 0.2F);
    }
}
