package com.likeazusa2.dgmodules.mixin.accessor;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(LivingEntity.class)
public interface LivingEntityHurtFieldsAccessor {
    @Accessor("lastHurtByPlayerTime")
    void dgmodules$setLastHurtByPlayerTime(int time);
}
