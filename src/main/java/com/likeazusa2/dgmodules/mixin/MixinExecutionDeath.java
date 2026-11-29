package com.likeazusa2.dgmodules.mixin;

import com.likeazusa2.dgmodules.logic.ExecutionDeathLogic;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LivingEntity.class)
public abstract class MixinExecutionDeath {
    /**
     * Only an exact non-player execution scope overrides a canceled death event. All listeners have
     * already run; every other result is returned unchanged.
     */
    @ModifyExpressionValue(method = "die", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/common/CommonHooks;onLivingDeath(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;)Z"))
    private boolean dgmodules$scopeDeathEvent(boolean canceled, DamageSource source) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!(self instanceof Player) && ExecutionDeathLogic.isScopedExecutionDeath(self, source)) {
            ExecutionDeathLogic.recordDeathCredit(self, source);
            return false;
        }
        if (!canceled) ExecutionDeathLogic.recordDeathCredit(self, source);
        return canceled;
    }

    /** Records that the repository-typed death reached its own post-setup confirmation point. */
    @Inject(method = "die", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/world/entity/LivingEntity;setPose(Lnet/minecraft/world/entity/Pose;)V"))
    private void dgmodules$confirmExecution(DamageSource source, CallbackInfo ci) {
        ExecutionDeathLogic.confirmDeath((LivingEntity) (Object) this, source);
    }
}
