package com.xybakaqaq.flowing.modules.impl.player;

import com.xybakaqaq.flowing.modules.Category;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.settings.BooleanSetting;
import com.xybakaqaq.flowing.modules.settings.ModeSetting;
import com.xybakaqaq.flowing.modules.settings.NumberSetting;
import com.xybakaqaq.flowing.modules.impl.render.ClickGUI;
import com.xybakaqaq.flowing.utils.input.KeyUtil;
import com.xybakaqaq.flowing.utils.inventory.SilentHotbar;
import com.xybakaqaq.flowing.utils.scaffold.ScaffoldMovementPlanner;
import com.xybakaqaq.flowing.utils.scaffold.ScaffoldPlacementSearch;
import com.xybakaqaq.flowing.utils.rotations.MovementFix;
import com.xybakaqaq.flowing.utils.rotations.Rotation;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;
import com.xybakaqaq.flowing.utils.rotations.RotationSmoothing;
import com.xybakaqaq.flowing.utils.scaffold.ScaffoldRotationState;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import java.util.HashMap;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.LivingEntity;

/** Places full, stable blocks beneath the player through vanilla interaction/prediction. */
public class Scaffold extends Module {
    private final BooleanSetting autoSwitch = addSetting(new BooleanSetting("AutoSwitch", true));
    private final BooleanSetting silent = addSetting(new BooleanSetting("Silent", true));
    private final NumberSetting slotResetDelay = addSetting(new NumberSetting("SlotResetDelay", 5, 0, 40, 1));
    private final BooleanSetting keepY = addSetting(new BooleanSetting("KeepY", false));
    private final NumberSetting scanRange = addSetting(new NumberSetting("ScanRange", 4, 1, 6, 1));
    private final BooleanSetting expand = addSetting(new BooleanSetting("Expand", false));
    private final NumberSetting expandLength = addSetting(new NumberSetting("ExpandLength", 4, 1, 10, 1));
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
    private final BooleanSetting stabilizeMovement = addSetting(new BooleanSetting("StabilizeMovement", true));
    private final BooleanSetting disableSprint = addSetting(new BooleanSetting("DisableSprint", false));
    private final BooleanSetting safeWalk = addSetting(new BooleanSetting("SafeWalk", true));
    private final BooleanSetting edgeSneak = addSetting(new BooleanSetting("EdgeSneak", false));
    private final BooleanSetting telly = addSetting(new BooleanSetting("Telly", false));
    private final ModeSetting tellyReset = addSetting(new ModeSetting("TellyReset", "Reset", "Reset", "Reverse"));
    private final NumberSetting straightTicks = addSetting(new NumberSetting("Straight", 0, 0, 5, 1));
    private final NumberSetting minJump = addSetting(new NumberSetting("MinJumpTicks", 0, 0, 10, 1));
    private final NumberSetting maxJump = addSetting(new NumberSetting("MaxJumpTicks", 0, 0, 10, 1));
    private final BooleanSetting aimOnTower = addSetting(new BooleanSetting("AimOnTower", true));
    private final RotationSmoothing smoothing;

    private LocalPlayer session;
    private ClientLevel sessionLevel;
    private boolean lastSilentSelection = true;
    private int initialY;
    private int nextPlaceTick;
    private int previousSlot = -1;
    private int selectedSlot = -1;
    private boolean forcingSneak;
    private boolean preparingPlacement;
    private boolean operating;
    private boolean lastExpand;
    private int groundTicks, airTicks, jumpWait;
    private boolean lastTelly;
    private final ScaffoldRotationState rotationState = new ScaffoldRotationState();
    private final ScaffoldMovementPlanner planner = new ScaffoldMovementPlanner();

    public Scaffold() {
        super("Scaffold", "Automatically builds a bridge beneath you", Category.PLAYER);
        for (var setting : getSettings()) {
            setting.inGroup(setting == rotations || setting == movementFix || setting == rotationMode
                    || setting == horizontalTurnSpeed || setting == verticalTurnSpeed
                    || setting == ticksUntilReset || setting == resetThreshold ? "Rotation"
                    : setting == stabilizeMovement || setting == disableSprint ? "Movement"
                    : setting == edgeSneak || setting == safeWalk ? "Safety"
                    : setting == prediction || setting == bootstrapBackoff || setting == predictionCutoff
                    || setting == warmupPlacements ? "Prediction" : "Placement");
        }
        movementFix.visibleWhen(rotations::isEnabled);
        silent.visibleWhen(autoSwitch::isEnabled);
        slotResetDelay.visibleWhen(() -> autoSwitch.isEnabled() && silent.isEnabled());
        rotationMode.visibleWhen(() -> rotations.isEnabled() && !expand.isEnabled());
        expandLength.visibleWhen(expand::isEnabled);
        scanRange.visibleWhen(() -> !expand.isEnabled());
        for (var setting : new NumberSetting[]{bootstrapBackoff, predictionCutoff, warmupPlacements}) {
            setting.visibleWhen(prediction::isEnabled);
        }
        for (var setting : new NumberSetting[]{horizontalTurnSpeed, verticalTurnSpeed, ticksUntilReset, resetThreshold}) {
            setting.visibleWhen(rotations::isEnabled);
        }
        smoothing = new RotationSmoothing(this::addSetting, rotations::isEnabled, "Rotation");
        minJump.linkMaximum(maxJump);
        telly.inGroup("Telly");
        for (var setting : new com.xybakaqaq.flowing.modules.settings.Setting<?>[]{
                tellyReset, straightTicks, minJump, maxJump, aimOnTower}) setting.inGroup("Telly").visibleWhen(telly::isEnabled);
    }

    @Override
    public boolean runsBeforeTick() { return true; }

    @Override
    protected void onEnable() { resetSession(); }

    @Override
    protected void onDisable() {
        releaseSneak();
        restoreSlot();
        RotationManager.release(smoothing);
        resetSession();
    }

    private void resetSession() {
        preparingPlacement = false;
        operating = false;
        lastExpand = expand.isEnabled();
        lastTelly = telly.isEnabled();
        groundTicks = airTicks = jumpWait = 0;
        SilentHotbar.reset(this);
        session = null;
        sessionLevel = null;
        lastSilentSelection = autoSwitch.isEnabled() && silent.isEnabled();
        previousSlot = selectedSlot = -1;
        nextPlaceTick = 0;
        rotationState.clear();
        planner.reset();
    }

    @Override
    public void onTick() {
        preparingPlacement = false;
        operating = false;
        if (shouldDisableSprint()) mc.player.setSprinting(false);
        if (mc.player != session || mc.level != sessionLevel) {
            releaseSneak();
            resetSession();
            session = mc.player;
            sessionLevel = mc.level;
            if (session != null) initialY = Mth.floor(session.getY()) - 1;
        }
        boolean silentSelection = autoSwitch.isEnabled() && silent.isEnabled();
        if (lastSilentSelection != silentSelection || !autoSwitch.isEnabled()) {
            restoreSlot();
            lastSilentSelection = silentSelection;
        }
        if (mc.player == null || mc.level == null || mc.gameMode == null || mc.getConnection() == null
                || mc.screen != null && !ClickGUI.ownsMovementInput() || !mc.isWindowActive() || mc.getOverlay() != null
                || mc.player.isSpectator() || mc.player.isPassenger()
                || mc.player.getAbilities().flying || mc.player.isInWater() || mc.player.isInLava()
                || mc.player.isFallFlying() || mc.player.isUsingItem() || mc.options.keyAttack.isDown()) {
            releaseSneak();
            restoreSlot();
            rotationState.clear();
            planner.reset();
            return;
        }
        operating = true;
        if (lastExpand != expand.isEnabled()) {
            planner.reset();
            rotationState.clear();
            lastExpand = expand.isEnabled();
        }
        if (!rotations.isEnabled()) rotationState.clear();
        if (lastTelly != telly.isEnabled()) {
            groundTicks = airTicks = 0;
            lastTelly = telly.isEnabled();
            rotationState.clear();
        }
        if (mc.player.onGround()) { groundTicks++; airTicks = 0; }
        else airTicks++;

        // Vanilla evaluates sprint eligibility from the movement-corrected input.
        int y = keepY.isEnabled() ? initialY : Mth.floor(mc.player.getY()) - 1;
        Vec3 predicted = planner.update(mc.player, mc.level, movementDirection(), y,
                prediction.isEnabled(), bootstrapBackoff.getValue(), predictionCutoff.getValue(),
                warmupPlacements.getValue().intValue());
        boolean rescue = planner.needsRescue(mc.player, mc.level);
        boolean urgent = rescue && (!telly.isEnabled() || mc.player.getDeltaMovement().y < -0.05);
        if (telly.isEnabled() && stayStraight() && !urgent) {
            if (tellyReset.is("Reverse") && rotations.isEnabled()) {
                rotationState.refresh(new Rotation(Math.round(mc.player.getYRot() / 45) * 45,
                        Math.max(45, mc.player.getXRot())), mc.player.tickCount, 1);
                maintainRotation();
                RotationManager.advanceForPlacement();
            } else {
                rotationState.clear();
                RotationManager.release(smoothing);
            }
            updateEdgeSneak();
            return;
        }
        int budget = FastPlace.placementBudget();
        for (int attempt = 0; attempt < budget; attempt++) {
            // Scan the live foot path first when support is lost, including orthogonal steps of a diagonal bridge.
            Placement placement = urgent ? findPlacement(Math.min(y, Mth.floor(mc.player.getY()) - 1),
                    mc.player.position(), true) : null;
            if (placement == null) placement = findPlacement(y, predicted, false);
            preparingPlacement = placement != null;
            if (placement == null) {
                if (Fucker.controlsBreaking()) rotationState.clear();
                else if (movementDirection().horizontalDistanceSqr() > 1.0E-6
                        && findBlockSlot(mc.player.blockPosition().below()) != -1) {
                    rotationState.keep(mc.player.tickCount, ticksUntilReset.getValue().intValue());
                }
                maintainRotation();
                if (rotations.isEnabled()) RotationManager.advanceForPlacement();
                break;
            }
            if (rotations.isEnabled()) rotationState.refresh(placement.rotation, mc.player.tickCount, ticksUntilReset.getValue().intValue());
            maintainRotation();
            Rotation prepared = rotations.isEnabled() ? RotationManager.advanceForPlacement() : Rotation.player();
            if (attempt == 0 && mc.player.tickCount < nextPlaceTick) break;
            BlockHitResult hit = verifyClick(placement, placementRotation());
            if (hit == null && rotations.isEnabled() && prepared != null && verifyClick(placement, prepared) != null) {
                // LB's on-tick ordering: deliver the reached angle before useItemOn, rather than losing a rescue tick.
                mc.getConnection().send(new ServerboundMovePlayerPacket.Rot(prepared.yaw(), prepared.pitch(),
                        mc.player.onGround(), mc.player.horizontalCollision));
                hit = verifyClick(placement, placementRotation());
            }
            if (hit == null || !selectSlot(placement.slot)) break;
            ItemStack stack = mc.player.getItemInHand(placement.hand);
            if (!canPlace(stack, placement.hand, hit, placement.target)) break;
            var result = mc.gameMode.useItemOn(mc.player, placement.hand, hit);
            if (!result.consumesAction()) break;
            boolean placed = !mc.level.getBlockState(placement.target).canBeReplaced();
            if (placed) planner.trackPlaced(placement.target, mc.player.position(), !placement.expanding && !urgent);
            if (swing.isEnabled()) mc.player.swing(placement.hand);
            nextPlaceTick = mc.player.tickCount + Math.max(1, FastPlace.placementDelay(delay.getValue().intValue()));
            if (!placed) break;
            rescue = planner.needsRescue(mc.player, mc.level);
            urgent = rescue && (!telly.isEnabled() || mc.player.getDeltaMovement().y < -0.05);
        }
        updateEdgeSneak();
    }

    private void maintainRotation() {
        if (!rotations.isEnabled()) return;
        Rotation next = rotationState.target(mc.player.tickCount, RotationManager.getSentRotation(),
                Rotation.player(), resetThreshold.getValue());
        if (next != null) {
            smoothing.aim(next, horizontalTurnSpeed.getValue().floatValue(),
                    verticalTurnSpeed.getValue().floatValue(), 100, correction());
        }
    }

    private MovementFix correction() {
        return movementFix.is("Off") ? MovementFix.OFF
                : movementFix.is("Strict") ? MovementFix.STRICT : MovementFix.SILENT;
    }

    private boolean stayStraight() {
        boolean jumping = ClickGUI.ownsMovementInput() ? KeyUtil.isPhysicalKeyPressed(mc, mc.options.keyJump) : mc.options.keyJump.isDown();
        boolean tower = jumping && movementDirection().horizontalDistanceSqr() < 1.0E-6;
        return airTicks <= straightTicks.getValue() && groundTicks >= jumpWait && !(tower && aimOnTower.isEnabled());
    }

    public static boolean controlsJump() {
        Scaffold module = ModuleManager.getInstance().getModule(Scaffold.class);
        return module != null && module.isEnabled() && module.operating && module.telly.isEnabled()
                && mc.player != null && mc.level != null && (mc.screen == null || ClickGUI.ownsMovementInput());
    }

    public static void afterJump(LivingEntity entity) {
        Scaffold module = ModuleManager.getInstance().getModule(Scaffold.class);
        if (entity != mc.player || module == null || !module.isEnabled() || !module.telly.isEnabled()) return;
        module.groundTicks = module.airTicks = 0;
        module.jumpWait = ThreadLocalRandom.current().nextInt(module.minJump.getValue().intValue(),
                module.maxJump.getValue().intValue() + 1);
    }

    private Placement findPlacement(int y, Vec3 predicted, boolean rescue) {
        boolean expanding = expand.isEnabled() && !rescue;
        Rotation reference = rotations.isEnabled() ? RotationManager.getLastSentRotation() : Rotation.player();
        if (reference == null) reference = Rotation.player();
        Vec3 eyes = mc.player.getEyePosition();
        var slots = new HashMap<BlockPos, Integer>();
        Predicate<BlockPos> allowedTarget = target -> {
            if (!mc.level.hasChunkAt(target) || mc.level.isOutsideBuildHeight(target) || !mc.level.getWorldBorder().isWithinBounds(target)
                    || !mc.level.getBlockState(target).canBeReplaced()) return false;
            double reach = mc.player.blockInteractionRange() + 1;
            if (eyes.distanceToSqr(Vec3.atCenterOf(target)) > reach * reach) return false;
            if (expanding && eyes.distanceToSqr(Vec3.atCenterOf(target))
                    > mc.player.blockInteractionRange() * mc.player.blockInteractionRange()) return false;
            int slot = findBlockSlot(target);
            if (slot == -1) return false;
            slots.put(target, slot);
            return true;
        };
        BiPredicate<BlockPos, BlockHitResult> allowedClick = (target, hit) -> {
            if (mc.level.getBlockState(hit.getBlockPos()).getMenuProvider(mc.level, hit.getBlockPos()) != null) return false;
            int slot = slots.get(target);
            InteractionHand hand = slot == -2 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
            ItemStack stack = slot == -2 ? mc.player.getOffhandItem() : mc.player.getInventory().getItem(slot);
            if (!expanding && verifyClick(hit, Double.NEGATIVE_INFINITY, new Rotation(eyes, hit.getLocation())) == null) return false;
            return canPlace(stack, hand, hit, target);
        };
        var plan = rescue
                ? ScaffoldPlacementSearch.findRescue(mc.level, predicted, mc.player.getDeltaMovement(), eyes, y,
                        mc.player.getBbWidth() * 0.5, reference, rotationMode.getValue(),
                        CollisionContext.of(mc.player), mc.player.blockInteractionRange(), scanRange.getValue().intValue(),
                        allowedTarget, allowedClick)
                : expanding ? ScaffoldPlacementSearch.findExpand(mc.level, predicted, eyes, y, mc.player.getYRot(),
                        expandLength.getValue().intValue(), reference, CollisionContext.of(mc.player),
                        mc.player.blockInteractionRange(), allowedTarget, allowedClick)
                : ScaffoldPlacementSearch.find(mc.level, predicted, eyes, y, planner.line(), reference,
                        rotationMode.getValue(), CollisionContext.of(mc.player), mc.player.blockInteractionRange(),
                        scanRange.getValue().intValue(), allowedTarget, allowedClick);
        if (plan == null) return null;
        int slot = slots.get(plan.target());
        Vec3 aimPoint = expanding ? Vec3.atCenterOf(plan.target()) : plan.hit().getLocation();
        Rotation aim = rotations.isEnabled() ? new Rotation(eyes, aimPoint) : plan.rotation();
        return new Placement(plan.target(), plan.hit(), aim, slot,
                slot == -2 ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND, plan.minPlacementY(), expanding);
    }

    private boolean canPlace(ItemStack stack, InteractionHand hand, BlockHitResult hit, BlockPos target) {
        if (!(stack.getItem() instanceof BlockItem item) || !item.getBlock().isEnabled(mc.level.enabledFeatures())) return false;
        BlockPlaceContext context = item.updatePlacementContext(new BlockPlaceContext(mc.player, hand, stack, hit));
        return context != null && context.canPlace() && context.getClickedPos().equals(target);
    }

    private Rotation placementRotation() {
        return rotations.isEnabled() ? RotationManager.getLastSentRotation() : Rotation.player();
    }

    private int findBlockSlot(BlockPos target) {
        int current = SilentHotbar.getServerSlot();
        if (usable(mc.player.getInventory().getItem(current), target)) return current;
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

    private BlockHitResult verifyClick(BlockHitResult expected, double minY, Rotation rotation) {
        if (rotation == null) return null;
        BlockHitResult hit = rayTrace(rotation);
        if (hit.getType() == HitResult.Type.BLOCK && !hit.isInside()
                && hit.getBlockPos().equals(expected.getBlockPos()) && hit.getDirection() == expected.getDirection()
                && hit.getLocation().y >= minY - 1.0E-7) return hit;
        return GhostHand.plannedHit(expected, rotation, minY);
    }

    private BlockHitResult verifyClick(Placement placement, Rotation rotation) {
        BlockHitResult actual = verifyClick(placement.hit, placement.minPlacementY, rotation);
        if (actual != null || !placement.expanding || rotation == null) return actual;
        // LB Expand permits the planned hit on a support's hidden face. Keep it
        // within live reach and wait for a delivered angle aimed at the new block.
        Vec3 eyes = mc.player.getEyePosition();
        double reach = mc.player.blockInteractionRange();
        if (eyes.distanceToSqr(placement.hit.getLocation()) > reach * reach
                || eyes.distanceToSqr(Vec3.atCenterOf(placement.target)) > reach * reach) return null;
        Rotation required = new Rotation(eyes, Vec3.atCenterOf(placement.target));
        return rotation.distanceTo(required) <= 2 ? placement.hit : null;
    }

    private boolean selectSlot(int slot) {
        if (slot < 0) {
            SilentHotbar.reset(this);
            return true; // offhand
        }
        if (!autoSwitch.isEnabled()) return true;
        if (silent.isEnabled()) {
            return SilentHotbar.select(this, slot, slotResetDelay.getValue().intValue());
        }
        int current = mc.player.getInventory().getSelectedSlot();
        if (previousSlot != -1 && current != selectedSlot) previousSlot = selectedSlot = -1;
        if (slot == current) return SilentHotbar.selectVisible(slot);
        if (previousSlot == -1) previousSlot = current;
        selectedSlot = slot;
        return SilentHotbar.selectVisible(slot);
    }

    private void restoreSlot() {
        SilentHotbar.reset(this);
        if (mc.player != null && mc.player == session && mc.level == sessionLevel && previousSlot >= 0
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
            KeyUtil.forceAutomaticSneak(mc, this);
            forcingSneak = true;
        } else releaseSneak();
    }

    private Vec3 movementDirection() {
        Input keys = ClickGUI.ownsMovementInput() ? ClickGUI.movementInput(mc.player.input) : null;
        int forward = keys != null ? (keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0)
                : (mc.options.keyUp.isDown() ? 1 : 0) - (mc.options.keyDown.isDown() ? 1 : 0);
        int sideways = keys != null ? (keys.left() ? 1 : 0) - (keys.right() ? 1 : 0)
                : (mc.options.keyLeft.isDown() ? 1 : 0) - (mc.options.keyRight.isDown() ? 1 : 0);
        if (forward == 0 && sideways == 0) return mc.player.getDeltaMovement().multiply(1, 0, 1);
        double yaw = Math.toRadians(mc.player.getYRot());
        return new Vec3(sideways * Math.cos(yaw) - forward * Math.sin(yaw), 0,
                forward * Math.cos(yaw) + sideways * Math.sin(yaw)).normalize();
    }

    private void releaseSneak() {
        if (!forcingSneak || mc.options == null) return;
        KeyUtil.releaseAutomaticSneak(mc, this);
        forcingSneak = false;
    }

    public static boolean isActive() {
        Scaffold module = ModuleManager.getInstance().getModule(Scaffold.class);
        return module != null && module.isEnabled();
    }

    /** The opt-in sprint restriction lasts while Scaffold is enabled, including between placements. */
    public static boolean shouldDisableSprint() {
        Scaffold module = ModuleManager.getInstance().getModule(Scaffold.class);
        return module != null && module.isEnabled() && module.disableSprint.isEnabled()
                && mc.player != null && mc.level != null && !mc.player.isSpectator()
                && !mc.player.getAbilities().flying && !mc.player.isPassenger();
    }

    public static boolean protectsEdges(Player player) {
        Scaffold module = ModuleManager.getInstance().getModule(Scaffold.class);
        return module != null && module.isEnabled() && module.operating && module.safeWalk.isEnabled()
                && player == mc.player && module.session == player && module.sessionLevel == mc.level;
    }

    /** A standing, enabled Scaffold should not reserve the breaking tool or rotation. */
    public static boolean isPlacing() {
        Scaffold module = ModuleManager.getInstance().getModule(Scaffold.class);
        return module != null && module.isEnabled() && module.preparingPlacement
                && mc.player != null && module.session == mc.player && module.sessionLevel == mc.level;
    }

    /** Called with raw keyboard input and the real view yaw, before rotation correction. */
    public static Input stabilizeInput(ClientInput input, float viewYaw) {
        Input keys = input.keyPresses;
        Scaffold module = ModuleManager.getInstance().getModule(Scaffold.class);
        if (module == null || !module.isEnabled() || !module.operating
                || mc.player == null || input != mc.player.input || mc.screen != null && !ClickGUI.ownsMovementInput()
                || mc.player != module.session || mc.level != module.sessionLevel) {
            return keys;
        }
        int forward = (keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0);
        int sideways = (keys.left() ? 1 : 0) - (keys.right() ? 1 : 0);
        double yaw = Math.toRadians(viewYaw);
        Vec3 movement = new Vec3(sideways * Math.cos(yaw) - forward * Math.sin(yaw), 0,
                forward * Math.cos(yaw) + sideways * Math.sin(yaw));
        // Refresh from this tick's raw input before silent rotation transforms it.
        module.planner.updateMovementLine(mc.player, mc.level, movement);
        Input result = module.stabilizeMovement.isEnabled() ? module.planner.stabilizeInput(keys, viewYaw,
                mc.player.position(), mc.player.getDeltaMovement(), mc.player.onGround()) : keys;
        boolean straight = RotationManager.getSentRotation() == null || module.straightTicks.getValue() == 0;
        if (module.telly.isEnabled() && mc.player.onGround() && (forward != 0 || sideways != 0)
                && !keys.shift() && module.findBlockSlot(mc.player.blockPosition().below()) != -1
                && (module.tellyReset.is("Reverse") || straight && module.groundTicks >= module.jumpWait)) {
            result = new Input(result.forward(), result.backward(), result.left(), result.right(), true, result.shift(), result.sprint());
        }
        return result;
    }

    private record Placement(BlockPos target, BlockHitResult hit, Rotation rotation, int slot,
                             InteractionHand hand, double minPlacementY, boolean expanding) {}
}
