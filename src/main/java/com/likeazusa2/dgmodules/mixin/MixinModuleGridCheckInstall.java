package com.likeazusa2.dgmodules.mixin;

import com.brandon3055.draconicevolution.api.capability.ModuleHost;
import com.brandon3055.draconicevolution.api.modules.Module;
import com.brandon3055.draconicevolution.api.modules.lib.InstallResult;
import com.brandon3055.draconicevolution.api.modules.lib.ModuleEntity;
import com.brandon3055.draconicevolution.api.modules.lib.ModuleGrid;
import com.likeazusa2.dgmodules.modulerule.ModulePolicy;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Blocks disallowed modules at the grid validation stage so the GUI shows the red error. */
@Mixin(ModuleGrid.class)
public abstract class MixinModuleGridCheckInstall {

    @Inject(method = "checkInstall", at = @At("RETURN"), cancellable = true)
    private void dgmodules$checkPolicy(ModuleEntity<?> entity, ModuleHost host,
                                       CallbackInfoReturnable<InstallResult> cir) {
        if (cir.getReturnValue().resultType != InstallResult.InstallResultType.YES) {
            return;
        }
        Module<?> module = entity.getModule();
        if (!ModulePolicy.isAllowed(module)) {
            cir.setReturnValue(new InstallResult(
                    InstallResult.InstallResultType.NO,
                    module,
                    null,
                    Component.translatable("module.dgmodules.disabled")));
        }
    }
}
