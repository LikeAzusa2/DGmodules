package com.likeazusa2.dgmodules.mixin.client;

import com.likeazusa2.dgmodules.client.ClientTickHandler;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MouseHandler.class)
public abstract class MixinExecutionMouse {
    @WrapOperation(method = "turnPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void dgmodules$adjustExecutionCut(LocalPlayer player, double x, double y, Operation<Void> original) {
        if (ClientTickHandler.isExecutionCharging()) {
            long window = Minecraft.getInstance().getWindow().getWindow();
            boolean shift = InputConstants.isKeyDown(window, GLFW.GLFW_KEY_LEFT_SHIFT)
                    || InputConstants.isKeyDown(window, GLFW.GLFW_KEY_RIGHT_SHIFT);
            if (shift && ClientTickHandler.adjustExecutionCut(player, x, y)) return;
        }
        original.call(player, x, y);
    }
}
