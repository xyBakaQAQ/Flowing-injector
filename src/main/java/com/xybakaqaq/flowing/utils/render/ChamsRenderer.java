package com.xybakaqaq.flowing.utils.render;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.OptionalDouble;
import java.util.OptionalInt;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.pipeline.BlendFunction;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.shaders.ShaderType;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import com.xybakaqaq.flowing.modules.ModuleManager;
import com.xybakaqaq.flowing.modules.impl.render.Chams;
import com.xybakaqaq.flowing.utils.system.FileLogger;

/** Captures the actual textured models with their own depth, then composites them through the world. */
public final class ChamsRenderer {
    private static final ResourceLocation SHADER = ResourceLocation.fromNamespaceAndPath("flowing", "chams/blit");
    private static final RenderPipeline BLIT = RenderPipeline.builder()
            .withLocation(ResourceLocation.fromNamespaceAndPath("flowing", "pipeline/chams_blit"))
            .withVertexShader(SHADER)
            .withFragmentShader(SHADER)
            .withSampler("InSampler")
            .withBlend(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA)
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withDepthWrite(false)
            .withColorWrite(true, false)
            .withCull(false)
            .withVertexFormat(DefaultVertexFormat.POSITION, VertexFormat.Mode.QUADS)
            .build();

    private static final String VERTEX_SOURCE = """
            #version 150
            in vec3 Position;
            out vec2 texCoord;
            void main() {
                texCoord = Position.xy;
                gl_Position = vec4(Position.xy * 2.0 - 1.0, 0.0, 1.0);
            }
            """;
    private static final String FRAGMENT_SOURCE = """
            #version 150
            uniform sampler2D InSampler;
            in vec2 texCoord;
            out vec4 fragColor;
            void main() {
                fragColor = texture(InSampler, texCoord);
            }
            """;

    private static TextureTarget capture;
    private static boolean rendering;
    private static boolean unavailable;
    private static boolean closeRequested;

    private ChamsRenderer() {
    }

    public static void render(RenderLevelStageEvent.AfterLevel event) {
        Minecraft mc = Minecraft.getInstance();
        Chams chams = ModuleManager.getInstance().getModule(Chams.class);
        if (chams == null || !chams.isEnabled() || mc.level == null || mc.player == null) {
            if (capture != null || unavailable) close();
            return;
        }
        if (rendering || unavailable) return;

        RenderTarget main = mc.getMainRenderTarget();
        if (main.width <= 0 || main.height <= 0 || main.getColorTextureView() == null) return;
        EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
        Vec3 camera = event.getCamera().getPosition();
        List<Entity> entities = new java.util.ArrayList<>();
        for (Entity entity : mc.level.entitiesForRendering()) {
            if (!chams.shouldRender(entity)) continue;
            if (event.getFrustum() != null
                    && !dispatcher.shouldRender(entity, event.getFrustum(), camera.x, camera.y, camera.z)) continue;
            entities.add(entity);
        }
        if (entities.isEmpty()) return;

        GpuTextureView oldColor = RenderSystem.outputColorTextureOverride;
        GpuTextureView oldDepth = RenderSystem.outputDepthTextureOverride;
        rendering = true;
        try {
            // Precompiling with a source provider also restores our shader after resource reloads.
            if (!RenderSystem.getDevice().precompilePipeline(BLIT, ChamsRenderer::shaderSource).isValid()) {
                throw new IllegalStateException("Chams blit shader is unavailable");
            }
            if (capture == null) {
                capture = new TextureTarget("Flowing Chams", main.width, main.height, true);
                capture.setFilterMode(FilterMode.NEAREST);
            } else if (capture.width != main.width || capture.height != main.height) {
                capture.resize(main.width, main.height);
                capture.setFilterMode(FilterMode.NEAREST);
            }
            RenderSystem.getDevice().createCommandEncoder().clearColorAndDepthTextures(
                    capture.getColorTexture(), 0, capture.getDepthTexture(), 1.0);
            RenderSystem.outputColorTextureOverride = capture.getColorTextureView();
            RenderSystem.outputDepthTextureOverride = capture.getDepthTextureView();
            var modelView = RenderSystem.getModelViewStack();
            modelView.pushMatrix();
            try {
                // Keep camera rotation in the same shader transform as vanilla; baking it
                // into model vertices would also rotate their lighting normals and fog axes.
                modelView.mul(event.getModelViewMatrix());
                try (CaptureBuffers buffers = new CaptureBuffers()) {
                    for (Entity entity : entities) {
                        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(
                                !mc.level.tickRateManager().isEntityFrozen(entity));
                        renderEntity(dispatcher, entity, partialTick, camera, buffers);
                    }
                    // Finish with both the private attachments and world transform active.
                    buffers.endBatch();
                }
            } finally {
                modelView.popMatrix();
            }
            RenderSystem.outputColorTextureOverride = oldColor;
            RenderSystem.outputDepthTextureOverride = oldDepth;
            blit(main);
        } catch (RuntimeException exception) {
            unavailable = true;
            FileLogger.INSTANCE.warn("Chams rendering disabled: {}", exception.toString());
        } finally {
            RenderSystem.outputColorTextureOverride = oldColor;
            RenderSystem.outputDepthTextureOverride = oldDepth;
            rendering = false;
            // Opening an empty main pass restores the viewport, without drawing or clearing it.
            try (RenderPass ignored = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                    () -> "Restore viewport after Chams", main.getColorTextureView(), OptionalInt.empty(),
                    main.getDepthTextureView(), OptionalDouble.empty())) {
            } catch (RuntimeException exception) {
                if (!unavailable) FileLogger.INSTANCE.warn("Chams viewport restore failed: {}", exception.toString());
                unavailable = true;
            } finally {
                if (closeRequested) close();
            }
        }
    }

    private static <E extends Entity> void renderEntity(EntityRenderDispatcher dispatcher, E entity,
            float partialTick, Vec3 camera, MultiBufferSource buffers) {
        renderEntity(entity, dispatcher.getRenderer(entity), partialTick, camera, buffers);
    }

    private static <E extends Entity, S extends EntityRenderState> void renderEntity(E entity,
            EntityRenderer<? super E, S> renderer, float partialTick, Vec3 camera, MultiBufferSource buffers) {
        S state = renderer.createRenderState(entity, partialTick);
        var nameTag = state.nameTag;
        var leashStates = state.leashStates;
        LivingEntityRenderState living = state instanceof LivingEntityRenderState value ? value : null;
        boolean glowing = living != null && living.appearsGlowing;
        state.nameTag = null;
        state.leashStates = null;
        if (living != null) living.appearsGlowing = false;
        try {
            Vec3 offset = renderer.getRenderOffset(state);
            PoseStack pose = new PoseStack();
            pose.translate(state.x - camera.x + offset.x, state.y - camera.y + offset.y,
                    state.z - camera.z + offset.z);
            // Calling the renderer directly excludes dispatcher shadows, flames and hitboxes.
            renderer.render(state, pose, buffers, renderer.getPackedLightCoords(entity, partialTick));
        } finally {
            state.nameTag = nameTag;
            state.leashStates = leashStates;
            if (living != null) living.appearsGlowing = glowing;
        }
    }

    private static String shaderSource(ResourceLocation id, ShaderType type) {
        return type == ShaderType.VERTEX ? VERTEX_SOURCE : FRAGMENT_SOURCE;
    }

    private static void blit(RenderTarget main) {
        RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(VertexFormat.Mode.QUADS);
        GpuBuffer indexBuffer = indices.getBuffer(6);
        try (RenderPass pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "Flowing Chams blit", main.getColorTextureView(), OptionalInt.empty())) {
            pass.setPipeline(BLIT);
            pass.setVertexBuffer(0, RenderSystem.getQuadVertexBuffer());
            pass.setIndexBuffer(indexBuffer, indices.type());
            pass.bindSampler("InSampler", capture.getColorTextureView());
            // Capture's translucent render types already multiply RGB by alpha; multiplying
            // it again during composition would darken transparent skin and item edges.
            pass.drawIndexed(0, 0, 6, 1);
        }
    }

    public static void close() {
        if (!RenderSystem.isOnRenderThread()) {
            Minecraft.getInstance().execute(ChamsRenderer::close);
            return;
        }
        if (rendering) {
            closeRequested = true;
            return;
        }
        if (capture != null) {
            capture.destroyBuffers();
            capture = null;
        }
        unavailable = false;
        closeRequested = false;
    }

    /** Fixed buffers keep armor/item foil's concurrent vertex consumers valid until submission. */
    private static final class CaptureBuffers extends MultiBufferSource.BufferSource implements AutoCloseable {
        private CaptureBuffers() {
            super(new ByteBufferBuilder(1536), new LinkedHashMap<>());
        }

        @Override
        public VertexConsumer getBuffer(RenderType renderType) {
            fixedBuffers.computeIfAbsent(renderType,
                    type -> new ByteBufferBuilder(Math.clamp(type.bufferSize(), 1536, 16384)));
            return super.getBuffer(renderType);
        }

        @Override
        public void endBatch() {
            endLastBatch();
            // Foil requests its glint consumer before the base consumer. Populate the
            // capture depth with every base first so glint's EQUAL test can succeed.
            for (RenderType type : fixedBuffers.keySet()) {
                if (!type.getName().contains("glint")) super.endBatch(type);
            }
            for (RenderType type : fixedBuffers.keySet()) {
                if (type.getName().contains("glint")) super.endBatch(type);
            }
        }

        @Override
        public void close() {
            // On a failed model draw discard incomplete geometry instead of submitting it to
            // the main target. These builders are entirely separate from the game's buffers.
            startedBuilders.clear();
            fixedBuffers.values().forEach(ByteBufferBuilder::close);
            fixedBuffers.clear();
            sharedBuffer.close();
        }
    }
}
