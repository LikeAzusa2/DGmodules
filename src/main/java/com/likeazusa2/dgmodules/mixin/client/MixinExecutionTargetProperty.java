package com.likeazusa2.dgmodules.mixin.client;

import codechicken.lib.gui.modular.elements.GuiText;
import com.brandon3055.draconicevolution.client.gui.modular.itemconfig.PropertyData;
import com.brandon3055.draconicevolution.client.gui.modular.itemconfig.PropertyElement;
import com.likeazusa2.dgmodules.client.ExecutionTargetConfig;
import com.likeazusa2.dgmodules.modules.ExecutionModuleEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Supplier;

@Mixin(value = PropertyElement.class, remap = false)
public abstract class MixinExecutionTargetProperty {
    @Shadow protected PropertyData data;
    @Shadow private GuiText label;
    @Shadow private int index;
    @Shadow private Supplier<Boolean> suppressToolTip;
    @Shadow private Supplier<Integer> opacitySupplier;

    @Inject(method = "buildElement", at = @At("HEAD"), cancellable = true)
    private void dgmodules$targetGear(CallbackInfo ci) {
        if (!ExecutionModuleEntity.TARGET_CONFIG_PROPERTY.equals(data.getPropertyName())) return;
        label = ExecutionTargetConfig.buildRow((PropertyElement) (Object) this, data, index,
                () -> suppressToolTip.get(), () -> opacitySupplier.get());
        ci.cancel();
    }
}
