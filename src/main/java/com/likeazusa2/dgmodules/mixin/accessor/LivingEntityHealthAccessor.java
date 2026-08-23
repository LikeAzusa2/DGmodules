package com.likeazusa2.dgmodules.mixin.accessor;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes the private vanilla health data key without copying its numeric id. */
@Mixin(LivingEntity.class)
public interface LivingEntityHealthAccessor {

    @Accessor("DATA_HEALTH_ID")
    static EntityDataAccessor<Float> dgmodules$getHealthDataAccessor() {
        throw new AssertionError();
    }
}
