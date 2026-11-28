package com.likeazusa2.dgmodules.modulerule;

import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;

/**
 * Maps each DGmodules module registry id to the tier at which it is introduced.
 * Tiers are cumulative: LIGHTWEIGHT < BALANCED < ORIGINAL, and a higher tier
 * unlocks every module introduced at or below it.
 */
public final class ModuleTierRegistry {

    private static final Map<ResourceLocation, ModuleTier> INTRODUCED_AT = new HashMap<>();

    static {
        register(ModuleTier.LIGHTWEIGHT,
                "flight_tuner",
                "satiety",
                "shield_control_booster",
                "wyvern_energy_saver",
                "draconic_energy_saver",
                "chaotic_energy_saver",
                "wyvern_blast_space",
                "draconic_blast_space",
                "chaotic_blast_space");

        register(ModuleTier.BALANCED,
                "negative_effect_immunity",
                "host_integrity",
                "frame_breaker",
                "wyvern_hp_damage",
                "draconic_hp_damage",
                "chaotic_hp_damage");

        register(ModuleTier.ORIGINAL,
                "chaos_laser",
                "cataclysm_arrow",
                "grievous_wounds",
                "dragon_guard",
                "phase_shield",
                "dimension_anchor",
                "compressed_chaotic_energy",
                "compressed_chaotic_shield_recovery",
                "compressed_chaotic_large_shield_capacity",
                "compressed_chaotic_damage",
                "compressed_chaotic_speed",
                "execution");
    }

    private static void register(ModuleTier tier, String... ids) {
        for (String id : ids) {
            INTRODUCED_AT.put(ResourceLocation.fromNamespaceAndPath("dgmodules", id), tier);
        }
    }

    public static ModuleTier introducedAt(ResourceLocation id) {
        return INTRODUCED_AT.getOrDefault(id, ModuleTier.ORIGINAL);
    }

    public static boolean isAllowed(ResourceLocation id, ModuleTier tier) {
        return introducedAt(id).ordinal() <= tier.ordinal();
    }

    private ModuleTierRegistry() {
    }
}
