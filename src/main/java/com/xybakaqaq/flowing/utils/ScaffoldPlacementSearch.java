package com.xybakaqaq.flowing.utils;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.BiPredicate;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.SupportType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Prepare an LB Normal placement from the predicted eye; visibility is checked only when clicking. */
public final class ScaffoldPlacementSearch {
    private ScaffoldPlacementSearch() {}

    public record Plan(BlockPos target, BlockHitResult hit, Rotation rotation) {}

    /** Only geometry and replaceability are needed while preparing a placement. */
    public interface Blocks {
        boolean isSolid(BlockPos pos);
        boolean isReplaceable(BlockPos pos);
        VoxelShape outline(BlockPos pos);
    }

    public static Plan find(BlockGetter world, Vec3 predicted, Vec3 eyes, int blockY,
                            ScaffoldMovementPlanner.Line line, Rotation reference, String mode,
                            CollisionContext collision, double reach,
                            Predicate<BlockPos> allowedTarget,
                            BiPredicate<BlockPos, BlockHitResult> allowedClick) {
        return find(new Blocks() {
            public boolean isSolid(BlockPos pos) {
                return world.getBlockState(pos).isFaceSturdy(world, pos, Direction.UP, SupportType.CENTER);
            }
            public boolean isReplaceable(BlockPos pos) { return world.getBlockState(pos).canBeReplaced(); }
            public VoxelShape outline(BlockPos pos) { return world.getBlockState(pos).getShape(world, pos, collision); }
        }, predicted, eyes, blockY, line, reference, mode, reach, allowedTarget, allowedClick);
    }

    public static Plan find(Blocks world, Vec3 predicted, Vec3 eyes, int blockY,
                            ScaffoldMovementPlanner.Line line, Rotation reference, String mode, double reach,
                            Predicate<BlockPos> allowedTarget,
                            BiPredicate<BlockPos, BlockHitResult> allowedClick) {
        BlockPos base = BlockPos.containing(predicted.x, blockY, predicted.z);
        if (world.isSolid(base)) return null;
        Vec3 look = Vec3.directionFromRotation(reference.pitch(), reference.yaw());
        for (BlockPos target : ScaffoldGeometry.routeTargets(predicted, blockY, line)) {
            if (!allowedTarget.test(target)) continue;
            Plan best = null;
            double bestFacing = Double.NEGATIVE_INFINITY;
            for (Direction offset : Direction.values()) {
                BlockPos support = target.relative(offset);
                if (world.isReplaceable(support)) continue;
                var shape = world.outline(support);
                Direction face = offset.getOpposite();
                Plan facePlan = null;
                double leastAngle = Double.POSITIVE_INFINITY;
                for (AABB box : shape.toAabbs()) {
                    List<Vec3> points = mode.equals("Center")
                            ? List.of(ScaffoldGeometry.facePoint(support, box, face))
                            : ScaffoldGeometry.facePoints(support, box, face, eyes, look,
                                    mode.equals("Stabilized") ? line : null);
                    for (Vec3 point : points) {
                        Vec3 toEye = eyes.subtract(point);
                        double facing = toEye.x * face.getStepX() + toEye.y * face.getStepY() + toEye.z * face.getStepZ();
                        if (facing < 0 || toEye.lengthSqr() > reach * reach) continue;
                        Rotation rotation = new Rotation(eyes, point);
                        double angle = reference.distanceTo(rotation);
                        if (angle >= leastAngle) continue;
                        // This is a planned hit, not a claim that the live eye can click it yet.
                        BlockHitResult hit = new BlockHitResult(point, face, support, false);
                        if (!allowedClick.test(target, hit)) continue;
                        facePlan = new Plan(target, hit, rotation);
                        leastAngle = angle;
                    }
                }
                if (facePlan == null) continue;
                Vec3 toEye = eyes.subtract(facePlan.hit.getLocation());
                double facing = (toEye.x * face.getStepX() + toEye.y * face.getStepY()
                        + toEye.z * face.getStepZ()) / toEye.length();
                if (facing > bestFacing) {
                    best = facePlan;
                    bestFacing = facing;
                }
            }
            if (best != null) return best;
        }
        return null;
    }
}
