package com.likeazusa2.dgmodules.mixin;

import com.likeazusa2.dgmodules.logic.ExecutionDeathLogic;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Blocks a refill of the exact non-player health slot owned by an execution transaction. */
@Mixin(LivingEntity.class)
public abstract class MixinExecutionHealth {
    @Inject(method = "setHealth", at = @At("HEAD"), cancellable = true)
    private void dgmodules$rejectExecutionRefill(float requestedHealth, CallbackInfo ci) {
        if (!ExecutionDeathLogic.allowsExecutionHealthWrite((LivingEntity) (Object) this, requestedHealth)) {
            ci.cancel();
        }
    }
}
