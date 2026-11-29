package com.likeazusa2.dgmodules.modules;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/** Immutable, module-owned active-slash state; elapsed wall time never restores uses. */
public record ExecutionSlashState(int uses, int recoveryTicks, int cooldownTicks, long lastTick) {
    public static final long ENERGY_COST = 1_000_000_000L;
    public static final int MAX_USES = 3;
    public static final int CHARGE_TICKS = 20;
    public static final int RECOVERY_TICKS = 200;
    public static final int COOLDOWN_TICKS = 30;
    public static final ExecutionSlashState EMPTY = new ExecutionSlashState(0, 0, 0, Long.MIN_VALUE);

    public static final Codec<ExecutionSlashState> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.intRange(0, MAX_USES).fieldOf("uses").forGetter(ExecutionSlashState::uses),
            Codec.intRange(0, RECOVERY_TICKS - 1).fieldOf("recovery_ticks").forGetter(ExecutionSlashState::recoveryTicks),
            Codec.intRange(0, COOLDOWN_TICKS).fieldOf("cooldown_ticks").forGetter(ExecutionSlashState::cooldownTicks),
            Codec.LONG.optionalFieldOf("last_tick", Long.MIN_VALUE).forGetter(ExecutionSlashState::lastTick)
    ).apply(instance, ExecutionSlashState::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, ExecutionSlashState> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, ExecutionSlashState::uses,
            ByteBufCodecs.VAR_INT, ExecutionSlashState::recoveryTicks,
            ByteBufCodecs.VAR_INT, ExecutionSlashState::cooldownTicks,
            ByteBufCodecs.VAR_LONG, ExecutionSlashState::lastTick,
            ExecutionSlashState::new);

    public ExecutionSlashState {
        uses = Math.clamp(uses, 0, MAX_USES);
        recoveryTicks = uses == MAX_USES ? 0 : Math.clamp(recoveryTicks, 0, RECOVERY_TICKS - 1);
        cooldownTicks = Math.clamp(cooldownTicks, 0, COOLDOWN_TICKS);
    }

    public boolean canStart(long energy) {
        return uses > 0 && cooldownTicks == 0 && energy >= ENERGY_COST;
    }

    public boolean canRelease(long chargeTicks, long energy) {
        return chargeTicks >= CHARGE_TICKS && canStart(energy);
    }

    public ExecutionSlashState tick(long gameTick) {
        if (gameTick == lastTick || (uses == MAX_USES && cooldownTicks == 0)) return this;
        int nextUses = uses;
        int nextRecovery = recoveryTicks;
        if (nextUses < MAX_USES && ++nextRecovery == RECOVERY_TICKS) {
            nextUses++;
            nextRecovery = 0;
        }
        // Advance by one carried tick, never by time spent offline, dropped or in a container.
        return new ExecutionSlashState(nextUses, nextRecovery, Math.max(0, cooldownTicks - 1), gameTick);
    }

    public ExecutionSlashState released(long gameTick) {
        if (uses == 0 || cooldownTicks != 0) throw new IllegalStateException("Slash is not ready");
        // Stamping the release tick prevents inventory tick ordering shortening the 30-tick CD.
        return new ExecutionSlashState(uses - 1, recoveryTicks, COOLDOWN_TICKS, gameTick);
    }
}
