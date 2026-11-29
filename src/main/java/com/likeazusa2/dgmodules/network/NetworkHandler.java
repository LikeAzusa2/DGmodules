package com.likeazusa2.dgmodules.network;

import com.likeazusa2.dgmodules.DGModules;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public class NetworkHandler {
    public static final String PROTOCOL = "5";

    public static void init(IEventBus modBus) {
        modBus.addListener(NetworkHandler::onRegisterPayloads);
    }

    private static void onRegisterPayloads(final RegisterPayloadHandlersEvent event) {

        var registrar = event.registrar(DGModules.MODID + ":" + PROTOCOL);

        registrar.playToServer(
                C2SChaosLaser.TYPE,
                C2SChaosLaser.STREAM_CODEC,
                C2SChaosLaser::handle
        );

        registrar.playToServer(C2SExecutionCharge.TYPE, C2SExecutionCharge.STREAM_CODEC, C2SExecutionCharge::handle);
        registrar.playToServer(C2SExecutionTargets.TYPE, C2SExecutionTargets.STREAM_CODEC, C2SExecutionTargets::handle);

        registrar.playToServer(
                C2SFlightTunerInput.TYPE,
                C2SFlightTunerInput.STREAM_CODEC,
                C2SFlightTunerInput::handle
        );

        registrar.playToServer(
                C2SPhaseShieldToggle.TYPE,
                C2SPhaseShieldToggle.STREAM_CODEC,
                C2SPhaseShieldToggle::handle
        );

        registrar.playToServer(
                C2SDimensionAnchorToggle.TYPE,
                C2SDimensionAnchorToggle.STREAM_CODEC,
                C2SDimensionAnchorToggle::handle
        );

        registrar.playToServer(
                C2SModuleRule.TYPE,
                C2SModuleRule.STREAM_CODEC,
                C2SModuleRule::handle
        );

        registrar.playToClient(
                S2CLaserState.TYPE,
                S2CLaserState.STREAM_CODEC,
                S2CLaserState::handle
        );

        registrar.playToClient(
                S2CDragonGuardWarn.TYPE,
                S2CDragonGuardWarn.STREAM_CODEC,
                S2CDragonGuardWarn::handle);


        registrar.playToClient(
                S2CPhaseShieldState.TYPE,
                S2CPhaseShieldState.STREAM_CODEC,
                S2CPhaseShieldState::handle);

        registrar.playToClient(
                S2CPhaseShieldLoopSound.TYPE,
                S2CPhaseShieldLoopSound.STREAM_CODEC,
                S2CPhaseShieldLoopSound::handle
        );

        registrar.playToClient(
                S2CCataclysmShockwave.TYPE,
                S2CCataclysmShockwave.STREAM_CODEC,
                S2CCataclysmShockwave::handle
        );

        registrar.playToClient(S2CExecutionAnimation.TYPE, S2CExecutionAnimation.STREAM_CODEC, S2CExecutionAnimation::handle);
        registrar.playToClient(S2CExecutionCutEffect.TYPE, S2CExecutionCutEffect.STREAM_CODEC, S2CExecutionCutEffect::handle);

        registrar.playToClient(
                S2CChaosCrystalSingularity.TYPE,
                S2CChaosCrystalSingularity.STREAM_CODEC,
                S2CChaosCrystalSingularity::handle
        );

        registrar.playToClient(
                S2CChaosCrystalCountdown.TYPE,
                S2CChaosCrystalCountdown.STREAM_CODEC,
                S2CChaosCrystalCountdown::handle
        );

        registrar.playToClient(
                S2CDimensionAnchorRing.TYPE,
                S2CDimensionAnchorRing.STREAM_CODEC,
                S2CDimensionAnchorRing::handle
        );

        registrar.playToClient(
                S2CModuleRule.TYPE,
                S2CModuleRule.STREAM_CODEC,
                S2CModuleRule::handle
        );

        registrar.playToClient(
                S2CModuleRulePrompt.TYPE,
                S2CModuleRulePrompt.STREAM_CODEC,
                S2CModuleRulePrompt::handle
        );

    }

    public static void sendToServer(CustomPacketPayload payload) {
        PacketDistributor.sendToServer(payload);
    }

    public static void sendToPlayer(ServerPlayer player, CustomPacketPayload payload) {
        PacketDistributor.sendToPlayer(player, payload);
    }
}
