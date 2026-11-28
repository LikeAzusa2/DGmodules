package com.likeazusa2.dgmodules.mixin.client;

import com.likeazusa2.dgmodules.client.render.ExecutionFragments;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
abstract class MixinExecutionWorldEntity {
    @Inject(method = "renderEntity", at = @At("HEAD"), cancellable = true)
    private void dgmodules$replaceExecutionTarget(Entity entity, double cameraX, double cameraY, double cameraZ,
                                                  float partialTick, PoseStack pose, MultiBufferSource buffers,
                                                  CallbackInfo callback) {
        if (entity instanceof LivingEntity living && ExecutionFragments.replaceWorldModel(living, partialTick)) {
            callback.cancel();
        }
    }
}
