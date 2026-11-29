package com.likeazusa2.dgmodules.mixin;

import com.likeazusa2.dgmodules.logic.ExecutionDeathLogic;
import com.likeazusa2.dgmodules.logic.GrievousWoundsLogic;
import com.likeazusa2.dgmodules.mixin.accessor.LivingEntityHealthAccessor;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SyncedDataHolder;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Applies the execution guard, then the unchanged wound clamp, to direct health writes. */
@Mixin(SynchedEntityData.class)
public abstract class MixinGrievousWoundsDataHealth {

    private static final ThreadLocal<Boolean> DGMODULES_REWRITING_HEALTH = ThreadLocal.withInitial(() -> false);

    @Shadow @Final private SyncedDataHolder entity;

    @Inject(method = "set(Lnet/minecraft/network/syncher/EntityDataAccessor;Ljava/lang/Object;Z)V", at = @At("HEAD"), cancellable = true)
    private <T> void dgmodules$constrainHealthData(EntityDataAccessor<T> accessor, T value,
                                                    boolean force, CallbackInfo ci) {
        if (DGMODULES_REWRITING_HEALTH.get()
                || !(entity instanceof LivingEntity living)
                || accessor != LivingEntityHealthAccessor.dgmodules$getHealthDataAccessor()
                || !(value instanceof Float health)) {
            return;
        }

        if (!ExecutionDeathLogic.allowsExecutionHealthWrite(living, health)) {
            ci.cancel();
            return;
        }

        Float constrained = GrievousWoundsLogic.constrainDirectHealthWrite(living, health);
        if (constrained == null) return;

        DGMODULES_REWRITING_HEALTH.set(true);
        try {
            @SuppressWarnings("unchecked")
            EntityDataAccessor<Float> healthAccessor = (EntityDataAccessor<Float>) accessor;
            ((SynchedEntityData) (Object) this).set(healthAccessor, constrained, force);
        } finally {
            DGMODULES_REWRITING_HEALTH.remove();
        }
        ci.cancel();
    }
}
