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
 * Client-only execution world rift.
 *
 * <p>The rift is a straight, narrow zipper slit: a fixed world line along the swipe, held at a
 * constant width (only the two very ends taper to a point) with the dark core and crimson rim of
 * the previous look. The plane it opens on is fixed once per release, so it never follows the
 * moving camera afterwards.</p>
 *
 * <p>Lifecycle is tick based, measured from the release frame: the slit is revealed from the
 * sword-side end (u=0) toward the other end (u=1), stays fully open at full width and opacity
 * after that, and is removed at tick 20 ({@link #EXPIRE_TICKS}) with no retract or fade.</p>
 *
 * <p>The reveal follows the drawn blade: the sweep factor of the hand pose
 * ({@code Cut.sweep}, exposed as {@link ExecutionSwordPose#firstPersonSweep} /
 * {@link ExecutionSwordPose#position}) for the local first person and the body swing
 * ({@link ExecutionSwordPose#thirdPersonSweep}) otherwise, chosen once at the release. For the
 * local first person the slit is laid on the world call of the same slash by projecting the blade
 * point used by the near-hand highlight at the start and the end of the sweep (see
 * {@link #calibrateFirstPerson}) and intersecting those two lines of sight with the fixed release
 * plane. Until that calibration exists the rift has no slit at all: it is <em>pending</em> and not
 * drawn. If the projection fails it stays undrawn until the age reaches
 * {@link #CALIBRATION_FALLBACK_TICKS}, then locks the fixed Aim base so the effect never snaps
 * during a visible frame. Once settled the slit and the release plane are immutable.</p>
 *
 * <p>Rendering is a single procedural translucent pass with a real alpha blend (never additive), so
 * the near-black core actually covers bright backgrounds. With the dedicated shader the geometry
 * carries static UVs: u is the position along the whole slit (so the detail is clipped, not
 * stretched, as the front advances) and v is mapped across the local width. Without the shader the
 * same silhouette is drawn as non-overlapping colour bands: near-black fill, two crimson rims and a
 * thin hot outline.</p>
 */
@EventBusSubscriber(modid = DGModules.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class ExecutionRiftRenderer {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation SHADER_ID =
            ResourceLocation.fromNamespaceAndPath(DGModules.MODID, "execution_rift");
    private static final int BUFFER_SIZE = 4096;

    static final float HALF_LENGTH = 1.15F;
    /** Narrow slit width, hard cap: the width is never broader than this. */
    static final float PEAK_HALF_WIDTH = 0.075F;
    static final float EXPIRE_TICKS = 20F;

    /** Distance from the release eye to the fixed release plane. */
    private static final double PLANE_DEPTH = 1.4;
    /** Longest taper at either end, in world blocks along the slit. */
    private static final float MAX_TAPER = .12F;
    /** Below this projected depth the projective advance falls back to the plain sweep. */
    private static final float MIN_PROJECTED_DEPTH = .05F;
    /** Age at which an uncalibrated slit is replaced by the fixed Aim base instead of staying hidden. */
    private static final float CALIBRATION_FALLBACK_TICKS = 3F;

    // Vertex alpha handed to the custom shader; the fragment shader multiplies it into its own
    // alpha profile. Fallback bands are near opaque because they are short additive-free fills.
    private static final int CORE_ALPHA = 243;  // ~.95
    private static final int EDGE_ALPHA = 255;  // 1
    // Positions across the (tapered) slit in the fallback bands, 0 = centre line, 1 = outer edge.
    private static final float EDGE_FILL_INNER = .84F;
    private static final float RIM_INNER = .88F;
    /** Relates the geometric taper width (w) to the shader's across coordinate (v). */
    private static final float SHADER_V_HALF = .5F;

    // Static fallback colours: near-black interior fill, red rims, white-hot outer line.
    private static final int CORE_R = 10, CORE_G = 2, CORE_B = 6, CORE_A = CORE_ALPHA;
    private static final int RIM_R = 196, RIM_G = 22, RIM_B = 34, RIM_A = EDGE_ALPHA;
    private static final int HOT_R = 255, HOT_G = 222, HOT_B = 228, HOT_A = EDGE_ALPHA;

    private static volatile ShaderInstance shader;

    // White vertex tint for the shader pass; the fragment shader owns the actual colour.
    private static final int WHITE_R = 255, WHITE_G = 255, WHITE_B = 255;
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
                    RenderStateShard.POSITION_COLOR_SHADER
            );
        }
        return fallbackType;
    }

    /**
     * Shared rift composite: real alpha blending (TRANSLUCENT_TRANSPARENCY, never LIGHTNING's
     * additive one), regular depth test and colour write. Callers draw centre-first so the
     * translucent blend still puts the near-black core in front of the red bands.
     */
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
                        .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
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
        if (world == null || player == null) return;
        Rift live = RIFTS.get(playerId);
        if (live != null && live.chargeId == chargeId) return; // Same charge: keep the anchor.
        Vec3 look = aim.look().normalize();
        if (!finite(look) || look.lengthSqr() < 1.0e-8) return;
        Vec3 center = player.getEyePosition().add(look.scale(PLANE_DEPTH));
        Rift rift = new Rift(chargeId, releaseTick, firstPerson, aim.adjustment().active(), center, look,
                basis(center, aim, look));
        // Only the local first-person slit waits for the hand frame; everything else is settled.
        rift.slit = firstPerson ? null : rift.base;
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
        rift.slit = projected;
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
                if (age >= EXPIRE_TICKS) {
                    iterator.remove();
                    if (pending == rift) pending = null;
                    continue;
                }
                if (rift.slit == null) {
                    // Never draw the Aim placeholder into a visible frame: wait, then lock the base.
                    if (age < CALIBRATION_FALLBACK_TICKS) continue;
                    rift.slit = rift.base;
                    rift.inverse = null;
                    rift.camera = null;
                    if (pending == rift) pending = null;
                }
                drawRift(consumer, matrix, rift, age, useShader);
            }
        } finally {
            pose.popPose();
            if (useShader) {
                setTime((float) (now / 20.0));
                buffers.endBatch(shaderPass);
            } else {
                buffers.endBatch(fallbackPass);
            }
        }
    }

    private static void setTime(float seconds) {
        ShaderInstance current = shader;
        if (current == null) return;
        var time = current.getUniform("u_Time");
        if (time != null) time.set(seconds);
    }

    private static void drawRift(VertexConsumer consumer, Matrix4f matrix, Rift rift, float age,
                                 boolean useShader) {
        Slit slit = rift.slit;
        if (slit == null) return;
        // Fixed shape for the whole life: full length, width and opacity, no close interpolation.
        float length = slit.halfLength * 2F;
        float end = length * advance(slit, sweep(rift, age));
        if (end <= .001F) return;
        float taper = Math.min(MAX_TAPER, Math.min(end / 3F, length / 3F));
        float peak = PEAK_HALF_WIDTH;
        Vec3 start = slit.start;
        // Three contiguous sections inside the current length: a short taper from the sword-side
        // end, the constant narrow middle and a taper that ends in a point exactly at the front.
        drawSpan(consumer, matrix, slit, start, 0F, taper, 0F, peak, length, 1F, useShader);
        if (end - taper > taper) {
            drawSpan(consumer, matrix, slit, start, taper, end - taper, peak, peak, length, 1F, useShader);
        }
        drawSpan(consumer, matrix, slit, start, end - taper, end, peak, 0F, length, 1F, useShader);
    }

    /**
     * Draws {@code a0..a1} world blocks along the slit. UVs are the static position along the whole
     * slit ({@code a / length}), so the detail is clipped rather than stretched as the front moves.
     */
    private static void drawSpan(VertexConsumer consumer, Matrix4f matrix, Slit slit, Vec3 start,
                                 float a0, float a1, float w0, float w1, float length, float fade,
                                 boolean useShader) {
        if (a1 <= a0 || length <= 1.0e-5F) return;
        float u0 = Mth.clamp(a0 / length, 0F, 1F);
        float u1 = Mth.clamp(a1 / length, 0F, 1F);
        Vec3 a = start.add(slit.axis.scale(a0));
        Vec3 b = start.add(slit.axis.scale(a1));
        if (useShader) {
            // The shader supplies the profile; Java hands over a neutral white tint, the static
            // clipped UVs and the per-vertex opacity (the geometry carries the tip taper).
            quad(consumer, matrix, slit.across, a, b, w0, w1, u0, u1, -1F, 1F,
                    WHITE_R, WHITE_G, WHITE_B, CORE_ALPHA, fade, true);
        } else {
            drawBands(consumer, matrix, slit.across, a, b, w0, w1, u0, u1, fade);
        }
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

    /**
     * Colour-only silhouette: one near-black interior fill plus symmetric red rims, drawn as
     * non-overlapping across bands over the identical straight slit.
     */
    private static void drawBands(VertexConsumer consumer, Matrix4f matrix, Vec3 across, Vec3 a, Vec3 b,
                                  float w0, float w1, float u0, float u1, float fade) {
        // Interior: |v| <= EDGE_FILL_INNER (near black, slightly plum).
        quad(consumer, matrix, across, a, b, w0, w1, u0, u1,
                0F, EDGE_FILL_INNER, CORE_R, CORE_G, CORE_B, CORE_A, fade, false);
        quad(consumer, matrix, across, a, b, w0, w1, u0, u1,
                -EDGE_FILL_INNER, 0F, CORE_R, CORE_G, CORE_B, CORE_A, fade, false);
        // Symmetric red rims just inside the outline.
        quad(consumer, matrix, across, a, b, w0, w1, u0, u1,
                EDGE_FILL_INNER, RIM_INNER, RIM_R, RIM_G, RIM_B, RIM_A, fade, false);
        quad(consumer, matrix, across, a, b, w0, w1, u0, u1,
                -RIM_INNER, -EDGE_FILL_INNER, RIM_R, RIM_G, RIM_B, RIM_A, fade, false);
        // Thin hot line on the outermost sliver, kept distinct from the rim band.
        quad(consumer, matrix, across, a, b, w0, w1, u0, u1,
                RIM_INNER, 1F, HOT_R, HOT_G, HOT_B, HOT_A, fade, false);
        quad(consumer, matrix, across, a, b, w0, w1, u0, u1,
                -1F, -RIM_INNER, HOT_R, HOT_G, HOT_B, HOT_A, fade, false);
    }

    /**
     * Emits one longitudinal quad between the endpoints {@code a..b}, bounded by the tapered local
     * half widths {@code w0..w1} and limited to the across positions {@code vLow..vHigh}
     * (0 = centre line, +-1 = full width).
     */
    private static void quad(VertexConsumer consumer, Matrix4f matrix, Vec3 across, Vec3 a, Vec3 b,
                             float w0, float w1, float u0, float u1, float vLow, float vHigh,
                             int r, int g, int bl, int opacityByte, float alphaScale, boolean useUv) {
        float alpha = (opacityByte / 255F) * alphaScale;
        Vec3 aLow = a.add(across.scale(w0 * vLow));
        Vec3 bLow = b.add(across.scale(w1 * vLow));
        Vec3 bHigh = b.add(across.scale(w1 * vHigh));
        Vec3 aHigh = a.add(across.scale(w0 * vHigh));
        // v across the slit is independent of the taper: the rim profile keeps its fraction of the
        // local width while w0/w1 shrink the geometry toward the tapered ends.
        vertex(consumer, matrix, aLow, u0, vLow * SHADER_V_HALF, r, g, bl, alpha, useUv);
        vertex(consumer, matrix, bLow, u1, vLow * SHADER_V_HALF, r, g, bl, alpha, useUv);
        vertex(consumer, matrix, bHigh, u1, vHigh * SHADER_V_HALF, r, g, bl, alpha, useUv);
        vertex(consumer, matrix, aHigh, u0, vHigh * SHADER_V_HALF, r, g, bl, alpha, useUv);
    }

    private static void vertex(VertexConsumer consumer, Matrix4f matrix, Vec3 p, float u, float v,
                               int r, int g, int b, float alpha, boolean useUv) {
        var builder = consumer.addVertex(matrix, (float) p.x, (float) p.y, (float) p.z);
        if (useUv) {
            // Only the shader format (POSITION_TEX_COLOR) carries a UV attribute; the colour-only
            // fallback (POSITION_COLOR) must not call setUv or the buffer build fails.
            builder.setUv(Mth.clamp(u, 0, 1), v + .5F);
        }
        builder.setColor(r, g, b, (int) (255 * Mth.clamp(alpha, 0, 1)));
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
