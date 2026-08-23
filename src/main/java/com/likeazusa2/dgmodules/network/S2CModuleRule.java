package com.likeazusa2.dgmodules.network;

import com.likeazusa2.dgmodules.modulerule.ModulePolicy;
import com.likeazusa2.dgmodules.modulerule.ModuleRule;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record S2CModuleRule(ModuleRule rule) implements CustomPacketPayload {

    public static final Type<S2CModuleRule> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("dgmodules", "s2c_module_rule"));

    public static final StreamCodec<RegistryFriendlyByteBuf, S2CModuleRule> STREAM_CODEC =
            StreamCodec.composite(ModuleRule.STREAM_CODEC, S2CModuleRule::rule, S2CModuleRule::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(S2CModuleRule message, IPayloadContext ctx) {
        ctx.enqueueWork(() -> ModulePolicy.setRule(message.rule()));
    }
}
