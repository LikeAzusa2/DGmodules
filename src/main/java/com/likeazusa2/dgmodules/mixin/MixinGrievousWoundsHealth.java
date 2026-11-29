package com.likeazusa2.dgmodules.mixin;

import com.likeazusa2.dgmodules.logic.ExecutionDeathLogic;
import com.likeazusa2.dgmodules.logic.GrievousWoundsLogic;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Guards health writes outside the active slash death transaction. The HEAD constraint still runs
 * during a scoped execution so an active wound or death lock blocks a positive health write there
 * too; only the RETURN zero-health observer keeps its re-entrancy guard so one slash never nests a
 * second {@code die}.
 */
@Mixin(LivingEntity.class)
public abstract class MixinGrievousWoundsHealth {

    @Inject(method = "setHealth", at = @At("HEAD"), cancellable = true)
    private void dgmodules$blockHealthIncrease(float requestedHealth, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (GrievousWoundsLogic.shouldBlockHealthIncrease(self, requestedHealth)) {
            ci.cancel();
        }
    }

    @Inject(method = "setHealth", at = @At("RETURN"))
    private void dgmodules$observeZeroHealth(float requestedHealth, CallbackInfo ci) {
        if (requestedHealth > 0.0F) return;
        LivingEntity self = (LivingEntity) (Object) this;
        // The direct execution performs its own single scoped die call.
        if (ExecutionDeathLogic.isExecuting(self)) return;
        GrievousWoundsLogic.finishZeroHealthDeath(self);
    }
}
