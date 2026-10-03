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

/** Prepare predicted placement aiming and prioritize live, click-ready rescue targets. */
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
        return find(blocks(world, collision), predicted, eyes, blockY, line, reference, mode, reach,
                allowedTarget, allowedClick);
    }

    private static Blocks blocks(BlockGetter world, CollisionContext collision) {
        return new Blocks() {
            public boolean isSolid(BlockPos pos) {
                return world.getBlockState(pos).isFaceSturdy(world, pos, Direction.UP, SupportType.CENTER);
            }
            public boolean isReplaceable(BlockPos pos) { return world.getBlockState(pos).canBeReplaced(); }
            public VoxelShape outline(BlockPos pos) { return world.getBlockState(pos).getShape(world, pos, collision); }
        };
    }

    public static Plan find(Blocks world, Vec3 predicted, Vec3 eyes, int blockY,
                            ScaffoldMovementPlanner.Line line, Rotation reference, String mode, double reach,
                            Predicate<BlockPos> allowedTarget,
                            BiPredicate<BlockPos, BlockHitResult> allowedClick) {
        BlockPos base = BlockPos.containing(predicted.x, blockY, predicted.z);
        if (world.isSolid(base)) return null;
        return findTargets(world, eyes, line, reference, mode, reach,
                ScaffoldGeometry.routeTargets(predicted, blockY, line), allowedTarget, allowedClick,
                plan -> true);
    }

    /** Prefer a click-ready rescue target; otherwise prepare aiming for vanilla's next movement. */
    public static Plan findRescue(BlockGetter world, Vec3 position, Vec3 velocity, Vec3 eyes, int blockY,
                                  double halfWidth, Rotation reference, String mode,
                                  CollisionContext collision, double reach,
                                  Predicate<BlockPos> allowedTarget,
                                  BiPredicate<BlockPos, BlockHitResult> allowedClick,
                                  Predicate<Plan> canReach) {
        // A solid center does not prove that the moving player's next foot position is supported.
        Blocks blocks = blocks(world, collision);
        List<BlockPos> targets = ScaffoldGeometry.rescueTargets(position, velocity, blockY, halfWidth);
        Plan ready = findTargets(blocks, eyes, null, reference, mode, reach, targets,
                allowedTarget, allowedClick, canReach);
        return ready != null ? ready : findTargets(blocks, eyes, null, reference, mode, reach, targets,
                allowedTarget, allowedClick, plan -> true);
    }

    private static Plan findTargets(Blocks world, Vec3 eyes, ScaffoldMovementPlanner.Line line,
                                    Rotation reference, String mode, double reach, List<BlockPos> targets,
                                    Predicate<BlockPos> allowedTarget,
                                    BiPredicate<BlockPos, BlockHitResult> allowedClick,
                                    Predicate<Plan> canReach) {
        Vec3 look = Vec3.directionFromRotation(reference.pitch(), reference.yaw());
        for (BlockPos target : targets) {
            if (!allowedTarget.test(target)) continue;
            Plan best = null;
            double bestFaceAngle = Double.POSITIVE_INFINITY;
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
                        Plan candidate = new Plan(target, hit, rotation);
                        // Check each point before discarding alternatives on the same face.
                        if (!canReach.test(candidate)) continue;
                        facePlan = candidate;
                        leastAngle = angle;
                    }
                }
                if (facePlan == null) continue;
                Vec3 faceCenter = Vec3.atCenterOf(support)
                        .add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
                double faceAngle = reference.distanceTo(new Rotation(eyes, faceCenter));
                if (faceAngle < bestFaceAngle) {
                    best = facePlan;
                    bestFaceAngle = faceAngle;
                }
            }
            if (best != null) return best;
        }
        return null;
    }
}
