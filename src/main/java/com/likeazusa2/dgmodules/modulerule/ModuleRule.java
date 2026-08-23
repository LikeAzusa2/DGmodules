package com.likeazusa2.dgmodules.modulerule;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * A world-scoped module gating rule. In TIER mode the rule unlocks a cumulative
 * tier; in CUSTOM mode only the explicitly allowed module ids are usable.
 */
public record ModuleRule(RuleMode mode, ModuleTier tier, Set<ResourceLocation> allowedModules) {

    public enum RuleMode {
        TIER,
        CUSTOM
    }

    public static final ModuleRule ORIGINAL_DEFAULT =
            new ModuleRule(RuleMode.TIER, ModuleTier.ORIGINAL, Set.of());

    public boolean isAllowed(ResourceLocation id) {
        return switch (mode) {
            case TIER -> ModuleTierRegistry.isAllowed(id, tier);
            case CUSTOM -> allowedModules.contains(id);
        };
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("mode", mode.name());
        tag.putString("tier", tier.getId());
        if (mode == RuleMode.CUSTOM) {
            ListTag list = new ListTag();
            for (ResourceLocation id : allowedModules) {
                list.add(StringTag.valueOf(id.toString()));
            }
            tag.put("allowed", list);
        }
        return tag;
    }

    public static ModuleRule load(CompoundTag tag) {
        RuleMode mode;
        try {
            mode = RuleMode.valueOf(tag.getString("mode"));
        } catch (IllegalArgumentException e) {
            mode = RuleMode.TIER;
        }
        ModuleTier tier = ModuleTier.byId(tag.getString("tier"));
        Set<ResourceLocation> allowed = new LinkedHashSet<>();
        if (mode == RuleMode.CUSTOM && tag.contains("allowed", Tag.TAG_LIST)) {
            ListTag list = tag.getList("allowed", Tag.TAG_STRING);
            for (int i = 0; i < list.size(); i++) {
                ResourceLocation id = ResourceLocation.tryParse(list.getString(i));
                if (id != null) {
                    allowed.add(id);
                }
            }
        }
        return new ModuleRule(mode, tier, Set.copyOf(allowed));
    }

    public static final StreamCodec<RegistryFriendlyByteBuf, ModuleRule> STREAM_CODEC =
            StreamCodec.of(
                    (buf, rule) -> {
                        buf.writeByte(rule.mode().ordinal());
                        buf.writeByte(rule.tier().ordinal());
                        buf.writeVarInt(rule.allowedModules().size());
                        for (ResourceLocation id : rule.allowedModules()) {
                            buf.writeResourceLocation(id);
                        }
                    },
                    buf -> {
                        RuleMode mode = RuleMode.values()[buf.readByte()];
                        ModuleTier tier = ModuleTier.values()[buf.readByte()];
                        int count = buf.readVarInt();
                        LinkedHashSet<ResourceLocation> allowed = new LinkedHashSet<>();
                        for (int i = 0; i < count; i++) {
                            allowed.add(buf.readResourceLocation());
                        }
                        return new ModuleRule(mode, tier, Set.copyOf(allowed));
                    }
            );
}
