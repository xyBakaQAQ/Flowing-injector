package com.xybakaqaq.flowing.modules.impl.player;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.network.PacketInterceptor;
import com.xybakaqaq.flowing.utils.KeyUtil;
import com.xybakaqaq.flowing.utils.ScaffoldMovementPlanner;
import com.xybakaqaq.flowing.utils.ScaffoldPlacementSearch;
import com.xybakaqaq.flowing.utils.rotations.MovementFix;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;
import com.xybakaqaq.flowing.utils.rotations.ScaffoldRotationState;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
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

/** Places full, stable blocks beneath the player through vanilla interaction/prediction. */
public class Scaffold extends Module {
    private final BooleanSetting autoSwitch = addSetting(new BooleanSetting("AutoSwitch", true));
    private final BooleanSetting keepY = addSetting(new BooleanSetting("KeepY", false));
    private final NumberSetting delay = addSetting(new NumberSetting("DelayTicks", 0, 0, 10, 1));
    private final BooleanSetting swing = addSetting(new BooleanSetting("Swing", true));
    private final BooleanSetting rotations = addSetting(new BooleanSetting("Rotations", true));
    private final ModeSetting rotationMode = addSetting(new ModeSetting("RotationMode", "Stabilized",
            "Stabilized", "NearestRotation", "Center"));
    private final BooleanSetting prediction = addSetting(new BooleanSetting("Prediction", true));
    private final NumberSetting bootstrapBackoff = addSetting(new NumberSetting("BootstrapBackoff", 0.2, 0, 0.4, 0.01));
    private final NumberSetting predictionCutoff = addSetting(new NumberSetting("PredictionCutoffDistance", 0.05, 0, 0.3, 0.01));
    private final NumberSetting warmupPlacements = addSetting(new NumberSetting("WarmupPlacements", 2, 0, 4, 1));
    private final NumberSetting horizontalTurnSpeed = addSetting(new NumberSetting("HorizontalTurnSpeed", 180, 1, 180, 1));
    private final NumberSetting verticalTurnSpeed = addSetting(new NumberSetting("VerticalTurnSpeed", 180, 1, 180, 1));
    private final NumberSetting ticksUntilReset = addSetting(new NumberSetting("TicksUntilReset", 5, 1, 30, 1));
    private final NumberSetting resetThreshold = addSetting(new NumberSetting("ResetThreshold", 2, 1, 10, 0.5));
    private final ModeSetting movementFix = addSetting(new ModeSetting("MovementFix", "Silent", "Off", "Strict", "Silent"));
    private final BooleanSetting edgeSneak = addSetting(new BooleanSetting("EdgeSneak", false));
    private final BooleanSetting disableSprint = addSetting(new BooleanSetting("DisableSprint", false));

    private LocalPlayer session;
    private int initialY;
    private int nextPlaceTick;
    private int previousSlot = -1;
    private int selectedSlot = -1;
    private boolean forcingSneak;
    private boolean suppressingSprint;
    private final ScaffoldRotationState rotationState = new ScaffoldRotationState();
    private final ScaffoldMovementPlanner planner = new ScaffoldMovementPlanner();

    public Scaffold() {
        super("Scaffold", "Automatically builds a bridge beneath you", Category.PLAYER);
        for (var setting : getSettings()) {
            setting.inGroup(setting == rotations || setting == movementFix || setting == rotationMode
                    || setting == horizontalTurnSpeed || setting == verticalTurnSpeed
                    || setting == ticksUntilReset || setting == resetThreshold ? "Rotation"
                    : setting == edgeSneak || setting == disableSprint ? "Safety"
                    : setting == prediction || setting == bootstrapBackoff || setting == predictionCutoff
                    || setting == warmupPlacements ? "Prediction" : "Placement");
        }
        movementFix.visibleWhen(rotations::isEnabled);
        rotationMode.visibleWhen(rotations::isEnabled);
        for (var setting : new NumberSetting[]{bootstrapBackoff, predictionCutoff, warmupPlacements}) {
            setting.visibleWhen(prediction::isEnabled);
        }
        for (var setting : new NumberSetting[]{horizontalTurnSpeed, verticalTurnSpeed, ticksUntilReset, resetThreshold}) {
            setting.visibleWhen(rotations::isEnabled);
        }
    }

    @Override
    public boolean runsBeforeTick() { return true; }

    @Override
    protected void onEnable() { resetSession(); }

    @Override
    protected void onDisable() {
        releaseSneak();
        releaseSprint();
        restoreSlot();
        resetSession();
    }

    private void resetSession() {
        session = null;
        previousSlot = selectedSlot = -1;
        nextPlaceTick = 0;
        rotationState.clear();
        planner.reset();
    }

    @Override
    public void onTick() {
        if (mc.player != session) {
            releaseSneak();
            releaseSprint();
            resetSession();
            session = mc.player;
            if (session != null) initialY = Mth.floor(session.getY()) - 1;
        }
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.getConnection() == null
                || mc.screen != null || mc.player.isSpectator() || mc.player.isPassenger()
                || mc.player.getAbilities().flying || mc.player.isInWater() || mc.player.isInLava()
                || mc.player.isFallFlying() || mc.player.isUsingItem() || mc.options.keyAttack.isDown()) {
            releaseSneak();
            releaseSprint();
            restoreSlot();
            rotationState.clear();
            planner.reset();
            return;
        }

        if (!rotations.isEnabled()) rotationState.clear();

        if (disableSprint.isEnabled()) {
            mc.options.keySprint.setDown(false);
            mc.player.setSprinting(false);
            suppressingSprint = true;
        } else releaseSprint();
        int y = keepY.isEnabled() ? initialY : Mth.floor(mc.player.getY()) - 1;
        Vec3 predicted = planner.update(mc.player, mc.level, movementDirection(), y,
                prediction.isEnabled(), bootstrapBackoff.getValue(), predictionCutoff.getValue(),
                warmupPlacements.getValue().intValue());
        Placement placement = findPlacement(y, predicted);
        if (placement != null) {
            if (rotations.isEnabled()) {
                rotationState.refresh(placement.rotation, mc.player.tickCount, ticksUntilReset.getValue().intValue());
            }
        }
        maintainRotation();
        Rotation aim = rotations.isEnabled() ? RotationManager.advanceForPlacement() : Rotation.player();
        if (placement != null) {
            BlockHitResult hit = aim == null ? null : rayTrace(aim);
            if (matches(hit, placement) && mc.player.tickCount >= nextPlaceTick) {
                selectSlot(placement.slot);
                ItemStack stack = mc.player.getItemInHand(placement.hand);
                var context = new BlockPlaceContext(mc.player, placement.hand, stack, hit);
                if (context.canPlace() && context.getClickedPos().equals(placement.target)) {
                    if (rotations.isEnabled()) sendPlacementRotation(aim);
                    var result = mc.gameMode.useItemOn(mc.player, placement.hand, hit);
                    if (result.consumesAction()) {
                        if (!mc.level.getBlockState(placement.target).canBeReplaced()) {
                            planner.trackPlaced(placement.target, mc.player.position());
                        }
                        if (swing.isEnabled()) mc.player.swing(placement.hand);
                    }
                    nextPlaceTick = mc.player.tickCount + delay.getValue().intValue() + 1;
                }
            }
        }
        updateEdgeSneak();
    }

    private void sendPlacementRotation(Rotation rotation) {
        Rotation lastSent = RotationManager.getLastSentRotation();
        if (lastSent != null && lastSent.distanceTo(rotation) <= 1.0E-6) return;
        // Flush the exact ray-tested angle before the placement packet reaches the server.
        PacketInterceptor.sendSilently(new ServerboundMovePlayerPacket.PosRot(
                mc.player.getX(), mc.player.getY(), mc.player.getZ(), rotation.yaw(), rotation.pitch(),
                mc.player.onGround(), mc.player.horizontalCollision));
        RotationManager.markSent(rotation);
    }

    private void maintainRotation() {
        if (!rotations.isEnabled()) return;
        Rotation next = rotationState.target(mc.player.tickCount, RotationManager.getSentRotation(),
                Rotation.player(), resetThreshold.getValue());
        if (next != null) {
            RotationManager.setLinearTarget(next, horizontalTurnSpeed.getValue().floatValue(),
                    verticalTurnSpeed.getValue().floatValue(), 100, correction());
        }
    }

    private MovementFix correction() {
        return movementFix.is("Off") ? MovementFix.OFF
                : movementFix.is("Strict") ? MovementFix.STRICT : MovementFix.SILENT;
    }

    private Placement findPlacement(int y, Vec3 predicted) {
        Rotation reference = rotations.isEnabled() ? RotationManager.getLastSentRotation() : Rotation.player();
        if (reference == null) reference = Rotation.player();
        // A future eye prepares the rotation. The actual eye is used only in onTick's click check.
        Vec3 predictedEyes = predicted.add(0, mc.player.getEyeHeight(), 0);
        var slots = new java.util.HashMap<BlockPos, Integer>();
        var plan = ScaffoldPlacementSearch.find(mc.level, predicted, predictedEyes, y, planner.line(),
                reference, rotationMode.getValue(), CollisionContext.of(mc.player), mc.player.blockInteractionRange(),
                target -> {
                    if (mc.level.isOutsideBuildHeight(target) || !mc.level.getWorldBorder().isWithinBounds(target)
                            || !mc.level.getBlockState(target).canBeReplaced()) return false;
                    int slot = findBlockSlot(target);
                    if (slot == -1) return false;
                    slots.put(target, slot);
                    return true;
                }, (target, hit) -> {
                    if (mc.level.getBlockState(hit.getBlockPos()).getMenuProvider(mc.level, hit.getBlockPos()) != null) return false;
                    int slot = slots.get(target);
                    InteractionHand hand = slot == -2 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
                    ItemStack stack = slot == -2 ? mc.player.getOffhandItem() : mc.player.getInventory().getItem(slot);
                    var context = new BlockPlaceContext(mc.player, hand, stack, hit);
                    return context.canPlace() && context.getClickedPos().equals(target);
                });
        if (plan == null) return null;
        int slot = slots.get(plan.target());
        return new Placement(plan.target(), plan.hit(), plan.rotation(), slot,
                slot == -2 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
    }

    private int findBlockSlot(BlockPos target) {
        int current = mc.player.getInventory().getSelectedSlot();
        if (usable(mc.player.getMainHandItem(), target)) return current;
        if (usable(mc.player.getOffhandItem(), target)) return -2;
        if (!autoSwitch.isEnabled()) return -1;
        int best = -1, count = 0;
        for (int slot = 0; slot < 9; slot++) {
            ItemStack stack = mc.player.getInventory().getItem(slot);
            if (stack.getCount() > count && usable(stack, target)) {
                best = slot;
                count = stack.getCount();
            }
        }
        return best;
    }

    private boolean usable(ItemStack stack, BlockPos target) {
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem item)
                || item.getBlock() instanceof FallingBlock || mc.player.getCooldowns().isOnCooldown(stack)) return false;
        var state = item.getBlock().defaultBlockState();
        return !state.hasBlockEntity() && state.isCollisionShapeFullBlock(mc.level, target)
                && state.canSurvive(mc.level, target)
                && mc.level.isUnobstructed(state, target, CollisionContext.of(mc.player));
    }

    private BlockHitResult rayTrace(Rotation rotation) {
        Vec3 eyes = mc.player.getEyePosition();
        Vec3 end = eyes.add(Vec3.directionFromRotation(rotation.pitch(), rotation.yaw())
                .scale(mc.player.blockInteractionRange()));
        return mc.level.clip(new ClipContext(eyes, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, mc.player));
    }

    private boolean matches(BlockHitResult hit, Placement placement) {
        return hit != null && hit.getType() == HitResult.Type.BLOCK && !hit.isInside()
                && hit.getBlockPos().equals(placement.hit.getBlockPos())
                && hit.getDirection() == placement.hit.getDirection();
    }

    private void selectSlot(int slot) {
        if (slot < 0) return; // offhand
        int current = mc.player.getInventory().getSelectedSlot();
        if (previousSlot != -1 && current != selectedSlot) previousSlot = selectedSlot = -1;
        if (slot == current) return;
        if (previousSlot == -1) previousSlot = current;
        mc.player.getInventory().setSelectedSlot(slot);
        selectedSlot = slot;
    }

    private void restoreSlot() {
        if (mc.player != null && mc.player == session && previousSlot >= 0
                && mc.player.getInventory().getSelectedSlot() == selectedSlot) {
            mc.player.getInventory().setSelectedSlot(previousSlot);
        }
        previousSlot = selectedSlot = -1;
    }

    private void updateEdgeSneak() {
        if (!edgeSneak.isEnabled() || !mc.player.onGround()) {
            releaseSneak();
            return;
        }
        Vec3 direction = movementDirection().normalize().scale(0.3);
        AABB support = mc.player.getBoundingBox().move(direction.x, -0.55, direction.z).deflate(0.05, 0, 0.05);
        if (mc.level.noCollision(mc.player, support)) {
            mc.options.keyShift.setDown(true);
            forcingSneak = true;
        } else releaseSneak();
    }

    private Vec3 movementDirection() {
        int forward = (mc.options.keyUp.isDown() ? 1 : 0) - (mc.options.keyDown.isDown() ? 1 : 0);
        int sideways = (mc.options.keyLeft.isDown() ? 1 : 0) - (mc.options.keyRight.isDown() ? 1 : 0);
        if (forward == 0 && sideways == 0) return mc.player.getDeltaMovement().multiply(1, 0, 1);
        double yaw = Math.toRadians(mc.player.getYRot());
        return new Vec3(sideways * Math.cos(yaw) - forward * Math.sin(yaw), 0,
                forward * Math.cos(yaw) + sideways * Math.sin(yaw)).normalize();
    }

    private void releaseSneak() {
        if (!forcingSneak || mc.options == null) return;
        mc.options.keyShift.setDown(KeyUtil.isPhysicalKeyPressed(mc, mc.options.keyShift));
        forcingSneak = false;
    }

    private void releaseSprint() {
        if (!suppressingSprint || mc.options == null) return;
        mc.options.keySprint.setDown(KeyUtil.isPhysicalKeyPressed(mc, mc.options.keySprint));
        suppressingSprint = false;
    }

    public static boolean shouldDisableSprint() {
        Scaffold module = ModuleManager.getInstance().getModule(Scaffold.class);
        return module != null && module.isEnabled() && module.suppressingSprint;
    }

    public static boolean isActive() {
        Scaffold module = ModuleManager.getInstance().getModule(Scaffold.class);
        return module != null && module.isEnabled();
    }

    private record Placement(BlockPos target, BlockHitResult hit, Rotation rotation, int slot, InteractionHand hand) {}
}
