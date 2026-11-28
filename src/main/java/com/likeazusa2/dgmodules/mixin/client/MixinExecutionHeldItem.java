package com.likeazusa2.dgmodules.mixin.client;

import com.likeazusa2.dgmodules.client.render.ExecutionSlashRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandLayer.class)
public abstract class MixinExecutionHeldItem {
    @Inject(method = "renderArmWithItem", at = @At("HEAD"), cancellable = true)
    private void dgmodules$drawExecutionSword(LivingEntity entity, ItemStack stack, ItemDisplayContext context,
                                             HumanoidArm arm, PoseStack pose, MultiBufferSource buffers,
                                             int light, CallbackInfo ci) {
        if (entity instanceof AbstractClientPlayer player
                && ((ItemInHandLayer<?, ?>) (Object) this).getParentModel() instanceof PlayerModel<?> model
                && ExecutionSlashRenderer.drawPlayerSword(model, player, stack, arm, pose, buffers, light)) {
            ci.cancel();
        }
    }
}
