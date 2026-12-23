package com.xybakaqaq.flowing.modules.impl.player;

import java.util.LinkedHashSet;
import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Reach-bounded interactions with real supporting blocks behind an obstruction. */
public final class GhostHand extends Module {
    private final BooleanSetting rescueOnly = addSetting(new BooleanSetting("RescueOnly", true));
    private final NumberSetting range = addSetting(new NumberSetting("Range", 4.5, 1, 6, 0.1));

    public GhostHand() {
        super("GhostHand", "Place rescue blocks through obstructions within interaction reach", Category.PLAYER);
    }

    public static boolean allowsPlacement() {
        GhostHand module = ModuleManager.getInstance().getModule(GhostHand.class);
        return module != null && module.isEnabled() && mc.player != null && mc.level != null
                && mc.gameMode != null && mc.screen == null && !mc.player.isSpectator()
                && mc.player.isAlive() && !mc.player.getAbilities().flying
                && (!module.rescueOnly.isEnabled() || needsRescue());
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

    public static HitResult pick(HitResult original, Entity camera, float partialTick) {
        if (!allowsPlacement() || camera != mc.player || original.getType() == HitResult.Type.ENTITY
                || !mc.options.keyUse.isDown() || mc.options.keyAttack.isDown() || mc.player.isUsingItem()) return original;
        GhostHand module = ModuleManager.getInstance().getModule(GhostHand.class);
        double reach = Math.min(module.range.getValue(), mc.player.blockInteractionRange());
        Vec3 eyes = camera.getEyePosition(partialTick), direction = camera.getViewVector(partialTick);
        Vec3 end = eyes.add(direction.scale(reach));
        LinkedHashSet<BlockPos> visited = new LinkedHashSet<>();
        for (double step = 0; step <= reach; step += 0.0625) visited.add(BlockPos.containing(eyes.add(direction.scale(step))));
        BlockHitResult best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (BlockPos support : visited) {
            if (!mc.level.hasChunkAt(support)) continue;
            BlockHitResult hit = mc.level.getBlockState(support).getShape(mc.level, support,
                    CollisionContext.of(mc.player)).clip(eyes, end, support);
            if (hit == null || hit.isInside()) continue;
            if (!module.rescueOnly.isEnabled() && original instanceof BlockHitResult first
                    && first.getBlockPos().equals(hit.getBlockPos())) continue;
            for (InteractionHand hand : InteractionHand.values()) {
                var stack = mc.player.getItemInHand(hand);
                if (!(stack.getItem() instanceof BlockItem item) || mc.player.getCooldowns().isOnCooldown(stack)) continue;
                BlockPlaceContext context = item.updatePlacementContext(new BlockPlaceContext(mc.player, hand, stack, hit));
                if (context == null || !context.canPlace()) continue;
                BlockPos target = context.getClickedPos();
                if (!mc.level.getWorldBorder().isWithinBounds(target) || mc.level.isOutsideBuildHeight(target)
                        || !mc.level.isUnobstructed(item.getBlock().defaultBlockState(), target, CollisionContext.of(mc.player))) continue;
                Vec3 next = mc.player.position().add(mc.player.getDeltaMovement().multiply(2, 0, 2));
                double distance = Math.min(Vec3.atCenterOf(target).distanceToSqr(mc.player.position()),
                        Vec3.atCenterOf(target).distanceToSqr(next));
                if (module.rescueOnly.isEnabled() && (target.getY() + 1 > mc.player.getY() + 0.001 || distance > 4)) continue;
                double score = module.rescueOnly.isEnabled() ? distance : eyes.distanceToSqr(hit.getLocation());
                if (score < bestScore) { bestScore = score; best = hit; }
            }
        }
        return best == null ? original : best;
    }
}
