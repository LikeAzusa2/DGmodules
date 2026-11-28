package com.likeazusa2.dgmodules.logic;

import com.brandon3055.draconicevolution.api.capability.DECapabilities;
import com.brandon3055.draconicevolution.api.capability.ModuleHost;
import com.likeazusa2.dgmodules.DGModules;
import com.likeazusa2.dgmodules.modules.ExecutionModuleType;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;

@EventBusSubscriber(modid = DGModules.MODID, bus = EventBusSubscriber.Bus.GAME)
public final class ExecutionModuleEvents {
    private static final float EXECUTION_HEALTH_THRESHOLD = 0.20F;

    private ExecutionModuleEvents() {
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public static void onDamagePre(LivingDamageEvent.Pre event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide || event.getNewDamage() <= 0.0F) return;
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

    private static boolean hasExecutionModule(ItemStack weapon) {
        try (ModuleHost host = DECapabilities.getHost(weapon)) {
            return host != null && host.getEntitiesByType(ExecutionModuleType.INSTANCE).findAny().isPresent();
        }
    }
}
