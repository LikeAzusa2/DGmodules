package com.likeazusa2.dgmodules.client.render;

import com.brandon3055.draconicevolution.client.render.item.RenderModularSword;
import com.likeazusa2.dgmodules.DGModules;
import com.likeazusa2.dgmodules.client.ClientTickHandler;
import com.likeazusa2.dgmodules.client.sound.ExecutionChargeSound;
import com.likeazusa2.dgmodules.logic.ExecutionSlashGeometry;
import com.likeazusa2.dgmodules.logic.ExecutionSlashGeometry.Adjustment;
import com.likeazusa2.dgmodules.network.C2SExecutionCharge.Stage;
import com.likeazusa2.dgmodules.network.S2CExecutionAnimation;
import com.likeazusa2.dgmodules.network.S2CExecutionCutEffect;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.math.Axis;
import com.brandon3055.draconicevolution.init.DEContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.ClientHooks;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.neoforged.neoforge.client.event.RenderHandEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Quaternionf;

import java.util.HashMap;
import java.util.Map;

@EventBusSubscriber(modid = DGModules.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class ExecutionSlashRenderer {
    private static final RenderType RIBBON_TYPE = RenderType.create(
            "dgmodules:execution_ribbon", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS,
            1536, false, true, RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                    .setTransparencyState(RenderStateShard.LIGHTNING_TRANSPARENCY)
                    .setDepthTestState(RenderStateShard.LEQUAL_DEPTH_TEST)
                    .setCullState(RenderStateShard.NO_CULL)
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .createCompositeState(false));
    private static final int LEADING_EDGE_SEGMENTS = 6;
    // Short trailing window of the rigid outward draw covered by the near-hand leading edge.
    private static final float LEADING_EDGE_TICKS = .9F;
    /**
     * Position of the head of that highlight inside its own window, {@code 0..1}. The near-hand
     * point is nearer the camera than the fixed world release plane, so its screen travel is larger
     * than the seam's; keeping the head at this share leaves a visible gap and the mark stays
     * behind the seam the blade has opened.
     */
    private static final float LEADING_EDGE_HEAD = .62F;
    private static final float LEADING_EDGE_WIDTH = .005F;

    private static final Map<Integer, Animation> ANIMATIONS = new HashMap<>();
    private static ClientLevel world;
    private static int localChargeId;
    private static PreparedItem preparedItem;
    private static RenderModularSword bladeSource;
    private static ExecutionBladeModel bladeModel;

    private ExecutionSlashRenderer() {}

    public static void clearWorld() {
        // Sound cleanup must not depend on the renderer's world reference: it is also called on
        // disconnect/world unload, where the renderer may already be world-less.
        ExecutionChargeSound.clearWorld();
        if (world == null) return;
        ANIMATIONS.clear();
        preparedItem = null;
        ExecutionRiftRenderer.clearWorld();
        world = null;
        localChargeId = 0;
    }

    private static void syncWorld() {
        ClientLevel current = Minecraft.getInstance().level;
        if (world == current) return;
        clearWorld();
        world = current;
    }

    public static void predictStart(int id, float yaw, float pitch) {
        syncWorld();
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        localChargeId = id;
        ExecutionChargeSound.predictStart(id);
        ANIMATIONS.put(player.getId(), new Animation(id, frameTime(player, partial()), yaw, pitch));
    }

    public static void predictRelease(int id, float yaw, float pitch) {
        predictRelease(id, yaw, pitch, Adjustment.NONE);
    }

    public static void predictRelease(int id, float yaw, float pitch, Adjustment adjustment) {
        // Id-guarded and idempotent: a release that already stopped locally is a no-op.
        ExecutionChargeSound.predictStop(id);
        var player = Minecraft.getInstance().player;
        Animation animation = player == null ? null : ANIMATIONS.get(player.getId());
        if (animation == null || animation.id != id || animation.released()) return;
        animation.release(frameTime(player, partial()), yaw, pitch, adjustment);
        // Snapshot the world rift at the first predicted local release, not on render frames. The
        // mode is fixed here: the first-person slit is placed on the drawn blade path by the next
        // hand frame, so a camera change afterwards cannot rewind or re-anchor it.
        var aim = ExecutionSlashGeometry.aim(animation.startYaw, animation.startPitch, yaw, pitch,
                player.getMainArm(), adjustment);
        ExecutionRiftRenderer.onRelease(player.getId(), id, player, aim, animation.release,
                Minecraft.getInstance().options.getCameraType().isFirstPerson());
    }

    public static void cancelLocal(int id) {
        ExecutionChargeSound.predictStop(id);
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        if (localChargeId == id) ANIMATIONS.remove(player.getId());
        ExecutionRiftRenderer.onCancel(player.getId(), id);
    }

    public static void setAnimation(S2CExecutionAnimation msg) {
        syncWorld();
        if (world == null) return;
        var player = Minecraft.getInstance().player;
        boolean local = player != null && player.getId() == msg.playerId();
        Animation animation = ANIMATIONS.get(msg.playerId());
        if (msg.stage() == Stage.CANCEL) {
            // Apply the rift-state cancellation before the local current-charge guard: a late
            // CANCEL for the previously released rift must still clear that rift after a new
            // START arrived. It only touches the rift whose id matches, so a different id never
            // cancels the current animation.
            ExecutionRiftRenderer.onCancel(msg.playerId(), msg.chargeId());
            // Server-authoritative CANCEL also stops the loop. The sound manager matches the
            // charge id itself, so a late CANCEL for an old id cannot stop the current one.
            ExecutionChargeSound.onAnimation(msg);
            if (local && localChargeId != msg.chargeId()) return;
            if (animation != null && animation.id == msg.chargeId()) ANIMATIONS.remove(msg.playerId());
            if (local) ClientTickHandler.onExecutionCanceled(msg.chargeId());
            return;
        }
        if (local && localChargeId != msg.chargeId()) return;
        if (local && animation == null) return; // Do not resurrect a canceled or expired action.
        // Remote START/RELEASE feed the sound after the guards above; the local START echo is
        // idempotent inside the manager and never duplicates the predicted instance.
        ExecutionChargeSound.onAnimation(msg);
        if (animation == null || animation.id != msg.chargeId()) {
            animation = new Animation(msg.chargeId(), msg.startTick(), msg.startYaw(), msg.startPitch());
            ANIMATIONS.put(msg.playerId(), animation);
        }
        if (msg.stage() == Stage.RELEASE && !animation.released()) {
            animation.release(msg.eventTick(), msg.eventYaw(), msg.eventPitch(), msg.adjustment());
            // Remote players see the world rift progress from the server release clock (eventTick).
            if (world.getEntity(msg.playerId()) instanceof Player remote) {
                var aim = ExecutionSlashGeometry.aim(animation.startYaw, animation.startPitch,
                        msg.eventYaw(), msg.eventPitch(), remote.getMainArm(), msg.adjustment());
                ExecutionRiftRenderer.onRelease(msg.playerId(), msg.chargeId(), remote, aim, msg.eventTick(), false);
            }
        }
    }

    public static void addCut(S2CExecutionCutEffect msg) {
        ExecutionFragments.queue(msg);
    }

    @SubscribeEvent
    public static void poseFirstPersonSword(RenderHandEvent event) {
        var mc = Minecraft.getInstance();
        var player = mc.player;
        if (player == null) return;
        var animation = active(player, event.getPartialTick(), true);
        if (animation == null) return;
        // At exactly zero progress the solved pose is the vanilla one; keep the vanilla hand.
        if (!animation.released() && frameTime(player, event.getPartialTick()) <= animation.start) return;
        var stack = player.getMainHandItem();
        var sword = swordModel(player, stack);
        if (sword == null) return;
        if (event.getHand() == InteractionHand.OFF_HAND) {
            if (event.getItemStack().isEmpty() && player.getOffhandItem().isEmpty()) event.setCanceled(true);
            return;
        }
        if (!event.getItemStack().is(DEContent.SWORD_CHAOTIC.get())
                || !(mc.getEntityRenderDispatcher().getRenderer(player) instanceof PlayerRenderer renderer)) return;

        int side = side(player);
        var hand = player.getMainArm();
        var context = side > 0 ? ItemDisplayContext.FIRST_PERSON_RIGHT_HAND : ItemDisplayContext.FIRST_PERSON_LEFT_HAND;
        var vanilla = new PoseStack();
        vanilla.translate(side * .56F, -.52F - event.getEquipProgress() * .6F, -.72F);
        var idle = rest(vanilla, sword, context, side < 0);
        var motion = motion(player, animation, event.getPartialTick());
        var stackPose = event.getPoseStack();
        float age = motion.slashAge();
        // The adjusted hold needs the clip as well, so its pivot can be pinned to the screen centre.
        Matrix4f clip = age > 0 || motion.aim().adjustment().active()
                ? new Matrix4f(RenderSystem.getProjectionMatrix())
                .mul(RenderSystem.getModelViewMatrix()).mul(stackPose.last().pose()) : null;
        if (clip != null && !clip.isFinite()) clip = null;
        var cut = age > 0 ? ExecutionSwordPose.cut(idle, motion.aim(), side, clip,
                age > ExecutionSwordPose.FIRST_PERSON_SLASH_TICKS) : null;
        var frame = ExecutionSwordPose.solveFirstPerson(idle, motion.aim(), side, motion.raiseAge(), age, cut, clip);

        event.setCanceled(true);
        var buffers = event.getMultiBufferSource();
        int light = event.getPackedLight();
        drawSword(stack, sword, frame.sword(), context, stackPose, buffers, light);
        calibrateRift(cut, clip, animation.id);
        drawLeadingEdge(cut, age, animation.id, stackPose.last().pose(), buffers);
        if (player.isInvisible()) return;

        PlayerModel<?> model = renderer.getModel();
        Vec3 mainGrip = frame.sword().point(ExecutionSwordPose.MAIN_Z);
        float outer = ExecutionSwordPose.cutArmBlend(age);
        // Keep the arms toward the hilt-side edge for a steep cut so the preview stays visible.
        float edge = ExecutionSwordPose.steepCutBlend(motion.aim()) * frame.offhandBlend() * (1 - outer);
        // Adjusted: the signed orbit x picks the grip side, in both directions. Neutral (0) keeps
        // the shoulders anchored down at the bottom of the screen.
        float orbit = ExecutionSwordPose.orbitEdge(motion.aim());
        boolean adjusted = motion.aim().adjustment().active();
        int gripSide = orbit < 0 ? -side : side;
        var mainShoulder = new Vec3(gripSide * (.60 + .55 * edge), -.80, -.49);
        var offShoulder = new Vec3(gripSide * Mth.lerp(edge, -.57, 1.08), -.80, -.52);
        if (adjusted) {
            mainShoulder = new Vec3(side * .60 + orbit * .7, -.8, -.49);
            offShoulder = new Vec3(-side * .57 + orbit * .7, -.80, -.52);
        }
        float shoulderExit = adjusted ? orbit : side;
        if (outer > 0) mainShoulder = mainShoulder.lerp(ExecutionSwordPose.screenPoint(clip,
                new Vec3(side * 1.55, -1.0, -.92), shoulderExit * 1.70, -1.30), outer);
        drawArm(player, model, hand, mainShoulder, mainGrip, stackPose, buffers, light);
        if (player.getOffhandItem().isEmpty() && frame.offhandBlend() > 0.001F) {
            Vec3 offGrip = frame.sword().point(ExecutionSwordPose.OFF_Z);
            if (outer > 0) offShoulder = offShoulder.lerp(ExecutionSwordPose.screenPoint(clip,
                    new Vec3(side * 1.45, -1.10, -.96), shoulderExit * 1.56, -1.49), outer);
            Vec3 hidden = new Vec3(-side * .70, -1.10, -.76);
            drawArm(player, model, hand.getOpposite(), offShoulder, hidden.lerp(offGrip, frame.offhandBlend()),
                    stackPose, buffers, light);
        }
    }

    /** Layered near-tip light, sharing the world zipper's palette and completion fade. */
    private static void drawLeadingEdge(ExecutionSwordPose.Cut cut, float age, int chargeId, Matrix4f matrix,
                                        MultiBufferSource buffers) {
        if (cut == null) return;
        float setup = ExecutionSwordPose.FIRST_PERSON_SETUP_TICKS;
        float sweepEnd = ExecutionSwordPose.FIRST_PERSON_SLASH_TICKS;
        if (age < setup || age > sweepEnd) return;
        // The edge spans a short trailing window of the outward draw, bounded per frame, so the
        // highlight stays a short mark even when the front itself jumps between sparse frames.
        float start = Math.max(setup, age - LEADING_EDGE_TICKS);
        float span = age - start;
        if (span <= .02F) return;
        float ramp = Mth.clamp((age - setup) / .35F, 0, 1)
                * ExecutionRiftRenderer.leadingEdgeOpacity(chargeId, age);
        if (ramp <= 0) return;
        // Never lead the seam: the head of the mark points at the spot the world rift has already
        // opened, from a point slightly further back on the blade's own path.
        float head = Math.min(age, start + span * LEADING_EDGE_HEAD);

        var consumer = buffers.getBuffer(RIBBON_TYPE);
        Vec3 after = bladeEdge(cut, head);
        for (int layer = 0; layer < 3; layer++) {
            float width = LEADING_EDGE_WIDTH * switch (layer) {
                case 0 -> ExecutionRiftRenderer.GLOW_HALF_WIDTH / ExecutionRiftRenderer.PEAK_HALF_WIDTH;
                case 1 -> 1F;
                default -> ExecutionRiftRenderer.CORE_HALF_WIDTH / ExecutionRiftRenderer.PEAK_HALF_WIDTH;
            };
            float alpha = layer == 0 ? .20F : layer == 1 ? .50F : .90F;
            int tint = ExecutionBladeModel.trailColor(layer == 2 ? .80F : 0F);
            int red = tint >> 16 & 255, green = tint >> 8 & 255, blue = tint & 255;
            for (int i = 0; i < LEADING_EDGE_SEGMENTS; i++) {
                float u0 = (float) i / LEADING_EDGE_SEGMENTS;
                float u1 = (float) (i + 1) / LEADING_EDGE_SEGMENTS;
                Vec3 p0 = bladeEdge(cut, Mth.lerp(u0, start, head));
                Vec3 p1 = bladeEdge(cut, Mth.lerp(u1, start, head));
                Vec3 t0 = tangent(cut, Mth.lerp(u0, start, head), start, after, head);
                Vec3 t1 = tangent(cut, Mth.lerp(u1, start, head), start, after, head);
                // Width tapers toward the trailing end so the leading tip stays sharp.
                float w0 = width * (0.25F + 0.75F * u0) * ramp;
                float w1 = width * (0.25F + 0.75F * u1) * ramp;
                Vec3 n0 = new Vec3(-t0.y, t0.x, 0);
                Vec3 n1 = new Vec3(-t1.y, t1.x, 0);
                if (n0.lengthSqr() < 1.0e-8) n0 = new Vec3(0, 1, 0);
                if (n1.lengthSqr() < 1.0e-8) n1 = new Vec3(0, 1, 0);
                n0 = n0.normalize().scale(w0);
                n1 = n1.normalize().scale(w1);
                // Two adjacent strips: transparent outside, softly visible at the centre line.
                float a0 = alpha * ramp * u0, a1 = alpha * ramp * u1;
                edgeVertex(consumer, matrix, p0.add(n0), red, green, blue, 0);
                edgeVertex(consumer, matrix, p1.add(n1), red, green, blue, 0);
                edgeVertex(consumer, matrix, p1, red, green, blue, a1);
                edgeVertex(consumer, matrix, p0, red, green, blue, a0);
                edgeVertex(consumer, matrix, p0, red, green, blue, a0);
                edgeVertex(consumer, matrix, p1, red, green, blue, a1);
                edgeVertex(consumer, matrix, p1.subtract(n1), red, green, blue, 0);
                edgeVertex(consumer, matrix, p0.subtract(n0), red, green, blue, 0);
            }
        }
    }

    private static Vec3 tangent(ExecutionSwordPose.Cut cut, float age, float start, Vec3 after, float head) {
        // Projected tangent so a narrow edge stays visible when the sword moves in depth.
        Vec3 a = bladeEdge(cut, Math.max(start, age - .05F));
        Vec3 b = head < age ? bladeEdge(cut, Math.min(head, age + .05F)) : after;
        Vec3 d = b.subtract(a);
        if (d.lengthSqr() < 1.0e-8) d = after.subtract(bladeEdge(cut, start));
        return d;
    }

    private static void edgeVertex(VertexConsumer consumer, Matrix4f matrix, Vec3 p, int r, int g, int b, float a) {
        consumer.addVertex(matrix, (float) p.x, (float) p.y, (float) p.z).setColor(r, g, b, (int) (Mth.clamp(a, 0, 1) * 255));
    }

    private static Vec3 bladeEdge(ExecutionSwordPose.Cut cut, float age) {
        // The adjusted blade is sampled at its real tip, so the mark rides the actual sweep.
        if (cut.adjusted()) return cut.sweep(age).point(ExecutionSwordPose.TIP_Z);
        // The upper bevel at z=-.96 lies near the tip of DE sword.obj, which is stretched with the blade.
        return cut.sweep(age).point(.079F, (float) ExecutionSwordPose.extendBladeZ(-.96));
    }

    /**
     * Hands the world rift the projected ends of the blade's own outward path, once per release:
     * the same point the near-hand highlight travels ({@link #bladeEdge}) at the start and the end
     * of the first-person sweep. The rift already caches the inverse of this frame's world clip and
     * the camera, so it lays the slit on that world call on the fixed release plane. The pending
     * check comes first, so the endpoints are only solved while a calibration is still missing.
     */
    private static void calibrateRift(ExecutionSwordPose.Cut cut, Matrix4f clip, int chargeId) {
        if (cut == null || clip == null) return;
        if (!ExecutionRiftRenderer.awaitingCalibration(chargeId)) return;
        ExecutionRiftRenderer.calibrateFirstPerson(chargeId, clip,
                bladeEdge(cut, ExecutionSwordPose.FIRST_PERSON_SETUP_TICKS),
                bladeEdge(cut, ExecutionSwordPose.FIRST_PERSON_SLASH_TICKS));
    }

    /** Called after PlayerModel has computed the vanilla arms and sleeves. */
    public static void posePlayerModel(PlayerModel<?> model, AbstractClientPlayer player) {
        preparedItem = null;
        float partial = partial();
        var animation = active(player, partial, false);
        if (animation == null) return;
        // At exactly zero progress the solved pose is the vanilla one; keep the vanilla pose and item.
        if (!animation.released() && frameTime(player, partial) <= animation.start) return;
        ItemStack stack = player.getMainHandItem();
        var sword = swordModel(player, stack);
        if (sword == null) return;

        int side = side(player);
        var hand = player.getMainArm();
        var off = hand.getOpposite();
        var mainPart = arm(model, hand);
        var offPart = arm(model, off);
        var context = side > 0 ? ItemDisplayContext.THIRD_PERSON_RIGHT_HAND : ItemDisplayContext.THIRD_PERSON_LEFT_HAND;
        var vanilla = new PoseStack();
        model.translateToHand(hand, vanilla);
        vanilla.mulPose(Axis.XP.rotationDegrees(-90));
        vanilla.mulPose(Axis.YP.rotationDegrees(180));
        vanilla.translate(side / 16F, .125F, -.625F);
        float shoulderHeight = (mainPart.y + offPart.y) / 32F;
        var frame = solveThirdPerson(player, animation, rest(vanilla, sword, context, side < 0), shoulderHeight, partial);

        // The stock model draws each arm as a single cuboid that can only rotate, so the sword
        // translation is fitted to the fixed arm reach instead of moving or stretching the arms.
        Vec3 mainShoulder = partOrigin(mainPart), offShoulder = partOrigin(offPart);
        Vec3 mainHand = handVector(mainPart, handCenter(player, hand));
        Vec3 offHand = handVector(offPart, handCenter(player, off));
        boolean freeOffhand = player.getOffhandItem().isEmpty();
        float blend = freeOffhand ? frame.offhandBlend() : 0;
        var pose = ExecutionSwordPose.fit(frame.sword(), mainShoulder, mainHand, offShoulder, offHand,
                freeOffhand, blend);
        setArmRotation(mainPart, armAim(mainPart, mainHand, pose.point(ExecutionSwordPose.MAIN_Z)));
        sleeve(model, hand).copyFrom(mainPart);
        if (blend > 0.001F) {
            var aimed = armAim(offPart, offHand, pose.point(ExecutionSwordPose.OFF_Z));
            var vanillaRotation = new Quaternionf().rotationZYX(offPart.zRot, offPart.yRot, offPart.xRot);
            setArmRotation(offPart, new Quaternionf(vanillaRotation).slerp(aimed, blend));
            sleeve(model, off).copyFrom(offPart);
        }
        preparedItem = new PreparedItem(model, player, sword, pose, context);
    }

    public static boolean drawPlayerSword(PlayerModel<?> model, AbstractClientPlayer player, ItemStack stack,
                                          HumanoidArm arm, PoseStack pose, MultiBufferSource buffers, int light) {
        var item = preparedItem;
        if (item == null || item.player != player || item.model != model || arm != player.getMainArm()
                || !stack.is(DEContent.SWORD_CHAOTIC.get())) return false;
        preparedItem = null;
        drawSword(stack, item.modelRenderer, item.pose, item.context, pose, buffers, light);
        return true;
    }

    private record PreparedItem(PlayerModel<?> model, AbstractClientPlayer player, RenderModularSword modelRenderer,
                                ExecutionSwordPose.Pose pose, ItemDisplayContext context) {}

    private static ExecutionSwordPose.Pose rest(PoseStack pose, RenderModularSword sword, ItemDisplayContext context,
                                                boolean left) {
        ClientHooks.handleCameraTransforms(pose, sword, context, left);
        pose.translate(-.5F, -.5F, -.5F);
        ExecutionSwordPose.applyDeTransform(pose);
        Matrix4f matrix = pose.last().pose();
        Vector3f pivot = matrix.transformPosition(new Vector3f(0, 0, ExecutionSwordPose.PIVOT_Z));
        return new ExecutionSwordPose.Pose(new Vec3(pivot.x, pivot.y, pivot.z),
                matrix.getUnnormalizedRotation(new Quaternionf()), matrix.getScale(new Vector3f()).z);
    }

    private static RenderModularSword swordModel(AbstractClientPlayer player, ItemStack stack) {
        var model = Minecraft.getInstance().getItemRenderer().getModel(stack, player.level(), player, player.getId());
        return model instanceof RenderModularSword sword ? sword : null;
    }

    private static void drawSword(ItemStack stack, RenderModularSword sword, ExecutionSwordPose.Pose frame,
                                  ItemDisplayContext context, PoseStack pose, MultiBufferSource buffers, int light) {
        pose.pushPose();
        try {
            frame.apply(pose);
            ExecutionSwordPose.inverseDeTransform(pose);
            var model = context.firstPerson() ? bladeModel(sword) : sword;
            model.renderItem(stack, context, pose, buffers, light, OverlayTexture.NO_OVERLAY);
        } finally {
            pose.popPose();
        }
    }

    /** Rebuilds the stretched blade model only when the DE baked item model itself changes. */
    private static ExecutionBladeModel bladeModel(RenderModularSword sword) {
        if (bladeModel == null || bladeSource != sword) {
            bladeSource = sword;
            bladeModel = new ExecutionBladeModel();
        }
        return bladeModel;
    }

    private static void drawArm(AbstractClientPlayer player, PlayerModel<?> model, HumanoidArm hand, Vec3 shoulder, Vec3 target,
                                PoseStack pose, MultiBufferSource buffers, int light) {
        var part = arm(model, hand);
        var sleeve = sleeve(model, hand);
        var old = part.storePose();
        var oldSleeve = sleeve.storePose();
        boolean oldVisible = part.visible, oldSleeveVisible = sleeve.visible;
        var partScale = new Vector3f(part.xScale, part.yScale, part.zScale);
        var sleeveScale = new Vector3f(sleeve.xScale, sleeve.yScale, sleeve.zScale);
        try {
            alignArm(part, handCenter(player, hand), shoulder, target);
            sleeve.copyFrom(part);
            part.visible = true;
            sleeve.visible = player.isModelPartShown(hand == HumanoidArm.RIGHT ? PlayerModelPart.RIGHT_SLEEVE : PlayerModelPart.LEFT_SLEEVE);
            var skin = player.getSkin().texture();
            part.render(pose, buffers.getBuffer(RenderType.entitySolid(skin)), light, OverlayTexture.NO_OVERLAY);
            sleeve.render(pose, buffers.getBuffer(RenderType.entityTranslucent(skin)), light, OverlayTexture.NO_OVERLAY);
        } finally {
            part.loadPose(old);
            sleeve.loadPose(oldSleeve);
            part.xScale = partScale.x;
            part.yScale = partScale.y;
            part.zScale = partScale.z;
            sleeve.xScale = sleeveScale.x;
            sleeve.yScale = sleeveScale.y;
            sleeve.zScale = sleeveScale.z;
            part.visible = oldVisible;
            sleeve.visible = oldSleeveVisible;
        }
    }

    private static ModelPart arm(PlayerModel<?> model, HumanoidArm hand) {
        return hand == HumanoidArm.RIGHT ? model.rightArm : model.leftArm;
    }

    private static ModelPart sleeve(PlayerModel<?> model, HumanoidArm hand) {
        return hand == HumanoidArm.RIGHT ? model.rightSleeve : model.leftSleeve;
    }

    private static Vector3f handCenter(AbstractClientPlayer player, HumanoidArm hand) {
        float center = player.getSkin().model() == PlayerSkin.Model.SLIM ? .5F : 1F;
        return new Vector3f((hand == HumanoidArm.RIGHT ? -center : center) / 16, 8.25F / 16, 0);
    }

    private static Vec3 partOrigin(ModelPart part) {
        return new Vec3(part.x / 16, part.y / 16, part.z / 16);
    }

    /** The vanilla grip vector of a hand, including any model scale the part carries. */
    private static Vec3 handVector(ModelPart part, Vector3f grip) {
        return new Vec3(grip.x * part.xScale, grip.y * part.yScale, grip.z * part.zScale);
    }

    /** Rotation that aims the scaled grip vector from the arm origin at the target, rolled the least. */
    private static Quaternionf armAim(ModelPart part, Vec3 grip, Vec3 target) {
        var vanilla = new Quaternionf().rotationZYX(part.zRot, part.yRot, part.xRot);
        Vec3 toTarget = target.subtract(partOrigin(part));
        if (toTarget.lengthSqr() < 1.0E-8) return vanilla;
        var direction = toTarget.normalize();
        var local = vanilla.transform(new Vector3f((float) grip.x, (float) grip.y, (float) grip.z)).normalize();
        return new Quaternionf().rotationTo(local.x, local.y, local.z,
                (float) direction.x, (float) direction.y, (float) direction.z).mul(vanilla);
    }

    private static void setArmRotation(ModelPart part, Quaternionf rotation) {
        var angles = rotation.getEulerAnglesZYX(new Vector3f());
        part.xRot = angles.x;
        part.yRot = angles.y;
        part.zRot = angles.z;
    }

    private static void alignArm(ModelPart part, Vector3f grip, Vec3 shoulder, Vec3 target) {
        Vec3 toHand = target.subtract(shoulder);
        Vec3 direction = toHand.normalize();
        // End the first-person sleeve behind the bottom edge of the camera instead of
        // exposing a loose upper arm as the sword moves out towards the player’s side.
        part.yScale = (float) Math.max(.25, toHand.length() / grip.y);
        if (direction.lengthSqr() < 1.0E-6) direction = new Vec3(0, 1, 0);
        var rotation = new Quaternionf().rotationTo(0, 1, 0, (float) direction.x, (float) direction.y, (float) direction.z);
        var offset = rotation.transform(new Vector3f(grip.x * part.xScale, grip.y * part.yScale, grip.z * part.zScale));
        var angles = rotation.getEulerAnglesZYX(new Vector3f());
        part.setPos((float) (target.x - offset.x) * 16, (float) (target.y - offset.y) * 16, (float) (target.z - offset.z) * 16);
        part.xRot = angles.x;
        part.yRot = angles.y;
        part.zRot = angles.z;
    }

    private static int side(Player player) {
        return player.getMainArm() == HumanoidArm.RIGHT ? 1 : -1;
    }

    private static float partial() {
        return Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
    }

    private static double frameTime(Player player, float partial) {
        return player.level().getGameTime() + (double) partial;
    }

    /**
     * @param firstPerson true for the local hand pose, which ends with the faster first-person sweep;
     *                    false keeps the third-person body animation on its full duration no matter
     *                    which camera the local player is using.
     */
    private static Animation active(Player player, float partial, boolean firstPerson) {
        if (player.level() != world || player.isSpectator() || !player.isAlive()
                || !player.getMainHandItem().is(DEContent.SWORD_CHAOTIC.get())) return null;
        var animation = ANIMATIONS.get(player.getId());
        if (animation == null) return null;
        if (!animation.released()) return animation;
        float sweep = firstPerson ? ExecutionSwordPose.FIRST_PERSON_SLASH_TICKS : ExecutionSwordPose.SLASH_TICKS;
        return frameTime(player, partial) - animation.release < sweep + ExecutionSwordPose.RECOVER_TICKS
                ? animation : null;
    }

    private static ExecutionSwordPose.Frame solveThirdPerson(Player player, Animation animation,
                                                              ExecutionSwordPose.Pose vanilla, float shoulderHeight,
                                                              float partial) {
        var motion = motion(player, animation, partial);
        return ExecutionSwordPose.solveThirdPerson(vanilla, motion.aim(), side(player), shoulderHeight,
                motion.raiseAge(), motion.slashAge());
    }

    private record SwordMotion(ExecutionSlashGeometry.Aim aim, float raiseAge, float slashAge) {}

    private static SwordMotion motion(Player player, Animation animation, float partial) {
        boolean released = animation.released();
        double now = frameTime(player, partial);
        Adjustment adjustment = released ? animation.adjustment
                : player == Minecraft.getInstance().player ? ClientTickHandler.executionAdjustment() : Adjustment.NONE;
        var aim = ExecutionSlashGeometry.aim(animation.startYaw, animation.startPitch,
                released ? animation.releaseYaw : player.getYRot(),
                released ? animation.releasePitch : player.getXRot(), player.getMainArm(), adjustment);
        float raiseAge = (float) ((released ? animation.release : now) - animation.start);
        float releaseAge = released ? Math.max(0, (float) (now - animation.release)) : -1;
        return new SwordMotion(aim, raiseAge, releaseAge);
    }

    @SubscribeEvent
    public static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        syncWorld();
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        long now = mc.level.getGameTime();
        ANIMATIONS.entrySet().removeIf(entry -> mc.level.getEntity(entry.getKey()) == null
                || (entry.getValue().released() && now - entry.getValue().release > 10));
        // The world rift has its own independent per-player state and lifecycle.
        ExecutionRiftRenderer.render(event);
    }

    private static final class Animation {
        private final int id;
        private final double start;
        private final float startYaw, startPitch;
        private double release = Double.NaN;
        private float releaseYaw, releasePitch;
        private Adjustment adjustment = Adjustment.NONE;

        private Animation(int id, double start, float yaw, float pitch) {
            this.id = id;
            this.start = start;
            startYaw = yaw;
            startPitch = pitch;
        }

        private boolean released() { return !Double.isNaN(release); }

        private void release(double time, float yaw, float pitch, Adjustment adjustment) {
            release = time;
            releaseYaw = yaw;
            releasePitch = pitch;
            this.adjustment = adjustment;
        }
    }
}
