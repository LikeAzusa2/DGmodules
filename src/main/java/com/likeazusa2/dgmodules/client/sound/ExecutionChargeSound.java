package com.likeazusa2.dgmodules.client.sound;

import com.brandon3055.draconicevolution.init.DEContent;
import com.likeazusa2.dgmodules.DGModules;
import com.likeazusa2.dgmodules.ModContent;
import com.likeazusa2.dgmodules.modules.ExecutionSlashState;
import com.likeazusa2.dgmodules.network.C2SExecutionCharge.Stage;
import com.likeazusa2.dgmodules.network.S2CExecutionAnimation;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Client-only looping charge hum for the active Execution slash.
 *
 * <p>One tickable instance per player, keyed by entity id and tagged with the current charge id.
 * The local player is started from the existing prediction path before the server acknowledges;
 * the later server echo is idempotent and can never resurrect a release that already happened.
 * Remote players are driven by the existing {@link S2CExecutionAnimation} START/RELEASE/CANCEL
 * messages, so no additional payload or per-tick packet is needed. The instance follows its owner
 * and keeps ticking while out of range, letting normal linear attenuation (16 blocks) fade it in
 * when the listener approaches.</p>
 */
@EventBusSubscriber(modid = DGModules.MODID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class ExecutionChargeSound {
    private static final float START_VOLUME = 0.18F;
    private static final float TARGET_VOLUME = 0.35F;
    private static final float START_PITCH = 0.8F;
    private static final float TARGET_PITCH = 1.2F;
    private static final int FADE_IN_TICKS = 2;
    private static final int RELEASE_FADE_TICKS = 2;
    private static final int CANCEL_FADE_TICKS = 3;

    /** player entity id -> the single audible hum owned by that player. */
    private static final Map<Integer, ChargeLoop> ACTIVE = new HashMap<>();

    private static ClientLevel world;
    /** Latest locally predicted charge id; kept after release so a late echo cannot restart it. */
    private static int localChargeId;
    private static boolean localCharging;

    private ExecutionChargeSound() {}

    /** Local prediction: called from the renderer before the server acknowledges the START. */
    public static void predictStart(int chargeId) {
        if (chargeId <= 0) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;
        syncWorld();
        if (localCharging && localChargeId == chargeId) return;
        // Charge ids only grow; never let a stale prediction restart a released id.
        if (chargeId <= localChargeId) return;
        localChargeId = chargeId;
        localCharging = true;
        startFor(player, chargeId, mc.level.getGameTime());
    }

    /** Local prediction: release or cancellation already decided on the client. */
    public static void predictStop(int chargeId) {
        predictStop(chargeId, RELEASE_FADE_TICKS);
    }

    public static void predictCancel(int chargeId) {
        predictStop(chargeId, CANCEL_FADE_TICKS);
    }

    private static void predictStop(int chargeId, int fadeTicks) {
        if (chargeId <= 0) return;
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null) return;
        if (!localCharging || localChargeId != chargeId) return;
        localCharging = false;
        stopFor(player.getId(), chargeId, fadeTicks);
    }

    /** Server echo for both the local player and tracked remote players. */
    public static void onAnimation(S2CExecutionAnimation message) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        syncWorld();

        int playerId = message.playerId();
        int chargeId = message.chargeId();
        boolean local = playerId == mc.player.getId();
        if (local) {
            switch (message.stage()) {
                case START -> {
                    // The local prediction already owns this id: no duplicate instance.
                    if (localCharging && localChargeId == chargeId) return;
                    // A late START echo for an already released/cancelled id must not resurrect
                    // the loop, and an older id must never replace a newer local charge.
                    if (chargeId <= localChargeId) return;
                    localChargeId = chargeId;
                    localCharging = true;
                    startFor(mc.player, chargeId, message.startTick());
                }
                case RELEASE -> {
                    if (!localCharging || localChargeId != chargeId) return;
                    localCharging = false;
                    stopFor(playerId, chargeId, RELEASE_FADE_TICKS);
                }
                case CANCEL -> {
                    // Server-authoritative cancellation, e.g. slot switch, death or rejection.
                    if (localChargeId != chargeId) return;
                    localCharging = false;
                    stopFor(playerId, chargeId, CANCEL_FADE_TICKS);
                }
            }
            return;
        }

        switch (message.stage()) {
            case START -> {
                if (mc.level.getEntity(playerId) instanceof Player owner) startFor(owner, chargeId, message.startTick());
            }
            case RELEASE -> stopFor(playerId, chargeId, RELEASE_FADE_TICKS);
            case CANCEL -> stopFor(playerId, chargeId, CANCEL_FADE_TICKS);
        }
    }

    /**
     * Unconditional stop, also used when the renderer tears its animation world down. The renderer
     * may already have dropped its own world reference, so this cleanup must not depend on it.
     */
    public static void clearWorld() {
        clearAll();
        resetLocal();
        world = null;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            clearWorld();
            return;
        }
        if (world != mc.level) syncWorld();
        // Menus and pause cancel the local charge; make sure the predicted hum cannot stick. Remote
        // loops stay tied to their own server state, so a screen in multiplayer cannot clear them.
        if (mc.screen != null || mc.isPaused()) {
            stopLocalNow();
        }
        // Drop instances the sound engine no longer owns. SoundEngine.stopAll() (resource reload,
        // audio device change) clears its channels without flagging the instances, so the local
        // flags alone would keep a dead loop in ACTIVE. Iterate a snapshot because stopNow()
        // removes from ACTIVE while we walk it.
        for (ChargeLoop loop : List.copyOf(ACTIVE.values())) {
            if (!isEngineActive(loop)) loop.stopNow();
        }
    }

    private static void syncWorld() {
        ClientLevel current = Minecraft.getInstance().level;
        if (world == current) return;
        clearAll();
        resetLocal();
        world = current;
    }

    private static void resetLocal() {
        localChargeId = 0;
        localCharging = false;
    }

    /** Fades the local predicted loop without touching remote players' states. */
    private static void stopLocalNow() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        localCharging = false;
        ChargeLoop loop = ACTIVE.get(mc.player.getId());
        if (loop != null) loop.fadeOut(CANCEL_FADE_TICKS);
    }

    /**
     * True only while both our own flags and the sound engine still own this instance. After a
     * resource reload or device change the engine forgets the instance without stopping it, so the
     * engine check is what distinguishes a live loop from a stale entry.
     */
    private static boolean isEngineActive(ChargeLoop loop) {
        if (loop.isFinished() || loop.isStopped()) return false;
        return Minecraft.getInstance().getSoundManager().isActive(loop);
    }

    private static void startFor(Player owner, int chargeId, long startTick) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || owner.level() != mc.level) return;
        ChargeLoop existing = ACTIVE.get(owner.getId());
        if (existing != null) {
            // Idempotent echo only while the engine still plays this exact charge.
            if (existing.chargeId == chargeId && isEngineActive(existing)) return;
            // Stale (engine dropped it) or a different charge: tear it down before playing again.
            existing.stopNow();
        }
        ChargeLoop loop = new ChargeLoop(owner, chargeId, startTick);
        ACTIVE.put(owner.getId(), loop);
        mc.getSoundManager().play(loop);
    }

    private static void stopFor(int playerId, int chargeId, int fadeTicks) {
        ChargeLoop loop = ACTIVE.get(playerId);
        // A late stop for an old id never touches the newer charge.
        if (loop == null || loop.chargeId != chargeId) return;
        loop.fadeOut(fadeTicks);
    }

    private static void clearAll() {
        if (ACTIVE.isEmpty()) return;
        for (ChargeLoop loop : List.copyOf(ACTIVE.values())) loop.stopNow();
        ACTIVE.clear();
    }

    private static final class ChargeLoop extends AbstractTickableSoundInstance {
        private final int playerId;
        private final int chargeId;
        private final long startTick;
        private int fadeInTicks;
        private int fadeOutTicks = -1;
        private int fadeOutTotal = 1;
        private float fadeOutVolume;
        private boolean finished;

        private ChargeLoop(Player owner, int chargeId, long startTick) {
            super(ModContent.EXECUTION_CHARGE_LOOP.get(), SoundSource.PLAYERS, SoundInstance.createUnseededRandom());
            this.playerId = owner.getId();
            this.chargeId = chargeId;
            this.startTick = startTick;
            this.looping = true;
            this.delay = 0;
            this.pitch = START_PITCH + (TARGET_PITCH - START_PITCH) * progress(owner);
            this.volume = 0.0F;
            this.x = owner.getX();
            this.y = owner.getY();
            this.z = owner.getZ();
        }

        /** The initial volume is 0 for the fade-in, so the engine must accept a silent start. */
        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            if (finished) return;
            Minecraft mc = Minecraft.getInstance();
            if (mc.level == null || mc.player == null) {
                stopNow();
                return;
            }
            Entity entity = mc.level.getEntity(playerId);
            if (!(entity instanceof Player owner)) {
                stopNow();
                return;
            }
            if (!valid(owner)) fadeOut(CANCEL_FADE_TICKS);
            this.x = owner.getX();
            this.y = owner.getY();
            this.z = owner.getZ();

            if (fadeOutTicks >= 0) {
                fadeOutTicks--;
                this.volume = fadeOutVolume * Math.max(0, fadeOutTicks) / fadeOutTotal;
                if (fadeOutTicks <= 0) stopNow();
                return;
            }
            if (fadeInTicks < FADE_IN_TICKS) fadeInTicks++;
            float progress = progress(owner);
            this.pitch = START_PITCH + (TARGET_PITCH - START_PITCH) * progress;
            this.volume = (START_VOLUME + (TARGET_VOLUME - START_VOLUME) * progress)
                    * (fadeInTicks / (float) FADE_IN_TICKS);
        }

        private float progress(Player owner) {
            return Math.clamp((owner.level().getGameTime() - startTick) / (float) ExecutionSlashState.CHARGE_TICKS, 0F, 1F);
        }

        private boolean valid(Player owner) {
            Minecraft mc = Minecraft.getInstance();
            return !owner.isRemoved() && owner.isAlive() && !owner.isSpectator()
                    && owner.level() == mc.level
                    && owner.getMainHandItem().is(DEContent.SWORD_CHAOTIC.get());
        }

        private void fadeOut(int ticks) {
            if (finished || fadeOutTicks >= 0) return;
            fadeOutTotal = Math.max(1, ticks);
            fadeOutTicks = fadeOutTotal;
            fadeOutVolume = this.volume;
        }

        private boolean isFinished() {
            return finished;
        }

        /** Hard stop used for replacement, invalidation and world cleanup. */
        private void stopNow() {
            if (finished) return;
            finished = true;
            this.stop();
            ACTIVE.remove(playerId, this);
        }
    }
}
