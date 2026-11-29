package com.likeazusa2.dgmodules.client.render;

import com.likeazusa2.dgmodules.DGModules;
import com.likeazusa2.dgmodules.network.S2CExecutionCutEffect;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3f;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@EventBusSubscriber(modid = DGModules.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class ExecutionFragments {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final RenderType CAP_TYPE = RenderType.entitySolid(
            ResourceLocation.withDefaultNamespace("textures/misc/white.png"));
    private static final int CHAOS_CAP_BUFFER_SIZE = 4096;
    private static MultiBufferSource.BufferSource chaosCapBuffers;
    private static final int MAX_CUTS = 16;
    private static final int MAX_STORED_VERTICES = 262_144;
    private static final int MAX_AGE = 60;
    private static final int CAPTURE_WINDOW = 5;
    private static final DustParticleOptions CUT_SPARK = new DustParticleOptions(new Vector3f(1, .12F, .17F), .85F);
    private static final Map<Integer, Cut> CUTS = new LinkedHashMap<>();
    private static final Set<LivingEntity> HIDDEN = Collections.newSetFromMap(new IdentityHashMap<>());
    private static ClientLevel level;
    private static int storedVertices;

    private ExecutionFragments() {}

    public static void queue(S2CExecutionCutEffect message) {
        ClientLevel current = Minecraft.getInstance().level;
        setLevel(current);
        if (current == null || !(current.getEntity(message.entityId()) instanceof LivingEntity source)) return;
        if (HIDDEN.contains(source) || CUTS.containsKey(source.getId())) return;
        Vec3 point = new Vec3(message.x(), message.y(), message.z());
        Vec3 normal = new Vec3(message.normalX(), message.normalY(), message.normalZ());
        Vec3 swipe = new Vec3(message.directionX(), message.directionY(), message.directionZ());
        if (!finite(point) || !finite(normal) || !finite(swipe) || normal.lengthSqr() < 1e-8) return;
        Cut cut = new Cut(source, point, normal.normalize(), swipe.normalize());
        if (CUTS.size() >= MAX_CUTS) showCutSparks(cut);
        else CUTS.put(source.getId(), cut);
    }

    /** Called only by the world entity pass, so inventory and hand previews still render normally. */
    public static boolean replaceWorldModel(LivingEntity source, float partialTick) {
        setLevel(Minecraft.getInstance().level);
        Cut cut = CUTS.get(source.getId());
        if (cut != null && cut.source == source && cut.fragments == null && !cut.attempted) {
            capture(cut, partialTick);
        }
        return HIDDEN.contains(source);
    }

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        setLevel(Minecraft.getInstance().level);
        if (level == null) return;
        HIDDEN.removeIf(entity -> entity.isRemoved() || entity.isAlive() && !CUTS.containsKey(entity.getId()));
        Iterator<Cut> iterator = CUTS.values().iterator();
        while (iterator.hasNext()) {
            Cut cut = iterator.next();
            boolean dead = !cut.source.isAlive();
            if (dead) cut.observedDeath = true;
            if (!dead && cut.observedDeath && !cut.source.isRemoved()) {
                HIDDEN.remove(cut.source);
                remove(iterator, cut);
                continue;
            }
            if (++cut.age >= MAX_AGE || cut.fragments == null && (cut.attempted || cut.age > CAPTURE_WINDOW)) {
                remove(iterator, cut);
                continue;
            }
            if (cut.fragments != null) {
                for (Fragment fragment : cut.fragments) fragment.motion.tick(level);
            }
        }
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        Minecraft mc = Minecraft.getInstance();
        setLevel(mc.level);
        if (level == null || CUTS.isEmpty()) return;

        float partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        Vec3 camera = event.getCamera().getPosition();
        MultiBufferSource buffers = mc.renderBuffers().bufferSource();
        RenderType chaosCapType = ExecutionChaosMaterial.capType();
        VertexConsumer chaosCaps = null;
        if (chaosCapType != null) {
            if (chaosCapBuffers == null) {
                chaosCapBuffers = MultiBufferSource.immediate(new ByteBufferBuilder(CHAOS_CAP_BUFFER_SIZE));
            }
            chaosCaps = chaosCapBuffers.getBuffer(chaosCapType);
        }
        PoseStack pose = event.getPoseStack();
        try {
            for (Cut cut : CUTS.values()) {
                if (cut.fragments == null && !cut.attempted) {
                    // Snapshot tracked targets even if Minecraft culled their source this frame.
                    capture(cut, partialTick);
                }
                if (cut.fragments == null) continue;
                for (Fragment fragment : cut.fragments) {
                    if (event.getFrustum().isVisible(fragment.motion.bounds().inflate(0.75))) {
                        fragment.render(pose, buffers, chaosCaps, camera, partialTick);
                    }
                }
            }
        } finally {
            if (chaosCaps != null) {
                float seconds = (float) ((level.getGameTime() + (double) partialTick) / 20.0);
                ExecutionChaosMaterial.setTime(seconds);
                chaosCapBuffers.endBatch();
            }
        }
    }

    private static void capture(Cut cut, float partialTick) {
        cut.attempted = true;
        LivingEntity source = cut.source;
        if (source.isInvisible()) return;
        if (source.isRemoved()) {
            showCutSparks(cut);
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        EntityRenderer<? super LivingEntity> renderer = mc.getEntityRenderDispatcher().getRenderer(source);
        Vec3 position = new Vec3(Mth.lerp(partialTick, source.xOld, source.getX()),
                Mth.lerp(partialTick, source.yOld, source.getY()),
                Mth.lerp(partialTick, source.zOld, source.getZ()));
        int light = mc.getEntityRenderDispatcher().getPackedLightCoords(source, partialTick);
        PoseStack local = new PoseStack();
        Vec3 offset = renderer.getRenderOffset(source, partialTick);
        local.translate(offset.x, offset.y, offset.z);

        ExecutionMeshCapture capture = new ExecutionMeshCapture();
        int deathTime = source.deathTime;
        try {
            // The packet plane was computed before death. Capture the model without the vanilla death roll.
            source.deathTime = 0;
            float yaw = Mth.lerp(partialTick, source.yRotO, source.getYRot());
            renderer.render(source, yaw, partialTick, local, capture, light);
        } catch (RuntimeException exception) {
            LOGGER.debug("Execution mesh capture failed for renderer {}", renderer.getClass().getName(), exception);
            showCutSparks(cut);
            return;
        } finally {
            source.deathTime = deathTime;
        }

        ExecutionCutMesh.Split split = ExecutionCutMesh.splitModel(capture.finish(), cut.point.subtract(position), cut.normal);
        if (split == null) {
            showCutSparks(cut);
            return;
        }
        int vertices = vertexCount(split.positive()) + vertexCount(split.negative());
        if (vertices > MAX_STORED_VERTICES - storedVertices) {
            showCutSparks(cut);
            return;
        }
        cut.fragments = List.of(new Fragment(split.positive(), position, cut.normal, cut.swipe, 1),
                new Fragment(split.negative(), position, cut.normal, cut.swipe, -1));
        cut.vertices = vertices;
        storedVertices += vertices;
        HIDDEN.add(source);
    }

    private static void showCutSparks(Cut cut) {
        if (cut.source.isInvisible()) return;
        Vec3 axis = cut.swipe.subtract(cut.normal.scale(cut.swipe.dot(cut.normal))).normalize();
        double halfWidth = Mth.clamp(cut.source.getBbWidth() * .7, .22, .75);
        for (int i = -3; i <= 3; i++) {
            Vec3 spark = cut.point.add(axis.scale(halfWidth * i / 3));
            level.addParticle(CUT_SPARK, spark.x, spark.y, spark.z, 0, 0, 0);
        }
    }

    private static int vertexCount(List<ExecutionCutMesh.Face> faces) {
        int count = 0;
        for (ExecutionCutMesh.Face face : faces) count += face.vertices().size();
        return count;
    }

    private static void remove(Iterator<Cut> iterator, Cut cut) {
        storedVertices -= cut.vertices;
        iterator.remove();
        if (cut.source.isAlive()) HIDDEN.remove(cut.source);
    }

    private static void setLevel(ClientLevel current) {
        if (level == current) return;
        level = current;
        CUTS.clear();
        HIDDEN.clear();
        storedVertices = 0;
    }

    private static boolean finite(Vec3 vector) {
        return Double.isFinite(vector.x) && Double.isFinite(vector.y) && Double.isFinite(vector.z);
    }

    private static final class Cut {
        final LivingEntity source;
        final Vec3 point;
        final Vec3 normal;
        final Vec3 swipe;
        int age;
        int vertices;
        boolean attempted;
        boolean observedDeath;
        List<Fragment> fragments;

        Cut(LivingEntity source, Vec3 point, Vec3 normal, Vec3 swipe) {
            this.source = source;
            this.point = point;
            this.normal = normal;
            this.swipe = swipe;
        }
    }

    private static final class Fragment {
        final ExecutionFragmentMotion motion;
        final Map<RenderType, List<ExecutionCutMesh.Face>> layers = new LinkedHashMap<>();

        Fragment(List<ExecutionCutMesh.Face> faces, Vec3 origin, Vec3 normal, Vec3 swipe, int side) {
            List<Vec3> points = new ArrayList<>();
            for (ExecutionCutMesh.Face face : faces) {
                layers.computeIfAbsent(face.type(), key -> new ArrayList<>()).add(face);
                for (ExecutionCutMesh.Vertex vertex : face.vertices()) points.add(vertex.position());
            }
            motion = new ExecutionFragmentMotion(origin, points, normal, swipe, side);
        }

        void render(PoseStack pose, MultiBufferSource buffers, VertexConsumer chaosCaps,
                    Vec3 camera, float partialTick) {
            pose.pushPose();
            try {
                Vec3 offset = motion.position(partialTick).subtract(camera);
                Vec3 pivot = motion.pivot();
                pose.translate(offset.x, offset.y, offset.z);
                pose.mulPose(motion.rotation(partialTick));
                pose.translate(-pivot.x, -pivot.y, -pivot.z);
                PoseStack.Pose transform = pose.last();
                for (Map.Entry<RenderType, List<ExecutionCutMesh.Face>> entry : layers.entrySet()) {
                    RenderType layer = entry.getKey();
                    List<ExecutionCutMesh.Face> faces = entry.getValue();
                    if (chaosCaps != null && layer == null) {
                        for (ExecutionCutMesh.Face face : faces) {
                            List<ExecutionCutMesh.Vertex> vertices = face.vertices();
                            emitChaos(chaosCaps, transform, vertices.get(0));
                            emitChaos(chaosCaps, transform, vertices.get(1));
                            emitChaos(chaosCaps, transform, vertices.get(2));
                            if (vertices.size() == 4) {
                                emitChaos(chaosCaps, transform, vertices.get(0));
                                emitChaos(chaosCaps, transform, vertices.get(2));
                                emitChaos(chaosCaps, transform, vertices.get(3));
                            }
                        }
                        continue;
                    }

                    if (layer == null) layer = CAP_TYPE;
                    VertexConsumer consumer = buffers.getBuffer(layer);
                    boolean quads = layer.mode() == VertexFormat.Mode.QUADS;
                    for (ExecutionCutMesh.Face face : faces) {
                        List<ExecutionCutMesh.Vertex> vertices = face.vertices();
                        emit(consumer, transform, vertices.get(0), vertices.get(0).color());
                        emit(consumer, transform, vertices.get(1), vertices.get(1).color());
                        emit(consumer, transform, vertices.get(2), vertices.get(2).color());
                        if (quads) {
                            emit(consumer, transform, vertices.getLast(), vertices.getLast().color());
                        } else if (vertices.size() == 4) {
                            emit(consumer, transform, vertices.get(0), vertices.get(0).color());
                            emit(consumer, transform, vertices.get(2), vertices.get(2).color());
                            emit(consumer, transform, vertices.get(3), vertices.get(3).color());
                        }
                    }
                }
            } finally {
                pose.popPose();
            }
        }

        private static void emit(VertexConsumer consumer, PoseStack.Pose pose, ExecutionCutMesh.Vertex vertex,
                                 int color) {
            Vec3 position = vertex.position();
            Vec3 normal = vertex.normal();
            consumer.addVertex(pose, (float) position.x, (float) position.y, (float) position.z)
                    .setColor(color).setUv(vertex.u(), vertex.v())
                    .setOverlay(vertex.overlay()).setLight(vertex.light())
                    .setNormal(pose, (float) normal.x, (float) normal.y, (float) normal.z);
        }

        private static void emitChaos(VertexConsumer consumer, PoseStack.Pose pose, ExecutionCutMesh.Vertex vertex) {
            Vec3 position = vertex.position();
            consumer.addVertex(pose, (float) position.x, (float) position.y, (float) position.z)
                    .setUv(vertex.u(), vertex.v());
        }
    }
}
