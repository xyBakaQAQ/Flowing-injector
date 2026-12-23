package com.xybakaqaq.flowing.events;

import java.util.Locale;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.fog.environment.BlindnessFogEnvironment;
import net.minecraft.util.Mth;
import net.minecraft.util.TriState;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ContainerScreenEvent;
import net.neoforged.neoforge.client.event.FrameGraphSetupEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderBlockScreenEffectEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderHighlightEvent;
import net.neoforged.neoforge.client.event.RenderPlayerEvent;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.event.GameShuttingDownEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.living.LivingEvent;

import com.xybakaqaq.flowing.render.hud.Chat;
import com.xybakaqaq.flowing.render.hud.Keystrokes;
import com.xybakaqaq.flowing.render.hud.KeyList;
import com.xybakaqaq.flowing.render.hud.ArmorHUD;
import com.xybakaqaq.flowing.render.hud.Hotbar;
import com.xybakaqaq.flowing.render.hud.Scoreboard;
import com.xybakaqaq.flowing.render.hud.PotionHUD;
import com.xybakaqaq.flowing.render.hud.Notification;
import com.xybakaqaq.flowing.render.hud.TargetHUD;
import com.xybakaqaq.flowing.render.ui.Draggable;
import com.xybakaqaq.flowing.render.ui.UiFont;
import com.xybakaqaq.flowing.config.ConfigManager;
import com.xybakaqaq.flowing.modules.Module;
import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.combat.AimAssist;
import com.xybakaqaq.flowing.modules.impl.combat.Criticals;
import com.xybakaqaq.flowing.modules.impl.combat.Velocity;
import com.xybakaqaq.flowing.modules.impl.movement.InvMove;
import com.xybakaqaq.flowing.modules.impl.movement.Speed;
import com.xybakaqaq.flowing.modules.impl.player.Scaffold;
import com.xybakaqaq.flowing.modules.impl.player.InventoryHelper;
import com.xybakaqaq.flowing.modules.impl.player.Fucker;
import com.xybakaqaq.flowing.modules.impl.player.PacketMine;
import com.xybakaqaq.flowing.modules.impl.render.Animation;
import com.xybakaqaq.flowing.modules.impl.render.BlockHighlight;
import com.xybakaqaq.flowing.modules.impl.render.Camera;
import com.xybakaqaq.flowing.modules.impl.render.FreeLook;
import com.xybakaqaq.flowing.modules.impl.render.Crosshair;
import com.xybakaqaq.flowing.modules.impl.render.HUD;
import com.xybakaqaq.flowing.modules.impl.render.HideArmor;
import com.xybakaqaq.flowing.modules.impl.render.NameTags;
import com.xybakaqaq.flowing.utils.render.RenderUtils;
import com.xybakaqaq.flowing.utils.render.NameTagsRenderer;
import com.xybakaqaq.flowing.modules.impl.player.BlockIn;
import com.xybakaqaq.flowing.utils.render.ChamsRenderer;
import com.xybakaqaq.flowing.utils.inventory.SilentHotbar;
import com.xybakaqaq.flowing.utils.combat.CombatTarget;
import com.xybakaqaq.flowing.utils.rotations.RotationManager;
import com.xybakaqaq.flowing.utils.rotations.Rotation;

public class ClientEvents {

    @SubscribeEvent
    public void onRenderFrame(RenderFrameEvent.Pre event) {
        UiFont.beginFrame();
        ChamsRenderer.beginFrame();
        RenderUtils.beginFrame();
        NameTagsRenderer.beginFrame();
        Hotbar.beginFrame();
    }

    @SubscribeEvent
    public void onGameShuttingDown(GameShuttingDownEvent event) {
        // Capture the final state on the game thread before the JVM save hook.
        ConfigManager.save();
    }

    @SubscribeEvent
    public void onRenderPlayer(RenderPlayerEvent.Pre event) {
        LocalPlayer player = Minecraft.getInstance().player;
        var state = event.getRenderState();
        HideArmor armor = ModuleManager.getInstance().getModule(HideArmor.class);
        if (armor != null) armor.apply(state);
        Rotation rotation = RotationManager.getAnimationRotation();
        if (player == null || state.id != player.getId() || rotation == null) {
            return;
        }
        Rotation previous = RotationManager.getPrevAnimationRotation();
        if (previous == null) {
            previous = rotation;
        }
        float partialTick = event.getPartialTick();
        float headYaw = Mth.rotLerp(partialTick, previous.yaw(), rotation.yaw());
        state.bodyRot = headYaw;
        state.yRot = 0.0f;
        float pitch = Mth.lerp(partialTick, previous.pitch(), rotation.pitch());
        state.xRot = state.isUpsideDown ? -pitch : pitch;
    }

    @SubscribeEvent
    public void onNameTag(RenderNameTagEvent.CanRender event) {
        if (NameTags.replaces(event.getEntity())) event.setCanRender(TriState.FALSE);
    }

    @SubscribeEvent
    public void onClientTick(ClientTickEvent.Post event) {
        ModuleManager.getInstance().onTick();
        Hotbar.tick();
        InvMove.flushPausedActions();
        RotationManager.tick(); // advance + emit silent rotations after module ticks
        Draggable.onTick();
        ConfigManager.onTick(); // debounced config flush
    }

    // Pre-tick: attack/place packets must precede this tick's movement packet
    // (Grim "Post" check), like vanilla's queued mouse clicks.
    @SubscribeEvent
    public void onClientTickPre(ClientTickEvent.Pre event) {
        ModuleBindHandler.tick();
        SilentHotbar.tick();
        Velocity.tickLag();
        ModuleManager.getInstance().onPreTick();
    }

    @SubscribeEvent
    public void onCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        FreeLook.applyCameraAngles(event);
    }

    @SubscribeEvent
    public void onAttack(AttackEntityEvent event) {
        CombatTarget.onAttack(event.getTarget());
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onInteractionKey(InputEvent.InteractionKeyMappingTriggered event) {
        if (event.isAttack() && PacketMine.onAttackClick()) {
            event.setSwingHand(false);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void onLivingJump(LivingEvent.LivingJumpEvent event) {
        Criticals.afterJump(event.getEntity());
        Speed.afterJump(event.getEntity());
        Scaffold.afterJump(event.getEntity());
    }

    // Route each chat-screen click to the topmost visible draggable component.
    @SubscribeEvent
    public void onMousePress(ScreenEvent.MouseButtonPressed.Pre event) {
        // InvMove Safe mode: container clicks are blocked while moving
        if (InvMove.shouldBlockHandledClicks()) {
            event.setCanceled(true);
            return;
        }
        if (event.getScreen() instanceof ChatScreen
                && Draggable.mouseClicked(event.getMouseX(), event.getMouseY(), event.getButton())) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void onMouseRelease(ScreenEvent.MouseButtonReleased.Pre event) {
        if (Draggable.mouseReleased(event.getButton()) || InvMove.shouldBlockHandledClicks()) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void onMouseDrag(ScreenEvent.MouseDragged.Pre event) {
        if (InvMove.shouldBlockHandledClicks()) {
            event.setCanceled(true);
        }
    }

    // InventoryHelper: useful/garbage slot highlighting in container screens
    @SubscribeEvent
    public void onScreenRender(ContainerScreenEvent.Render.Foreground event) {
        AbstractContainerScreen<?> screen = event.getContainerScreen();
        Module module = ModuleManager.getInstance().getModule(InventoryHelper.class);
        if (!(module instanceof InventoryHelper helper) || !module.isEnabled()) {
            return;
        }
        // Foreground coordinates already start at the container's top-left corner.
        for (Slot slot : screen.getMenu().slots) {
            helper.renderSlotHighlight(event.getGuiGraphics(), slot);
        }
    }

    // Camera: lower the fire overlay / hide the pumpkin overlay
    @SubscribeEvent
    public void onRenderBlockScreenEffect(RenderBlockScreenEffectEvent event) {
        Module module = ModuleManager.getInstance().getModule(Camera.class);
        if (!(module instanceof Camera camera) || !module.isEnabled()) {
            return;
        }
        if (event.getOverlayType() == RenderBlockScreenEffectEvent.OverlayType.FIRE && camera.lowFireOverlay()) {
            // vanilla renders at y -0.3; push it down to -0.55 total
            event.getPoseStack().translate(0.0F, -0.25F, 0.0F);
        } else if (event.getOverlayType() == RenderBlockScreenEffectEvent.OverlayType.BLOCK
                && camera.noPumpkinOverlay()
                && event.getBlockState().is(Blocks.CARVED_PUMPKIN)) {
            event.setCanceled(true);
        }
    }

    // Camera: remove the blindness fog
    @SubscribeEvent
    public void onRenderFog(ViewportEvent.RenderFog event) {
        Module module = ModuleManager.getInstance().getModule(Camera.class);
        if (!(module instanceof Camera camera) || !module.isEnabled() || !camera.noBlindness()) {
            return;
        }
        if (event.getEnvironment() instanceof BlindnessFogEnvironment) {
            event.setFarPlaneDistance(1024.0F);
        }
    }

    @SubscribeEvent
    public void onRenderGui(RenderGuiEvent.Post event) {
        var graphics = event.getGuiGraphics();
        Draggable.beginFrame(graphics);
        try {
            HUD hud = ModuleManager.getInstance().getModule(HUD.class);
            if (hud != null) hud.render(graphics);
            Notification.render(graphics);
            TargetHUD.render(graphics);
            KeyList.render(graphics);
            ArmorHUD.render(graphics);
            Scoreboard.render(graphics);
            PotionHUD.render(graphics);
            Chat.render(graphics);
            Keystrokes.render(graphics);
            Crosshair.render(graphics);
            RenderUtils.renderEsp(graphics);
            NameTagsRenderer.render(graphics);
            Draggable.renderGuides(graphics);
        } finally {
            Draggable.endFrame();
        }
    }

    // Custom HUD components control their vanilla layers through the same switches.
    @SubscribeEvent
    public void onRenderGuiLayer(RenderGuiLayerEvent.Pre event) {
        Hotbar.renderLayer(event);
        Module module = ModuleManager.getInstance().getModule(Crosshair.class);
        if (module != null && module.isEnabled() && VanillaGuiLayers.CROSSHAIR.equals(event.getName())
                && !Minecraft.getInstance().gui.shouldRenderDebugCrosshair()) {
            event.setCanceled(true);
        }
        if (VanillaGuiLayers.SCOREBOARD_SIDEBAR.equals(event.getName())
                || VanillaGuiLayers.EFFECTS.equals(event.getName())) {
            Module hud = ModuleManager.getInstance().getModule(HUD.class);
            if (hud != null && hud.isEnabled()) event.setCanceled(true);
        }
    }

    // ---- BlockHighlight ----

    // Hide the vanilla thin block outline while the module is enabled
    @SubscribeEvent
    public void onRenderHighlight(RenderHighlightEvent.Block event) {
        Module module = ModuleManager.getInstance().getModule(BlockHighlight.class);
        if (module != null && module.isEnabled()) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public void onFrameGraphSetup(FrameGraphSetupEvent event) {
        // Capture the actual world projection before the renderer switches to hand/GUI projection.
        RenderUtils.captureEsp(event);
        NameTagsRenderer.capture(event);
    }

    @SubscribeEvent
    public void onRenderLevel(RenderLevelStageEvent.AfterLevel event) {
        Minecraft mc = Minecraft.getInstance();
        ChamsRenderer.render(event);
        Fucker.render(event);
        PacketMine.render(event);
        BlockIn.render(event);
        RenderUtils.renderEsp(event);

        // Per-frame aim assist (smooth, frame-rate independent)
        Module aim = ModuleManager.getInstance().getModule(AimAssist.class);
        if (aim instanceof AimAssist aimAssist && aim.isEnabled()) {
            aimAssist.onFrame();
        }

        Module module = ModuleManager.getInstance().getModule(BlockHighlight.class);
        if (!(module instanceof BlockHighlight highlight) || !module.isEnabled() || mc.level == null) {
            return;
        }
        if (!(mc.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            return;
        }

        RenderUtils.drawBlockHighlight(event, hit.getBlockPos(), highlight.color(), highlight.fill(),
                highlight.throughWalls());
    }

    // ---- Animation (legacy block pose, replicated from Zeroday's ItemInHandRendererMixin) ----

    @SubscribeEvent
    public void onRenderHand(RenderHandEvent event) {
        if (event.getHand() != InteractionHand.MAIN_HAND) {
            return;
        }
        Module module = ModuleManager.getInstance().getModule(Animation.class);
        if (!(module instanceof Animation animation) || !module.isEnabled()) {
            return;
        }
        if (!Animation.blocking() || !animation.isWeapon(event.getItemStack())) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || player.isScoping()) {
            return;
        }

        HumanoidArm arm = player.getMainArm();
        boolean right = arm == HumanoidArm.RIGHT;
        float side = right ? 1.0f : -1.0f;

        // RenderHandEvent fires where Zeroday's mixin injected: cancel vanilla
        // and draw the item ourselves with the legacy pose
        event.setCanceled(true);
        PoseStack pose = event.getPoseStack();
        pose.pushPose();
        pose.translate(animation.itemX() * side, animation.itemY(), animation.itemZ());
        applyMode(pose, animation.mode(), arm, event.getSwingProgress(), event.getEquipProgress(), player);
        mc.gameRenderer.itemInHandRenderer.renderItem(player, event.getItemStack(),
                right ? ItemDisplayContext.FIRST_PERSON_RIGHT_HAND : ItemDisplayContext.FIRST_PERSON_LEFT_HAND,
                pose, event.getMultiBufferSource(), event.getPackedLight());
        pose.popPose();
    }

    private static void applyMode(PoseStack poseStack, String mode, HumanoidArm arm, float attack,
                                  float equipProgress, LocalPlayer player) {
        float pi = (float) Math.PI;
        float f1 = Mth.sin(Mth.sqrt(attack) * pi);
        switch (mode.toLowerCase(Locale.ROOT)) {
            case "old" -> {
                poseStack.translate(-0.2f * f1, 0.0f, -0.1f * Mth.sin(attack * pi));
                applyItemArmTransform(poseStack, arm, 0.0f);
                applyItemArmAttackTransform(poseStack, arm, attack);
                baseRotation(poseStack);
            }
            case "astra" -> {
                poseStack.translate(-0.05f, 0.08f, 0.0f);
                applyItemArmTransform(poseStack, arm, equipProgress / 1.42f);
                applyItemArmAttackTransform(poseStack, arm, attack);
                poseStack.mulPose(Axis.YP.rotationDegrees(-f1 * -30.0f));
                poseStack.mulPose(Axis.YP.rotationDegrees(-f1 * 60.0f));
                poseStack.mulPose(Axis.ZP.rotationDegrees(-f1 * 32.0f));
                baseRotation(poseStack);
            }
            case "slide" -> {
                poseStack.translate(-0.05f, 0.08f, 0.0f);
                applyItemArmTransform(poseStack, arm, equipProgress / 1.42f);
                applyItemArmAttackTransform(poseStack, arm, attack);
                poseStack.mulPose(Axis.YP.rotationDegrees(-f1 * -30.0f));
                baseRotation(poseStack);
            }
            case "swank" -> {
                poseStack.translate(-0.05f, 0.15f, 0.0f);
                applyItemArmTransform(poseStack, arm, equipProgress / 1.42f);
                applyItemArmAttackTransform(poseStack, arm, attack);
                float swankS = Mth.sin(Mth.sqrt(attack));
                poseStack.mulPose(Axis.YP.rotationDegrees(-swankS * -1.0f));
                poseStack.mulPose(Axis.YP.rotationDegrees(77.0f));
                poseStack.mulPose(Axis.ZP.rotationDegrees(-2.0f));
                poseStack.mulPose(Axis.XP.rotationDegrees(-80.0f));
            }
            case "sigma" -> {
                float sigmaS = Mth.sin(Mth.sqrt(attack) * pi);
                poseStack.translate(-0.05f, player.isShiftKeyDown() ? 0.08f : 0.15f, -0.1f);
                applyItemArmTransform(poseStack, arm, 0.0f);
                applyItemArmAttackTransform(poseStack, arm, attack);
                poseStack.mulPose(Axis.YP.rotationDegrees(sigmaS * 30.0f));
                poseStack.mulPose(Axis.XP.rotationDegrees(-sigmaS * 40.0f));
                baseRotation(poseStack);
            }
            default -> {
                applyItemArmTransform(poseStack, arm, 0.0f);
                applyItemArmAttackTransform(poseStack, arm, attack);
                baseRotation(poseStack);
            }
        }
    }

    /** Shared finishing rotation used by most block modes. */
    private static void baseRotation(PoseStack poseStack) {
        poseStack.mulPose(Axis.YP.rotationDegrees(77.0f));
        poseStack.mulPose(Axis.ZP.rotationDegrees(-10.0f));
        poseStack.mulPose(Axis.XP.rotationDegrees(-80.0f));
    }

    /** Vanilla ItemInHandRenderer#applyItemArmTransform (inlined, it is private). */
    private static void applyItemArmTransform(PoseStack poseStack, HumanoidArm hand, float equippedProg) {
        int i = hand == HumanoidArm.RIGHT ? 1 : -1;
        poseStack.translate(i * 0.56f, -0.52f + equippedProg * -0.6f, -0.72f);
    }

    /** Vanilla ItemInHandRenderer#applyItemArmAttackTransform (inlined, it is private). */
    private static void applyItemArmAttackTransform(PoseStack poseStack, HumanoidArm hand, float swingProgress) {
        int i = hand == HumanoidArm.RIGHT ? 1 : -1;
        float f = Mth.sin(swingProgress * swingProgress * (float) Math.PI);
        poseStack.mulPose(Axis.YP.rotationDegrees(i * (45.0f + f * -20.0f)));
        float f1 = Mth.sin(Mth.sqrt(swingProgress) * (float) Math.PI);
        poseStack.mulPose(Axis.ZP.rotationDegrees(i * f1 * -20.0f));
        poseStack.mulPose(Axis.XP.rotationDegrees(f1 * -80.0f));
        poseStack.mulPose(Axis.YP.rotationDegrees(i * -45.0f));
    }
}
