package com.xybakaqaq.flowing.modules.impl.player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ColorSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.combat.CombatTarget;
import com.xybakaqaq.flowing.utils.input.KeyUtil;
import com.xybakaqaq.flowing.utils.inventory.InventoryUtils;
import com.xybakaqaq.flowing.utils.inventory.SilentHotbar;
import com.xybakaqaq.flowing.utils.render.RenderUtils;
import com.xybakaqaq.flowing.utils.rotations.MovementFix;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;
import com.xybakaqaq.flowing.utils.rotations.RotationSmoothing;

/** Break beds by clearing their cover, optionally reaching through a one-block opening. */
public final class Fucker extends Module {
    private static final int MAX_PATH_BLOCKS = 8;
    private static final int MAX_COVER_TARGETS = 12;
    private static final double RAY_EPSILON = 0.005;
    private static final double[] SAMPLES = {0.15, 0.5, 0.85};
    private static final Direction[] COVER_SIDES = {
            Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST
    };

    private final NumberSetting range = addSetting(new NumberSetting("Range", 5, 1, 6, 0.1));
    private final BooleanSetting throughWalls = addSetting(new BooleanSetting("ThroughWalls", true));
    private final NumberSetting delay = addSetting(new NumberSetting("Delay", 0, 0, 20, 1));
    private final BooleanSetting autoTool = addSetting(new BooleanSetting("AutoTool", true));
    private final BooleanSetting packetMine = addSetting(new BooleanSetting("PacketMine", false));
    private final BooleanSetting ignoreOpenInventory = addSetting(new BooleanSetting("IgnoreOpenInventory", true));
    private final BooleanSetting ignoreUsingItem = addSetting(new BooleanSetting("IgnoreUsingItem", true));
    private final BooleanSetting notDuringCombat = addSetting(new BooleanSetting("NotDuringCombat", false));

    private final ModeSetting selfBed = addSetting(new ModeSetting("SelfBed", "Color",
            "None", "Color", "SpawnLocation", "Manual"));
    private final ModeSetting armorSlot = addSetting(new ModeSetting("ArmorSlot", "Helmet",
            "Helmet", "Chestplate", "Leggings", "Boots"));
    private final BooleanSetting looseColor = addSetting(new BooleanSetting("LooseColor", false));
    private final NumberSetting bedDistance = addSetting(new NumberSetting("BedDistance", 24, 16, 48, 1));

    private final BooleanSetting rotations = addSetting(new BooleanSetting("Rotations", true));
    private final NumberSetting horizontalSpeed = addSetting(new NumberSetting("HorizontalSpeed", 180, 1, 180, 1));
    private final NumberSetting verticalSpeed = addSetting(new NumberSetting("VerticalSpeed", 90, 1, 180, 1));
    private final ModeSetting movementFix = addSetting(new ModeSetting("MovementFix", "Silent", "Off", "Strict", "Silent"));
    private final BooleanSetting targetRendering = addSetting(new BooleanSetting("TargetRendering", true));
    private final BooleanSetting progress = addSetting(new BooleanSetting("Progress", true));
    private final ColorSetting color = addSetting(new ColorSetting("Color", 0xFFE36D77));
    private final RotationSmoothing smoothing;
    private final PacketMining packetMining = new PacketMining();

    private LocalPlayer session;
    private ClientLevel sessionLevel;
    private ClientPacketListener bedConnection;
    private ClientLevel bedLevel;
    private Target target;
    private BlockPos miningPos;
    private BlockPos manualBed;
    private Vec3 spawnPosition;
    private long ticks;
    private long nextActionTick;
    private long attemptedAt = -1;
    private String lastSelfBedMode = selfBed.getValue();
    private int updatedAt = Integer.MIN_VALUE;
    private boolean markDown;
    private boolean clearDown;

    private record Aim(BlockHitResult hit, Rotation rotation) {}
    private record Target(BlockPos bed, BlockPos pos, Aim aim, boolean direct) {}
    private record BreakPath(Target target, double cost, int blocks, double eyeDistance) implements Comparable<BreakPath> {
        @Override
        public int compareTo(BreakPath other) {
            int result = Double.compare(cost, other.cost);
            if (result == 0) result = Integer.compare(blocks, other.blocks);
            if (result == 0) result = Double.compare(eyeDistance, other.eyeDistance);
            return result;
        }
    }

    public Fucker() {
        super("Fucker", "Break nearby beds; Manual SelfBed: numpad + marks, numpad - clears", Category.PLAYER);
        for (var setting : List.of(range, throughWalls, delay, autoTool, packetMine)) {
            setting.inGroup("Breaking");
        }
        for (var setting : List.of(ignoreOpenInventory, ignoreUsingItem, notDuringCombat)) {
            setting.inGroup("Conditions");
        }
        for (var setting : List.of(selfBed, armorSlot, looseColor, bedDistance)) setting.inGroup("Self Bed");
        armorSlot.visibleWhen(() -> selfBed.is("Color"));
        looseColor.visibleWhen(() -> selfBed.is("Color"));
        bedDistance.visibleWhen(() -> selfBed.is("SpawnLocation"));
        for (var setting : List.of(rotations, horizontalSpeed, verticalSpeed, movementFix)) setting.inGroup("Rotations");
        horizontalSpeed.visibleWhen(rotations::isEnabled);
        verticalSpeed.visibleWhen(rotations::isEnabled);
        movementFix.visibleWhen(rotations::isEnabled);
        for (var setting : List.of(targetRendering, progress, color)) setting.inGroup("Rendering");
        progress.visibleWhen(targetRendering::isEnabled);
        color.visibleWhen(targetRendering::isEnabled);
        smoothing = new RotationSmoothing(this::addSetting, rotations::isEnabled, "Rotations");
    }

    @Override
    public boolean runsBeforeTick() { return true; }

    @Override
    protected void onEnable() {
        resetSession();
        session = mc.player;
        sessionLevel = mc.level;
        synchronizeBedWorld();
    }

    @Override
    protected void onDisable() {
        resetSession();
        session = null;
        sessionLevel = null;
    }

    @Override
    public void onTick() {
        synchronizeSession();
        synchronizeBedWorld();
        synchronizeSelfBedMode();
        ticks++;
        updateManualBed();
        if (!canOperate()) {
            clearTarget();
            return;
        }
        Target next = findTarget();
        if (next == null) {
            clearTarget();
            return;
        }
        PacketMine.yieldToFucker();
        if (target == null || !target.pos.equals(next.pos)) {
            stopMining();
            nextActionTick = ticks + delay.getValue().longValue();
        }
        if (!packetMine.isEnabled()) packetMining.cancel(mc, sameMiningSession());
        target = next;
        updatedAt = mc.player.tickCount;
        if (rotations.isEnabled()) {
            MovementFix correction = movementFix.is("Off") ? MovementFix.OFF
                    : movementFix.is("Strict") ? MovementFix.STRICT : MovementFix.SILENT;
            smoothing.aim(next.aim.rotation, horizontalSpeed.getValue().floatValue(),
                    verticalSpeed.getValue().floatValue(), 10, correction);
            RotationManager.advanceForPlacement();
        }
        if (ticks < nextActionTick) return;

        // Prepare the tool while turning, before gameMode.tick() synchronizes it.
        Rotation prepared = rotations.isEnabled() ? RotationManager.getSentRotation() : Rotation.player();
        if (aimedHit(next, prepared) == null && (!rotations.isEnabled()
                || aimedHit(next, RotationManager.getLastSentRotation()) == null)) {
            SilentHotbar.reset(this);
            return;
        }
        if (autoTool.isEnabled()) {
            int slot = InventoryUtils.getBestToolSlot(mc.player, mc.level.getBlockState(next.pos), false);
            SilentHotbar.select(this, slot, 2);
        }
        // Select before gameMode.tick() synchronizes the held slot. The actual
        // start/continue runs later, after the held slot has been synchronized.
        AutoTool.beforeMining(next.pos);
    }

    /** Minecraft's idle attack path must not abort an automatic mining operation each tick. */
    public static boolean controlsBreaking() {
        Fucker module = ModuleManager.getInstance().getModule(Fucker.class);
        return hasPriority() && module.canOperate();
    }

    /** Does not query combat targets, so KillAura can yield without a target-resolution cycle. */
    public static boolean hasPriority() {
        Fucker module = ModuleManager.getInstance().getModule(Fucker.class);
        return module != null && module.isEnabled() && module.target != null && mc.player != null
                && module.session == mc.player && module.sessionLevel == mc.level
                && mc.player.tickCount - module.updatedAt >= 0 && mc.player.tickCount - module.updatedAt <= 1;
    }

    public static boolean handleBreaking() {
        if (!controlsBreaking()) return false;
        Fucker module = ModuleManager.getInstance().getModule(Fucker.class);
        if (module.attemptedAt == module.ticks || module.ticks < module.nextActionTick) return true;
        module.attemptedAt = module.ticks;
        Target current = module.target;
        int ownColor = module.ownBedColor();
        if (!module.hasSelfBedIdentity(ownColor) || !module.breakable(current.pos, ownColor)
                || !module.isEnemyBed(current.bed, ownColor)) {
            module.clearTarget();
            return false;
        }
        Rotation sent = module.rotations.isEnabled() ? RotationManager.getLastSentRotation() : Rotation.player();
        BlockHitResult hit = module.aimedHit(current, sent);
        if (hit == null) {
            // A short ray miss while walking/turning must not ABORT and restart
            // a valid block's accumulated progress. Invalid targets clear it above.
            return true;
        }
        if (module.packetMine.isEnabled() && module.packetMining.available(mc.level)) {
            if (module.miningPos != null) {
                mc.gameMode.stopDestroyBlock();
                module.miningPos = null;
            }
            if (module.packetMining.tick(mc, current.pos, hit, module.ticks)) return true;
        }
        // stopDestroyBlock retains the old position. Resuming that position
        // requires a fresh START, not continueDestroyBlock's same-target branch.
        boolean restarting = !mc.player.getAbilities().instabuild
                && (module.miningPos == null || !mc.gameMode.isDestroying());
        boolean accepted = restarting ? mc.gameMode.startDestroyBlock(current.pos, hit.getDirection())
                : mc.gameMode.continueDestroyBlock(current.pos, hit.getDirection());
        if (accepted) {
            module.miningPos = mc.gameMode.isDestroying() ? current.pos : null;
            mc.player.swing(InteractionHand.MAIN_HAND);
            mc.particleEngine.addBlockHitEffects(current.pos, hit);
        }
        return true;
    }

    private boolean canOperate() {
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.getConnection() == null
                || !mc.player.isAlive() || mc.player.isSpectator() || mc.isPaused()
                || !mc.isWindowActive() || mc.getOverlay() != null
                || mc.player.isHandsBusy() || Scaffold.isPlacing() || BlockIn.isPlacing()) return false;
        if (mc.screen != null && (!ignoreOpenInventory.isEnabled()
                || !(mc.screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>))) return false;
        // A physical attack always hands mining back to the player.
        if (KeyUtil.isPhysicalKeyPressed(mc, mc.options.keyAttack)) return false;
        return (ignoreUsingItem.isEnabled() || !mc.player.isUsingItem())
                && (!notDuringCombat.isEnabled() || mc.player.hurtTime == 0 && CombatTarget.resolveHud() == null);
    }

    private void synchronizeSession() {
        if (session == mc.player && sessionLevel == mc.level) return;
        resetSession();
        session = mc.player;
        sessionLevel = mc.level;
    }

    private void resetSession() {
        clearTarget();
        ticks = nextActionTick = 0;
        attemptedAt = -1;
        markDown = clearDown = false;
    }

    private void synchronizeBedWorld() {
        if (bedConnection == mc.getConnection() && bedLevel == mc.level) return;
        bedConnection = mc.getConnection();
        bedLevel = mc.level;
        manualBed = null;
        spawnPosition = null;
    }

    private void synchronizeSelfBedMode() {
        if (lastSelfBedMode.equals(selfBed.getValue())) return;
        clearTarget();
        lastSelfBedMode = selfBed.getValue();
    }

    private void clearTarget() {
        stopMining();
        target = null;
        updatedAt = Integer.MIN_VALUE;
    }

    private void stopMining() {
        boolean sameSession = sameMiningSession();
        packetMining.cancel(mc, sameSession);
        if (miningPos != null && sameSession) {
            mc.gameMode.stopDestroyBlock();
        }
        miningPos = null;
        SilentHotbar.reset(this);
    }

    private boolean sameMiningSession() {
        return mc.player != null && mc.player == session && mc.level != null && mc.level == sessionLevel
                && mc.gameMode != null && mc.getConnection() != null && mc.getConnection() == bedConnection
                && mc.getConnection().getConnection().isConnected();
    }

    private double effectiveRange() {
        return Math.min(range.getValue(), mc.player.blockInteractionRange());
    }

    private Target findTarget() {
        Vec3 eyes = mc.player.getEyePosition();
        double reach = effectiveRange();
        int ownColor = ownBedColor();
        if (!hasSelfBedIdentity(ownColor)) return null;
        Target retained = validateTarget(target, eyes, reach, ownColor);
        if (retained != null && retained.direct) return retained;
        List<BlockPos> beds = nearbyEnemyBeds(eyes, reach, ownColor);
        for (BlockPos bed : beds) {
            if (!breakable(bed, ownColor)) continue;
            Aim aim = findAim(bed, eyes, reach, throughWalls.isEnabled() && hasEntrance(bed));
            if (aim != null) return new Target(bed, bed, aim, true);
        }
        if (retained != null) return retained;
        Map<BlockPos, Double> costs = new HashMap<>();
        Map<BlockPos, Aim> aims = new HashMap<>();
        BreakPath best = null;
        // Both halves and every obstruction use the same Range. Without wall
        // reach, clear each visible layer; with it, open a neighbor of the bed.
        for (int i = 0; i < Math.min(MAX_COVER_TARGETS, beds.size()); i++) {
            BlockPos bed = beds.get(i);
            if (!breakable(bed, ownColor)) continue;
            if (throughWalls.isEnabled()) {
                BreakPath cover = weakestCover(bed, eyes, reach, ownColor, costs, aims);
                if (cover != null && (best == null || cover.compareTo(best) < 0)) best = cover;
            } else {
                for (Vec3 point : samplePoints(bed, eyes)) {
                    if (eyes.distanceToSqr(point) > reach * reach) continue;
                    BreakPath path = surroundingPath(bed, point, eyes, reach, ownColor, costs, aims,
                            best == null ? Double.POSITIVE_INFINITY : best.cost);
                    if (path != null && (best == null || path.compareTo(best) < 0)) best = path;
                }
            }
        }
        return best == null ? null : best.target;
    }

    private Target validateTarget(Target previous, Vec3 eyes, double reach, int ownColor) {
        if (previous == null || !isEnemyBed(previous.bed, ownColor)
                || shapeDistance(previous.bed, eyes) > reach * reach || !breakable(previous.pos, ownColor)) return null;
        if (!previous.direct && throughWalls.isEnabled() && !isCover(previous.bed, previous.pos)) return null;
        Aim aim = findAim(previous.pos, eyes, reach, canReachThroughWalls(previous));
        return aim == null ? null : new Target(previous.bed, previous.pos, aim, previous.direct);
    }

    private List<BlockPos> nearbyEnemyBeds(Vec3 eyes, double reach, int ownColor) {
        int radius = Mth.ceil(reach);
        BlockPos center = BlockPos.containing(eyes);
        List<BlockPos> beds = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-radius, -radius, -radius),
                center.offset(radius, radius, radius))) {
            if (!mc.level.hasChunkAt(pos)) continue;
            BlockState state = mc.level.getBlockState(pos);
            if (!(state.getBlock() instanceof BedBlock) || isSelfBed(pos, state, ownColor)
                    || shapeDistance(pos, eyes) > reach * reach) continue;
            beds.add(pos.immutable());
        }
        beds.sort(Comparator.comparingDouble(pos -> shapeDistance(pos, eyes)));
        return beds;
    }

    private boolean isEnemyBed(BlockPos pos, int ownColor) {
        if (!mc.level.hasChunkAt(pos)) return false;
        BlockState state = mc.level.getBlockState(pos);
        return state.getBlock() instanceof BedBlock && !isSelfBed(pos, state, ownColor);
    }

    private boolean breakable(BlockPos pos, int ownColor) {
        if (!mc.level.hasChunkAt(pos) || !mc.level.getWorldBorder().isWithinBounds(pos)) return false;
        BlockState state = mc.level.getBlockState(pos);
        return !state.isAir() && state.getDestroySpeed(mc.level, pos) >= 0
                && !(state.getBlock() instanceof BedBlock && isSelfBed(pos, state, ownColor));
    }

    private double shapeDistance(BlockPos pos, Vec3 eyes) {
        return shape(pos).closestPointTo(eyes.subtract(Vec3.atLowerCornerOf(pos)))
                .map(point -> point.add(Vec3.atLowerCornerOf(pos)).distanceToSqr(eyes))
                .orElse(Double.POSITIVE_INFINITY);
    }

    private VoxelShape shape(BlockPos pos) {
        return mc.level.getBlockState(pos).getShape(mc.level, pos);
    }

    private Aim findAim(BlockPos pos, Vec3 eyes, double reach, boolean allowWalls) {
        VoxelShape shape = shape(pos);
        // This aim is delivered by the next movement packet and used on the next tick.
        // Follow walking displacement instead of continually aiming from a stale eye position.
        Vec3 motion = mc.player.position().subtract(mc.player.xo, mc.player.yo, mc.player.zo);
        Vec3 aimingEyes = rotations.isEnabled() && motion.lengthSqr() < 1
                ? eyes.add(motion) : eyes;
        for (Vec3 point : samplePoints(pos, eyes)) {
            Vec3 end = rayEnd(eyes, point);
            BlockHitResult hit = shape.clip(eyes, end, pos);
            if (hit == null || eyes.distanceToSqr(hit.getLocation()) > reach * reach) continue;
            BlockHitResult visible = mc.level.clip(new ClipContext(eyes, end,
                    ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
            boolean exposed = visible.getType() == HitResult.Type.BLOCK && visible.getBlockPos().equals(pos);
            if (exposed || allowWalls) {
                Vec3 origin = aimingEyes.distanceToSqr(point) <= reach * reach ? aimingEyes : eyes;
                return new Aim(hit, new Rotation(origin, point));
            }
        }
        return null;
    }

    private List<Vec3> samplePoints(BlockPos pos, Vec3 eyes) {
        VoxelShape shape = shape(pos);
        List<AABB> boxes = shape.toAabbs();
        List<Vec3> points = new ArrayList<>();
        Vec3 origin = Vec3.atLowerCornerOf(pos);
        // Bed shapes contain narrow legs. Prefer the whole shape's center so
        // sensitivity snapping and walking do not keep selecting their edges.
        if (!shape.isEmpty()) points.add(shape.bounds().getCenter().add(origin));
        for (AABB box : boxes) {
            AABB world = box.move(pos);
            for (Direction side : Direction.values()) points.add(facePoint(world, side, 0.5, 0.5));
        }
        for (AABB box : boxes) {
            AABB world = box.move(pos);
            for (Direction side : Direction.values()) {
                for (double a : SAMPLES) {
                    for (double b : SAMPLES) {
                        if (a != 0.5 || b != 0.5) points.add(facePoint(world, side, a, b));
                    }
                }
            }
        }
        // Boundary points are a fallback; face interiors tolerate sensitivity snapping better.
        shape.closestPointTo(eyes.subtract(origin)).ifPresent(point -> points.add(point.add(origin)));
        return points;
    }

    private static Vec3 facePoint(AABB box, Direction side, double a, double b) {
        return switch (side.getAxis()) {
            case X -> new Vec3(side == Direction.WEST ? box.minX : box.maxX,
                    Mth.lerp(a, box.minY, box.maxY), Mth.lerp(b, box.minZ, box.maxZ));
            case Y -> new Vec3(Mth.lerp(a, box.minX, box.maxX), side == Direction.DOWN ? box.minY : box.maxY,
                    Mth.lerp(b, box.minZ, box.maxZ));
            case Z -> new Vec3(Mth.lerp(a, box.minX, box.maxX), Mth.lerp(b, box.minY, box.maxY),
                    side == Direction.NORTH ? box.minZ : box.maxZ);
        };
    }

    private static Vec3 rayEnd(Vec3 eyes, Vec3 point) {
        return point.add(point.subtract(eyes).normalize().scale(RAY_EPSILON));
    }

    private boolean hasEntrance(BlockPos bed) {
        BlockState bedState = mc.level.getBlockState(bed);
        for (Direction side : COVER_SIDES) {
            BlockPos neighbor = bed.relative(side);
            if (mc.level.hasChunkAt(neighbor) && !mc.level.getBlockState(neighbor).is(bedState.getBlock())
                    && shape(neighbor).isEmpty()) return true;
        }
        return false;
    }

    private BreakPath weakestCover(BlockPos bed, Vec3 eyes, double reach, int ownColor,
                                   Map<BlockPos, Double> costs, Map<BlockPos, Aim> aims) {
        BreakPath best = null;
        for (Direction side : COVER_SIDES) {
            BlockPos pos = bed.relative(side);
            if (!breakable(pos, ownColor) || mc.level.getBlockState(pos).getBlock() instanceof BedBlock) continue;
            if (!aims.containsKey(pos)) aims.put(pos, findAim(pos, eyes, reach, true));
            Aim aim = aims.get(pos);
            if (aim == null) continue;
            BreakPath cover = new BreakPath(new Target(bed, pos, aim, false), miningCost(pos, costs), 1,
                    eyes.distanceToSqr(aim.hit.getLocation()));
            if (best == null || cover.compareTo(best) < 0) best = cover;
        }
        return best;
    }

    private boolean isCover(BlockPos bed, BlockPos pos) {
        if (mc.level.getBlockState(pos).getBlock() instanceof BedBlock) return false;
        for (Direction side : COVER_SIDES) if (bed.relative(side).equals(pos)) return true;
        return false;
    }

    private BreakPath surroundingPath(BlockPos bed, Vec3 point, Vec3 eyes, double reach, int ownColor,
                                      Map<BlockPos, Double> costs, Map<BlockPos, Aim> aims, double bestCost) {
        ClipContext context = new ClipContext(eyes, rayEnd(eyes, point),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player);
        Set<BlockPos> ignored = new HashSet<>();
        BlockPos first = null;
        double cost = 0;
        while (ignored.size() <= MAX_PATH_BLOCKS) {
            BlockHitResult hit = clipIgnoring(context, ignored);
            if (hit.getType() != HitResult.Type.BLOCK) return null;
            BlockPos pos = hit.getBlockPos().immutable();
            if (pos.equals(bed)) {
                if (first == null) return null;
                if (!aims.containsKey(first)) aims.put(first, findAim(first, eyes, reach, false));
                Aim aim = aims.get(first);
                return aim == null ? null : new BreakPath(new Target(bed, first, aim, false), cost,
                        ignored.size(), eyes.distanceToSqr(aim.hit.getLocation()));
            }
            if (ignored.size() == MAX_PATH_BLOCKS || !breakable(pos, ownColor) || !ignored.add(pos)) return null;
            if (first == null) first = pos;
            cost += miningCost(pos, costs);
            if (cost > bestCost) return null;
        }
        return null;
    }

    private BlockHitResult clipIgnoring(ClipContext context, Set<BlockPos> ignored) {
        return BlockGetter.traverseBlocks(context.getFrom(), context.getTo(), context, (ray, pos) -> {
            if (ignored.contains(pos)) return null;
            BlockState state = mc.level.getBlockState(pos);
            return mc.level.clipWithInteractionOverride(ray.getFrom(), ray.getTo(), pos,
                    ray.getBlockShape(state, mc.level, pos), state);
        }, ray -> BlockHitResult.miss(ray.getTo(), Direction.UP, BlockPos.containing(ray.getTo())));
    }

    private boolean canReachThroughWalls(Target current) {
        return throughWalls.isEnabled() && (current.direct ? hasEntrance(current.bed) : isCover(current.bed, current.pos));
    }

    private double miningCost(BlockPos pos, Map<BlockPos, Double> costs) {
        return costs.computeIfAbsent(pos, key -> {
            BlockState state = mc.level.getBlockState(key);
            ItemStack tool = autoTool.isEnabled() ? mc.player.getInventory().getItem(
                    InventoryUtils.getBestToolSlot(mc.player, state, false)) : mc.player.getMainHandItem();
            double speed = tool.getDestroySpeed(state);
            int efficiency = InventoryUtils.getEnchantmentLevel(mc.player, tool, Enchantments.EFFICIENCY);
            if (speed > 1 && efficiency > 0) speed += efficiency * efficiency + 1;
            double divisor = state.requiresCorrectToolForDrops() && !tool.isCorrectToolForDrops(state) ? 100 : 30;
            return state.getDestroySpeed(mc.level, key) * divisor / Math.max(0.01, speed);
        });
    }

    private BlockHitResult aimedHit(Target current, Rotation rotation) {
        if (rotation == null) return null;
        Vec3 eyes = mc.player.getEyePosition();
        double reach = effectiveRange();
        Vec3 end = eyes.add(Vec3.directionFromRotation(rotation.pitch(), rotation.yaw()).scale(reach));
        BlockHitResult hit = shape(current.pos).clip(eyes, end, current.pos);
        if (hit == null || hit.getType() != HitResult.Type.BLOCK) return null;
        BlockHitResult visible = mc.level.clip(new ClipContext(eyes, end,
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
        return visible.getType() == HitResult.Type.BLOCK && visible.getBlockPos().equals(current.pos)
                || canReachThroughWalls(current)
                ? hit : null;
    }

    private int ownBedColor() {
        if (!selfBed.is("Color")) return -1;
        EquipmentSlot slot = switch (armorSlot.getValue()) {
            case "Chestplate" -> EquipmentSlot.CHEST;
            case "Leggings" -> EquipmentSlot.LEGS;
            case "Boots" -> EquipmentSlot.FEET;
            default -> EquipmentSlot.HEAD;
        };
        var dye = mc.player.getItemBySlot(slot).get(DataComponents.DYED_COLOR);
        if (dye == null) return -1;
        int rgb = dye.rgb() & 0xFFFFFF;
        if (!looseColor.isEnabled()) {
            for (DyeColor candidate : DyeColor.values()) {
                if ((candidate.getTextureDiffuseColor() & 0xFFFFFF) == rgb) return rgb;
            }
            return -1;
        }
        DyeColor closest = null;
        int bestDistance = Integer.MAX_VALUE;
        for (DyeColor candidate : DyeColor.values()) {
            int color = candidate.getTextureDiffuseColor();
            int red = (rgb >>> 16 & 255) - (color >>> 16 & 255);
            int green = (rgb >>> 8 & 255) - (color >>> 8 & 255);
            int blue = (rgb & 255) - (color & 255);
            int distance = red * red + green * green + blue * blue;
            if (distance < bestDistance) {
                bestDistance = distance;
                closest = candidate;
            }
        }
        return closest == null ? -1 : closest.getTextureDiffuseColor() & 0xFFFFFF;
    }

    private boolean hasSelfBedIdentity(int ownColor) {
        return switch (selfBed.getValue()) {
            case "Manual" -> manualBed != null;
            case "Color" -> ownColor >= 0;
            case "SpawnLocation" -> spawnPosition != null;
            default -> true;
        };
    }

    private boolean isSelfBed(BlockPos pos, BlockState state, int ownColor) {
        if (!(state.getBlock() instanceof BedBlock bed)) return false;
        if (selfBed.is("Color")) return ownColor >= 0 && (bed.getColor().getTextureDiffuseColor() & 0xFFFFFF) == ownColor;
        BlockPos head = bedHead(pos, state);
        if (selfBed.is("Manual")) return head.equals(manualBed);
        if (selfBed.is("SpawnLocation") && spawnPosition != null) {
            double squared = bedDistance.getValue() * bedDistance.getValue();
            BlockPos foot = head.relative(state.getValue(BedBlock.FACING).getOpposite());
            return Vec3.atCenterOf(head).distanceToSqr(spawnPosition) <= squared
                    || Vec3.atCenterOf(foot).distanceToSqr(spawnPosition) <= squared;
        }
        return false;
    }

    private static BlockPos bedHead(BlockPos pos, BlockState state) {
        return state.getValue(BedBlock.PART) == BedPart.HEAD ? pos.immutable()
                : pos.relative(state.getValue(BedBlock.FACING));
    }

    private void updateManualBed() {
        if (mc.getWindow() == null) return;
        long window = mc.getWindow().getWindow();
        boolean mark = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_KP_ADD) == GLFW.GLFW_PRESS;
        boolean clear = GLFW.glfwGetKey(window, GLFW.GLFW_KEY_KP_SUBTRACT) == GLFW.GLFW_PRESS;
        if (selfBed.is("Manual") && mc.player != null && mc.level != null && mc.screen == null
                && mc.isWindowActive() && mc.getOverlay() == null) {
            if (clear && !clearDown) {
                manualBed = null;
                clearTarget();
                mc.player.displayClientMessage(Component.literal("Fucker: Self Bed cleared; mining paused"), true);
            } else if (mark && !markDown) {
                // The frame's hitResult can be aimed by a different module's silent rotation.
                Vec3 eyes = mc.player.getEyePosition();
                Vec3 end = eyes.add(mc.player.getLookAngle().scale(mc.player.blockInteractionRange()));
                BlockHitResult hit = mc.level.clip(new ClipContext(eyes, end,
                        ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
                BlockPos selected = null;
                if (hit.getType() == HitResult.Type.BLOCK
                        && mc.level.getBlockState(hit.getBlockPos()).getBlock() instanceof BedBlock) {
                    selected = hit.getBlockPos();
                }
                if (selected != null) {
                    manualBed = bedHead(selected, mc.level.getBlockState(selected));
                    clearTarget();
                }
                mc.player.displayClientMessage(Component.literal(selected == null
                        ? "Fucker: aim at your bed before marking" : "Fucker: Self Bed marked"), true);
            }
        }
        markDown = mark;
        clearDown = clear;
    }

    /** Capture the old position on the game thread before the teleport is applied. */
    public static void observePositionBefore(ClientboundPlayerPositionPacket packet) {
        Fucker module = ModuleManager.getInstance().getModule(Fucker.class);
        if (module == null || mc.player == null || mc.level == null) return;
        module.synchronizeBedWorld();
        if (!module.selfBed.is("SpawnLocation")) return;
        Vec3 destination = PositionMoveRotation.calculateAbsolute(PositionMoveRotation.of(mc.player),
                packet.change(), packet.relatives()).position();
        if (destination.distanceToSqr(mc.player.position()) > 16 * 16) {
            module.spawnPosition = destination;
            if (module.isEnabled()) module.clearTarget();
        }
    }

    public static void render(RenderLevelStageEvent.AfterLevel event) {
        Fucker module = ModuleManager.getInstance().getModule(Fucker.class);
        if (module == null || !module.isEnabled() || !module.targetRendering.isEnabled()
                || module.target == null || module.session != mc.player || module.sessionLevel != mc.level
                || mc.player == null || mc.level == null || mc.options.hideGui || !module.canOperate()) return;
        VoxelShape shape = module.shape(module.target.pos);
        if (shape.isEmpty()) return;
        float completed = 0;
        if (module.progress.isEnabled()) {
            if (module.packetMining.isTracking(module.target.pos)) completed = module.packetMining.progress();
            else if (module.miningPos != null && mc.gameMode != null)
                completed = Math.clamp((mc.gameMode.getDestroyStage() + 1) / 10f, 0f, 1f);
        }
        RenderUtils.drawWorldBox(event, shape.bounds().move(module.target.pos), module.color.getColor(), true,
                completed > 0 ? completed : 1, completed > 0 ? 0.28f : 0.12f);
    }
}
