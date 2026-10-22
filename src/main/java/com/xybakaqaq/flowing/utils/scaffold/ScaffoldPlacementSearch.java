package com.xybakaqaq.flowing.utils.scaffold;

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

/** LB's ordered offsets, placement-context validation and eye-facing block-face selection. */
public final class ScaffoldPlacementSearch {
    private ScaffoldPlacementSearch() {}

    public record Plan(BlockPos target, BlockHitResult hit, Rotation rotation, double minPlacementY) {}

    public interface Blocks {
        boolean isSolid(BlockPos pos);
        VoxelShape outline(BlockPos pos);
    }

    private static Blocks blocks(BlockGetter world, CollisionContext collision) {
        return new Blocks() {
            public boolean isSolid(BlockPos pos) {
                return world.getBlockState(pos).isFaceSturdy(world, pos, Direction.UP, SupportType.CENTER);
            }
            public VoxelShape outline(BlockPos pos) { return world.getBlockState(pos).getShape(world, pos, collision); }
        };
    }

    public static Plan find(BlockGetter world, Vec3 predicted, Vec3 eyes, int blockY,
                            ScaffoldMovementPlanner.Line line, Rotation reference, String mode,
                            CollisionContext collision, double reach, int scanRange,
                            Predicate<BlockPos> allowedTarget, BiPredicate<BlockPos, BlockHitResult> allowedClick) {
        Blocks blocks = blocks(world, collision);
        if (blocks.isSolid(BlockPos.containing(predicted.x, blockY, predicted.z))) return null;
        return findTargets(blocks, eyes, line, reference, mode, reach,
                ScaffoldGeometry.routeTargets(predicted, blockY, line, scanRange), false,
                allowedTarget, allowedClick, plan -> true);
    }

    public static Plan findExpand(BlockGetter world, Vec3 predicted, Vec3 eyes, int blockY, float yaw, int length,
                                  Rotation reference, CollisionContext collision, double reach,
                                  Predicate<BlockPos> allowedTarget, BiPredicate<BlockPos, BlockHitResult> allowedClick) {
        Plan plan = findTargets(blocks(world, collision), eyes, null, reference, "Center", reach,
                ScaffoldGeometry.expandTargets(predicted, blockY, yaw, length), true, allowedTarget, allowedClick, candidate -> true);
        // Expand aims at the block to be placed, rather than its occluded supporting face.
        return plan == null ? null : new Plan(plan.target, plan.hit, new Rotation(eyes, Vec3.atCenterOf(plan.target)), plan.minPlacementY);
    }

    public static Plan findRescue(BlockGetter world, Vec3 position, Vec3 velocity, Vec3 eyes, int blockY,
                                  double halfWidth, Rotation reference, String mode, CollisionContext collision,
                                  double reach, int scanRange, Predicate<BlockPos> allowedTarget,
                                  BiPredicate<BlockPos, BlockHitResult> allowedClick, Predicate<Plan> canReach) {
        Blocks blocks = blocks(world, collision);
        List<BlockPos> targets = ScaffoldGeometry.rescueTargets(position, velocity, blockY, halfWidth, Math.max(2, scanRange));
        Plan ready = findTargets(blocks, eyes, null, reference, mode, reach, targets, false,
                allowedTarget, allowedClick, canReach);
        return ready != null ? ready : findTargets(blocks, eyes, null, reference, mode, reach, targets, false,
                allowedTarget, allowedClick, plan -> true);
    }

    private static Plan findTargets(Blocks world, Vec3 eyes, ScaffoldMovementPlanner.Line line,
                                    Rotation reference, String mode, double reach, List<BlockPos> targets, boolean allowFacingAway,
                                    Predicate<BlockPos> allowedTarget, BiPredicate<BlockPos, BlockHitResult> allowedClick,
                                    Predicate<Plan> canReach) {
        Vec3 look = Vec3.directionFromRotation(reference.pitch(), reference.yaw());
        for (BlockPos target : targets) {
            if (!allowedTarget.test(target)) continue;
            Plan best = null;
            double bestFacing = Double.NEGATIVE_INFINITY;
            double bestAngle = Double.POSITIVE_INFINITY;
            for (Direction face : Direction.values()) {
                for (BlockPos support : List.of(target.relative(face.getOpposite()), target)) {
                    VoxelShape shape = world.outline(support);
                    Plan facePlan = null;
                    double leastAngle = Double.POSITIVE_INFINITY;
                    double outermost = Double.NEGATIVE_INFINITY;
                    for (AABB box : shape.toAabbs()) {
                        List<Vec3> points = mode.equals("Center")
                                ? List.of(ScaffoldGeometry.facePoint(support, box, face, !allowFacingAway))
                                : ScaffoldGeometry.facePoints(support, box, face, eyes, look,
                                        mode.equals("Stabilized") ? line : null);
                        Plan boxPlan = null;
                        double boxAngle = Double.POSITIVE_INFINITY;
                        for (Vec3 point : points) {
                            Vec3 toEye = eyes.subtract(point);
                            double facing = toEye.x * face.getStepX() + toEye.y * face.getStepY() + toEye.z * face.getStepZ();
                            if ((!allowFacingAway && facing < -1.0E-7) || toEye.lengthSqr() > reach * reach) continue;
                            Rotation rotation = new Rotation(eyes, point);
                            double angle = reference.distanceTo(rotation);
                            if (angle >= boxAngle) continue;
                            BlockHitResult hit = new BlockHitResult(point, face, support, false);
                            if (!allowedClick.test(target, hit)) continue;
                            Plan candidate = new Plan(target, hit, rotation, support.getY() + box.minY);
                            if (!canReach.test(candidate)) continue;
                            boxPlan = candidate;
                            boxAngle = angle;
                        }
                        if (boxPlan == null) continue;
                        Vec3 offset = boxPlan.hit.getLocation().subtract(Vec3.atCenterOf(support));
                        double extent = Math.pow(offset.x * face.getStepX() + offset.y * face.getStepY()
                                + offset.z * face.getStepZ(), 2);
                        if (extent > outermost || extent == outermost && (facePlan == null
                                || boxPlan.hit.getLocation().y > facePlan.hit.getLocation().y)) {
                            facePlan = boxPlan;
                            leastAngle = boxAngle;
                            outermost = extent;
                        }
                    }
                    if (facePlan == null) continue;
                    Vec3 toEye = eyes.subtract(facePlan.hit.getLocation());
                    double facing = (toEye.x * face.getStepX() + toEye.y * face.getStepY()
                            + toEye.z * face.getStepZ()) / Math.max(1.0E-9, toEye.length());
                    if (facing > bestFacing || facing == bestFacing && leastAngle < bestAngle) {
                        best = facePlan;
                        bestFacing = facing;
                        bestAngle = leastAngle;
                    }
                }
            }
            if (best != null) return best;
        }
        return null;
    }
}
