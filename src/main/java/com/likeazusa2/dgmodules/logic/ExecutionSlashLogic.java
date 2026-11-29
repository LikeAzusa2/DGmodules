package com.likeazusa2.dgmodules.logic;

import com.brandon3055.brandonscore.api.power.IOPStorage;
import com.brandon3055.brandonscore.api.power.OPStorage;
import com.brandon3055.draconicevolution.api.capability.DECapabilities;
import com.brandon3055.draconicevolution.api.capability.ModuleHost;
import com.brandon3055.draconicevolution.api.modules.lib.StackModuleContext;
import com.brandon3055.draconicevolution.init.DEContent;
import com.likeazusa2.dgmodules.ModContent;
import com.likeazusa2.dgmodules.logic.ExecutionSlashGeometry.Adjustment;
import com.likeazusa2.dgmodules.modules.ExecutionModuleEntity;
import com.likeazusa2.dgmodules.modules.ExecutionModuleType;
import com.likeazusa2.dgmodules.modules.ExecutionTargetRules;
import com.likeazusa2.dgmodules.network.C2SExecutionCharge;
import com.likeazusa2.dgmodules.network.C2SExecutionCharge.Stage;
import com.likeazusa2.dgmodules.network.NetworkHandler;
import com.likeazusa2.dgmodules.network.S2CExecutionAnimation;
import com.likeazusa2.dgmodules.network.S2CExecutionCutEffect;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.entity.PartEntity;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ExecutionSlashLogic {
    private static final int MAX_TARGETS = 12;
    private static final Map<UUID, Charge> CHARGES = new HashMap<>();
    private static final ThreadLocal<HitContext> ACTIVE_HIT = new ThreadLocal<>();

    private ExecutionSlashLogic() {}

    public static void handleCharge(ServerPlayer player, C2SExecutionCharge input) {
        long now = player.serverLevel().getGameTime();
        Charge state = CHARGES.get(player.getUUID());
        if (input.stage() == Stage.START) {
            if (state != null && state.id() == input.chargeId()) return;
            if (state != null) finish(player, state, Stage.CANCEL, now, state.yaw(), state.pitch());
            if (!eligible(player) || !canStartSlash(player) || !validAim(player, input)) {
                var rejected = new Charge(input.chargeId(), now, 0, 0, player.level(), player.getMainHandItem());
                NetworkHandler.sendToPlayer(player, animation(player, rejected, Stage.CANCEL, now, 0, 0));
                return;
            }
            var requested = new Charge(input.chargeId(), now, input.yaw(), input.pitch(), player.level(), player.getMainHandItem());
            CHARGES.put(player.getUUID(), requested);
            broadcast(player, animation(player, requested, Stage.START, now, requested.yaw(), requested.pitch()));
            return;
        }
        if (state == null || state.id() != input.chargeId()) return;
        Stage stage = input.stage() == Stage.RELEASE && sameSword(player, state) && eligible(player) && validAim(player, input)
                && tryReleaseSlash(player, now - state.tick(), now)
                ? Stage.RELEASE : Stage.CANCEL;
        if (stage == Stage.CANCEL) {
            finish(player, state, stage, now, state.yaw(), state.pitch());
            return;
        }
        finish(player, state, stage, now, input.yaw(), input.pitch(), input.adjustment());
        var aim = ExecutionSlashGeometry.aim(state.yaw(), state.pitch(), input.yaw(), input.pitch(),
                player.getMainArm(), input.adjustment());
        // Only the validated release reaches here, so exactly one positional sound is played per slash.
        Vec3 hitPoint = slash(player, aim);
        if (hitPoint != null) {
            playSound(player, hitPoint, ModContent.EXECUTION_SLASH_HIT.get(), 1.0F);
        } else {
            playSound(player, player.getEyePosition().add(aim.look().scale(1)), ModContent.EXECUTION_SLASH_AIR.get(), 0.9F);
        }
    }

    private static void playSound(ServerPlayer player, Vec3 at, net.minecraft.sounds.SoundEvent sound, float volume) {
        player.serverLevel().playSound(null, at.x, at.y, at.z, sound, SoundSource.PLAYERS, volume, 1.0F);
    }

    private static boolean validAim(ServerPlayer player, C2SExecutionCharge input) {
        // Allow normal movement between rotation packets; keep position and hit selection on the server.
        return input.adjustment().valid() && Float.isFinite(input.yaw()) && Float.isFinite(input.pitch())
                && Math.abs(input.pitch()) <= 90 && ExecutionSlashGeometry.look(input.yaw(), input.pitch()).dot(player.getLookAngle()) >= 0.5;
    }

    private static boolean eligible(ServerPlayer player) {
        return player.isAlive() && !player.isSpectator() && !PhaseShieldLogic.isActive(player) && hasEnabledExecutionSword(player);
    }

    private static boolean sameSword(ServerPlayer player, Charge state) {
        return player.level() == state.level() && player.getMainHandItem() == state.sword();
    }

    public static void tick(ServerPlayer player) {
        Charge state = CHARGES.get(player.getUUID());
        if (state != null && (!sameSword(player, state) || !eligible(player))) {
            finish(player, state, Stage.CANCEL, player.serverLevel().getGameTime(), state.yaw(), state.pitch());
        }
    }

    public static void onPlayerLoggedOut(ServerPlayer player) {
        Charge state = CHARGES.get(player.getUUID());
        if (state != null) finish(player, state, Stage.CANCEL, player.serverLevel().getGameTime(), state.yaw(), state.pitch());
    }

    /** @return the nearest accepted hit point for the swing sound, or null for a miss. */
    private static Vec3 slash(ServerPlayer player, ExecutionSlashGeometry.Aim aim) {
        ExecutionTargetRules rules = targetRules(player);
        player.swing(InteractionHand.MAIN_HAND, true);
        Vec3 look = aim.look().normalize();
        Vec3 eye = player.getEyePosition();
        AABB search = new AABB(eye, eye).inflate(ExecutionSlashGeometry.RANGE);
        // This overload includes NeoForge parts independently of their parent's bounding box.
        Map<LivingEntity, Hit> byOwner = new HashMap<>();
        for (Entity entity : player.serverLevel().getEntities(player, search,
                candidate -> candidate instanceof LivingEntity || candidate instanceof PartEntity<?>)) {
            Hit hit = sample(player, entity, eye, look, rules);
            if (hit == null) continue;
            Hit previous = byOwner.get(hit.owner());
            if (previous == null || hit.distanceSqr() < previous.distanceSqr()) {
                byOwner.put(hit.owner(), hit);
            }
        }
        List<Hit> hits = new ArrayList<>(byOwner.values());
        hits.sort(Comparator.comparingDouble(Hit::distanceSqr).thenComparingInt(hit -> hit.owner().getId()));
        Vec3 hitPoint = null;
        int limit = Math.min(hits.size(), MAX_TARGETS);
        for (int i = 0; i < limit; i++) {
            Vec3 point = hitTarget(player, hits.get(i), aim, rules);
            if (hitPoint == null) hitPoint = point;
        }
        return hitPoint;
    }

    private static Hit sample(ServerPlayer player, Entity entity, Vec3 eye, Vec3 look, ExecutionTargetRules rules) {
        PartEntity<?> part = entity instanceof PartEntity<?> candidate ? candidate : null;
        Entity owner = part == null ? entity : part.getParent();
        if (!(owner instanceof LivingEntity living) || living == player || !living.isAlive()
                || living.level() != player.level() || entity.isRemoved() || !rules.allows(living)) return null;
        // The parent box is not an attack surface for a multipart mob.
        if (part == null && living.isMultipartEntity()) return null;

        AABB box = entity.getBoundingBox();
        Vec3 center = box.getCenter();
        boolean centerHit = part == null && ExecutionSlashGeometry.inCone(eye, center, look);
        if (!centerHit && part == null && box.getXsize() <= 1.0 && box.getZsize() <= 1.0
                && box.getYsize() <= 2.5) return null;
        Vec3 point = centerHit ? center : ExecutionSlashGeometry.hitboxHit(eye, box, look);
        return point == null ? null : new Hit(living, part, box, point, eye.distanceToSqr(point), centerHit);
    }

    private static Vec3 hitTarget(ServerPlayer player, Hit hit, ExecutionSlashGeometry.Aim aim, ExecutionTargetRules rules) {
        LivingEntity target = hit.owner();
        if (target.level() != player.level() || !target.isAlive() || !rules.allows(target)
                || (hit.part() != null && hit.part().isRemoved())) return null;
        var plane = hit.centerHit()
                ? ExecutionSlashGeometry.cutPlane(player.position(), player.getEyePosition(), hit.box(), aim)
                : ExecutionSlashGeometry.cutPlaneAt(player.position(), hit.box(), hit.point(), aim);
        // Part hits are normalized to their owner above, so the active slash uses the generic direct-death
        // transaction for every multipart parent; this avoids third-party custom hurt entries swallowing the
        // lethal hit. Only the explicitly preserved legacy targets keep their native hurt path.
        var result = ExecutionDeathLogic.requiresLegacyHurtPath(target)
                ? hurtFallback(player, target, hit.part()) : ExecutionDeathLogic.execute(player, target);
        if (result == ExecutionDeathLogic.Result.REJECTED) return null;
        if (result == ExecutionDeathLogic.Result.CONFIRMED) {
            broadcastCut(player, target, plane.point(), plane.normal(), aim.swipe());
        }
        return hit.centerHit() ? plane.point() : hit.point();
    }

    /** Legacy hurt-based hit, only for targets with their own death path. */
    private static ExecutionDeathLogic.Result hurtFallback(ServerPlayer player, LivingEntity target, PartEntity<?> part) {
        // Keyed on the living owner so the existing lethal pre-event still applies to part hits.
        ACTIVE_HIT.set(new HitContext(player, target));
        boolean accepted;
        try {
            accepted = (part == null ? target : part).hurt(player.damageSources().playerAttack(player),
                    Math.max(1.0F, (float) player.getAttributeValue(Attributes.ATTACK_DAMAGE)));
        } finally {
            ACTIVE_HIT.remove();
        }
        // A blocked boss or a flight DYING phase keeps its vanilla behavior; no die, remove or kill here.
        if (!accepted) return ExecutionDeathLogic.Result.REJECTED;
        if (!target.isAlive() && target.isDeadOrDying()) {
            return ExecutionDeathLogic.Result.CONFIRMED;
        }
        return ExecutionDeathLogic.Result.STOPPED;
    }

    public static boolean isActiveHit(ServerPlayer attacker, LivingEntity target) {
        HitContext context = ACTIVE_HIT.get();
        return context != null && context.attacker == attacker && context.target == target;
    }

    public static void clearGuardHostOp(ServerPlayer player, net.minecraft.world.item.ItemStack stack) {
        try (ModuleHost ignored = DECapabilities.getHost(stack)) {
            if (ignored == null) return;
            StackModuleContext context = new StackModuleContext(stack, player, EquipmentSlot.CHEST);
            IOPStorage storage = context.getOpStorage();
            if (storage instanceof OPStorage opStorage) {
                opStorage.modifyEnergyStored(-opStorage.getOPStored());
            } else if (storage != null) {
                storage.extractOP(storage.getOPStored(), false);
            }
        } catch (Throwable ignored) {
        }
    }

    private static void broadcastCut(ServerPlayer player, LivingEntity target, Vec3 hitPoint,
                                     Vec3 planeNormal, Vec3 swipe) {
        S2CExecutionCutEffect effect = new S2CExecutionCutEffect(target.getId(), hitPoint.x, hitPoint.y, hitPoint.z,
                (float) planeNormal.x, (float) planeNormal.y, (float) planeNormal.z,
                (float) swipe.x, (float) swipe.y, (float) swipe.z,
                target.getBbWidth(), target.getBbHeight(), player.serverLevel().getGameTime());
        for (ServerPlayer nearby : player.serverLevel().players()) {
            if (nearby.distanceToSqr(hitPoint) <= 64 * 64) NetworkHandler.sendToPlayer(nearby, effect);
        }
    }

    private static ExecutionTargetRules targetRules(ServerPlayer player) {
        try (ModuleHost host = DECapabilities.getHost(player.getMainHandItem())) {
            return host == null ? ExecutionTargetRules.NONE : host.getEntitiesByType(ExecutionModuleType.INSTANCE)
                    .filter(ExecutionModuleEntity.class::isInstance).map(ExecutionModuleEntity.class::cast)
                    .findFirst().map(ExecutionModuleEntity::getTargetRules).orElse(ExecutionTargetRules.NONE);
        }
    }

    public static boolean hasEnabledExecutionSword(Player player) {
        if (!player.getMainHandItem().is(DEContent.SWORD_CHAOTIC.get())) return false;
        try (ModuleHost host = DECapabilities.getHost(player.getMainHandItem())) {
            return host != null && host.getEntitiesByType(ExecutionModuleType.INSTANCE)
                    .filter(ExecutionModuleEntity.class::isInstance).map(ExecutionModuleEntity.class::cast)
                    .anyMatch(ExecutionModuleEntity::isActiveSlashEnabled);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Shared availability check for client input and server START; RELEASE checks again atomically. */
    public static boolean canStartSlash(Player player) {
        if (!player.getMainHandItem().is(DEContent.SWORD_CHAOTIC.get())) return false;
        try (ModuleHost host = DECapabilities.getHost(player.getMainHandItem())) {
            if (host == null) return false;
            StackModuleContext context = new StackModuleContext(player.getMainHandItem(), player, EquipmentSlot.MAINHAND);
            IOPStorage energy = context.getOpStorage();
            return host.getEntitiesByType(ExecutionModuleType.INSTANCE)
                    .filter(ExecutionModuleEntity.class::isInstance).map(ExecutionModuleEntity.class::cast)
                    .anyMatch(module -> {
                        module.tick(context);
                        return module.canStartSlash(energy);
                    });
        }
    }

    private static boolean tryReleaseSlash(ServerPlayer player, long chargeTicks, long now) {
        try (ModuleHost host = DECapabilities.getHost(player.getMainHandItem())) {
            if (host == null) return false;
            IOPStorage energy = new StackModuleContext(player.getMainHandItem(), player, EquipmentSlot.MAINHAND).getOpStorage();
            return host.getEntitiesByType(ExecutionModuleType.INSTANCE)
                    .filter(ExecutionModuleEntity.class::isInstance).map(ExecutionModuleEntity.class::cast)
                    .filter(ExecutionModuleEntity::isActiveSlashEnabled).findFirst()
                    .map(module -> module.tryReleaseSlash(energy, chargeTicks, now)).orElse(false);
        }
    }

    private static void finish(ServerPlayer owner, Charge charge, Stage stage, long tick, float yaw, float pitch) {
        finish(owner, charge, stage, tick, yaw, pitch, Adjustment.NONE);
    }

    private static void finish(ServerPlayer owner, Charge charge, Stage stage, long tick, float yaw, float pitch,
                               Adjustment adjustment) {
        CHARGES.remove(owner.getUUID());
        broadcast(owner, animation(owner, charge, stage, tick, yaw, pitch, adjustment));
    }

    private static S2CExecutionAnimation animation(ServerPlayer owner, Charge charge, Stage stage,
                                                    long tick, float yaw, float pitch) {
        return animation(owner, charge, stage, tick, yaw, pitch, Adjustment.NONE);
    }

    private static S2CExecutionAnimation animation(ServerPlayer owner, Charge charge, Stage stage,
                                                    long tick, float yaw, float pitch, Adjustment adjustment) {
        return new S2CExecutionAnimation(owner.getId(), charge.id(), stage, charge.tick(), charge.yaw(),
                charge.pitch(), tick, yaw, pitch, adjustment);
    }

    private static void broadcast(ServerPlayer owner, S2CExecutionAnimation packet) {
        // START and its matching end message use the same tracking scope, so every client that can
        // see the owner sees the whole charge. Late trackers get a START snapshot from syncChargeTo.
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(owner, packet);
    }

    /**
     * Sends the currently active, still-valid charge as a START snapshot to a player who has just
     * begun tracking the owner. Uses the existing animation payload; no new packet or timeout.
     */
    public static void syncChargeTo(ServerPlayer observer, ServerPlayer owner) {
        if (observer == owner || observer.level() != owner.level()) return;
        Charge state = CHARGES.get(owner.getUUID());
        if (state == null || !sameSword(owner, state) || !eligible(owner)) return;
        NetworkHandler.sendToPlayer(observer,
                animation(owner, state, Stage.START, state.tick(), state.yaw(), state.pitch()));
    }

    private record Charge(int id, long tick, float yaw, float pitch, Level level, ItemStack sword) {}
    private record HitContext(ServerPlayer attacker, LivingEntity target) {}
    private record Hit(LivingEntity owner, PartEntity<?> part, AABB box, Vec3 point,
                       double distanceSqr, boolean centerHit) {}
}
