package com.xybakaqaq.flowing.modules.impl.player;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ColorSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.input.KeyUtil;
import com.xybakaqaq.flowing.utils.inventory.SilentHotbar;
import com.xybakaqaq.flowing.utils.render.RenderUtils;
import com.xybakaqaq.flowing.utils.rotations.MovementFix;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;
import com.xybakaqaq.flowing.utils.rotations.RotationSmoothing;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

/** LB-style self enclosure, with hardness-based block selection and shortest support paths. */
public final class BlockIn extends Module {
    private final BooleanSetting disableOnFinish = addSetting(new BooleanSetting("DisableOnFinish", true));
    private final BooleanSetting disableOnMove = addSetting(new BooleanSetting("DisableOnMove", true));
    private final ModeSetting placeOrder = addSetting(new ModeSetting("PlaceOrder", "Normal", "Normal", "Random", "BottomTop", "TopBottom"));
    private final BooleanSetting avoidBroken = addSetting(new BooleanSetting("AvoidBrokenBlocks", true));
    private final NumberSetting brokenWindow = addSetting(new NumberSetting("BrokenBlockWindow", 1000, 0, 10000, 50));
    private final NumberSetting range = addSetting(new NumberSetting("Range", 4.5, 1, 6, 0.1));
    private final NumberSetting delay = addSetting(new NumberSetting("DelayTicks", 1, 0, 20, 1));
    private final BooleanSetting throughWalls = addSetting(new BooleanSetting("ThroughWalls", true));
    private final BooleanSetting autoSwitch = addSetting(new BooleanSetting("AutoSwitch", true));
    private final BooleanSetting silent = addSetting(new BooleanSetting("Silent", true));
    private final NumberSetting slotResetDelay = addSetting(new NumberSetting("SlotResetDelay", 5, 0, 40, 1));
    private final BooleanSetting swing = addSetting(new BooleanSetting("Swing", true));
    private final BooleanSetting support = addSetting(new BooleanSetting("Support", true));
    private final NumberSetting supportDepth = addSetting(new NumberSetting("SupportDepth", 4, 1, 12, 1));
    private final NumberSetting supportDelay = addSetting(new NumberSetting("SupportDelay", 500, 0, 1000, 50));
    private final BooleanSetting rotations = addSetting(new BooleanSetting("Rotations", true));
    private final NumberSetting horizontalSpeed = addSetting(new NumberSetting("HorizontalTurnSpeed", 180, 1, 180, 1));
    private final NumberSetting verticalSpeed = addSetting(new NumberSetting("VerticalTurnSpeed", 180, 1, 180, 1));
    private final ModeSetting movementFix = addSetting(new ModeSetting("MovementFix", "Silent", "Off", "Strict", "Silent"));
    private final BooleanSetting render = addSetting(new BooleanSetting("Render", true));
    private final ColorSetting color = addSetting(new ColorSetting("Color", 0xFF6EAAFF));
    private final RotationSmoothing smoothing;

    private LocalPlayer session;
    private ClientLevel level;
    private BlockPos anchor;
    private Direction firstSide;
    private boolean clockwise;
    private int nextPlaceTick;
    private int previousSlot = -1;
    private int selectedSlot = -1;
    private int updatedAt = Integer.MIN_VALUE;
    private long nextSupportSearch;
    private BlockPos supportTarget;
    private Plan target;
    private final Map<BlockPos, Long> recentlyBroken = new HashMap<>();

    private record Plan(BlockPos pos, BlockHitResult hit, Rotation rotation, int slot) {}
    private record SearchNode(BlockPos pos, int depth) {}

    public BlockIn() {
        super("BlockIn", "Build a protective enclosure around yourself", Category.PLAYER);
        for (var setting : List.of(disableOnFinish, disableOnMove, placeOrder, avoidBroken, brokenWindow)) setting.inGroup("Enclosure");
        for (var setting : List.of(range, delay, throughWalls, autoSwitch, silent, slotResetDelay, swing)) setting.inGroup("Placement");
        for (var setting : List.of(support, supportDepth, supportDelay)) setting.inGroup("Support");
        for (var setting : List.of(rotations, horizontalSpeed, verticalSpeed, movementFix)) setting.inGroup("Rotation");
        render.inGroup("Rendering");
        color.inGroup("Rendering").visibleWhen(render::isEnabled);
        brokenWindow.visibleWhen(avoidBroken::isEnabled);
        silent.visibleWhen(autoSwitch::isEnabled);
        slotResetDelay.visibleWhen(() -> autoSwitch.isEnabled() && silent.isEnabled());
        supportDepth.visibleWhen(support::isEnabled);
        supportDelay.visibleWhen(support::isEnabled);
        horizontalSpeed.visibleWhen(rotations::isEnabled);
        verticalSpeed.visibleWhen(rotations::isEnabled);
        movementFix.visibleWhen(rotations::isEnabled);
        smoothing = new RotationSmoothing(this::addSetting, rotations::isEnabled, "Rotation");
    }

    @Override public boolean runsBeforeTick() { return true; }
    @Override public boolean isPersistentlyEnabled() { return false; }

    @Override protected void onEnable() {
        clear();
        session = mc.player;
        level = mc.level;
        if (session != null) {
            anchor = session.blockPosition().immutable();
            firstSide = session.getDirection();
            clockwise = ThreadLocalRandom.current().nextBoolean();
        }
    }

    @Override protected void onDisable() { clear(); }

    private void clear() {
        restoreSlot();
        target = null;
        supportTarget = null;
        anchor = null;
        session = null;
        level = null;
        nextPlaceTick = 0;
        nextSupportSearch = 0;
        updatedAt = Integer.MIN_VALUE;
        recentlyBroken.clear();
    }

    @Override public void onTick() {
        target = null;
        if (mc.player == null || mc.level == null || session != mc.player || level != mc.level || anchor == null) {
            setEnabled(false);
            return;
        }
        BlockPos current = mc.player.blockPosition();
        if (!current.equals(anchor) && !current.equals(anchor.above())) {
            if (disableOnMove.isEnabled()) { setEnabled(false); return; }
            anchor = current.immutable();
            supportTarget = null;
            nextSupportSearch = 0;
        }
        if (mc.gameMode == null || mc.getConnection() == null || !mc.player.isAlive() || mc.player.isSpectator()
                || mc.player.isPassenger() || mc.screen != null || mc.isPaused() || !mc.isWindowActive()
                || mc.getOverlay() != null || mc.player.isUsingItem() || Scaffold.isPlacing()
                || KeyUtil.isPhysicalKeyPressed(mc, mc.options.keyAttack)) {
            restoreSlot();
            return;
        }
        long now = System.currentTimeMillis();
        recentlyBroken.entrySet().removeIf(entry -> entry.getValue() <= now);
        List<BlockPos> positions = enclosurePositions();
        List<BlockPos> missing = positions.stream().filter(this::replaceable).filter(pos -> !isRecentlyBroken(pos)).toList();
        if (missing.isEmpty()) {
            restoreSlot();
            if (disableOnFinish.isEnabled() && mc.player.tickCount >= nextPlaceTick) setEnabled(false);
            return;
        }
        for (BlockPos pos : missing) {
            target = findPlacement(pos, false);
            if (target != null) break;
        }
        if (target == null && support.isEnabled()) {
            if (supportTarget != null && !isRecentlyBroken(supportTarget)) target = findPlacement(supportTarget, true);
            if (target == null && now >= nextSupportSearch) {
                nextSupportSearch = now + supportDelay.getValue().longValue();
                Set<BlockPos> structure = new HashSet<>(positions);
                for (BlockPos pos : missing) {
                    target = findSupport(pos, structure);
                    if (target != null) { supportTarget = target.pos; break; }
                }
            }
        }
        if (target == null) { restoreSlot(); return; }
        updatedAt = mc.player.tickCount;
        if (rotations.isEnabled()) {
            MovementFix fix = movementFix.is("Off") ? MovementFix.OFF : movementFix.is("Strict") ? MovementFix.STRICT : MovementFix.SILENT;
            smoothing.aim(target.rotation, horizontalSpeed.getValue().floatValue(), verticalSpeed.getValue().floatValue(), 60, fix);
            RotationManager.advanceForPlacement();
        }
        Rotation sent = rotations.isEnabled() ? RotationManager.getLastSentRotation() : Rotation.player();
        BlockHitResult hit = verifiedHit(target, sent);
        if (hit == null || mc.player.tickCount < nextPlaceTick || !selectSlot(target.slot)) return;
        InteractionHand hand = target.slot == -2 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        if (!canPlace(stack(target.slot), hand, hit, target.pos)) return;
        var result = mc.gameMode.useItemOn(mc.player, hand, hit);
        if (result.consumesAction()) {
            if (swing.isEnabled()) mc.player.swing(hand);
            nextPlaceTick = mc.player.tickCount + delay.getValue().intValue() + 1;
            supportTarget = null;
            nextSupportSearch = 0;
        }
    }

    private List<BlockPos> enclosurePositions() {
        int height = Mth.ceil(mc.player.getBbHeight());
        Set<BlockPos> positions = new LinkedHashSet<>();
        positions.add(anchor.below());
        Direction side = firstSide;
        for (int i = 0; i < 4; i++) {
            for (int y = 0; y < height; y++) positions.add(anchor.relative(side).above(y));
            side = clockwise ? side.getClockWise() : side.getCounterClockWise();
        }
        positions.add(anchor.above(height));
        List<BlockPos> result = new ArrayList<>(positions);
        if (placeOrder.is("Random")) Collections.shuffle(result);
        else if (placeOrder.is("BottomTop")) result.sort(Comparator.comparingInt(BlockPos::getY));
        else if (placeOrder.is("TopBottom")) result.sort(Comparator.<BlockPos>comparingInt(BlockPos::getY).reversed());
        return result;
    }

    private Plan findSupport(BlockPos destination, Set<BlockPos> structure) {
        ArrayDeque<SearchNode> queue = new ArrayDeque<>();
        Set<BlockPos> visited = new HashSet<>();
        visited.add(destination);
        queue.add(new SearchNode(destination, 0));
        while (!queue.isEmpty()) {
            SearchNode node = queue.removeFirst();
            if (!node.pos.equals(destination)) {
                Plan placement = findPlacement(node.pos, true);
                if (placement != null) return placement;
            }
            if (node.depth >= supportDepth.getValue().intValue()) continue;
            for (Direction side : Direction.values()) {
                BlockPos pos = node.pos.relative(side);
                if (structure.contains(pos) || !visited.add(pos) || !replaceable(pos) || isRecentlyBroken(pos)
                        || Vec3.atCenterOf(pos).distanceToSqr(mc.player.getEyePosition()) > effectiveRange() * effectiveRange()
                        || findSlot(pos, true) == -1) continue;
                queue.addLast(new SearchNode(pos, node.depth + 1));
            }
        }
        return null;
    }

    private Plan findPlacement(BlockPos pos, boolean helping) {
        if (!replaceable(pos) || isRecentlyBroken(pos)) return null;
        int slot = findSlot(pos, helping);
        if (slot == -1) return null;
        InteractionHand hand = slot == -2 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        Vec3 eyes = mc.player.getEyePosition();
        Rotation reference = RotationManager.getLastSentRotation();
        if (reference == null) reference = Rotation.player();
        Plan best = null;
        double bestFacing = Double.NEGATIVE_INFINITY;
        double bestAngle = Double.POSITIVE_INFINITY;
        for (Direction face : Direction.values()) {
            for (BlockPos clicked : List.of(pos.relative(face.getOpposite()), pos)) {
                if (!mc.level.hasChunkAt(clicked) || mc.level.getBlockState(clicked).getMenuProvider(mc.level, clicked) != null) continue;
                for (AABB shape : mc.level.getBlockState(clicked).getShape(mc.level, clicked, CollisionContext.of(mc.player)).toAabbs()) {
                    Vec3 center = shape.getCenter();
                    Vec3 point = switch (face.getAxis()) {
                        case X -> new Vec3(face == Direction.WEST ? shape.minX : shape.maxX, center.y, center.z);
                        case Y -> new Vec3(center.x, face == Direction.DOWN ? shape.minY : shape.maxY, center.z);
                        case Z -> new Vec3(center.x, center.y, face == Direction.NORTH ? shape.minZ : shape.maxZ);
                    };
                    point = point.add(Vec3.atLowerCornerOf(clicked));
                    Vec3 toEye = eyes.subtract(point);
                    if (toEye.lengthSqr() > effectiveRange() * effectiveRange()) continue;
                    double facing = (toEye.x * face.getStepX() + toEye.y * face.getStepY() + toEye.z * face.getStepZ())
                            / Math.max(1.0E-9, toEye.length());
                    if (facing < 0 && !throughWalls.isEnabled()) continue;
                    BlockHitResult hit = new BlockHitResult(point, face, clicked, false);
                    if (!canPlace(stack(slot), hand, hit, pos)) continue;
                    Rotation rotation = new Rotation(eyes, point);
                    Plan plan = new Plan(pos, hit, rotation, slot);
                    if (verifiedHit(plan, rotation) == null) continue;
                    double angle = reference.distanceTo(rotation);
                    if (facing > bestFacing || facing == bestFacing && angle < bestAngle) {
                        best = plan;
                        bestFacing = facing;
                        bestAngle = angle;
                    }
                }
            }
        }
        return best;
    }

    private BlockHitResult verifiedHit(Plan plan, Rotation rotation) {
        if (rotation == null) return null;
        Vec3 eyes = mc.player.getEyePosition();
        Vec3 end = eyes.add(Vec3.directionFromRotation(rotation.pitch(), rotation.yaw()).scale(effectiveRange()));
        BlockHitResult actual = mc.level.clip(new ClipContext(eyes, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
        if (actual.getType() == HitResult.Type.BLOCK && actual.getBlockPos().equals(plan.hit.getBlockPos())
                && actual.getDirection() == plan.hit.getDirection()) return actual;
        // LB's constructed-hit fallback is bounded by the shared range and a reached rotation.
        return throughWalls.isEnabled() && rotation.distanceTo(plan.rotation) <= 2
                && eyes.distanceToSqr(plan.hit.getLocation()) <= effectiveRange() * effectiveRange() ? plan.hit : null;
    }

    private boolean canPlace(ItemStack stack, InteractionHand hand, BlockHitResult hit, BlockPos pos) {
        if (!(stack.getItem() instanceof BlockItem item) || !item.getBlock().isEnabled(mc.level.enabledFeatures())) return false;
        BlockPlaceContext context = item.updatePlacementContext(new BlockPlaceContext(mc.player, hand, stack, hit));
        return context != null && context.canPlace() && context.getClickedPos().equals(pos);
    }

    private boolean replaceable(BlockPos pos) {
        return mc.level.hasChunkAt(pos) && !mc.level.isOutsideBuildHeight(pos)
                && mc.level.getWorldBorder().isWithinBounds(pos) && mc.level.getBlockState(pos).canBeReplaced();
    }

    private boolean isRecentlyBroken(BlockPos pos) {
        return avoidBroken.isEnabled() && recentlyBroken.containsKey(pos);
    }

    private double effectiveRange() { return Math.min(range.getValue(), mc.player.blockInteractionRange()); }
    private ItemStack stack(int slot) { return slot == -2 ? mc.player.getOffhandItem() : mc.player.getInventory().getItem(slot); }

    private int findSlot(BlockPos pos, boolean helping) {
        int best = -1;
        double bestHardness = helping ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        for (int i = -2; i < 9; i++) {
            if (i == -1 || !autoSwitch.isEnabled() && i >= 0 && i != mc.player.getInventory().getSelectedSlot()) continue;
            ItemStack stack = stack(i);
            if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem item) || item.getBlock() instanceof FallingBlock
                    || mc.player.getCooldowns().isOnCooldown(stack)) continue;
            var state = item.getBlock().defaultBlockState();
            if (state.hasBlockEntity() || !state.isCollisionShapeFullBlock(mc.level, pos) || !state.canSurvive(mc.level, pos)
                    || !mc.level.isUnobstructed(state, pos, CollisionContext.of(mc.player))) continue;
            double hardness = state.getDestroySpeed(mc.level, pos);
            if (best == -1 || (helping ? hardness < bestHardness : hardness > bestHardness)) {
                best = i;
                bestHardness = hardness;
            }
        }
        return best;
    }

    private boolean selectSlot(int slot) {
        if (slot == -2) { restoreSlot(); return true; }
        if (!autoSwitch.isEnabled()) { restoreSlot(); return slot == mc.player.getInventory().getSelectedSlot(); }
        if (silent.isEnabled()) {
            restoreVisibleSlot();
            return SilentHotbar.select(this, slot, slotResetDelay.getValue().intValue());
        }
        SilentHotbar.reset(this);
        int current = mc.player.getInventory().getSelectedSlot();
        if (previousSlot != -1 && current != selectedSlot) previousSlot = selectedSlot = -1;
        if (current != slot) {
            if (previousSlot == -1) previousSlot = current;
            selectedSlot = slot;
        }
        return SilentHotbar.selectVisible(slot);
    }

    private void restoreVisibleSlot() {
        if (session != null && mc.player == session && mc.level == level && previousSlot >= 0
                && session.getInventory().getSelectedSlot() == selectedSlot) {
            session.getInventory().setSelectedSlot(previousSlot);
        }
        previousSlot = selectedSlot = -1;
    }

    private void restoreSlot() { SilentHotbar.reset(this); restoreVisibleSlot(); }

    public static void observeBroken(BlockPos pos) {
        ClientLevel capturedLevel = mc.level;
        Runnable record = () -> {
            BlockIn module = ModuleManager.getInstance().getModule(BlockIn.class);
            if (module != null && module.isEnabled() && module.avoidBroken.isEnabled() && module.level == capturedLevel) {
                module.recentlyBroken.put(pos.immutable(), System.currentTimeMillis() + module.brokenWindow.getValue().longValue());
            }
        };
        if (mc.isSameThread()) record.run(); else mc.execute(record);
    }

    public static boolean isPlacing() {
        BlockIn module = ModuleManager.getInstance().getModule(BlockIn.class);
        return module != null && module.isEnabled() && module.target != null && module.session == mc.player
                && module.level == mc.level && mc.player != null && mc.player.tickCount - module.updatedAt >= 0
                && mc.player.tickCount - module.updatedAt <= 1;
    }

    public static void render(RenderLevelStageEvent.AfterLevel event) {
        BlockIn module = ModuleManager.getInstance().getModule(BlockIn.class);
        if (module != null && module.render.isEnabled() && isPlacing()) {
            RenderUtils.drawWorldBox(event, new AABB(module.target.pos), module.color.getColor(), true, 1, 0.12f);
        }
    }
}
