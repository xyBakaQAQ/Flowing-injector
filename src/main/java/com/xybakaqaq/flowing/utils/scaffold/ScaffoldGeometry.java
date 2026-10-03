package com.xybakaqaq.flowing.utils.scaffold;

import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Placement geometry shared by target search and edge support checks. */
public final class ScaffoldGeometry {
    private ScaffoldGeometry() {}

    /** LB Normal searches a 3x3 area on the target layer and the layer below it. */
    public static List<BlockPos> routeTargets(Vec3 predicted, int blockY, ScaffoldMovementPlanner.Line line) {
        BlockPos base = BlockPos.containing(predicted.x, blockY, predicted.z);
        List<BlockPos> targets = new ArrayList<>(18);
        for (int dy = 0; dy >= -1; dy--) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) targets.add(base.offset(dx, dy, dz));
            }
        }
        Vec3 reference = predicted;
        targets.sort(Comparator.<BlockPos>comparingDouble(pos -> {
            Vec3 center = Vec3.atCenterOf(pos);
            if (line == null) return center.distanceToSqr(reference);
            Vec3 onLayer = new Vec3(center.x, line.anchor().y, center.z);
            double height = center.y - reference.y;
            return line.distanceSquared(onLayer) + height * height;
        }).thenComparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(reference))
                .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ));
        return targets;
    }

    /** Prefer blocks that can catch the actual foot path, keeping adjacent bridge steps as a fallback. */
    public static List<BlockPos> rescueTargets(Vec3 position, Vec3 velocity, int blockY, double halfWidth) {
        BlockPos base = BlockPos.containing(position.x, blockY, position.z);
        Vec3 next = position.add(velocity.x, 0, velocity.z);
        Vec3 afterNext = position.add(velocity.x * 2, 0, velocity.z * 2);
        List<BlockPos> targets = new ArrayList<>(50);
        for (int dy = 0; dy >= -1; dy--) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) targets.add(base.offset(dx, dy, dz));
            }
        }
        targets.sort(Comparator.<BlockPos>comparingInt(pos -> {
            if (pos.getY() + 1 > position.y + 1.0E-7) return 2;
            return rescueOverlap(pos, position, next, afterNext, halfWidth) > 1.0E-7 ? 0 : 1;
        }).thenComparingInt(pos -> -pos.getY())
                .thenComparingDouble(pos -> -rescueOverlap(pos, position, next, afterNext, halfWidth))
                .thenComparingDouble(pos -> Math.min(horizontalDistanceSquared(pos, position),
                        Math.min(horizontalDistanceSquared(pos, next), horizontalDistanceSquared(pos, afterNext))))
                .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ));
        return targets;
    }

    private static double rescueOverlap(BlockPos pos, Vec3 current, Vec3 next, Vec3 afterNext, double halfWidth) {
        return Math.max(footOverlap(pos, current, halfWidth),
                Math.max(footOverlap(pos, next, halfWidth) * 0.75, footOverlap(pos, afterNext, halfWidth) * 0.5));
    }

    private static double footOverlap(BlockPos pos, Vec3 feet, double halfWidth) {
        double x = Math.min(feet.x + halfWidth, pos.getX() + 1) - Math.max(feet.x - halfWidth, pos.getX());
        double z = Math.min(feet.z + halfWidth, pos.getZ() + 1) - Math.max(feet.z - halfWidth, pos.getZ());
        return x > 0 && z > 0 ? x * z : 0;
    }

    private static double horizontalDistanceSquared(BlockPos pos, Vec3 point) {
        double x = pos.getX() + 0.5 - point.x;
        double z = pos.getZ() + 0.5 - point.z;
        return x * x + z * z;
    }

    /** Trim the face edges and offer stable ray-projected and sampled points. */
    public static List<Vec3> facePoints(BlockPos support, AABB shape, Direction face,
                                        Vec3 eyes, Vec3 look, ScaffoldMovementPlanner.Line line) {
        double minY = face.getAxis() != Direction.Axis.Y && shape.maxY >= 0.9
                ? Math.max(shape.minY, 0.51) : shape.minY;
        AABB upper = new AABB(shape.minX, minY, shape.minZ, shape.maxX, shape.maxY, shape.maxZ);
        AABB world = upper.deflate(upper.getXsize() * 0.15, upper.getYsize() * 0.15,
                upper.getZsize() * 0.15).move(support);
        List<Vec3> points = new ArrayList<>();
        Vec3 center = facePoint(support, shape, face);
        if (line != null) world = stabilizeFace(world, face, center, eyes, line);
        center = clampToFace(center, world, face, center);
        double denominator = face.getStepX() * look.x + face.getStepY() * look.y + face.getStepZ() * look.z;
        if (Math.abs(denominator) > 1.0E-8) {
            Vec3 delta = center.subtract(eyes);
            double distance = (face.getStepX() * delta.x + face.getStepY() * delta.y
                    + face.getStepZ() * delta.z) / denominator;
            if (distance > 0) points.add(clampToFace(eyes.add(look.scale(distance)), world, face, center));
        }
        if (line != null) points.add(clampToFace(line.nearest(center), world, face, center));
        points.add(center);
        for (double a : new double[]{0, 0.5, 1}) {
            for (double b : new double[]{0, 0.5, 1}) {
                Vec3 sample = switch (face.getAxis()) {
                    case X -> new Vec3(center.x, world.minY + world.getYsize() * a, world.minZ + world.getZsize() * b);
                    case Y -> new Vec3(world.minX + world.getXsize() * a, center.y, world.minZ + world.getZsize() * b);
                    case Z -> new Vec3(world.minX + world.getXsize() * a, world.minY + world.getYsize() * b, center.z);
                };
                points.add(clampToFace(sample, world, face, center));
            }
        }
        return points;
    }

    /** Crop toward the movement line before selecting the nearest rotation, as LB Stabilized does. */
    private static AABB stabilizeFace(AABB box, Direction face, Vec3 center, Vec3 eyes,
                                       ScaffoldMovementPlanner.Line line) {
        Vec3 direction = line.direction();
        double denominator = direction.x * face.getStepX() + direction.z * face.getStepZ();
        if (Math.abs(denominator) < 1.0E-8) return box;
        double t = ((center.x - eyes.x) * face.getStepX() + (center.z - eyes.z) * face.getStepZ()) / denominator;
        Vec3 collision = eyes.add(direction.scale(t));
        Vec3 player = new Vec3(eyes.x, line.anchor().y, eyes.z);
        Vec3 outward = player.subtract(line.nearest(player)).normalize();
        Vec3 far = player.add(outward.scale(2));
        double minX = Math.max(box.minX, Math.min(collision.x, far.x));
        double maxX = Math.min(box.maxX, Math.max(collision.x, far.x));
        double minZ = Math.max(box.minZ, Math.min(collision.z, far.z));
        double maxZ = Math.min(box.maxZ, Math.max(collision.z, far.z));
        if (face.getAxis() == Direction.Axis.X) {
            minX = box.minX;
            maxX = box.maxX;
        } else {
            minZ = box.minZ;
            maxZ = box.maxZ;
        }
        double width = face.getAxis() == Direction.Axis.X ? maxZ - minZ : maxX - minX;
        if (width * box.getYsize() < 0.0001) return box;
        return new AABB(minX, box.minY, minZ, maxX, box.maxY, maxZ);
    }

    private static Vec3 clampToFace(Vec3 point, AABB box, Direction face, Vec3 center) {
        double x = Math.clamp(point.x, box.minX, box.maxX);
        double y = Math.clamp(point.y, box.minY, box.maxY);
        double z = Math.clamp(point.z, box.minZ, box.maxZ);
        return switch (face.getAxis()) {
            case X -> new Vec3(center.x, y, z);
            case Y -> new Vec3(x, center.y, z);
            case Z -> new Vec3(x, y, center.z);
        };
    }

    /** A point slightly inside the clicked collision face, avoiding boundary rounding misses. */
    public static Vec3 facePoint(BlockPos support, AABB shape, Direction face) {
        Vec3 center = shape.getCenter();
        double x = center.x, y = center.y, z = center.z;
        switch (face) {
            case DOWN -> y = shape.minY + 1.0E-4;
            case UP -> y = shape.maxY - 1.0E-4;
            case NORTH -> z = shape.minZ + 1.0E-4;
            case SOUTH -> z = shape.maxZ - 1.0E-4;
            case WEST -> x = shape.minX + 1.0E-4;
            case EAST -> x = shape.maxX - 1.0E-4;
        }
        return new Vec3(support.getX() + x, support.getY() + y, support.getZ() + z);
    }
}
