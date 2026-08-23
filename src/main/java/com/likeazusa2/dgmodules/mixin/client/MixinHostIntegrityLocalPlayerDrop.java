package com.likeazusa2.dgmodules.mixin.client;

import com.likeazusa2.dgmodules.logic.HostIntegrityGuard;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Stops the client drop path before it removes the selected stack locally. */
@Mixin(LocalPlayer.class)
public abstract class MixinHostIntegrityLocalPlayerDrop {

    @Inject(method = "drop(Z)Z", at = @At("HEAD"), cancellable = true)
    private void dgmodules$blockSelectedDrop(boolean dropAll,
                                               CallbackInfoReturnable<Boolean> cir) {
        if (HostIntegrityGuard.shouldBlockClientSelectedDrop((Player) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
