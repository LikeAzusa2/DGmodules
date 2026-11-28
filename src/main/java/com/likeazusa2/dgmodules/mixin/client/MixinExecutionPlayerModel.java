package com.likeazusa2.dgmodules.mixin.client;

import com.likeazusa2.dgmodules.client.render.ExecutionSlashRenderer;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerModel.class)
public abstract class MixinExecutionPlayerModel {
    @Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
    private void dgmodules$poseExecutionArms(LivingEntity entity, float limbSwing, float limbAmount, float age,
                                            float headYaw, float headPitch, CallbackInfo ci) {
        if (entity instanceof AbstractClientPlayer player) {
            ExecutionSlashRenderer.posePlayerModel((PlayerModel<?>) (Object) this, player);
        }
    }
}
