package com.likeazusa2.dgmodules.logic;

import com.brandon3055.draconicevolution.api.capability.DECapabilities;
import com.brandon3055.draconicevolution.api.capability.ModuleHost;
import com.likeazusa2.dgmodules.DGConfig;
import com.likeazusa2.dgmodules.modules.GrievousWoundsModule;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Server-authoritative runtime state for the ten-second anti-healing effect. */
public final class GrievousWoundsLogic {

    public static final int DURATION_TICKS = 200;
    public static final String PROJECTILE_TAG = "dg_grievous_wounds";
    private static final ResourceLocation MAX_HEALTH_REDUCTION_ID =
            ResourceLocation.fromNamespaceAndPath("dgmodules", "grievous_wounds_max_health");

    private record WoundState(ResourceKey<Level> dimension, long expiresAt,
                              float baseMaxHealth, float reduction, long lastAppliedTick,
                              float lowestObservedHealth) {
    }

    private static final Map<UUID, WoundState> ACTIVE_WOUNDS = new HashMap<>();
    private static final Set<UUID> DEATH_IN_PROGRESS = new HashSet<>();
    private static final Set<UUID> DEATH_FINALIZED = new HashSet<>();
    /**
     * Keeps the exact server-side entity instance that reached zero health.
     * A respawned ServerPlayer has the same UUID but is a different instance,
     * so using identity here avoids blocking its normal respawn initialization.
     */
    private static final Map<UUID, LivingEntity> DEATH_LOCKED = new HashMap<>();

    private GrievousWoundsLogic() {
    }

    public static void apply(LivingEntity target) {
        if (target.level().isClientSide || !DangerousModuleProtection.canAffect(target)) return;
        // The execution calls apply() before it opens its ACTIVE scope, so this guard does not
        // suppress the linked wound; it only prevents a re-entrant call already inside a scoped
        // execution from moving the max-health baseline under the lethal write.
        if (ExecutionDeathLogic.isExecuting(target)) return;
        long now = target.level().getGameTime();
        WoundState previous = ACTIVE_WOUNDS.get(target.getUUID());
        if (previous != null && !previous.dimension().equals(target.level().dimension())) {
            clearExpiredWound(target);
            previous = null;
        }

        if (previous == null || now >= previous.expiresAt()) {
            if (previous != null) clearExpiredWound(target);
            previous = new WoundState(
                    target.level().dimension(),
                    now + DURATION_TICKS,
                    scanBaseMaxHealth(target),
                    0.0F,
                    Long.MIN_VALUE,
                    normalizeHealth(target.getHealth())
            );
            DEATH_FINALIZED.remove(target.getUUID());
        }

        // A single logical hit can pass through an explicit module hook and
        // LivingDamageEvent.Pre in the same tick. Count that hit once.
        if (previous.lastAppliedTick() == now) {
            ACTIVE_WOUNDS.put(target.getUUID(), new WoundState(
                    previous.dimension(), now + DURATION_TICKS, previous.baseMaxHealth(),
                    previous.reduction(), previous.lastAppliedTick(), previous.lowestObservedHealth()
            ));
            return;
        }

        float reductionCap = previous.baseMaxHealth() * maxHealthReductionFraction();
        if (previous.reduction() + 0.0001F >= reductionCap) {
            // Keep refreshing the anti-healing duration, but stop touching the
            // max-health attribute. Returning only exits this module hook; the
            // arrow, orb, laser, or ordinary attack continues its own logic.
            ACTIVE_WOUNDS.put(target.getUUID(), new WoundState(
                    previous.dimension(), now + DURATION_TICKS, previous.baseMaxHealth(),
                    reductionCap, now, previous.lowestObservedHealth()
            ));
            return;
        }

        float step = calculateReduction(previous.baseMaxHealth());
        float newReduction = Math.min(reductionCap, previous.reduction() + step);
        WoundState updated = new WoundState(
                previous.dimension(), now + DURATION_TICKS, previous.baseMaxHealth(), newReduction, now,
                previous.lowestObservedHealth()
        );
        ACTIVE_WOUNDS.put(target.getUUID(), updated);
        applyMaxHealthReduction(target, updated);
    }

    public static float scanBaseMaxHealth(LivingEntity target) {
        return Math.max(0.0F, target.getMaxHealth());
    }

    public static float calculateReduction(float baseMaxHealth) {
        return baseMaxHealth > 600.0F ? baseMaxHealth * 0.05F : 2.0F;
    }

    private static float maxHealthReductionFraction() {
        double minimumHealthRatio = DGConfig.SERVER.grievousWoundsMinimumHealthRatio.get();
        return (float) (1.0D - Math.max(0.0D, Math.min(1.0D, minimumHealthRatio)));
    }

    private static void applyMaxHealthReduction(LivingEntity target, WoundState state) {
        AttributeInstance maxHealth = target.getAttribute(Attributes.MAX_HEALTH);
        if (maxHealth == null) return;

        maxHealth.removeModifier(MAX_HEALTH_REDUCTION_ID);
        if (state.reduction() > 0.0F) {
            maxHealth.addTransientModifier(new AttributeModifier(
                    MAX_HEALTH_REDUCTION_ID,
                    -state.reduction(),
                    AttributeModifier.Operation.ADD_VALUE
            ));
        }

        float newMaxHealth = target.getMaxHealth();
        if (target.getHealth() > newMaxHealth) {
            target.setHealth(Math.max(0.0F, newMaxHealth));
        }
        updateObservedHealth(target);
    }

    public static void clearExpiredWound(LivingEntity target) {
        WoundState removed = ACTIVE_WOUNDS.remove(target.getUUID());
        if (removed == null) return;

        AttributeInstance maxHealth = target.getAttribute(Attributes.MAX_HEALTH);
        if (maxHealth != null) {
            maxHealth.removeModifier(MAX_HEALTH_REDUCTION_ID);
        }
        DEATH_FINALIZED.remove(target.getUUID());
    }

    /** Clears transient wound and death state when an entity leaves its level. */
    public static void clearStateOnLeave(LivingEntity target) {
        clearExpiredWound(target);
        UUID id = target.getUUID();
        DEATH_IN_PROGRESS.remove(id);
        DEATH_FINALIZED.remove(id);
        if (!(target instanceof ServerPlayer)) {
            DEATH_LOCKED.remove(id);
        }
    }

    public static void tick(LivingEntity target) {
        if (target.level().isClientSide) return;
        WoundState state = ACTIVE_WOUNDS.get(target.getUUID());
        if (state == null) return;
        if (!state.dimension().equals(target.level().dimension())
                || target.level().getGameTime() >= state.expiresAt()) {
            clearExpiredWound(target);
        }
    }

    /**
     * Reconciles the server-side health value against the lowest value seen
     * while wounded. This catches direct DATA_HEALTH writes that bypass both
     * LivingHealEvent and LivingEntity#setHealth.
     */
    public static void monitorHealth(LivingEntity target) {
        if (target.level().isClientSide) return;
        // The direct-execution transaction owns this target's health until it finishes.
        if (ExecutionDeathLogic.isExecuting(target)) return;

        UUID id = target.getUUID();
        if (isDeathLocked(target)) {
            if (target.getHealth() > 0.0F) {
                DEATH_FINALIZED.remove(id);
                target.setHealth(0.0F);
                finishZeroHealthDeath(target);
            }
            return;
        }

        if (!isActive(target)) return;
        WoundState state = ACTIVE_WOUNDS.get(id);
        if (state == null) return;

        float actualHealth = target.getHealth();
        if (!Float.isFinite(actualHealth)) {
            target.setHealth(0.0F);
            finishZeroHealthDeath(target);
            return;
        }

        if (actualHealth + 0.0001F < state.lowestObservedHealth()) {
            updateObservedHealth(target);
            if (actualHealth <= 0.0F) {
                finishZeroHealthDeath(target);
            }
            return;
        }

        if (actualHealth > state.lowestObservedHealth() + 0.0001F) {
            if (state.lowestObservedHealth() <= 0.0F) {
                DEATH_FINALIZED.remove(id);
            }
            target.setHealth(state.lowestObservedHealth());
            actualHealth = target.getHealth();
        }

        if (actualHealth <= 0.0F) {
            finishZeroHealthDeath(target);
        }
    }

    private static void updateObservedHealth(LivingEntity target) {
        WoundState state = ACTIVE_WOUNDS.get(target.getUUID());
        if (state == null) return;

        float currentHealth = normalizeHealth(target.getHealth());
        if (currentHealth + 0.0001F >= state.lowestObservedHealth()) return;

        ACTIVE_WOUNDS.put(target.getUUID(), new WoundState(
                state.dimension(), state.expiresAt(), state.baseMaxHealth(), state.reduction(),
                state.lastAppliedTick(), currentHealth
        ));
    }

    private static float normalizeHealth(float health) {
        return Float.isFinite(health) ? Math.max(0.0F, health) : 0.0F;
    }

    public static boolean isActive(LivingEntity target) {
        if (target.level().isClientSide) return false;

        WoundState state = ACTIVE_WOUNDS.get(target.getUUID());
        if (state == null) return false;

        boolean active = state.dimension().equals(target.level().dimension())
                && target.level().getGameTime() < state.expiresAt();
        if (!active) {
            clearExpiredWound(target);
        }
        return active;
    }

    public static boolean shouldBlockHealthIncrease(LivingEntity target, float requestedHealth) {
        return requestedHealth > target.getHealth() && (isActive(target) || isDeathLocked(target));
    }

    /**
     * Returns a replacement for a direct synchronized-health write when it
     * would violate the active wound baseline, otherwise {@code null}.
     */
    public static Float constrainDirectHealthWrite(LivingEntity target, float requestedHealth) {
        if (target.level().isClientSide) return null;
        if (!Float.isFinite(requestedHealth)) return 0.0F;
        if (isDeathLocked(target)) return requestedHealth == 0.0F ? null : 0.0F;
        if (!isActive(target)) return null;

        WoundState state = ACTIVE_WOUNDS.get(target.getUUID());
        if (state == null) return null;
        return requestedHealth > state.lowestObservedHealth() + 0.0001F
                ? state.lowestObservedHealth()
                : null;
    }

    /** Marks a wounded target as unable to use an in-place revival mechanic. */
    public static void markDeathLock(LivingEntity target) {
        if (!target.level().isClientSide) {
            DEATH_LOCKED.put(target.getUUID(), target);
        }
    }

    public static boolean isDeathLocked(LivingEntity target) {
        return !target.level().isClientSide && DEATH_LOCKED.get(target.getUUID()) == target;
    }

    /**
     * Whether the state-based wounded/death-locked finalization must stand down for this exact
     * death. Only a scoped direct execution against a target that has neither an active wound nor
     * a death lock is exempt: there is nothing for this module to enforce, so the execution owns
     * the death. When the target is wounded or locked, the existing onDeath / enforceWoundedDeath /
     * death-mixin behavior must run so the wound module can establish its death lock, refuse an
     * in-place revival, and keep the vanilla die flow. Every unrelated death keeps the existing
     * behavior.
     */
    public static boolean skipsOwnDeathFinalization(LivingEntity target, DamageSource source) {
        if (!ExecutionDeathLogic.isScopedExecutionDeath(target, source)) return false;
        return !isActive(target) && !isDeathLocked(target);
    }

    public static void clearDeathLock(ServerPlayer player) {
        if (player != null) {
            DEATH_LOCKED.remove(player.getUUID());
            DEATH_FINALIZED.remove(player.getUUID());
        }
    }

    /** Promotes a wounded zero-health non-player target into one authoritative death. */
    public static void finishZeroHealthDeath(LivingEntity target) {
        if (target.level().isClientSide || target.getHealth() > 0.0F) return;
        if (!isActive(target) && !isDeathLocked(target)) return;
        // Player death must originate from the weapon/damage path itself. The
        // wound monitor does not proactively call ServerPlayer#die.
        if (target instanceof ServerPlayer) return;
        // A scoped direct execution performs its own scoped death; this module must not start a
        // second {@code die} call for the same target from its own zero-health finalization.
        if (ExecutionDeathLogic.isExecuting(target)) return;

        UUID id = target.getUUID();
        if (DEATH_FINALIZED.contains(id) || !DEATH_IN_PROGRESS.add(id)) return;
        try {
            markDeathLock(target);
            DEATH_FINALIZED.add(id);
            DamageSource source = target.getLastDamageSource();
            target.die(source == null ? target.damageSources().generic() : source);
            if (target.isAlive()) {
                target.kill();
            }
        } finally {
            DEATH_IN_PROGRESS.remove(id);
        }
    }

    public static boolean hostHasModule(ItemStack stack) {
        if (stack.isEmpty()) return false;
        try (ModuleHost host = DECapabilities.getHost(stack)) {
            if (host == null) return false;
            return host.getModuleEntities().stream()
                    .anyMatch(entity -> entity.getModule() instanceof GrievousWoundsModule);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean playerHasHeldModule(ServerPlayer player) {
        return hostHasModule(player.getMainHandItem())
                || hostHasModule(player.getOffhandItem())
                || hostHasModule(player.getUseItem());
    }
}
