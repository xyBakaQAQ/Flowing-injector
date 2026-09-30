package com.xybakaqaq.flowing.utils;

import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Placement geometry shared by target search and edge support checks. */
public final class ScaffoldGeometry {
    private ScaffoldGeometry() {}

    public static List<BlockPos> targets(Vec3 position, Vec3 velocity, int blockY) {
        var targets = new LinkedHashSet<BlockPos>();
        targets.add(BlockPos.containing(position.x, blockY, position.z));
        double x = position.x + Math.clamp(velocity.x * 2.0, -0.45, 0.45);
        double z = position.z + Math.clamp(velocity.z * 2.0, -0.45, 0.45);
        targets.add(BlockPos.containing(x, blockY, z));
        for (double dx : new double[]{-0.28, 0.28}) {
            for (double dz : new double[]{-0.28, 0.28}) {
                targets.add(BlockPos.containing(x + dx, blockY, z + dz));
            }
        }
        return List.copyOf(targets);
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
