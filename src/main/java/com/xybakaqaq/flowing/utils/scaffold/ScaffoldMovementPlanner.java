package com.xybakaqaq.flowing.utils.scaffold;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** LB Normal-style movement line, support selection and placement-position prediction. */
public final class ScaffoldMovementPlanner {
    private static final double SUPPORT_EPSILON = 1.0E-3;
    private static final double MAX_SUPPORT_DROP = 0.5;
    private final Deque<BlockPos> placed = new ArrayDeque<>();
    private final Deque<Double> placementOffsets = new ArrayDeque<>();
    private float directionAngle = Float.NaN;
    private BlockPos lastSupport;
    private Line line;
    private Vec3 edge;

    public record Line(Vec3 anchor, Vec3 direction) {
        public Vec3 nearest(Vec3 position) {
            return anchor.add(direction.scale(position.subtract(anchor).dot(direction)));
        }

        public double distanceSquared(Vec3 position) {
            return nearest(position).distanceToSqr(position);
        }
    }

    public Line line() { return line; }

    /** Add a return-to-route input on free axes before silent rotation transforms the keys. */
    public Input stabilizeInput(Input input, float viewYaw, Vec3 position, Vec3 velocity, boolean grounded) {
        if (line == null || (input.jump() && grounded)
                || (input.forward() == input.backward() && input.left() == input.right())) {
            return input;
        }
        Vec3 towardLine = line.nearest(position).subtract(position).multiply(1, 0, 1);
        double tolerance = towardLine.dot(velocity.multiply(1, 0, 1)) > 0 ? 0.075 : 0.2;
        if (towardLine.lengthSqr() < tolerance * tolerance) {
            return input;
        }

        float targetYaw = (float) Math.toDegrees(Math.atan2(-towardLine.x, towardLine.z));
        float relativeYaw = Mth.wrapDegrees(targetYaw - viewYaw);
        boolean forwardHeld = input.forward() || input.backward();
        boolean sidewaysHeld = input.left() || input.right();
        return new Input(
                forwardHeld ? input.forward() : relativeYaw > -90f && relativeYaw < 90f,
                forwardHeld ? input.backward() : relativeYaw < -90f || relativeYaw > 90f,
                sidewaysHeld ? input.left() : relativeYaw > -180f && relativeYaw < 0f,
                sidewaysHeld ? input.right() : relativeYaw > 0f && relativeYaw < 180f,
                input.jump(), input.shift(), input.sprint());
    }

    public void reset() {
        placed.clear();
        placementOffsets.clear();
        directionAngle = Float.NaN;
        lastSupport = null;
        line = null;
        edge = null;
    }

    /** Eight-way direction with a 30-degree dead band prevents boundary oscillation. */
    public Vec3 chooseDirection(Vec3 movement) {
        float angle = (float) Math.toDegrees(Math.atan2(-movement.x, movement.z));
        if (Float.isNaN(directionAngle) || Math.abs(Mth.wrapDegrees(angle - directionAngle)) > 30) {
            directionAngle = Mth.wrapDegrees(Math.round(angle / 45.0f) * 45.0f);
        }
        return Vec3.directionFromRotation(0, directionAngle);
    }

    public Vec3 update(LocalPlayer player, Level level, Vec3 movement, int blockY,
                       boolean prediction, double backoff, double cutoff, int warmup) {
        edge = null;
        BlockPos support = movement.lengthSqr() < 1.0E-6 ? null : findSupport(player, level);
        updateLine(player.position(), movement, player.onGround(), support != null);
        if (!prediction || line == null || needsRescue(player, level)) return player.position();

        Vec3 start = line.nearest(player.position());
        edge = findEdge(level, start, line.direction, player.getBbWidth() * 0.5);
        if (edge == null || edge.distanceToSqr(start) <= cutoff * cutoff) return player.position();
        Vec3 bootstrap = edge.subtract(line.direction.scale(backoff));
        if (placementOffsets.isEmpty()) return bootstrap;
        double average = placementOffsets.stream().mapToDouble(Double::doubleValue).average().orElse(-backoff);
        Vec3 learned = edge.add(line.direction.scale(average));
        double blend = warmup <= 0 ? 1 : Math.min(1.0, placementOffsets.size() / (double) warmup);
        return bootstrap.lerp(learned, blend);
    }

    /** Rescue actual support loss; route deviation belongs to movement stabilization. */
    public boolean needsRescue(LocalPlayer player, Level level) {
        AABB feet = player.getBoundingBox();
        if (!hasFootSupport(level, feet)) return true;
        Vec3 velocity = player.getDeltaMovement();
        for (int tick = 1; tick <= 2; tick++) {
            AABB projected = feet.move(velocity.x * tick, 0, velocity.z * tick);
            if (!hasFootSupport(level, projected)) return true;
        }
        return false;
    }

    private static boolean hasFootSupport(Level level, AABB feet) {
        for (BlockPos pos : footBlocks(feet)) {
            if (support(level, feet, pos) != null) return true;
        }
        return false;
    }

    private static Iterable<BlockPos> footBlocks(AABB feet) {
        return BlockPos.betweenClosed(Mth.floor(feet.minX + 1.0E-7),
                Mth.floor(feet.minY - MAX_SUPPORT_DROP - SUPPORT_EPSILON), Mth.floor(feet.minZ + 1.0E-7),
                Mth.floor(feet.maxX - 1.0E-7), Mth.floor(feet.minY + SUPPORT_EPSILON),
                Mth.floor(feet.maxZ - 1.0E-7));
    }

    /** Maintain route state independently of whether the player's current foot slice has support. */
    public Line updateLine(Vec3 position, Vec3 movement, boolean grounded, boolean supported) {
        if (movement.lengthSqr() < 1.0E-6) {
            line = null;
            return null;
        }
        Vec3 direction = chooseDirection(movement);
        Line previousLine = line;
        Vec3 anchor = position;
        // A jump must not discard a route merely because the foot-height slice is now air.
        boolean airborneRoute = !grounded && previousLine != null;
        if (airborneRoute && previousLine.direction.dot(direction) >= 0.5) {
            Vec3 projected = previousLine.nearest(position);
            anchor = new Vec3(projected.x, position.y, projected.z);
        }
        if (placed.size() >= 2) {
            BlockPos last = placed.peekLast();
            BlockPos before = placed.stream().skip(placed.size() - 2L).findFirst().orElseThrow();
            Vec3 a = Vec3.atBottomCenterOf(before), b = Vec3.atBottomCenterOf(last);
            Vec3 previousDirection = b.subtract(a).multiply(1, 0, 1).normalize();
            if (previousDirection.dot(direction) >= 0.5 && b.distanceToSqr(position) < 25) {
                Vec3 projected = new Line(a, previousDirection).nearest(position);
                anchor = new Vec3(projected.x, position.y, projected.z);
            } else {
                placed.clear();
                placementOffsets.clear();
            }
        }
        // A fresh anchor is the player's own in-block offset, not the block center.
        line = supported || !placed.isEmpty() || airborneRoute ? new Line(anchor, direction) : null;
        return line;
    }

    public void trackPlaced(BlockPos target, Vec3 position) {
        if (!target.equals(placed.peekLast())) {
            if (placed.size() == 4) placed.removeFirst();
            placed.addLast(target.immutable());
        }
        if (line != null && edge != null) {
            if (placementOffsets.size() == 4) placementOffsets.removeFirst();
            placementOffsets.addLast(position.subtract(edge).dot(line.direction));
        }
    }

    private BlockPos findSupport(LocalPlayer player, Level level) {
        Support best = null, previous = null, lastPlaced = null;
        for (BlockPos pos : footBlocks(player.getBoundingBox())) {
            Support candidate = support(level, player.getBoundingBox(), pos);
            if (candidate == null) continue;
            if (best == null || candidate.betterThan(best)) best = candidate;
            if (pos.equals(lastSupport)) previous = candidate;
            if (pos.equals(placed.peekLast())) lastPlaced = candidate;
        }
        if (best == null) {
            lastSupport = null;
            return null;
        }
        Support chosen = lastPlaced != null && lastPlaced.stableAgainst(best) ? lastPlaced
                : previous != null && previous.stableAgainst(best) ? previous : best;
        lastSupport = chosen.pos.immutable();
        return lastSupport;
    }

    private static Support support(Level level, AABB feet, BlockPos pos) {
        double surface = Double.POSITIVE_INFINITY, area = 0;
        for (AABB box : level.getBlockState(pos).getCollisionShape(level, pos).toAabbs()) {
            box = box.move(pos);
            double drop = feet.minY - box.maxY;
            if (drop < -SUPPORT_EPSILON || drop > MAX_SUPPORT_DROP + SUPPORT_EPSILON) continue;
            double x = Math.min(feet.maxX, box.maxX) - Math.max(feet.minX, box.minX);
            double z = Math.min(feet.maxZ, box.maxZ) - Math.max(feet.minZ, box.minZ);
            if (x <= 0 || z <= 0) continue;
            double delta = Math.abs(feet.minY - box.maxY);
            if (delta + 0.001 < surface) {
                surface = delta;
                area = x * z;
            } else if (Math.abs(delta - surface) <= 0.001) area += x * z;
        }
        if (area <= 0) return null;
        double dx = (feet.minX + feet.maxX) * 0.5 - (pos.getX() + 0.5);
        double dz = (feet.minZ + feet.maxZ) * 0.5 - (pos.getZ() + 0.5);
        return new Support(pos.immutable(), surface, area, dx * dx + dz * dz);
    }

    private record Support(BlockPos pos, double surface, double area, double distance) {
        boolean stableAgainst(Support best) {
            return surface <= best.surface + 0.001 && area + 0.02 >= best.area;
        }

        boolean betterThan(Support other) {
            if (Math.abs(surface - other.surface) > 0.001) return surface < other.surface;
            if (Math.abs(area - other.area) > 0.02) return area > other.area;
            return distance < other.distance;
        }
    }

    /** Collect expanded support boxes once, as LB's edge predictor does. */
    private static Vec3 findEdge(Level level, Vec3 start, Vec3 direction, double halfWidth) {
        Vec3 end = start.add(direction.scale(3));
        List<AABB> supports = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(Mth.floor(Math.min(start.x, end.x) - halfWidth),
                Mth.floor(start.y - MAX_SUPPORT_DROP - SUPPORT_EPSILON),
                Mth.floor(Math.min(start.z, end.z) - halfWidth),
                Mth.floor(Math.max(start.x, end.x) + halfWidth), Mth.floor(start.y + SUPPORT_EPSILON),
                Mth.floor(Math.max(start.z, end.z) + halfWidth))) {
            for (AABB shape : level.getBlockState(pos).getCollisionShape(level, pos).toAabbs()) {
                AABB world = shape.move(pos);
                double drop = start.y - world.maxY;
                if (drop >= -SUPPORT_EPSILON && drop <= MAX_SUPPORT_DROP + SUPPORT_EPSILON) {
                    supports.add(world.inflate(halfWidth, 0, halfWidth));
                }
            }
        }
        return edgeOnSupports(start, direction, supports, 3);
    }

    /** Merge ray intervals to locate the first actual gap, including diagonal and multi-box supports. */
    public static Vec3 edgeOnSupports(Vec3 start, Vec3 direction, List<AABB> supports, double maxDistance) {
        List<double[]> intervals = new ArrayList<>();
        for (AABB box : supports) {
            double low = 0, high = maxDistance;
            double[] origins = {start.x, start.z}, directions = {direction.x, direction.z};
            double[] mins = {box.minX, box.minZ}, maxs = {box.maxX, box.maxZ};
            for (int axis = 0; axis < 2; axis++) {
                if (Math.abs(directions[axis]) < 1.0E-10) {
                    if (origins[axis] <= mins[axis] || origins[axis] >= maxs[axis]) high = -1;
                } else {
                    double a = (mins[axis] - origins[axis]) / directions[axis];
                    double b = (maxs[axis] - origins[axis]) / directions[axis];
                    low = Math.max(low, Math.min(a, b));
                    high = Math.min(high, Math.max(a, b));
                }
            }
            if (low <= high) intervals.add(new double[]{low, high});
        }
        intervals.sort(Comparator.comparingDouble(interval -> interval[0]));
        double covered = 0;
        for (double[] interval : intervals) {
            if (interval[0] > covered + 1.0E-7) break;
            covered = Math.max(covered, interval[1]);
            if (covered >= maxDistance) return null;
        }
        return start.add(direction.scale(covered));
    }
}
