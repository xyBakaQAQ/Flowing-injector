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
    private final Deque<Vec3> placementOffsets = new ArrayDeque<>();
    private float directionAngle = Float.NaN;
    private BlockPos lastSupport;
    private Line line;
    private Vec3 edge;
    private boolean fittedRoute;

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
        fittedRoute = false;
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
        updateMovementLine(player, level, movement);
        if (line == null) return player.position();
        Vec3 start = line.nearest(player.position());
        edge = findEdge(level, start, line.direction, player.getBbWidth() * 0.5);
        if (!prediction || needsRescue(player, level)) return player.position();
        if (edge == null || edge.distanceToSqr(start) <= cutoff * cutoff) return player.position();
        Vec3 bootstrap = edge.subtract(edge.subtract(player.position()).normalize().scale(backoff));
        if (placementOffsets.isEmpty()) return bootstrap;
        Vec3 average = Vec3.ZERO;
        for (Vec3 offset : placementOffsets) average = average.add(offset);
        average = average.scale(1.0 / placementOffsets.size());
        Vec3 lateral = new Vec3(-line.direction.z, 0, line.direction.x);
        Vec3 learned = edge.add(line.direction.scale(average.x)).add(lateral.scale(average.z)).add(0, average.y, 0);
        double blend = warmup <= 0 ? 1 : Math.min(1.0, placementOffsets.size() / (double) warmup);
        return bootstrap.lerp(learned, blend);
    }

    public void updateMovementLine(LocalPlayer player, Level level, Vec3 movement) {
        BlockPos support = movement.lengthSqr() < 1.0E-6 ? null : findSupport(player, level);
        updateLine(player.position(), movement, player.onGround(), support != null);
    }

    /** Forecast the eye that will use the prepared angle, rather than aiming one walking step behind. */
    public Vec3 nextEyePosition(LocalPlayer player, Level level, boolean clipEdges) {
        Vec3 step = player.position().subtract(player.xo, player.yo, player.zo).multiply(1, 0, 1);
        Vec3 velocity = player.getDeltaMovement().multiply(1, 0, 1);
        if (step.lengthSqr() > 1 || velocity.lengthSqr() > step.lengthSqr()) step = velocity;
        if (step.lengthSqr() > 1) step = Vec3.ZERO;
        if (clipEdges && player.onGround() && step.lengthSqr() > 1.0E-8) {
            Vec3 limit = findEdge(level, player.position(), step.normalize(), player.getBbWidth() * 0.5);
            if (limit != null) {
                double distance = Math.max(0, limit.subtract(player.position()).multiply(1, 0, 1).length() - 0.01);
                if (distance < step.length()) step = step.normalize().scale(distance);
            }
        }
        double vertical = player.onGround() ? 0 : Math.clamp(player.getDeltaMovement().y, -1, 1);
        return player.getEyePosition().add(step).add(0, vertical, 0);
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
            fittedRoute = false;
            return null;
        }
        Vec3 direction = chooseDirection(movement);
        Line previousLine = line;
        Vec3 anchor = position;
        boolean sameDirection = previousLine != null && previousLine.direction.dot(direction) > 0.9999;
        if (previousLine != null && !sameDirection) {
            placed.clear();
            placementOffsets.clear();
            fittedRoute = false;
        }
        // A jump must not discard a route merely because the foot-height slice is now air.
        boolean airborneRoute = !grounded && sameDirection;
        if (sameDirection) {
            Vec3 projected = previousLine.nearest(position);
            if (projected.subtract(position).multiply(1, 0, 1).lengthSqr() <= 4) {
                anchor = new Vec3(projected.x, position.y, projected.z);
            } else {
                placed.clear();
                placementOffsets.clear();
                fittedRoute = false;
            }
        }
        // Fit a bridge route once. Re-fitting the latest stair-step pair every
        // tick moves the lateral anchor and makes the correction chase itself.
        boolean diagonal = Math.abs(direction.x) > 0.1 && Math.abs(direction.z) > 0.1;
        if (!fittedRoute && placed.size() >= (diagonal ? 3 : 2)) {
            BlockPos last = placed.peekLast();
            BlockPos before = diagonal ? placed.peekFirst()
                    : placed.stream().skip(placed.size() - 2L).findFirst().orElseThrow();
            Vec3 a = Vec3.atBottomCenterOf(before), b = Vec3.atBottomCenterOf(last);
            Vec3 previousDirection = b.subtract(a).multiply(1, 0, 1).normalize();
            if (previousDirection.dot(direction) >= 0.95 && b.distanceToSqr(position) < 25) {
                Vec3 projected = new Line(a, direction).nearest(position);
                anchor = new Vec3(projected.x, position.y, projected.z);
                fittedRoute = true;
            } else if (!diagonal) {
                placed.clear();
                placementOffsets.clear();
            }
        }
        // A fresh anchor is the player's own in-block offset, not the block center.
        line = supported || !placed.isEmpty() || airborneRoute ? new Line(anchor, direction) : null;
        return line;
    }

    public void trackPlaced(BlockPos target, Vec3 position) {
        trackPlaced(target, position, true);
    }

    public void trackPlaced(BlockPos target, Vec3 position, boolean learnOffset) {
        if (!target.equals(placed.peekLast())) {
            if (placed.size() == 4) placed.removeFirst();
            placed.addLast(target.immutable());
        }
        if (learnOffset && line != null && edge != null) {
            if (placementOffsets.size() == 4) placementOffsets.removeFirst();
            Vec3 offset = position.subtract(edge);
            Vec3 lateral = new Vec3(-line.direction.z, 0, line.direction.x);
            placementOffsets.addLast(new Vec3(offset.dot(line.direction), offset.y, offset.dot(lateral)));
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
