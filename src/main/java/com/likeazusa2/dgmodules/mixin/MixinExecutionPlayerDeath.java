package com.likeazusa2.dgmodules.mixin;

import com.likeazusa2.dgmodules.logic.ExecutionDeathLogic;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerPlayer.class)
public abstract class MixinExecutionPlayerDeath implements ExecutionDeathLogic.PlayerState {
    @Shadow private int spawnInvulnerableTime;
    @Unique private boolean dgmodules$executionDeath;

    @ModifyExpressionValue(method = "die", at = @At(value = "INVOKE",
            target = "Lnet/neoforged/neoforge/common/CommonHooks;onLivingDeath(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/damagesource/DamageSource;)Z"))
    private boolean dgmodules$creditExecution(boolean canceled, DamageSource source) {
        if (!canceled) ExecutionDeathLogic.recordDeathCredit((ServerPlayer) (Object) this, source);
        return canceled;
    }

    @Inject(method = "die", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/server/level/ServerPlayer;setLastDeathLocation(Ljava/util/Optional;)V"))
    private void dgmodules$confirmExecution(DamageSource source, CallbackInfo ci) {
        ExecutionDeathLogic.confirmDeath((ServerPlayer) (Object) this, source);
    }

    @Override
    public boolean dgmodules$hasSpawnProtection() {
        return spawnInvulnerableTime > 0;
    }

    @Override
    public boolean dgmodules$hasExecutionDeath() {
        return dgmodules$executionDeath;
    }

    @Override
    public void dgmodules$markExecutionDeath() {
        dgmodules$executionDeath = true;
    }
}
