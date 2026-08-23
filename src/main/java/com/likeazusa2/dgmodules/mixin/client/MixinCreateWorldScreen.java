package com.likeazusa2.dgmodules.mixin.client;

import com.likeazusa2.dgmodules.client.ModuleRuleScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Adds a "module rule" button to the single-player Create World screen. */
@Mixin(CreateWorldScreen.class)
public abstract class MixinCreateWorldScreen extends Screen {

    protected MixinCreateWorldScreen(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("RETURN"))
    private void dgmodules$addModuleRuleButton(CallbackInfo ci) {
        this.addRenderableWidget(Button.builder(
                        Component.translatable("screen.dgmodules.module_rule.button"),
                        button -> Minecraft.getInstance().setScreen(new ModuleRuleScreen(this)))
                .bounds(this.width - 184, 8, 176, 20)
                .build());
    }
}
