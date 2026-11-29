package com.likeazusa2.dgmodules.network;

import com.brandon3055.draconicevolution.api.capability.ModuleHost;
import com.brandon3055.draconicevolution.inventory.ConfigurableItemMenu;
import com.likeazusa2.dgmodules.modules.ExecutionModuleEntity;
import com.likeazusa2.dgmodules.modules.ExecutionModuleType;
import com.likeazusa2.dgmodules.modules.ExecutionTargetRules;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.handling.IPayloadContext;

import java.util.UUID;

/** Saves one module's draft only while its owning configuration container is open. */
public record C2SExecutionTargets(int containerId, UUID providerId, ExecutionTargetRules rules) implements CustomPacketPayload {
    public static final Type<C2SExecutionTargets> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath("dgmodules", "execution_targets"));
    public static final StreamCodec<RegistryFriendlyByteBuf, C2SExecutionTargets> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public C2SExecutionTargets decode(RegistryFriendlyByteBuf buf) {
            return new C2SExecutionTargets(buf.readVarInt(), buf.readUUID(), ExecutionTargetRules.STREAM_CODEC.decode(buf));
        }

        @Override
        public void encode(RegistryFriendlyByteBuf buf, C2SExecutionTargets message) {
            buf.writeVarInt(message.containerId);
            buf.writeUUID(message.providerId);
            ExecutionTargetRules.STREAM_CODEC.encode(buf, message.rules);
        }
    };

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }

    public static void handle(C2SExecutionTargets message, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) apply(player, message);
        });
    }

    public static boolean apply(ServerPlayer player, C2SExecutionTargets message) {
        if (!(player.containerMenu instanceof ConfigurableItemMenu menu) || menu.containerId != message.containerId) return false;
        boolean saved = false;
        // Resolve through this menu's inventory slots, never a client-supplied stack or another player.
        try (ModuleHost host = menu.findHost(message.providerId, player.registryAccess())) {
            if (host == null) return false;
            ExecutionModuleEntity module = host.getEntitiesByType(ExecutionModuleType.INSTANCE)
                    .filter(ExecutionModuleEntity.class::isInstance).map(ExecutionModuleEntity.class::cast)
                    .findFirst().orElse(null);
            if (module != null) {
                module.setTargetRules(message.rules);
                saved = true;
            }
        }
        if (saved) menu.broadcastChanges();
        return saved;
    }
}
