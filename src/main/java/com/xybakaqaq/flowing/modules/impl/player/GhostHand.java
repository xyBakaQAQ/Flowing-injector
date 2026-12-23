package com.xybakaqaq.flowing.modules.impl.player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Select a block behind an obstruction only for the normal right-click path. */
public final class GhostHand extends Module {
    private final BooleanSetting rescueOnly = addSetting(new BooleanSetting("RescueOnly", true));
    private final BooleanSetting interact = addSetting(new BooleanSetting("Interact", true));
    private final NumberSetting range = addSetting(new NumberSetting("Range", 4.5, 1, 6, 0.1));

    public GhostHand() {
        super("GhostHand", "Interact or place blocks through obstructions within reach", Category.PLAYER);
    }

    public static boolean allowsPlacement() {
        GhostHand module = ModuleManager.getInstance().getModule(GhostHand.class);
        return module != null && module.active() && module.canPlace();
    }

    private boolean active() {
        return isEnabled() && mc.player != null && mc.level != null && mc.gameMode != null && mc.screen == null
                && mc.isWindowActive() && mc.getOverlay() == null && mc.player.isAlive() && !mc.player.isSpectator();
    }

    private boolean canPlace() {
        return !mc.player.getAbilities().flying && (!rescueOnly.isEnabled() || needsRescue());
    }

    private static boolean needsRescue() {
        AABB box = mc.player.getBoundingBox();
        AABB feet = new AABB(box.minX + 0.01, box.minY - 0.15, box.minZ + 0.01,
                box.maxX - 0.01, box.minY + 0.001, box.maxZ - 0.01);
        Vec3 motion = mc.player.getDeltaMovement();
        return mc.level.noCollision(mc.player, feet)
                || mc.level.noCollision(mc.player, feet.move(motion.x * 2, 0, motion.z * 2));
    }

    public static BlockHitResult plannedHit(BlockHitResult expected, Rotation rotation, double minY) {
        if (!allowsPlacement() || rotation == null || expected.getLocation().y < minY - 1.0E-7) return null;
        GhostHand module = ModuleManager.getInstance().getModule(GhostHand.class);
        double reach = Math.min(module.range.getValue(), mc.player.blockInteractionRange());
        Vec3 eyes = mc.player.getEyePosition();
        if (eyes.distanceToSqr(expected.getLocation()) > reach * reach
                || rotation.distanceTo(new Rotation(eyes, expected.getLocation())) > 2
                || !mc.level.hasChunkAt(expected.getBlockPos())) return null;
        for (AABB shape : mc.level.getBlockState(expected.getBlockPos())
                .getShape(mc.level, expected.getBlockPos(), CollisionContext.of(mc.player)).toAabbs()) {
            if (shape.move(expected.getBlockPos()).inflate(0.001).contains(expected.getLocation())) return expected;
        }
        return null;
    }

    public static HitResult useHit(HitResult original) {
        GhostHand module = ModuleManager.getInstance().getModule(GhostHand.class);
        if (module == null || !module.active() || mc.getCameraEntity() != mc.player || original == null
                || original.getType() == HitResult.Type.ENTITY || mc.player.isUsingItem() || mc.options.keyAttack.isDown()) return original;
        boolean canInteract = module.interact.isEnabled() && !mc.player.isSecondaryUseActive();
        boolean canPlace = module.canPlace() && (mc.player.getMainHandItem().getItem() instanceof BlockItem
                || mc.player.getOffhandItem().getItem() instanceof BlockItem);
        if (!canInteract && !canPlace) return original;

        double reach = Math.min(module.range.getValue(), mc.player.blockInteractionRange());
        Vec3 eyes = mc.player.getEyePosition();
        Vec3 end = eyes.add(mc.player.getLookAngle().scale(reach));
        CollisionContext collision = CollisionContext.of(mc.player);
        List<BlockHitResult> hits = new ArrayList<>();
        BlockGetter.traverseBlocks(eyes, end, hits, (list, pos) -> {
            if (!mc.level.hasChunkAt(pos) || !mc.level.getWorldBorder().isWithinBounds(pos)) return null;
            BlockHitResult hit = mc.level.getBlockState(pos).getShape(mc.level, pos, collision).clip(eyes, end, pos);
            if (hit != null && !hit.isInside() && eyes.distanceToSqr(hit.getLocation()) <= reach * reach)
                list.add(hit.withPosition(pos.immutable()));
            return null;
        }, list -> null);
        hits.sort(Comparator.comparingDouble(hit -> eyes.distanceToSqr(hit.getLocation())));

        Vec3 current = mc.player.position();
        Vec3 next = current.add(mc.player.getDeltaMovement().multiply(2, 0, 2));
        BlockHitResult best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (int i = 0; i < hits.size(); i++) {
            BlockHitResult hit = hits.get(i);
            BlockPos support = hit.getBlockPos();
            boolean interactive = isInteractive(mc.level.getBlockState(support), support);
            if (canInteract && interactive) return hit;
            if (!canPlace || interactive && !mc.player.isSecondaryUseActive()
                    || i == 0 && !module.rescueOnly.isEnabled()) continue;
            for (InteractionHand hand : InteractionHand.values()) {
                var stack = mc.player.getItemInHand(hand);
                if (!(stack.getItem() instanceof BlockItem item) || mc.player.getCooldowns().isOnCooldown(stack)) continue;
                BlockPlaceContext context = item.updatePlacementContext(new BlockPlaceContext(mc.player, hand, stack, hit));
                if (context == null || !context.canPlace()) continue;
                BlockPos target = context.getClickedPos();
                if (!mc.level.getWorldBorder().isWithinBounds(target) || mc.level.isOutsideBuildHeight(target)
                        || !mc.level.isUnobstructed(item.getBlock().defaultBlockState(), target, collision)) continue;
                Vec3 center = Vec3.atCenterOf(target);
                double distance = Math.min(center.distanceToSqr(current), center.distanceToSqr(next));
                if (module.rescueOnly.isEnabled() && (target.getY() + 1 > mc.player.getY() + 0.001 || distance > 4)) continue;
                double score = module.rescueOnly.isEnabled() ? distance : eyes.distanceToSqr(hit.getLocation());
                if (score < bestScore) { bestScore = score; best = hit; }
            }
        }
        return best == null ? original : best;
    }

    private static boolean isInteractive(BlockState state, BlockPos pos) {
        var block = state.getBlock();
        return state.getMenuProvider(mc.level, pos) != null || block instanceof ButtonBlock || block instanceof LeverBlock
                || block instanceof BedBlock || block instanceof FenceGateBlock || block instanceof TrapDoorBlock
                || block instanceof DoorBlock door && door.type().canOpenByHand();
    }
}
