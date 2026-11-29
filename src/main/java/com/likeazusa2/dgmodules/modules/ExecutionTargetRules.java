package com.likeazusa2.dgmodules.modules;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.handler.codec.DecoderException;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Immutable, module-owned active-slash filter. Individual type rules override categories. */
public record ExecutionTargetRules(int categories, Map<ResourceLocation, Boolean> overrides) {
    public static final int ALL_CATEGORIES = 7;
    public static final int MAX_OVERRIDES = 4096;
    public static final ExecutionTargetRules DEFAULT = new ExecutionTargetRules(ALL_CATEGORIES, Map.of());
    public static final ExecutionTargetRules NONE = new ExecutionTargetRules(0, Map.of());
    // NeutralMob models persistent anger; these vanilla neutral mobs need explicit classification.
    private static final Set<EntityType<?>> OTHER_NEUTRAL = Set.of(EntityType.PIGLIN, EntityType.SPIDER,
            EntityType.CAVE_SPIDER, EntityType.FOX, EntityType.GOAT, EntityType.LLAMA, EntityType.TRADER_LLAMA);
    private static final Codec<Map<ResourceLocation, Boolean>> OVERRIDES_CODEC =
            Codec.unboundedMap(ResourceLocation.CODEC, Codec.BOOL).validate(map -> map.size() <= MAX_OVERRIDES
                    ? DataResult.success(map) : DataResult.error(() -> "Too many execution target overrides"));

    public static final Codec<ExecutionTargetRules> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.intRange(0, ALL_CATEGORIES).optionalFieldOf("categories", ALL_CATEGORIES).forGetter(ExecutionTargetRules::categories),
            OVERRIDES_CODEC.optionalFieldOf("overrides", Map.of()).forGetter(ExecutionTargetRules::overrides)
    ).apply(instance, ExecutionTargetRules::new));

    public static final StreamCodec<RegistryFriendlyByteBuf, ExecutionTargetRules> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public ExecutionTargetRules decode(RegistryFriendlyByteBuf buf) {
            int categories = buf.readUnsignedByte();
            int size = buf.readVarInt();
            if (categories > ALL_CATEGORIES || size < 0 || size > MAX_OVERRIDES) {
                throw new DecoderException("Invalid execution target rules");
            }
            Map<ResourceLocation, Boolean> overrides = new HashMap<>();
            for (int i = 0; i < size; i++) overrides.put(buf.readResourceLocation(), buf.readBoolean());
            return new ExecutionTargetRules(categories, overrides);
        }

        @Override
        public void encode(RegistryFriendlyByteBuf buf, ExecutionTargetRules rules) {
            buf.writeByte(rules.categories);
            buf.writeVarInt(rules.overrides.size());
            rules.overrides.forEach((id, allowed) -> { buf.writeResourceLocation(id); buf.writeBoolean(allowed); });
        }
    };

    public ExecutionTargetRules {
        if (categories < 0 || categories > ALL_CATEGORIES || overrides.size() > MAX_OVERRIDES) {
            throw new IllegalArgumentException("Invalid execution target rules");
        }
        overrides = Map.copyOf(overrides);
    }

    public boolean allows(LivingEntity target) {
        Boolean override = overrides.get(BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()));
        return override != null ? override : enabled(classify(target));
    }

    public boolean enabled(Category category) {
        return (categories & category.mask) != 0;
    }

    public Selection selection(ResourceLocation id) {
        Boolean allowed = overrides.get(id);
        return allowed == null ? Selection.DEFAULT : allowed ? Selection.ALLOW : Selection.DENY;
    }

    public ExecutionTargetRules toggle(Category category) {
        return new ExecutionTargetRules(categories ^ category.mask, overrides);
    }

    public ExecutionTargetRules withOverride(ResourceLocation id, Selection selection) {
        Map<ResourceLocation, Boolean> next = new HashMap<>(overrides);
        if (selection == Selection.DEFAULT) next.remove(id);
        else next.put(id, selection == Selection.ALLOW);
        return new ExecutionTargetRules(categories, next);
    }

    public static Category classify(LivingEntity target) {
        if (target instanceof Player || target instanceof NeutralMob || OTHER_NEUTRAL.contains(target.getType())) {
            return Category.NEUTRAL;
        }
        return target instanceof Enemy || target.getType().getCategory() == MobCategory.MONSTER
                ? Category.HOSTILE : Category.FRIENDLY;
    }

    public enum Category {
        NEUTRAL(1, "neutral"), HOSTILE(2, "hostile"), FRIENDLY(4, "friendly");
        public final int mask;
        public final String key;
        Category(int mask, String key) { this.mask = mask; this.key = key; }
    }

    public enum Selection {
        DEFAULT("default"), ALLOW("allow"), DENY("deny");
        public final String key;
        Selection(String key) { this.key = key; }
        public Selection next() { return values()[(ordinal() + 1) % values().length]; }
    }
}
