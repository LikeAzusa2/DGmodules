package com.likeazusa2.dgmodules.logic;

import com.likeazusa2.dgmodules.DGModules;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingHealEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

@EventBusSubscriber(modid = DGModules.MODID, bus = EventBusSubscriber.Bus.GAME)
public final class GrievousWoundsEvents {

    private GrievousWoundsEvents() {
    }

    @SubscribeEvent
    public static void onProjectileSpawn(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()) return;
        if (!(event.getEntity() instanceof Projectile projectile)) return;
        if (!(projectile.getOwner() instanceof ServerPlayer player)) return;
        if (!GrievousWoundsLogic.playerHasHeldModule(player)) return;

        projectile.getPersistentData().putBoolean(GrievousWoundsLogic.PROJECTILE_TAG, true);
    }

    @SubscribeEvent
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof LivingEntity living) {
            GrievousWoundsLogic.clearStateOnLeave(living);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingTickPre(EntityTickEvent.Pre event) {
        if (event.getEntity().level().isClientSide()) return;
        if (event.getEntity() instanceof LivingEntity living) {
            GrievousWoundsLogic.monitorHealth(living);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingTick(EntityTickEvent.Post event) {
        if (event.getEntity().level().isClientSide()) return;
        if (event.getEntity() instanceof LivingEntity living) {
            GrievousWoundsLogic.monitorHealth(living);
            GrievousWoundsLogic.tick(living);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        if (event.getEntity().level().isClientSide || event.getNewDamage() <= 0.0F) return;

        DamageSource source = event.getSource();
        Entity direct = source.getDirectEntity();
        boolean fromMarkedProjectile = direct != null
                && direct.getPersistentData().getBoolean(GrievousWoundsLogic.PROJECTILE_TAG);

        boolean fromHeldWeapon = source.getEntity() instanceof ServerPlayer player
                && direct == player
                && GrievousWoundsLogic.playerHasHeldModule(player);

        if (fromMarkedProjectile || fromHeldWeapon) {
            GrievousWoundsLogic.apply(event.getEntity());
        }

        if (event.getEntity() instanceof ServerPlayer player
                && GrievousWoundsLogic.isActive(player)
                && event.getNewDamage() >= player.getHealth() + player.getAbsorptionAmount()) {
            GrievousWoundsLogic.markDeathLock(player);
        }

    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void onDeath(LivingDeathEvent event) {
        LivingEntity target = event.getEntity();
        // A scoped direct execution against a target with no active wound and no death lock skips
        // this module's own zero-health finalization/death lock; a wounded or locked target still
        // gets its death lock established here.
        if (GrievousWoundsLogic.skipsOwnDeathFinalization(target, event.getSource())) return;
        if (GrievousWoundsLogic.isActive(target)) {
            GrievousWoundsLogic.markDeathLock(target);
        }
    }

    /**
     * Runs after ordinary death protection handlers and re-enables the
     * authoritative death of a wounded or death-locked target. This is
     * deliberately based only on the cancellable death event, so it also
     * covers revival mechanics from otherwise unknown mods.
     *
     * <p>A scoped direct execution is exempt only when the target has neither an active wound nor a
     * death lock, so this module never cancels a death listener's cancellation for such a plain
     * execution. A wounded or death-locked target keeps the previous behavior: this handler lays
     * down the death lock and re-enables the authoritative death.
     */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void enforceWoundedDeath(LivingDeathEvent event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide()) return;
        if (GrievousWoundsLogic.skipsOwnDeathFinalization(target, event.getSource())) return;
        if (!GrievousWoundsLogic.isActive(target)
                && !GrievousWoundsLogic.isDeathLocked(target)) return;

        // receiveCanceled is essential here: an earlier high-priority handler
        // may have prevented onDeath from observing this event.
        GrievousWoundsLogic.markDeathLock(target);
        if (event.isCanceled()) {
            event.setCanceled(false);
        }
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            GrievousWoundsLogic.clearDeathLock(player);
        }
    }

    @SubscribeEvent
    public static void onHeal(LivingHealEvent event) {
        if (event.getEntity().level().isClientSide()) return;
        if (GrievousWoundsLogic.isActive(event.getEntity())) {
            event.setCanceled(true);
            return;
        }
    }
}
