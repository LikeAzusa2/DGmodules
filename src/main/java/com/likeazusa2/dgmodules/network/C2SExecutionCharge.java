package com.likeazusa2.dgmodules.network;

import com.likeazusa2.dgmodules.logic.ExecutionSlashGeometry.Adjustment;
import com.likeazusa2.dgmodules.logic.ExecutionSlashLogic;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

public record C2SExecutionCharge(int chargeId, Stage stage, float yaw, float pitch,
                                 Adjustment adjustment) implements CustomPacketPayload {
    public enum Stage { START, RELEASE, CANCEL }

    public C2SExecutionCharge(int chargeId, Stage stage, float yaw, float pitch) {
        this(chargeId, stage, yaw, pitch, Adjustment.NONE);
    }

    static final StreamCodec<ByteBuf, Adjustment> ADJUSTMENT_CODEC = StreamCodec.of(
            (buf, value) -> {
                buf.writeFloat(value.roll());
                buf.writeFloat(value.offset());
            }, buf -> new Adjustment(buf.readFloat(), buf.readFloat()));

    public static final Type<C2SExecutionCharge> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("dgmodules", "c2s_execution_charge"));
    public static final StreamCodec<RegistryFriendlyByteBuf, C2SExecutionCharge> STREAM_CODEC =
            StreamCodec.of((buf, msg) -> {
                buf.writeVarInt(msg.chargeId);
                buf.writeEnum(msg.stage);
                buf.writeFloat(msg.yaw);
                buf.writeFloat(msg.pitch);
                ADJUSTMENT_CODEC.encode(buf, msg.adjustment);
            }, buf -> new C2SExecutionCharge(buf.readVarInt(), buf.readEnum(Stage.class), buf.readFloat(),
                    buf.readFloat(), ADJUSTMENT_CODEC.decode(buf)));

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public static void handle(C2SExecutionCharge msg, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) ExecutionSlashLogic.handleCharge(player, msg);
        });
    }
}
