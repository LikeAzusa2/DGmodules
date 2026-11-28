package com.likeazusa2.dgmodules.client.render;

import com.brandon3055.draconicevolution.init.DEContent;
import com.likeazusa2.dgmodules.client.ClientTickHandler;
import com.likeazusa2.dgmodules.logic.ExecutionSlashGeometry;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

import java.lang.ref.WeakReference;

final class ExecutionPreviewRenderer {
    private static final double RANGE = ExecutionSlashGeometry.RANGE;
    private static final Vec3 UP = new Vec3(0, 1, 0);
    private static final RenderType PREVIEW_TYPE = RenderType.create(
            "dgmodules:execution_preview", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
            256, false, false, RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                    .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .setOutputState(RenderStateShard.PARTICLES_TARGET)
                    .createCompositeState(false));
    private static Charge charge;

    private ExecutionPreviewRenderer() {}

    static void setCharge(int playerId, boolean charging, float yaw, float pitch) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || player.getId() != playerId) return;
        charge = charging ? new Charge(player, yaw, pitch) : null;
    }

    static void render(RenderLevelStageEvent event) {
        Charge active = charge;
        if (active == null) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        ClientLevel level = mc.level;
        if (player == null || level == null || active.player.get() != player || player.level() != level
                || !ClientTickHandler.isExecutionCharging() || !player.isAlive() || player.isSpectator()
                || !player.getMainHandItem().is(DEContent.SWORD_CHAOTIC.get())) {
            charge = null;
            return;
        }
        if (mc.screen != null || mc.isPaused() || event.getCamera().getEntity() != player) return;

        Vec3 eye = player.getEyePosition();
        var aim = ExecutionSlashGeometry.aim(active.yaw, active.pitch, player.getYRot(), player.getXRot(),
                player.getMainArm(), ClientTickHandler.executionAdjustment());
        Vec3 forward = aim.look();
        if (level.getGameTime() != active.lastTick) select(active, level, player, eye, forward);

        Vec3 swipe = aim.swipe();
        LivingEntity target = active.target.get();
        boolean onTarget = eligible(player, target, eye, forward)
                && (target.getBoundingBox().contains(eye)
                || target.getBoundingBox().clip(eye, eye.add(forward.scale(active.blockDistance))).isPresent());

        Vec3 camera = event.getCamera().getPosition();
        Vec3 point;
        Vec3 normal;
        double halfLength;
        if (onTarget) {
            AABB bounds = target.getBoundingBox();
            var cut = ExecutionSlashGeometry.cutPlane(player.position(), eye, bounds, aim);
            float partial = event.getPartialTick().getGameTimeDeltaPartialTick(false);
            Vec3 renderOffset = target.getPosition(partial).subtract(target.position());
            normal = cut.normal();
            point = frontOfTarget(cut.point().add(renderOffset), normal, camera, bounds.move(renderOffset));
            halfLength = Mth.clamp(target.getBbWidth() * 0.425, 0.20, 0.475);
        } else {
            double reach = Math.min(3.0, active.blockDistance - 0.08);
            if (reach < 0.75) return;
            point = eye.add(forward.scale(reach));
            normal = ExecutionSlashGeometry.planeNormal(player.position(), point, swipe);
            if (aim.cutOffset() != 0) point = point.add(normal.scale(aim.cutOffset() * .55));
            halfLength = 0.31;
        }

        Vec3 toPoint = point.subtract(camera);
        if (toPoint.lengthSqr() < 0.04) return;
        Vec3 dir = normal.cross(toPoint).normalize();
        if (dir.lengthSqr() < 1.0e-6) dir = swipe.subtract(normal.scale(swipe.dot(normal))).normalize();
        if (dir.lengthSqr() < 1.0e-6) dir = normal.cross(Math.abs(normal.y) < 0.9 ? UP : new Vec3(1, 0, 0)).normalize();
        Vec3 half = dir.scale(halfLength);
        draw(mc, event.getPoseStack().last().pose(), camera, point.subtract(half), point, point.add(half),
                onTarget ? 69 : 41);
    }

    private static Vec3 frontOfTarget(Vec3 point, Vec3 normal, Vec3 camera, AABB bounds) {
        // Find the camera-facing edge in the cut plane. A small margin clears models
        // that extend beyond their hitbox while the depth test still hides the line behind walls.
        Vec3 toCamera = camera.subtract(point);
        Vec3 projectedCamera = camera.subtract(normal.scale(toCamera.dot(normal)));
        AABB padded = bounds.inflate(Mth.clamp(bounds.getXsize() * 0.18, 0.08, 0.25));
        if (padded.contains(projectedCamera)) return point;
        return padded.clip(projectedCamera, point).orElse(point);
    }

    private static void select(Charge active, ClientLevel level, LocalPlayer player, Vec3 eye, Vec3 forward) {
        active.lastTick = level.getGameTime();
        Vec3 end = eye.add(forward.scale(RANGE));
        BlockHitResult hit = level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        active.blockDistance = hit.getType() == HitResult.Type.MISS ? RANGE : eye.distanceTo(hit.getLocation());
        Vec3 rayEnd = eye.add(forward.scale(active.blockDistance));
        AABB area = new AABB(eye, rayEnd).inflate(1.0e-4).intersect(player.getBoundingBox().inflate(RANGE, 2, RANGE));
        LivingEntity best = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, area,
                entity -> eligible(player, entity, eye, forward))) {
            AABB bounds = target.getBoundingBox();
            Vec3 intersection = bounds.contains(eye) ? eye : bounds.clip(eye, rayEnd).orElse(null);
            if (intersection == null) continue;
            double distance = eye.distanceToSqr(intersection);
            if (distance < nearest) {
                best = target;
                nearest = distance;
            }
        }
        if (best != active.target.get()) active.target = new WeakReference<>(best);
    }

    private static boolean eligible(LocalPlayer player, LivingEntity target, Vec3 eye, Vec3 forward) {
        return target != null && target != player && target.isAlive() && !target.isRemoved()
                && !target.isSpectator() && !target.isInvisibleTo(player)
                && ExecutionSlashGeometry.inCone(eye, target.getBoundingBox().getCenter(), forward);
    }

    private static void draw(Minecraft mc, Matrix4f matrix, Vec3 camera, Vec3 a, Vec3 mid, Vec3 b, int alpha) {
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer vc = buffers.getBuffer(PREVIEW_TYPE);
        Vec3 dir = b.subtract(a).normalize();
        Vec3 side = dir.cross(mid.subtract(camera));
        if (side.lengthSqr() < 1.0e-8) side = dir.cross(new Vec3(0.0, 1.0, 0.0));
        if (side.lengthSqr() < 1.0e-8) side = new Vec3(1.0, 0.0, 0.0);
        side = side.normalize();
        quad(vc, matrix, camera, a, mid, side, 0, alpha);
        quad(vc, matrix, camera, mid, b, side, alpha, 0);
        buffers.endBatch(PREVIEW_TYPE);
    }

    private static void quad(VertexConsumer vc, Matrix4f matrix, Vec3 camera, Vec3 p0, Vec3 p1, Vec3 side, int a0, int a1) {
        float h0 = 0.002F * (float) Math.sqrt(p0.distanceToSqr(camera));
        float h1 = 0.002F * (float) Math.sqrt(p1.distanceToSqr(camera));
        put(vc, matrix, camera, p0, side, -h0, a0);
        put(vc, matrix, camera, p0, side, h0, a0);
        put(vc, matrix, camera, p1, side, h1, a1);
        put(vc, matrix, camera, p1, side, -h1, a1);
    }

    private static void put(VertexConsumer vc, Matrix4f matrix, Vec3 camera, Vec3 p, Vec3 side, float w, int alpha) {
        vc.addVertex(matrix, (float) (p.x - camera.x + side.x * w), (float) (p.y - camera.y + side.y * w),
                (float) (p.z - camera.z + side.z * w)).setColor(232, 214, 197, alpha);
    }

    private static final class Charge {
        final WeakReference<LocalPlayer> player;
        final float yaw, pitch;
        WeakReference<LivingEntity> target = new WeakReference<>(null);
        double blockDistance = RANGE;
        long lastTick = Long.MIN_VALUE;

        Charge(LocalPlayer player, float yaw, float pitch) {
            this.player = new WeakReference<>(player);
            this.yaw = yaw;
            this.pitch = pitch;
        }
    }
}
