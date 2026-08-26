package com.likeazusa2.dgmodules.network;

import com.likeazusa2.dgmodules.modulerule.ModuleRule;
import com.likeazusa2.dgmodules.modulerule.ModuleRuleEventHandler;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Client -> server: choose the module rule for a newly created world. */
public record C2SModuleRule(ModuleRule rule) implements CustomPacketPayload {

    public static final Type<C2SModuleRule> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("dgmodules", "c2s_module_rule"));

    public static final StreamCodec<RegistryFriendlyByteBuf, C2SModuleRule> STREAM_CODEC =
            StreamCodec.composite(ModuleRule.STREAM_CODEC, C2SModuleRule::rule, C2SModuleRule::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(C2SModuleRule message, IPayloadContext ctx) {
        ctx.enqueueWork(() -> {
            if (ctx.player() instanceof ServerPlayer serverPlayer) {
                ModuleRuleEventHandler.acceptRule(serverPlayer, message.rule());
            }
        });
    }
}
