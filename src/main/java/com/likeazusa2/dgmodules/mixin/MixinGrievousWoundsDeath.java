package com.likeazusa2.dgmodules.mixin;

import com.likeazusa2.dgmodules.logic.GrievousWoundsLogic;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Keeps the vanilla death transaction authoritative after a wounded target
 * has reached zero health. This is intentionally state-based, not mod-based.
 *
 * <p>A scoped direct execution is exempt only when the target has neither an active wound nor a
 * death lock: then there is nothing for this module to enforce and the execution owns the death.
 * A wounded or death-locked target keeps the previous behavior, so the death lock still keeps the
 * vanilla die flow authoritative. Every other death keeps the previous behavior.
 */
@Mixin({LivingEntity.class, ServerPlayer.class})
public abstract class MixinGrievousWoundsDeath {

    @ModifyExpressionValue(
            method = "die",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/neoforged/neoforge/common/CommonHooks;onLivingDeath(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;)Z"
            )
    )
    private boolean dgmodules$allowLockedDeath(boolean canceled, DamageSource source) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (GrievousWoundsLogic.skipsOwnDeathFinalization(self, source)) return canceled;
        return canceled && !GrievousWoundsLogic.isDeathLocked(self);
    }
}
