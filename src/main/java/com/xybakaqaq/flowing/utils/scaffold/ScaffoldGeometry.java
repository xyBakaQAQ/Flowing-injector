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

    /** LB Expand walks block positions along the view yaw, nearest first, without normal-mode offsets. */
    public static List<BlockPos> expandTargets(Vec3 predicted, int blockY, float yaw, int length) {
        BlockPos base = BlockPos.containing(predicted.x, blockY, predicted.z);
        double radians = Math.toRadians(yaw);
        List<BlockPos> targets = new ArrayList<>();
        for (int step = 0; step <= length; step++) {
            BlockPos target = base.offset((int) (-Math.sin(radians) * step), 0, (int) (Math.cos(radians) * step));
            if (!targets.contains(target)) targets.add(target);
        }
        return targets;
    }

    /** LB's two-layer offsets, extended by ScanRange and prioritized against the movement line. */
    public static List<BlockPos> routeTargets(Vec3 predicted, int blockY, ScaffoldMovementPlanner.Line line, int radius) {
        BlockPos base = BlockPos.containing(predicted.x, blockY, predicted.z);
        List<BlockPos> targets = new ArrayList<>();
        for (int dy = 0; dy >= -2; dy--) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) targets.add(base.offset(dx, dy, dz));
            }
        }
        Vec3 reference = predicted;
        targets.sort(Comparator.<BlockPos>comparingDouble(pos -> {
            Vec3 center = Vec3.atCenterOf(pos);
            return center.distanceToSqr(reference) + (line == null ? 0 : line.distanceSquared(center) * 0.25);
        }).thenComparingDouble(pos -> Vec3.atCenterOf(pos).distanceToSqr(reference))
                .thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ));
        return targets;
    }

    /** Prefer blocks that can catch the actual foot path, keeping adjacent bridge steps as a fallback. */
    public static List<BlockPos> rescueTargets(Vec3 position, Vec3 velocity, int blockY, double halfWidth, int radius) {
        BlockPos base = BlockPos.containing(position.x, blockY, position.z);
        Vec3 next = position.add(velocity.x, 0, velocity.z);
        Vec3 afterNext = position.add(velocity.x * 2, 0, velocity.z * 2);
        Vec3 later = position.add(velocity.x * 4, 0, velocity.z * 4);
        List<BlockPos> targets = new ArrayList<>();
        for (int dy = 0; dy >= -3; dy--) {
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) targets.add(base.offset(dx, dy, dz));
            }
        }
        targets.sort(Comparator.<BlockPos>comparingInt(pos -> {
            if (pos.getY() + 1 > position.y + 1.0E-7) return 2;
            return Math.max(rescueOverlap(pos, position, next, afterNext, halfWidth),
                    footOverlap(pos, later, halfWidth) * 0.25) > 1.0E-7 ? 0 : 1;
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
        Vec3 center = facePoint(support, upper, face);
        if (line != null) world = stabilizeFace(world, face, center, eyes, line);
        center = clampToFace(center, world, face, center);
        points.add(nearestToLine(world, face, center, eyes, look));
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

    /** Closest point between a trimmed face and the current rotation line, including its four edges. */
    private static Vec3 nearestToLine(AABB bounds, Direction face, Vec3 center, Vec3 origin, Vec3 direction) {
        Vec3 best = clampToFace(origin, bounds, face, center);
        double bestDistance = distanceToLineSquared(best, origin, direction);
        double normal = face.getStepX() * direction.x + face.getStepY() * direction.y + face.getStepZ() * direction.z;
        if (Math.abs(normal) > 1.0E-10) {
            Vec3 delta = center.subtract(origin);
            double t = (delta.x * face.getStepX() + delta.y * face.getStepY() + delta.z * face.getStepZ()) / normal;
            Vec3 point = clampToFace(origin.add(direction.scale(t)), bounds, face, center);
            double distance = distanceToLineSquared(point, origin, direction);
            if (distance < bestDistance) { best = point; bestDistance = distance; }
        }
        Vec3[] corners = switch (face.getAxis()) {
            case X -> new Vec3[]{new Vec3(center.x, bounds.minY, bounds.minZ), new Vec3(center.x, bounds.maxY, bounds.minZ),
                    new Vec3(center.x, bounds.maxY, bounds.maxZ), new Vec3(center.x, bounds.minY, bounds.maxZ)};
            case Y -> new Vec3[]{new Vec3(bounds.minX, center.y, bounds.minZ), new Vec3(bounds.maxX, center.y, bounds.minZ),
                    new Vec3(bounds.maxX, center.y, bounds.maxZ), new Vec3(bounds.minX, center.y, bounds.maxZ)};
            case Z -> new Vec3[]{new Vec3(bounds.minX, bounds.minY, center.z), new Vec3(bounds.maxX, bounds.minY, center.z),
                    new Vec3(bounds.maxX, bounds.maxY, center.z), new Vec3(bounds.minX, bounds.maxY, center.z)};
        };
        for (int i = 0; i < 4; i++) {
            Vec3 a = corners[i], edge = corners[(i + 1) % 4].subtract(a), offset = a.subtract(origin);
            double projected = edge.dot(direction);
            double denominator = edge.lengthSqr() - projected * projected;
            double t = denominator < 1.0E-12 ? 0 : Math.clamp(
                    (projected * offset.dot(direction) - edge.dot(offset)) / denominator, 0, 1);
            Vec3 point = a.add(edge.scale(t));
            double distance = distanceToLineSquared(point, origin, direction);
            if (distance < bestDistance) { best = point; bestDistance = distance; }
        }
        return best;
    }

    private static double distanceToLineSquared(Vec3 point, Vec3 origin, Vec3 direction) {
        Vec3 offset = point.subtract(origin);
        return Math.max(0, offset.lengthSqr() - Math.pow(offset.dot(direction), 2));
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
        return facePoint(support, shape, face, true);
    }

    public static Vec3 facePoint(BlockPos support, AABB shape, Direction face, boolean upperHalf) {
        Vec3 center = shape.getCenter();
        double x = center.x, y = center.y, z = center.z;
        if (upperHalf && face.getAxis() != Direction.Axis.Y && shape.maxY >= 0.9) {
            y = (Math.max(shape.minY, 0.51) + shape.maxY) * 0.5;
        }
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
