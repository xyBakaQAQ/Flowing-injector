package com.xybakaqaq.flowing.utils.movement;

import java.util.List;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/** Two-hop corner prediction following LiquidBounce's SpeedAntiCornerBump. */
public final class SpeedAntiCornerBump {
    private static final int MAX_TICKS = 66;

    private SpeedAntiCornerBump() {}

    public static boolean shouldDelayJump(LocalPlayer player, Vec2 movement, boolean sneaking) {
        // The prediction is for ground travel; vanilla handles fluid/climbing jumps.
        if (player.isInWater() || player.isInLava() || player.onClimbable()
                || player.isFallFlying() || player.getAbilities().flying) return false;
        Simulation prediction = new Simulation(player, movement, sneaking);
        int jumps = 1;
        Vec3 lastGround = prediction.position;
        for (int tick = 0; tick < MAX_TICKS; tick++) {
            if (!prediction.tick()) return false;
            if (prediction.onGround) {
                if (jumps++ >= 2) break;
                lastGround = prediction.position;
            }
            if (prediction.horizontalCollision) {
                if (jumps == 1 && prediction.velocity.y > 0.0) return false;
                return canJumpOnBlock(player, prediction.position, lastGround);
            }
        }
        return false;
    }

    private static boolean canJumpOnBlock(LocalPlayer player, Vec3 position, Vec3 lastGround) {
        Level level = player.level();
        AABB box = player.getDimensions(Pose.STANDING).makeBoundingBox(position);
        BlockPos min = BlockPos.containing(box.minX - 1.0E-7, position.y, box.minZ - 1.0E-7);
        BlockPos max = BlockPos.containing(box.maxX + 1.0E-7, position.y, box.maxZ + 1.0E-7);
        if (!level.hasChunksAt(min, max)) return false;
        for (int x = min.getX(); x <= max.getX(); x++) {
            for (int z = min.getZ(); z <= max.getZ(); z++) {
                BlockPos block = new BlockPos(x, min.getY(), z);
                if (block.getY() + 1.0 - lastGround.y > 1.3
                        || !isBlockingStep(level, block, box)) continue;
                AABB landingBox = player.getDimensions(Pose.STANDING)
                        .makeBoundingBox(position.x, block.getY() + 1.0, position.z);
                if (canEnter(level, block.above(), landingBox, true)
                        && canEnter(level, block.above(2), landingBox, false)) return true;
            }
        }
        return false;
    }

    private static boolean isBlockingStep(Level level, BlockPos block, AABB playerBox) {
        AABB expanded = playerBox.inflate(0.01);
        for (AABB shape : level.getBlockState(block).getCollisionShape(level, block).toAabbs()) {
            if (shape.maxY > 0.5 && shape.move(block).intersects(expanded)) return true;
        }
        return false;
    }

    private static boolean canEnter(Level level, BlockPos block, AABB playerBox, boolean tolerateLowShapes) {
        AABB expanded = playerBox.inflate(0.01);
        for (AABB shape : level.getBlockState(block).getCollisionShape(level, block).toAabbs()) {
            if (tolerateLowShapes && shape.maxY <= 0.2) continue;
            if (shape.move(block).intersects(expanded)) return false;
        }
        return true;
    }

    /** Isolated state: forecasting never moves the actual player or changes key mappings. */
    private static final class Simulation {
        private final LocalPlayer player;
        private final Level level;
        private final Vec3 input;
        private final float yaw;
        private final boolean sprinting;
        private Vec3 position;
        private Vec3 velocity;
        private AABB box;
        private boolean onGround;
        private boolean horizontalCollision;
        private int jumpDelay;

        Simulation(LocalPlayer player, Vec2 movement, boolean sneaking) {
            this.player = player;
            level = player.level();
            position = player.position();
            velocity = player.getDeltaMovement();
            box = player.getBoundingBox();
            yaw = player.getYRot();
            sprinting = player.isSprinting();
            onGround = player.onGround();
            input = new Vec3(movement.x, 0.0, movement.y).scale(sneaking ? 0.294 : 0.98);
        }

        boolean tick() {
            BlockPos feet = BlockPos.containing(position);
            if (!level.hasChunkAt(feet) || !level.getFluidState(feet).isEmpty()
                    || level.getBlockState(feet).is(net.minecraft.tags.BlockTags.CLIMBABLE)) return false;
            if (jumpDelay > 0) jumpDelay--;
            velocity = new Vec3(trim(velocity.x), trim(velocity.y), trim(velocity.z));
            BlockPos below = BlockPos.containing(position.x, position.y - 0.5000001, position.z);
            if (onGround && jumpDelay == 0) {
                float jumpFactor = level.getBlockState(feet).getBlock().getJumpFactor();
                if (jumpFactor == 1.0F) jumpFactor = level.getBlockState(below).getBlock().getJumpFactor();
                double jump = player.getAttributeValue(Attributes.JUMP_STRENGTH) * jumpFactor
                        + player.getJumpBoostPower();
                velocity = new Vec3(velocity.x, Math.max(jump, velocity.y), velocity.z);
                if (sprinting) {
                    double radians = Math.toRadians(yaw);
                    velocity = velocity.add(-Math.sin(radians) * 0.2, 0.0, Math.cos(radians) * 0.2);
                }
                jumpDelay = 10;
            }

            float friction = level.getBlockState(below).getBlock().getFriction();
            float drag = onGround ? friction * 0.91F : 0.91F;
            // LB's ground predictor uses 0.1; the requested jump still uses vanilla travel.
            float speed = onGround ? 0.1F * (0.21600002F / (friction * friction * friction))
                    : sprinting ? 0.026F : 0.02F;
            double radians = Math.toRadians(yaw);
            Vec3 acceleration = (input.lengthSqr() > 1.0 ? input.normalize() : input).scale(speed);
            velocity = velocity.add(acceleration.x * Math.cos(radians) - acceleration.z * Math.sin(radians),
                    0.0, acceleration.z * Math.cos(radians) + acceleration.x * Math.sin(radians));
            Vec3 requested = velocity;
            Vec3 moved = collide(requested);
            boolean xCollision = Math.abs(requested.x - moved.x) > 1.0E-7;
            boolean zCollision = Math.abs(requested.z - moved.z) > 1.0E-7;
            boolean yCollision = requested.y != moved.y;
            horizontalCollision = xCollision || zCollision;
            onGround = yCollision && requested.y < 0.0;
            position = position.add(moved);
            box = box.move(moved);
            double vertical = onGround ? 0.0 : velocity.y;
            if (player.hasEffect(MobEffects.LEVITATION)) {
                vertical += (0.05 * (player.getEffect(MobEffects.LEVITATION).getAmplifier() + 1) - vertical) * 0.2;
            } else {
                double gravity = vertical <= 0.0 && player.hasEffect(MobEffects.SLOW_FALLING)
                        ? Math.min(player.getGravity(), 0.01) : player.getGravity();
                vertical -= gravity;
            }
            double horizontalDrag = player.shouldDiscardFriction() ? 1.0 : drag;
            velocity = new Vec3(xCollision ? 0.0 : velocity.x * horizontalDrag,
                    player.shouldDiscardFriction() ? vertical : vertical * 0.9800000190734863,
                    zCollision ? 0.0 : velocity.z * horizontalDrag);
            return true;
        }

        private Vec3 collide(Vec3 movement) {
            Vec3 adjusted = Entity.collideBoundingBox(player, movement, box, level, List.of());
            boolean fallingOntoGround = movement.y != adjusted.y && movement.y < 0.0;
            if (player.maxUpStep() <= 0.0F || !(onGround || fallingOntoGround)
                    || movement.x == adjusted.x && movement.z == adjusted.z) return adjusted;
            double height = player.maxUpStep();
            Vec3 stepped = Entity.collideBoundingBox(player,
                    new Vec3(movement.x, height, movement.z), box, level, List.of());
            Vec3 up = Entity.collideBoundingBox(player, new Vec3(0.0, height, 0.0),
                    box.expandTowards(movement.x, 0.0, movement.z), level, List.of());
            Vec3 across = Entity.collideBoundingBox(player, new Vec3(movement.x, 0.0, movement.z),
                    box.move(up), level, List.of()).add(up);
            if (up.y < height && across.horizontalDistanceSqr() > stepped.horizontalDistanceSqr()) stepped = across;
            if (stepped.horizontalDistanceSqr() <= adjusted.horizontalDistanceSqr()) return adjusted;
            return stepped.add(Entity.collideBoundingBox(player, new Vec3(0.0, movement.y - stepped.y, 0.0),
                    box.move(stepped), level, List.of()));
        }

        private static double trim(double value) {
            return Math.abs(value) < 0.003 ? 0.0 : value;
        }
    }
}
