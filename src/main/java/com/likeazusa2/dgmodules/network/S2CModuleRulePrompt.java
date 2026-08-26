package com.likeazusa2.dgmodules.network;

import com.likeazusa2.dgmodules.client.ModuleRuleClientPrompt;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/** Server -> client: ask the player to choose the rule for a new world. */
public record S2CModuleRulePrompt() implements CustomPacketPayload {

    public static final Type<S2CModuleRulePrompt> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath("dgmodules", "s2c_module_rule_prompt"));

    public static final StreamCodec<RegistryFriendlyByteBuf, S2CModuleRulePrompt> STREAM_CODEC =
            StreamCodec.of((buf, message) -> { }, buf -> new S2CModuleRulePrompt());

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }

    public static void handle(S2CModuleRulePrompt message, IPayloadContext ctx) {
        ctx.enqueueWork(ModuleRuleClientPrompt::request);
    }
}
