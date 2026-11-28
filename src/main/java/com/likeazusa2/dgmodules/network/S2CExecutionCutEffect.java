package com.likeazusa2.dgmodules.network;

import com.likeazusa2.dgmodules.client.render.ExecutionSlashRenderer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record S2CExecutionCutEffect(int entityId, double x, double y, double z,
                                    float normalX, float normalY, float normalZ,
                                    float directionX, float directionY, float directionZ,
                                    float width, float height, long startTick) implements CustomPacketPayload {
    public static final Type<S2CExecutionCutEffect> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("dgmodules", "s2c_execution_cut_effect"));
    public static final StreamCodec<RegistryFriendlyByteBuf, S2CExecutionCutEffect> STREAM_CODEC =
            StreamCodec.of((buf, msg) -> {
                buf.writeVarInt(msg.entityId());
                buf.writeDouble(msg.x());
                buf.writeDouble(msg.y());
                buf.writeDouble(msg.z());
                buf.writeFloat(msg.normalX());
                buf.writeFloat(msg.normalY());
                buf.writeFloat(msg.normalZ());
                buf.writeFloat(msg.directionX());
                buf.writeFloat(msg.directionY());
                buf.writeFloat(msg.directionZ());
                buf.writeFloat(msg.width());
                buf.writeFloat(msg.height());
                buf.writeVarLong(msg.startTick());
            }, buf -> new S2CExecutionCutEffect(
                    buf.readVarInt(), buf.readDouble(), buf.readDouble(), buf.readDouble(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readFloat(),
                    buf.readFloat(), buf.readFloat(), buf.readVarLong()));

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public static void handle(S2CExecutionCutEffect msg, IPayloadContext context) {
        context.enqueueWork(() -> ExecutionSlashRenderer.addCut(msg));
    }
}
