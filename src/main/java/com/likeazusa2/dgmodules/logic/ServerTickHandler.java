package com.likeazusa2.dgmodules.logic;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

public class ServerTickHandler {

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer sp)) return;

        ChaosLaserLogic.tick(sp);
        FlightTunerLogic.tick(sp);
        PhaseShieldLogic.tick(sp);
        DimensionAnchorLogic.tick(sp);
        ExecutionSlashLogic.tick(sp);

        // Staggered fallback scan. Event hooks request immediate scans; this
        // catches foreign handlers that bypass all normal inventory events.
        if ((sp.serverLevel().getGameTime() + Math.floorMod(sp.getUUID().hashCode(), 20)) % 20 == 0) {
            HostIntegrityMonitor.scanPlayer(sp);
        }
    }
}
