package com.likeazusa2.dgmodules.mixin;

import com.likeazusa2.dgmodules.logic.GrievousWoundsLogic;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Guards the DATA_HEALTH write performed by LivingEntity#setHealth. */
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
        GrievousWoundsLogic.finishZeroHealthDeath((LivingEntity) (Object) this);
    }
}
