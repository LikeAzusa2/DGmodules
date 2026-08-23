package com.likeazusa2.dgmodules.mixin;

import com.brandon3055.draconicevolution.api.modules.lib.ModuleContext;
import com.brandon3055.draconicevolution.api.modules.lib.ModuleEntity;
import com.brandon3055.draconicevolution.api.modules.lib.SimpleModuleHost;
import com.likeazusa2.dgmodules.modulerule.ModulePolicy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Defense-in-depth guard for programmatic install paths that bypass the GUI grid. */
@Mixin(SimpleModuleHost.class)
public abstract class MixinSimpleModuleHostAdd {

    @Inject(method = "addModule", at = @At("HEAD"), cancellable = true)
    private void dgmodules$blockDisallowed(ModuleEntity<?> entity, ModuleContext context, CallbackInfo ci) {
        if (!ModulePolicy.isAllowed(entity.getModule())) {
            ci.cancel();
        }
    }
}
