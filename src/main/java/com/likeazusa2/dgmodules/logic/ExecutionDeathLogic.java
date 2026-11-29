package com.likeazusa2.dgmodules.logic;

import com.likeazusa2.dgmodules.entity.DraconicShieldDomeCoreEntity;
import com.likeazusa2.dgmodules.mixin.accessor.LivingEntityHealthAccessor;
import com.likeazusa2.dgmodules.mixin.accessor.LivingEntityHurtFieldsAccessor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;

import java.util.IdentityHashMap;

/** Resolves a validated active slash through the engine's own death path, one target at a time. */
public final class ExecutionDeathLogic {
    private static final ThreadLocal<Attempt> ACTIVE = new ThreadLocal<>();
    /** Exact confirmed instances and the bounded server-tick window that still owns their health. */
    private static final IdentityHashMap<LivingEntity, Followup> FOLLOWUPS = new IdentityHashMap<>();

    private ExecutionDeathLogic() {}

    static boolean requiresLegacyHurtPath(LivingEntity target) {
        return target instanceof EnderDragon || target instanceof DraconicShieldDomeCoreEntity
                || target instanceof ArmorStand;
    }

    static Result execute(ServerPlayer attacker, LivingEntity target) {
        if (target == attacker || target.level() != attacker.level() || !target.isAlive()
                || !target.isAttackable() || isExecuting(target)) return Result.REJECTED;

        if (target instanceof Player player) {
            if (!(target instanceof ServerPlayer serverPlayer) || serverPlayer.isFakePlayer()
                    || player.isCreative() || player.isSpectator() || !player.canHarmPlayer(attacker)
                    || ((PlayerState) player).dgmodules$hasSpawnProtection()) return Result.REJECTED;
        }

        DamageSource attack = target.damageSources().playerAttack(attacker);
        DamageSource source = new DamageSource(target.damageSources().genericKill().typeHolder(), attacker);
        // Ordinary invulnerability gates only protect players; a non-player phase flag never vetoes
        // a strong slash and is not cleared here.
        if (target instanceof Player player && (player.isInvulnerable()
                || player.isInvulnerableTo(attack) || player.isInvulnerableTo(source))) {
            return Result.REJECTED;
        }

        if (target instanceof Player player) {
            var dome = DraconicShieldDomeEvents.findDomeContainingPlayer(player);
            if (dome != null && dome.absorbDamageFromShield(attack,
                    Math.max(1.0F, (float) attacker.getAttributeValue(Attributes.ATTACK_DAMAGE)))) {
                return Result.STOPPED;
            }
        }

        // Apply wounds before opening the transaction so the snapshot includes the max-health change
        // and apply()'s own isExecuting guard does not suppress the linked effect.
        if (GrievousWoundsLogic.playerHasHeldModule(attacker)) {
            GrievousWoundsLogic.apply(target);
        }

        float previousHealth = target.getHealth();
        if (!(previousHealth > 0.0F) || !Float.isFinite(previousHealth)) return Result.REJECTED;
        Attempt previous = ACTIVE.get();
        Attempt attempt = new Attempt(target, source, attacker, previousHealth, previous);
        ACTIVE.set(attempt);
        try {
            if (target instanceof Player player) {
                target.setHealth(0.0F);
                if (target.getHealth() != 0.0F) return Result.REJECTED;
                target.die(source);
                if (attempt.confirmed) {
                    ((PlayerState) player).dgmodules$markExecutionDeath();
                    return Result.CONFIRMED;
                }
                // Cancellation can leave the target at 0 HP; preserve positive HP chosen by a listener.
                if (!target.isRemoved() && target.getHealth() <= 0.0F) target.setHealth(previousHealth);
                return Result.STOPPED;
            }

            // The direct synchronized-slot write cannot be floored by a subclass setHealth override.
            attempt.lethalGuard = true;
            target.getEntityData().set(LivingEntityHealthAccessor.dgmodules$getHealthDataAccessor(), 0.0F);
            if (target.getHealth() != 0.0F) return Result.STOPPED;
            target.die(source);
            return attempt.confirmed && hasConfirmedLethalState(target) ? Result.CONFIRMED : Result.STOPPED;
        } finally {
            // Close the write guard and restore nested scopes before any rollback write.
            attempt.lethalGuard = false;
            if (previous == null) ACTIVE.remove();
            else ACTIVE.set(previous);
            if (!(target instanceof Player)) {
                if (attempt.confirmed) {
                    // The native death completed (credit and loot ran), even if a subclass die threw
                    // after super.die() before this frame could return CONFIRMED: never revive it.
                    if (!target.isRemoved() && target.getHealth() != 0.0F) {
                        target.getEntityData().set(
                                LivingEntityHealthAccessor.dgmodules$getHealthDataAccessor(), 0.0F);
                    }
                    // Removed instances need no watch; only verifiable lethal state is followed up.
                    if (hasConfirmedLethalState(target)) armFollowup(target);
                } else if (!target.isRemoved()) {
                    restoreHealth(target, previousHealth);
                }
            }
        }
    }

    /**
     * The single guard for both the setter and the direct health slot. Players keep their existing
     * behavior; a non-player write may only be refused while its exact transaction owns lethal
     * health or its exact confirmed followup window is still valid. Zero is always allowed.
     */
    public static boolean allowsExecutionHealthWrite(LivingEntity target, float requestedHealth) {
        // Client-side health data never belongs to a server transaction or followup window.
        if (target.level().isClientSide()) return true;
        if (target instanceof Player || requestedHealth == 0.0F) return true;
        Attempt attempt = find(target, null);
        if (attempt != null && attempt.lethalGuard) return false;
        return !isFollowupGuarded(target);
    }

    public static boolean isExecuting(LivingEntity target) {
        return find(target, null) != null;
    }

    public static boolean isScopedExecutionDeath(LivingEntity target, DamageSource source) {
        return source != null && find(target, source) != null;
    }

    public static boolean isConfirmedExecution(ServerPlayer player) {
        return player.getHealth() <= 0.0F && ((PlayerState) player).dgmodules$hasExecutionDeath();
    }

    /** Called once the death event has allowed this source, before vanilla reads credit. */
    public static void recordDeathCredit(LivingEntity target, DamageSource source) {
        Attempt attempt = find(target, source);
        if (attempt == null || attempt.creditRecorded || target.isRemoved()) return;
        if (!(attempt.previousHealth > 0.0F) || !Float.isFinite(attempt.previousHealth)) return;
        attempt.creditRecorded = true;
        target.getCombatTracker().recordDamage(source, attempt.previousHealth);
        target.setLastHurtByMob(attempt.attacker);
        target.setLastHurtByPlayer(attempt.attacker);
        ((LivingEntityHurtFieldsAccessor) target).dgmodules$setLastHurtByPlayerTime(100);
        attempt.attacker.setLastHurtMob(target);
    }

    /** Marks the transaction confirmed; the bounded followup is armed only after verifiable death. */
    public static void confirmDeath(LivingEntity target, DamageSource source) {
        Attempt attempt = find(target, source);
        if (attempt == null || attempt.confirmed) return;
        attempt.confirmed = true;
    }

    /**
     * One bounded server tick behind confirmed deaths. Only exact watched instances are visited;
     * a refill is repaired directly to zero without another death, loot or removal.
     */
    public static void tickFollowups(MinecraftServer server) {
        if (FOLLOWUPS.isEmpty()) return;
        int tick = server.getTickCount();
        var iterator = FOLLOWUPS.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            LivingEntity target = entry.getKey();
            Followup followup = entry.getValue();
            if (followup.level().getServer() != server) continue;
            if (!isValidFollowup(target, followup, server)) {
                iterator.remove();
                continue;
            }
            if (target.getHealth() != 0.0F) {
                target.getEntityData().set(LivingEntityHealthAccessor.dgmodules$getHealthDataAccessor(), 0.0F);
            }
            if (tick >= followup.expiresAfterTick()) iterator.remove();
        }
    }

    public static void clearFollowups(ServerLevel level) {
        FOLLOWUPS.entrySet().removeIf(entry -> entry.getValue().level() == level);
    }

    public static void clearFollowups(MinecraftServer server) {
        FOLLOWUPS.entrySet().removeIf(entry -> entry.getValue().level().getServer() == server);
    }

    private static void armFollowup(LivingEntity target) {
        if (target instanceof Player || target.isRemoved()) return;
        if (!(target.level() instanceof ServerLevel level)) return;
        MinecraftServer server = level.getServer();
        if (server == null) return;
        FOLLOWUPS.put(target, new Followup(level, server.getTickCount() + 1));
    }

    private static boolean isFollowupGuarded(LivingEntity target) {
        Followup followup = FOLLOWUPS.get(target);
        if (followup == null) return false;
        MinecraftServer server = followup.level().getServer();
        return server != null && isValidFollowup(target, followup, server);
    }

    private static boolean isValidFollowup(LivingEntity target, Followup followup, MinecraftServer server) {
        if (target instanceof Player || target.isRemoved()) return false;
        ServerLevel level = followup.level();
        if (level.getServer() != server || target.level() != level) return false;
        if (server.getLevel(level.dimension()) != level) return false;
        if (level.getEntity(target.getId()) != target) return false;
        return server.getTickCount() <= followup.expiresAfterTick();
    }

    /** A confirmed death must have finite non-positive health, or have removed the instance. */
    private static boolean hasConfirmedLethalState(LivingEntity target) {
        if (target.isRemoved()) return true;
        float health = target.getHealth();
        return Float.isFinite(health) && health <= 0.0F;
    }

    private static void restoreHealth(LivingEntity target, float previousHealth) {
        if (target.isRemoved() || !(previousHealth > 0.0F) || !Float.isFinite(previousHealth)) return;
        target.getEntityData().set(LivingEntityHealthAccessor.dgmodules$getHealthDataAccessor(), previousHealth);
    }

    private static Attempt find(LivingEntity target, DamageSource source) {
        for (Attempt attempt = ACTIVE.get(); attempt != null; attempt = attempt.previous) {
            if (attempt.target == target && (source == null || attempt.source == source)) return attempt;
        }
        return null;
    }

    private static final class Attempt {
        private final LivingEntity target;
        private final DamageSource source;
        private final ServerPlayer attacker;
        private final float previousHealth;
        private final Attempt previous;
        private boolean confirmed;
        private boolean creditRecorded;
        /** True while the exact non-player transaction owns the lethal health slot. */
        private boolean lethalGuard;

        private Attempt(LivingEntity target, DamageSource source, ServerPlayer attacker,
                        float previousHealth, Attempt previous) {
            this.target = target;
            this.source = source;
            this.attacker = attacker;
            this.previousHealth = previousHealth;
            this.previous = previous;
        }
    }

    private record Followup(ServerLevel level, int expiresAfterTick) {}

    enum Result { CONFIRMED, STOPPED, REJECTED }

    /** Transient state on a single server player instance; never inherited on respawn. */
    public interface PlayerState {
        boolean dgmodules$hasSpawnProtection();
        boolean dgmodules$hasExecutionDeath();
        void dgmodules$markExecutionDeath();
    }
}
