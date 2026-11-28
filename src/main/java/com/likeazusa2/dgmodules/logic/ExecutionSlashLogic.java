package com.likeazusa2.dgmodules.logic;

import com.brandon3055.brandonscore.api.power.IOPStorage;
import com.brandon3055.brandonscore.api.power.OPStorage;
import com.brandon3055.draconicevolution.api.capability.DECapabilities;
import com.brandon3055.draconicevolution.api.capability.ModuleHost;
import com.brandon3055.draconicevolution.api.modules.lib.StackModuleContext;
import com.brandon3055.draconicevolution.init.DEContent;
import com.likeazusa2.dgmodules.logic.ExecutionSlashGeometry.Adjustment;
import com.likeazusa2.dgmodules.modules.ExecutionModuleEntity;
import com.likeazusa2.dgmodules.modules.ExecutionModuleType;
import com.likeazusa2.dgmodules.network.C2SExecutionCharge;
import com.likeazusa2.dgmodules.network.C2SExecutionCharge.Stage;
import com.likeazusa2.dgmodules.network.NetworkHandler;
import com.likeazusa2.dgmodules.network.S2CExecutionAnimation;
import com.likeazusa2.dgmodules.network.S2CExecutionCutEffect;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class ExecutionSlashLogic {
    private static final Map<UUID, Charge> CHARGES = new HashMap<>();
    private static final ThreadLocal<HitContext> ACTIVE_HIT = new ThreadLocal<>();

    private ExecutionSlashLogic() {}

    public static void handleCharge(ServerPlayer player, C2SExecutionCharge input) {
        long now = player.serverLevel().getGameTime();
        Charge state = CHARGES.get(player.getUUID());
        if (input.stage() == Stage.START) {
            if (state != null && state.id() == input.chargeId()) return;
            if (state != null) finish(player, state, Stage.CANCEL, now, state.yaw(), state.pitch());
            if (!eligible(player) || !validAim(player, input)) {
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
                ? Stage.RELEASE : Stage.CANCEL;
        if (stage == Stage.CANCEL) {
            finish(player, state, stage, now, state.yaw(), state.pitch());
            return;
        }
        finish(player, state, stage, now, input.yaw(), input.pitch(), input.adjustment());
        slash(player, ExecutionSlashGeometry.aim(state.yaw(), state.pitch(), input.yaw(), input.pitch(),
                player.getMainArm(), input.adjustment()));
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

    public static void onPlayerLoggedOut(ServerPlayer player) {
        Charge state = CHARGES.get(player.getUUID());
        if (state != null) finish(player, state, Stage.CANCEL, player.serverLevel().getGameTime(), state.yaw(), state.pitch());
    }

    private static void slash(ServerPlayer player, ExecutionSlashGeometry.Aim aim) {
        player.swing(InteractionHand.MAIN_HAND, true);
        Vec3 look = aim.look();
        double range = ExecutionSlashGeometry.RANGE;
        AABB search = player.getBoundingBox().inflate(range, 2.0, range);
        player.serverLevel().getEntitiesOfClass(LivingEntity.class, search,
                        target -> target != player && target.isAlive()
                                && ExecutionSlashGeometry.inCone(player.getEyePosition(), target.getBoundingBox().getCenter(), look))
                .stream().sorted(Comparator.comparingDouble(player::distanceToSqr)).limit(12)
                .forEach(target -> hitTarget(player, target, aim));
    }

    private static void hitTarget(ServerPlayer player, LivingEntity target, ExecutionSlashGeometry.Aim aim) {
        ExecutionSlashGeometry.CutPlane plane = ExecutionSlashGeometry.cutPlane(
                player.position(), player.getEyePosition(), target.getBoundingBox(), aim);
        Vec3 hitPoint = plane.point();
        Vec3 planeNormal = plane.normal();
        Vec3 swipe = aim.swipe();

        ACTIVE_HIT.set(new HitContext(player, target));
        boolean accepted;
        try {
            accepted = target.hurt(player.damageSources().playerAttack(player), Math.max(1.0F, (float) player.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ATTACK_DAMAGE)));
        } finally {
            ACTIVE_HIT.remove();
        }
        if (!accepted || target.isAlive() || !target.isDeadOrDying()) return;

        S2CExecutionCutEffect effect = new S2CExecutionCutEffect(target.getId(), hitPoint.x, hitPoint.y, hitPoint.z,
                (float) planeNormal.x, (float) planeNormal.y, (float) planeNormal.z,
                (float) swipe.x, (float) swipe.y, (float) swipe.z,
                (float) target.getBbWidth(), (float) target.getBbHeight(), player.serverLevel().getGameTime());
        for (ServerPlayer nearby : player.serverLevel().players()) {
            if (nearby.distanceToSqr(target) <= 64 * 64) NetworkHandler.sendToPlayer(nearby, effect);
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
        for (ServerPlayer nearby : owner.serverLevel().players()) {
            if (nearby.distanceToSqr(owner) <= 64 * 64) NetworkHandler.sendToPlayer(nearby, packet);
        }
    }

    private record Charge(int id, long tick, float yaw, float pitch, Level level, ItemStack sword) {}
    private record HitContext(ServerPlayer attacker, LivingEntity target) {}
}
