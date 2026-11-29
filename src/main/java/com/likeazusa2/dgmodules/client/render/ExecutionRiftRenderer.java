package com.likeazusa2.dgmodules.client.render;

import com.likeazusa2.dgmodules.DGModules;
import com.likeazusa2.dgmodules.logic.ExecutionSlashGeometry.Aim;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.slf4j.Logger;

import java.io.IOException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Straight, world-anchored blade afterimage revealed by the existing zipper sweep.
 * Three additive layers and deterministic speed flecks fade for one tick after the actual
 * projected endpoint is reached. Local first person keeps the release-plane calibration;
 * other views keep the fixed aim basis. Shader and fallback share the same layer profiles.
 */
@EventBusSubscriber(modid = DGModules.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class ExecutionRiftRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation SHADER_ID =
            ResourceLocation.fromNamespaceAndPath(DGModules.MODID, "execution_rift");
    private static final int BUFFER_SIZE = 4096;

    static final float HALF_LENGTH = 1.15F;
    static final float PEAK_HALF_WIDTH = 0.0375F;
    static final float FADE_TICKS = 1F;
    static final float CORE_HALF_WIDTH = .006F;
    static final float GLOW_HALF_WIDTH = .09F;
    static final int SPARK_COUNT = 6;
    static final float SPARK_TICKS = .75F;
    private static final float HEAD_LENGTH = .12F;
    // Draw broad light first, then the blade-coloured body and near-white core.
    private static final TrailLayer[] LAYERS = {
            new TrailLayer(GLOW_HALF_WIDTH, .20F, 0F),
            new TrailLayer(PEAK_HALF_WIDTH, .50F, 0F),
            new TrailLayer(CORE_HALF_WIDTH, .90F, .80F)
    };
    private record TrailLayer(float halfWidth, float alpha, float whiteMix) {}

    /** Distance from the release eye to the fixed release plane. */
    private static final double PLANE_DEPTH = 1.4;
    /** Longest taper at either end, in world blocks along the slit. */
    private static final float MAX_TAPER = .12F;
    /** Below this projected depth the projective advance falls back to the plain sweep. */
    private static final float MIN_PROJECTED_DEPTH = .05F;
    /** Age at which an uncalibrated slit is replaced by the fixed Aim base instead of staying hidden. */
    private static final float CALIBRATION_FALLBACK_TICKS = 3F;

    private static final float SHADER_V_HALF = .5F;
    private static final int SOFT_BANDS = 12;
    private static volatile ShaderInstance shader;

    private static RenderType shaderType;
    private static RenderType fallbackType;

    // Per-player independent rift state; only one live rift per player.
    private static final Map<Integer, Rift> RIFTS = new HashMap<>();
    private static ClientLevel world;
    /** The only rift that may still be waiting for its hand-frame calibration. */
    private static Rift pending;

    private ExecutionRiftRenderer() {}

    @SubscribeEvent
    public static void registerShaders(RegisterShadersEvent event) {
        shader = null;
        try {
            event.registerShader(new ShaderInstance(
                    event.getResourceProvider(),
                    SHADER_ID,
                    DefaultVertexFormat.POSITION_TEX_COLOR
            ), loaded -> shader = loaded);
        } catch (IOException exception) {
            LOGGER.warn("Unable to load the execution rift shader; using colour-only fallback", exception);
        }
    }

    private static RenderType shaderType() {
        if (shader == null) return null;
        if (shaderType == null) {
            shaderType = riftType(
                    "dgmodules:execution_rift",
                    DefaultVertexFormat.POSITION_TEX_COLOR,
                    new RenderStateShard.ShaderStateShard(ExecutionRiftRenderer::currentShader)
            );
        }
        return shaderType;
    }

    private static RenderType fallbackType() {
        if (fallbackType == null) {
            fallbackType = riftType(
                    "dgmodules:execution_rift_fallback",
                    DefaultVertexFormat.POSITION_COLOR,
                    RenderStateShard.RENDERTYPE_LIGHTNING_SHADER
            );
        }
        return fallbackType;
    }

    /** Additive light overlays the scene; depth testing still hides it behind solid blocks. */
    private static RenderType riftType(String name, VertexFormat format,
                                       RenderStateShard.ShaderStateShard shaderState) {
        return RenderType.create(
                name,
                format,
                VertexFormat.Mode.QUADS,
                BUFFER_SIZE,
                false,
                true,
                RenderType.CompositeState.builder()
                        .setShaderState(shaderState)
                        .setTextureState(RenderStateShard.NO_TEXTURE)
                        .setTransparencyState(RenderStateShard.LIGHTNING_TRANSPARENCY)
                        .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                        .setCullState(RenderStateShard.NO_CULL)
                        .setOutputState(RenderStateShard.PARTICLES_TARGET)
                        .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                        .createCompositeState(false)
        );
    }

    private static ShaderInstance currentShader() {
        return shader;
    }

    // ---- State management -------------------------------------------------

    static void clearWorld() {
        RIFTS.clear();
        pending = null;
        world = null;
    }

    private static void syncWorld() {
        ClientLevel current = Minecraft.getInstance().level;
        if (world == current) return;
        clearWorld();
        world = current;
    }

    /**
     * Save the fixed release state for a rift. Called from the release paths only, never from
     * render frames. A duplicate release for the charge id already being tracked is ignored, so an
     * old or repeated packet never re-anchors (and thus never restarts) a live rift.
     *
     * @param releaseTick game time of the release frame; the rift age is measured from here.
     * @param firstPerson true for the local player in first person at the release, which places the
     *                    slit on the drawn blade path; otherwise the fixed Aim plane is used.
     */
    static void onRelease(int playerId, int chargeId, Player player, Aim aim, double releaseTick,
                          boolean firstPerson) {
        syncWorld();
        // Only the caster sees the rift; sword animations and model cuts remain shared.
        if (world == null || player == null || player != Minecraft.getInstance().player) return;
        Rift live = RIFTS.get(playerId);
        if (live != null && live.chargeId == chargeId) return; // Same charge: keep the anchor.
        Vec3 look = aim.look().normalize();
        if (!finite(look) || look.lengthSqr() < 1.0e-8) return;
        Vec3 center = player.getEyePosition().add(look.scale(PLANE_DEPTH));
        Rift rift = new Rift(chargeId, releaseTick, firstPerson, aim.adjustment().active(), center, look,
                basis(center, aim, look));
        // Only the local first-person slit waits for the hand frame; everything else is settled.
        if (!firstPerson) settle(rift, rift.base);
        if (rift.slit == null) pending = rift;
        RIFTS.put(playerId, rift);
    }

    /**
     * The fixed Aim basis: the plane spans the swipe (length axis) and across (swipe x look), which
     * is perpendicular to the release look, so the opening faces the camera at the release. The
     * basis is centered on the release aim: no lateral offset is applied, adjusted or not.
     */
    private static Slit basis(Vec3 center, Aim aim, Vec3 look) {
        Vec3 across = aim.swipe().cross(look);
        if (across.lengthSqr() < 1.0e-8) {
            // Degenerate (swipe parallel to look): pick a stable perpendicular instead.
            across = look.cross(new Vec3(0, 1, 0));
            if (across.lengthSqr() < 1.0e-8) across = look.cross(new Vec3(1, 0, 0));
        }
        across = across.normalize();
        Vec3 axis = aim.swipe().subtract(look.scale(aim.swipe().dot(look)));
        if (axis.lengthSqr() < 1.0e-8) axis = look.cross(new Vec3(0, 1, 0));
        if (axis.lengthSqr() < 1.0e-8) axis = look.cross(new Vec3(1, 0, 0));
        axis = axis.normalize();
        return new Slit(center.subtract(axis.scale(HALF_LENGTH)), axis, across, HALF_LENGTH, 1F, 1F, 0F, 1F);
    }

    /** Removes a rift only when the cancel matches the live charge id. */
    static void onCancel(int playerId, int chargeId) {
        Rift rift = RIFTS.get(playerId);
        if (rift != null && rift.chargeId == chargeId) {
            RIFTS.remove(playerId);
            if (pending == rift) pending = null;
        }
    }

    // ---- First-person calibration -----------------------------------------

    /**
     * True while the local first-person rift of this charge still waits for its hand frame. Checked
     * by the slash renderer before it projects the blade endpoints, so the work happens once.
     */
    static boolean awaitingCalibration(int chargeId) {
        Rift rift = pending;
        return rift != null && rift.chargeId == chargeId
                && Minecraft.getInstance().options.getCameraType().isFirstPerson();
    }

    /**
     * Places the local first-person slit on the world call of the same slash. Called from the first
     * valid hand frame after the release with the camera-relative clip of that hand pose and the two
     * blade points the near-hand highlight travels. Each point is projected to its NDC x/y, turned
     * into a line of sight through the cached world inverse and intersected with the fixed release
     * plane, so the slit lies on the path the moving blade highlight travels, at the release depth.
     */
    static void calibrateFirstPerson(int chargeId, Matrix4f clip, Vec3 from, Vec3 to) {
        Rift rift = pending;
        if (rift == null || rift.chargeId != chargeId) return;
        if (rift.inverse == null || rift.camera == null) return;
        // Mark the attempt as consumed: a further hand frame must not move the slit again.
        pending = null;
        if (clip == null || from == null || to == null) return;
        Slit projected = project(rift, clip, from, to);
        if (projected == null) return;
        settle(rift, projected);
        rift.inverse = null;
        rift.camera = null;
    }

    private static Slit project(Rift rift, Matrix4f clip, Vec3 from, Vec3 to) {
        if (!finite(from) || !finite(to)) return null;
        Vector4f p0 = clip.transform(new Vector4f((float) from.x, (float) from.y, (float) from.z, 1F));
        Vector4f p1 = clip.transform(new Vector4f((float) to.x, (float) to.y, (float) to.z, 1F));
        if (!finite(p0) || !finite(p1) || p0.w <= 1.0e-4F || p1.w <= 1.0e-4F) return null;
        // The fixed release plane: stays at its release depth instead of following the camera.
        double distance = rift.planeCenter.subtract(rift.camera).dot(rift.aimLook);
        if (!(distance > 1.0e-3)) return null;
        Vec3 a = planeHits(rift, p0.x / p0.w, p0.y / p0.w, distance);
        Vec3 b = planeHits(rift, p1.x / p1.w, p1.y / p1.w, distance);
        if (a == null || b == null) return null;
        Vec3 delta = b.subtract(a);
        double distanceAB = delta.length();
        if (!Double.isFinite(distanceAB) || distanceAB < 1.0e-3) return null;
        Vec3 axis = delta.scale(1.0 / distanceAB);
        Vec3 across = axis.cross(rift.aimLook);
        if (across.lengthSqr() < 1.0e-6) return null;
        across = across.normalize();
        Vec3 start = a;
        double halfLength = distanceAB * .5;
        float startU = 0F, endU = 1F;
        if (rift.adjusted) {
            // Adjusted aim: the blade tip orbits the aim axis and must pass through the screen
            // centre. Centre the slit on the point where the aim line crosses the fixed release
            // plane and split it symmetrically around that point, so the tip reaches u=.5 exactly
            // at the crossing. Length never exceeds the projected span and stays inside it.
            Vec3 center = planeHits(rift, 0F, 0F, distance);
            if (center == null) return null;
            double centerU = center.subtract(a).dot(axis) / distanceAB;
            if (!Double.isFinite(centerU)) return null;
            double room = Math.min(centerU, 1.0 - centerU) * distanceAB;
            if (!(room > 0.0) || !Double.isFinite(room)) return null;
            halfLength = Math.min(HALF_LENGTH, room);
            if (!Double.isFinite(halfLength) || halfLength < 1.0e-3) return null;
            start = center.subtract(axis.scale(halfLength));
            startU = (float) ((centerU * distanceAB - halfLength) / distanceAB);
            endU = (float) ((centerU * distanceAB + halfLength) / distanceAB);
        }
        if (!Double.isFinite(halfLength) || halfLength < 1.0e-3) return null;
        Slit slit = new Slit(start, axis, across, (float) halfLength, p0.w, p1.w, startU, endU);
        if (!slit.finite() || p0.w < MIN_PROJECTED_DEPTH || p1.w < MIN_PROJECTED_DEPTH) return null;
        return slit;
    }

    /** Where the line of sight through a near-plane NDC x/y crosses the fixed release plane. */
    private static Vec3 planeHits(Rift rift, float x, float y, double distance) {
        Vec3 ray = unproject(rift.inverse, x, y);
        return ray == null ? null : intersect(rift.camera, ray, rift.aimLook, distance);
    }

    /** World-space direction of the line of sight through a near-plane NDC point. */
    private static Vec3 unproject(Matrix4f inverse, float x, float y) {
        Vec3 near = unprojectPoint(inverse, x, y, -1F);
        Vec3 far = unprojectPoint(inverse, x, y, 1F);
        if (near == null || far == null) return null;
        Vec3 ray = far.subtract(near);
        return finite(ray) && ray.lengthSqr() > 1.0e-9 ? ray.normalize() : null;
    }

    private static Vec3 unprojectPoint(Matrix4f inverse, float x, float y, float z) {
        Vector4f point = new Vector4f(x, y, z, 1F).mul(inverse);
        if (!finite(point) || Math.abs(point.w) < 1.0e-6F) return null;
        return new Vec3(point.x / point.w, point.y / point.w, point.z / point.w);
    }

    /**
     * Intersection of the ray with the release plane, or null when it does not reach it.
     * {@code distance} is the fixed point-on-plane distance from the camera to
     * {@code rift.planeCenter}, so the depth never follows the camera.
     */
    private static Vec3 intersect(Vec3 eye, Vec3 direction, Vec3 aimLook, double distance) {
        double along = direction.dot(aimLook);
        if (!(along > 1.0e-4)) return null;
        double scale = distance / along;
        if (!(scale < PLANE_DEPTH * 3) || !Double.isFinite(scale)) return null;
        Vec3 hit = eye.add(direction.scale(scale));
        return finite(hit) ? hit : null;
    }

    // ---- Rendering --------------------------------------------------------

    static void render(RenderLevelStageEvent event) {
        if (RIFTS.isEmpty()) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        double now = mc.level.getGameTime() + (double) partial;
        RenderType shaderPass = shaderType();
        RenderType fallbackPass = shaderPass == null ? fallbackType() : null;
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer consumer = buffers.getBuffer(shaderPass != null ? shaderPass : fallbackPass);
        boolean useShader = shaderPass != null;

        PoseStack pose = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        // The world clip of this frame before the camera translation, cached for the one calibration.
        Rift waiting = pending;
        if (waiting != null && mc.options.getCameraType().isFirstPerson()) {
            Matrix4f inverse = new Matrix4f(event.getProjectionMatrix())
                    .mul(RenderSystem.getModelViewMatrix()).mul(pose.last().pose()).invert();
            if (inverse.isFinite()) {
                waiting.inverse = inverse;
                waiting.camera = camera;
            }
        }
        pose.pushPose();
        pose.translate(-camera.x, -camera.y, -camera.z);
        Matrix4f matrix = pose.last().pose();
        try {
            Iterator<Map.Entry<Integer, Rift>> iterator = RIFTS.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                Rift rift = entry.getValue();
                if (!(mc.level.getEntity(entry.getKey()) instanceof Player)) {
                    iterator.remove();
                    if (pending == rift) pending = null;
                    continue;
                }
                float age = (float) (now - rift.releaseTick);
                if (age < 0) continue;
                float finish = rift.slit == null ? sweepEnd(rift) : rift.completionAge;
                if (age >= finish + FADE_TICKS) {
                    iterator.remove();
                    if (pending == rift) pending = null;
                    continue;
                }
                if (rift.slit == null) {
                    // Never draw the Aim placeholder into a visible frame: wait, then lock the base.
                    if (age < CALIBRATION_FALLBACK_TICKS) continue;
                    settle(rift, rift.base);
                    rift.inverse = null;
                    rift.camera = null;
                    if (pending == rift) pending = null;
                }
                drawRift(consumer, matrix, rift, age, useShader);
            }
        } finally {
            pose.popPose();
            if (useShader) {
                buffers.endBatch(shaderPass);
            } else {
                buffers.endBatch(fallbackPass);
            }
        }
    }

    /** Solve once, from the animation clock rather than the first frame that observes completion. */
    private static void settle(Rift rift, Slit slit) {
        rift.slit = slit;
        rift.completionAge = ageAt(rift, slit, 1F);
        for (int i = 0; i < SPARK_COUNT; i++) {
            rift.sparkAges[i] = ageAt(rift, slit, (i + 1F) / (SPARK_COUNT + 1F));
        }
    }

    /** Solve from the release clock, so skipped frames cannot re-emit or prolong flecks. */
    private static float ageAt(Rift rift, Slit slit, float progress) {
        float low = 0, high = sweepEnd(rift);
        for (int i = 0; i < 20; i++) {
            float middle = (low + high) * .5F;
            if (advance(slit, sweep(rift, middle)) >= progress) high = middle;
            else low = middle;
        }
        return high;
    }

    private static float sweepEnd(Rift rift) {
        return rift.firstPerson ? ExecutionSwordPose.FIRST_PERSON_SLASH_TICKS : ExecutionSwordPose.SLASH_TICKS;
    }

    private static float opacity(Rift rift, float age) {
        return rift.slit == null ? 0F : 1F - Mth.clamp((age - rift.completionAge) / FADE_TICKS, 0F, 1F);
    }

    /** The near-hand hint shares the world trail's endpoint and fade clock. */
    static float leadingEdgeOpacity(int chargeId, float age) {
        var player = Minecraft.getInstance().player;
        Rift rift = player == null ? null : RIFTS.get(player.getId());
        return rift != null && rift.chargeId == chargeId ? opacity(rift, age) : 0F;
    }

    private static void drawRift(VertexConsumer consumer, Matrix4f matrix, Rift rift, float age,
                                 boolean useShader) {
        Slit slit = rift.slit;
        if (slit == null) return;
        float fade = opacity(rift, age);
        float length = slit.halfLength * 2F;
        float end = length * advance(slit, sweep(rift, age));
        if (end <= .001F || fade <= 0F) return;
        float taper = Math.min(MAX_TAPER, Math.min(end / 3F, length / 3F));
        for (TrailLayer layer : LAYERS) {
            float peak = layer.halfWidth;
            drawSpan(consumer, matrix, slit, layer, 0F, taper, 0F, peak, length, end, fade, useShader);
            if (end - taper > taper) {
                drawSpan(consumer, matrix, slit, layer, taper, end - taper, peak, peak,
                        length, end, fade, useShader);
            }
            drawSpan(consumer, matrix, slit, layer, end - taper, end, peak, 0F,
                    length, end, fade, useShader);
        }
        drawSparks(consumer, matrix, rift, age, useShader);
    }

    /** Static UVs preserve the profile as the zipper exposes more of the fixed world line. */
    private static void drawSpan(VertexConsumer consumer, Matrix4f matrix, Slit slit, TrailLayer layer,
                                 float a0, float a1, float w0, float w1, float length, float end,
                                 float fade, boolean useShader) {
        if (a1 <= a0) return;
        float headStart = Math.max(0F, end - HEAD_LENGTH);
        if (a0 < headStart && a1 > headStart) {
            float width = Mth.lerp((headStart - a0) / (a1 - a0), w0, w1);
            drawSpan(consumer, matrix, slit, layer, a0, headStart, w0, width, length, end, fade, useShader);
            drawSpan(consumer, matrix, slit, layer, headStart, a1, width, w1, length, end, fade, useShader);
            return;
        }
        float alpha0 = layer.alpha * fade * (1F + .2F * Mth.clamp((a0 - headStart) / HEAD_LENGTH, 0F, 1F));
        float alpha1 = layer.alpha * fade * (1F + .2F * Mth.clamp((a1 - headStart) / HEAD_LENGTH, 0F, 1F));
        drawProfile(consumer, matrix, slit.across, slit.start.add(slit.axis.scale(a0)),
                slit.start.add(slit.axis.scale(a1)), w0, w1, a0 / length, a1 / length,
                ExecutionBladeModel.trailColor(layer.whiteMix), alpha0, alpha1, useShader);
    }

    /** Six release-clock flecks, fixed to this slash rather than spawned per render frame. */
    private static void drawSparks(VertexConsumer consumer, Matrix4f matrix, Rift rift, float age,
                                   boolean useShader) {
        Slit slit = rift.slit;
        float fade = opacity(rift, age);
        if (slit == null || fade <= 0F) return;
        for (int i = 0; i < SPARK_COUNT; i++) {
            float elapsed = age - rift.sparkAges[i];
            if (elapsed < 0F || elapsed >= SPARK_TICKS) continue;
            float t = elapsed / SPARK_TICKS;
            float side = sparkNoise(rift.chargeId, i, 0) < .5F ? -1F : 1F;
            float span = .04F + .08F * sparkNoise(rift.chargeId, i, 1);
            float width = .001F + .001F * sparkNoise(rift.chargeId, i, 2);
            float offset = side * (.018F + (.025F + .04F * sparkNoise(rift.chargeId, i, 3)) * t);
            float along = slit.halfLength * 2F * (i + 1F) / (SPARK_COUNT + 1F) - .035F * t;
            Vec3 head = slit.start.add(slit.axis.scale(along)).add(slit.across.scale(offset));
            Vec3 tail = head.subtract(slit.axis.scale(span)).add(slit.across.scale(side * .012F));
            Vec3 middle = tail.lerp(head, .8);
            int color = ExecutionBladeModel.trailColor(.3F + .4F * sparkNoise(rift.chargeId, i, 4));
            float alpha = .85F * (1F - t) * fade;
            drawProfile(consumer, matrix, slit.across, tail, middle, 0F, width, 0F, .8F,
                    color, 0F, alpha, useShader);
            drawProfile(consumer, matrix, slit.across, middle, head, width, 0F, .8F, 1F,
                    color, alpha, 0F, useShader);
        }
    }

    private static float sparkNoise(int chargeId, int index, int salt) {
        int seed = chargeId * 0x9E3779B9 ^ index * 0x85EBCA6B ^ salt * 0xC2B2AE35;
        seed = (seed ^ seed >>> 16) * 0x7FEB352D;
        seed = (seed ^ seed >>> 15) * 0x846CA68B;
        return ((seed ^ seed >>> 16) >>> 8) / 16777215F;
    }

    /** 0..1 progress of the mode's outward draw, from the shared sword sweep factors. */
    private static float sweep(Rift rift, float age) {
        return rift.firstPerson
                ? ExecutionSwordPose.position(ExecutionSwordPose.firstPersonSweep(age))
                : ExecutionSwordPose.thirdPersonSweep(age);
    }

    /**
     * Normalised world advance. With endpoint depths {@code w0,w1} the projected advance is
     * {@code t*w1 / lerp(t, w0, w1)}: it starts at the first point, ends exactly on the second and
     * stays closest to the moving blade in between. That raw progress is then remapped through the
     * slice of the projected span this slit actually covers ({@code startU..endU}), so the visible
     * head follows the real blade crossings instead of running ahead of them.
     */
    private static float advance(Slit slit, float t) {
        float raw = t;
        if (slit.w0 != 1F || slit.w1 != 1F) {
            float depth = Mth.lerp(t, slit.w0, slit.w1);
            if (depth >= MIN_PROJECTED_DEPTH) {
                float u = t * slit.w1 / depth;
                if (Float.isFinite(u)) raw = Mth.clamp(u, 0F, 1F);
            }
        }
        float span = slit.endU - slit.startU;
        if (!Float.isFinite(span) || span <= 1.0e-4F) return raw;
        return Mth.clamp((raw - slit.startU) / span, 0F, 1F);
    }

    /** Shader and fallback share geometry, tint, alpha and transverse profile. */
    private static void drawProfile(VertexConsumer consumer, Matrix4f matrix, Vec3 across, Vec3 a, Vec3 b,
                                    float w0, float w1, float u0, float u1, int color,
                                    float alpha0, float alpha1, boolean useShader) {
        int r = color >> 16 & 255, g = color >> 8 & 255, bl = color & 255;
        int bands = useShader ? 1 : SOFT_BANDS;
        for (int i = 0; i < bands; i++) {
            float low = -1F + 2F * i / bands;
            float high = -1F + 2F * (i + 1) / bands;
            quad(consumer, matrix, across, a, b, w0, w1, u0, u1, low, high,
                    r, g, bl, alpha0, alpha1, useShader);
        }
    }

    /** Emits one profile strip, tapering to the same endpoints in every layer. */
    private static void quad(VertexConsumer consumer, Matrix4f matrix, Vec3 across, Vec3 a, Vec3 b,
                             float w0, float w1, float u0, float u1, float vLow, float vHigh,
                             int r, int g, int bl, float alpha0, float alpha1, boolean useUv) {
        Vec3 aLow = a.add(across.scale(w0 * vLow));
        Vec3 bLow = b.add(across.scale(w1 * vLow));
        Vec3 bHigh = b.add(across.scale(w1 * vHigh));
        Vec3 aHigh = a.add(across.scale(w0 * vHigh));
        vertex(consumer, matrix, aLow, u0, vLow * SHADER_V_HALF, r, g, bl, alpha0, useUv);
        vertex(consumer, matrix, bLow, u1, vLow * SHADER_V_HALF, r, g, bl, alpha1, useUv);
        vertex(consumer, matrix, bHigh, u1, vHigh * SHADER_V_HALF, r, g, bl, alpha1, useUv);
        vertex(consumer, matrix, aHigh, u0, vHigh * SHADER_V_HALF, r, g, bl, alpha0, useUv);
    }

    private static void vertex(VertexConsumer consumer, Matrix4f matrix, Vec3 p, float u, float v,
                               int r, int g, int b, float alpha, boolean useUv) {
        var builder = consumer.addVertex(matrix, (float) p.x, (float) p.y, (float) p.z);
        alpha = Mth.clamp(alpha, 0F, 1F);
        if (useUv) {
            builder.setUv(Mth.clamp(u, 0F, 1F), v + .5F);
        } else {
            // Match execution_rift.fsh without writing UVs to POSITION_COLOR vertices.
            float across = Math.max(0F, 1F - 4F * v * v);
            alpha *= across * across * (.65F + .35F * Mth.clamp(u, 0F, 1F));
        }
        builder.setColor(r, g, b, (int) (255 * alpha));
    }

    /** Minecraft's Vec3 has no isFinite() in 1.21.1; check the three components directly. */
    private static boolean finite(Vec3 v) {
        return Double.isFinite(v.x) && Double.isFinite(v.y) && Double.isFinite(v.z);
    }

    private static boolean finite(Vector4f v) {
        return Float.isFinite(v.x) && Float.isFinite(v.y) && Float.isFinite(v.z) && Float.isFinite(v.w);
    }

    // ---- Rift state -------------------------------------------------------

    /**
     * Straight slit frame: {@code start} is the u=0 end, {@code axis} its constant direction and
     * {@code across} the perpendicular width axis. {@code halfLength} is half the full slit length
     * and {@code w0}/{@code w1} are the projected depths of the two endpoints (both 1 for the
     * fixed Aim base). {@code startU}/{@code endU} are the slice of the projected blade span this
     * slit covers: 0..1 for the fixed Aim base, the symmetric sub-range around the aim line for an
     * adjusted slit.
     */
    private record Slit(Vec3 start, Vec3 axis, Vec3 across, float halfLength, float w0, float w1,
                        float startU, float endU) {
        Slit(Vec3 start, Vec3 axis, Vec3 across, float halfLength, float w0, float w1) {
            this(start, axis, across, halfLength, w0, w1, 0F, 1F);
        }

        boolean finite() {
            return ExecutionRiftRenderer.finite(start) && ExecutionRiftRenderer.finite(axis) && ExecutionRiftRenderer.finite(across) && Float.isFinite(halfLength)
                    && Float.isFinite(w0) && Float.isFinite(w1)
                    && Float.isFinite(startU) && Float.isFinite(endU);
        }
    }

    private static final class Rift {
        final int chargeId;
        final double releaseTick;
        /** Selected once at the release: the local first-person blade path, else the Aim plane. */
        final boolean firstPerson;
        /** True when the release aim carried a manual adjustment (roll and/or offset). */
        final boolean adjusted;
        /** World release plane: 1.4 blocks in front of the release eye, normal = the release look. */
        final Vec3 planeCenter;
        /** The release look, used for the plane depth of every unprojected point. */
        final Vec3 aimLook;
        /** The fixed Aim basis, used as is for remote/third person and as the calibration fallback. */
        final Slit base;
        /** The drawn slit; null only while the local first-person calibration is still missing. */
        Slit slit;
        float completionAge;
        final float[] sparkAges = new float[SPARK_COUNT];
        /** Inverse of this frame's world clip and its camera, cached while the calibration waits. */
        Matrix4f inverse;
        Vec3 camera;

        Rift(int chargeId, double releaseTick, boolean firstPerson, boolean adjusted, Vec3 planeCenter,
             Vec3 aimLook, Slit base) {
            this.chargeId = chargeId;
            this.releaseTick = releaseTick;
            this.firstPerson = firstPerson;
            this.adjusted = adjusted;
            this.planeCenter = planeCenter;
            this.aimLook = aimLook;
            this.base = base;
        }
    }
}
