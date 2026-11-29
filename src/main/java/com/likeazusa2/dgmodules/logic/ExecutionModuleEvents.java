package com.likeazusa2.dgmodules.logic;

import com.brandon3055.draconicevolution.api.capability.DECapabilities;
import com.brandon3055.draconicevolution.api.capability.ModuleHost;
import com.likeazusa2.dgmodules.DGModules;
import com.likeazusa2.dgmodules.modules.ExecutionModuleType;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.level.LevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@EventBusSubscriber(modid = DGModules.MODID, bus = EventBusSubscriber.Bus.GAME)
public final class ExecutionModuleEvents {
    /** Passive path only: ordinary attacks on targets already at or below this health fraction. */
    private static final float EXECUTION_HEALTH_THRESHOLD = 0.20F;

    private ExecutionModuleEvents() {
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide || event.getNewDamage() <= 0.0F) return;
        // The active slash no longer routes legal targets through LivingDamageEvent; only the
        // legacy hurt fallback for non-executed targets still uses the active-hit context.
        if (event.getSource().getEntity() instanceof ServerPlayer attacker
                && ExecutionSlashLogic.isActiveHit(attacker, target)) {
            event.setNewDamage(Math.nextUp(target.getHealth() + target.getAbsorptionAmount()));
            return;
        }
        if (event.getSource().getEntity() != event.getSource().getDirectEntity()) return;
        if (!event.getSource().is(DamageTypes.PLAYER_ATTACK)) return;
        if (!(event.getSource().getEntity() instanceof ServerPlayer attacker)) return;
        if (attacker == target) return;

        float maxHealth = target.getMaxHealth();
        if (maxHealth <= 0.0F || target.getHealth() > maxHealth * EXECUTION_HEALTH_THRESHOLD) return;

        ItemStack weapon = attacker.getMainHandItem();
        if (weapon.isEmpty() || !hasExecutionModule(weapon)) return;

        // Absorption is consumed after LivingDamageEvent.Pre; round up to avoid a residual health point.
        float lethalDamage = Math.nextUp(target.getHealth() + target.getAbsorptionAmount());
        if (event.getNewDamage() < lethalDamage) {
            event.setNewDamage(lethalDamage);
        }
    }

    /** Late trackers receive the active charge snapshot so their sound/animation stay in scope. */
    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getTarget() instanceof ServerPlayer owner
                && event.getEntity() instanceof ServerPlayer observer) {
            ExecutionSlashLogic.syncChargeTo(observer, owner);
        }
    }

    /**
     * Bounded followup for confirmed non-player executions. Runs once per server tick and only
     * walks the exact instances the transaction confirmed, so a next-tick subclasses refill is
     * repaired without a permanent blacklist, world scans or an extra {@code die}/{@code remove}.
     */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        ExecutionDeathLogic.tickFollowups(event.getServer());
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) ExecutionDeathLogic.clearFollowups(level);
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        ExecutionDeathLogic.clearFollowups(event.getServer());
    }

    private static boolean hasExecutionModule(ItemStack weapon) {
        try (ModuleHost host = DECapabilities.getHost(weapon)) {
            return host != null && host.getEntitiesByType(ExecutionModuleType.INSTANCE).findAny().isPresent();
        }
    }
}
