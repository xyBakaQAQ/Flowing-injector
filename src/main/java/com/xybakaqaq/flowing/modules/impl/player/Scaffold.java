package com.xybakaqaq.flowing.modules.impl.player;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.utils.KeyUtil;
import com.xybakaqaq.flowing.utils.ScaffoldGeometry;
import com.xybakaqaq.flowing.utils.rotations.MovementFix;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;
import com.xybakaqaq.flowing.utils.rotations.ScaffoldRotationState;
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

/** Places full, stable blocks beneath the player through vanilla interaction/prediction. */
public class Scaffold extends Module {
    private final BooleanSetting autoSwitch = addSetting(new BooleanSetting("AutoSwitch", true));
    private final BooleanSetting keepY = addSetting(new BooleanSetting("KeepY", false));
    private final NumberSetting delay = addSetting(new NumberSetting("DelayTicks", 0, 0, 10, 1));
    private final BooleanSetting swing = addSetting(new BooleanSetting("Swing", true));
    private final BooleanSetting rotations = addSetting(new BooleanSetting("Rotations", true));
    private final NumberSetting horizontalTurnSpeed = addSetting(new NumberSetting("HorizontalTurnSpeed", 30, 1, 180, 1));
    private final NumberSetting verticalTurnSpeed = addSetting(new NumberSetting("VerticalTurnSpeed", 30, 1, 180, 1));
    private final NumberSetting ticksUntilReset = addSetting(new NumberSetting("TicksUntilReset", 5, 1, 30, 1));
    private final NumberSetting resetThreshold = addSetting(new NumberSetting("ResetThreshold", 2, 1, 10, 0.5));
    private final ModeSetting movementFix = addSetting(new ModeSetting("MovementFix", "Silent", "Off", "Strict", "Silent"));
    private final BooleanSetting edgeSneak = addSetting(new BooleanSetting("EdgeSneak", true));
    private final BooleanSetting disableSprint = addSetting(new BooleanSetting("DisableSprint", true));

    private LocalPlayer session;
    private int initialY;
    private int nextPlaceTick;
    private int previousSlot = -1;
    private int selectedSlot = -1;
    private boolean forcingSneak;
    private boolean suppressingSprint;
    private final ScaffoldRotationState rotationState = new ScaffoldRotationState();

    public Scaffold() {
        super("Scaffold", "Automatically builds a bridge beneath you", Category.PLAYER);
        for (var setting : getSettings()) {
            setting.inGroup(setting == rotations || setting == movementFix
                    || setting == horizontalTurnSpeed || setting == verticalTurnSpeed
                    || setting == ticksUntilReset || setting == resetThreshold ? "Rotation"
                    : setting == edgeSneak || setting == disableSprint ? "Safety" : "Placement");
        }
        movementFix.visibleWhen(rotations::isEnabled);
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
            return;
        }

        if (!rotations.isEnabled()) rotationState.clear();

        if (disableSprint.isEnabled()) {
            mc.options.keySprint.setDown(false);
            mc.player.setSprinting(false);
            suppressingSprint = true;
        } else releaseSprint();
        int y = keepY.isEnabled() ? initialY : Mth.floor(mc.player.getY()) - 1;
        Placement placement = findPlacement(y);
        if (placement != null) {
            Rotation desired = new Rotation(mc.player.getEyePosition(), placement.hit.getLocation());
            if (rotations.isEnabled()) {
                rotationState.refresh(desired, mc.player.tickCount, ticksUntilReset.getValue().intValue());
            }
            Rotation aim = rotations.isEnabled() ? RotationManager.getLastSentRotation() : Rotation.player();
            BlockHitResult hit = aim == null ? null : rayTrace(aim);
            if (matches(hit, placement) && mc.player.tickCount >= nextPlaceTick) {
                selectSlot(placement.slot);
                ItemStack stack = mc.player.getItemInHand(placement.hand);
                var context = new BlockPlaceContext(mc.player, placement.hand, stack, hit);
                if (context.canPlace() && context.getClickedPos().equals(placement.target)) {
                    var result = mc.gameMode.useItemOn(mc.player, placement.hand, hit);
                    if (result.consumesAction() && swing.isEnabled()) mc.player.swing(placement.hand);
                    nextPlaceTick = mc.player.tickCount + delay.getValue().intValue() + 1;
                }
            }
        }
        maintainRotation();
        updateEdgeSneak();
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

    private Placement findPlacement(int y) {
        Vec3 eyes = mc.player.getEyePosition();
        double reach = mc.player.blockInteractionRange();
        for (BlockPos target : ScaffoldGeometry.targets(mc.player.position(), mc.player.getDeltaMovement(), y)) {
            if (mc.level.isOutsideBuildHeight(target) || !mc.level.getWorldBorder().isWithinBounds(target)
                    || !mc.level.getBlockState(target).canBeReplaced()) continue;
            int slot = findBlockSlot(target);
            InteractionHand hand = slot == -2 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            if (slot == -1) continue;
            for (Direction offset : Direction.values()) {
                BlockPos support = target.relative(offset);
                var state = mc.level.getBlockState(support);
                if (state.canBeReplaced() || state.getMenuProvider(mc.level, support) != null) continue;
                var shape = state.getCollisionShape(mc.level, support);
                if (shape.isEmpty()) continue;
                Direction face = offset.getOpposite();
                Vec3 point = ScaffoldGeometry.facePoint(support, shape.bounds(), face);
                if (eyes.distanceToSqr(point) > reach * reach) continue;
                BlockHitResult hit = mc.level.clip(new ClipContext(eyes, point, ClipContext.Block.OUTLINE,
                        ClipContext.Fluid.NONE, mc.player));
                if (hit.getType() == HitResult.Type.BLOCK && hit.getBlockPos().equals(support)
                        && hit.getDirection() == face && !hit.isInside()) {
                    ItemStack stack = slot == -2 ? mc.player.getOffhandItem() : mc.player.getInventory().getItem(slot);
                    var context = new BlockPlaceContext(mc.player, hand, stack, hit);
                    if (context.canPlace() && context.getClickedPos().equals(target)) {
                        return new Placement(target, hit, slot, hand);
                    }
                }
            }
        }
        return null;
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
        Vec3 motion = mc.player.getDeltaMovement();
        Vec3 direction = new Vec3(motion.x, 0, motion.z);
        if (direction.lengthSqr() < 1.0E-5) {
            int forward = (mc.options.keyUp.isDown() ? 1 : 0) - (mc.options.keyDown.isDown() ? 1 : 0);
            int sideways = (mc.options.keyLeft.isDown() ? 1 : 0) - (mc.options.keyRight.isDown() ? 1 : 0);
            double yaw = Math.toRadians(mc.player.getYRot());
            direction = new Vec3(sideways * Math.cos(yaw) - forward * Math.sin(yaw), 0,
                    forward * Math.cos(yaw) + sideways * Math.sin(yaw));
        }
        direction = direction.normalize().scale(0.3);
        AABB support = mc.player.getBoundingBox().move(direction.x, -0.55, direction.z).deflate(0.05, 0, 0.05);
        if (mc.level.noCollision(mc.player, support)) {
            mc.options.keyShift.setDown(true);
            forcingSneak = true;
        } else releaseSneak();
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

    private record Placement(BlockPos target, BlockHitResult hit, int slot, InteractionHand hand) {}
}
