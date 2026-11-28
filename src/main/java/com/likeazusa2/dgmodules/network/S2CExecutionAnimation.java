package com.likeazusa2.dgmodules.network;

import com.likeazusa2.dgmodules.client.render.ExecutionSlashRenderer;
import com.likeazusa2.dgmodules.logic.ExecutionSlashGeometry.Adjustment;
import net.minecraft.network.RegistryFriendlyByteBuf;
import com.likeazusa2.dgmodules.network.C2SExecutionCharge.Stage;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record S2CExecutionAnimation(int playerId, int chargeId, Stage stage, long startTick,
                                    float startYaw, float startPitch, long eventTick,
                                    float eventYaw, float eventPitch, Adjustment adjustment) implements CustomPacketPayload {
    public static final Type<S2CExecutionAnimation> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("dgmodules", "s2c_execution_animation"));
    public static final StreamCodec<RegistryFriendlyByteBuf, S2CExecutionAnimation> STREAM_CODEC = StreamCodec.of(
            (buf, msg) -> {
                buf.writeVarInt(msg.playerId);
                buf.writeVarInt(msg.chargeId);
                buf.writeEnum(msg.stage);
                buf.writeVarLong(msg.startTick);
                buf.writeFloat(msg.startYaw);
                buf.writeFloat(msg.startPitch);
                buf.writeVarLong(msg.eventTick);
                buf.writeFloat(msg.eventYaw);
                buf.writeFloat(msg.eventPitch);
                C2SExecutionCharge.ADJUSTMENT_CODEC.encode(buf, msg.adjustment);
            }, buf -> new S2CExecutionAnimation(buf.readVarInt(), buf.readVarInt(), buf.readEnum(Stage.class),
                    buf.readVarLong(), buf.readFloat(), buf.readFloat(), buf.readVarLong(), buf.readFloat(),
                    buf.readFloat(), C2SExecutionCharge.ADJUSTMENT_CODEC.decode(buf)));

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public static void handle(S2CExecutionAnimation msg, IPayloadContext context) {
        context.enqueueWork(() -> ExecutionSlashRenderer.setAnimation(msg));
    }
}
