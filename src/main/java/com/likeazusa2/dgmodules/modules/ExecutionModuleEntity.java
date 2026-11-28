package com.likeazusa2.dgmodules.modules;

import com.brandon3055.draconicevolution.api.modules.Module;
import com.brandon3055.draconicevolution.api.modules.data.NoData;
import com.brandon3055.draconicevolution.api.modules.lib.ModuleEntity;
import com.brandon3055.draconicevolution.api.config.BooleanProperty;
import com.brandon3055.draconicevolution.api.config.ConfigProperty;
import com.brandon3055.draconicevolution.api.modules.lib.ModuleContext;
import com.brandon3055.draconicevolution.init.ItemData;
import com.likeazusa2.dgmodules.ModContent;
import com.brandon3055.draconicevolution.init.DEModules;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import java.util.List;
import java.util.Optional;

/** Stateless host marker; execution behavior will be added separately. */
public class ExecutionModuleEntity extends ModuleEntity<NoData> {

    private Optional<BooleanProperty> activeSlashEnabled = Optional.empty();

    public static final Codec<ExecutionModuleEntity> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            DEModules.codec().fieldOf("module").forGetter(entity -> (Module<?>) entity.getModule()),
            Codec.INT.fieldOf("gridx").forGetter(ModuleEntity::getGridX),
            Codec.INT.fieldOf("gridy").forGetter(ModuleEntity::getGridY),
            BooleanProperty.CODEC.optionalFieldOf("active_slash_enabled").forGetter(e -> e.activeSlashEnabled.map(BooleanProperty::copy))
    ).apply(instance, (module, x, y, enabled) -> {
        ExecutionModuleEntity entity = new ExecutionModuleEntity((Module<NoData>) module, x, y);
        entity.activeSlashEnabled = enabled;
        entity.attachListener();
        return entity;
    }));

    public static final StreamCodec<RegistryFriendlyByteBuf, ExecutionModuleEntity> STREAM_CODEC =
            StreamCodec.composite(
                    DEModules.streamCodec(), entity -> (Module<?>) entity.getModule(),
                    ByteBufCodecs.INT, ModuleEntity::getGridX,
                    ByteBufCodecs.INT, ModuleEntity::getGridY,
                    ByteBufCodecs.optional(BooleanProperty.STREAM_CODEC), e -> e.activeSlashEnabled.map(BooleanProperty::copy),
                    (module, x, y, enabled) -> {
                        ExecutionModuleEntity entity = new ExecutionModuleEntity((Module<NoData>) module, x, y);
                        entity.activeSlashEnabled = enabled;
                        entity.attachListener();
                        return entity;
                    }
            );

    public ExecutionModuleEntity(Module<NoData> module) {
        super(module);
    }

    public ExecutionModuleEntity(Module<NoData> module, int gridX, int gridY) {
        super(module, gridX, gridY);
    }

    @Override
    public ModuleEntity<?> copy() {
        ExecutionModuleEntity copy = new ExecutionModuleEntity((Module<NoData>) module, getGridX(), getGridY());
        copy.activeSlashEnabled = activeSlashEnabled.map(BooleanProperty::copy);
        copy.attachListener();
        return copy;
    }

    @Override
    public void getEntityProperties(List<ConfigProperty> properties) {
        properties.add(getOrCreateActiveSlashEnabled());
    }

    private BooleanProperty getOrCreateActiveSlashEnabled() {
        return activeSlashEnabled.orElseGet(() -> {
            BooleanProperty property = new BooleanProperty("active_slash_enabled",
                    Component.translatable("item_prop.dgmodules.active_slash"), true);
            property.setChangeListener(stack -> {
                stack.set(ModContent.EXECUTION_ENABLED.get(), property.copy());
                markDirty();
            });
            activeSlashEnabled = Optional.of(property);
            return property;
        });
    }

    private void attachListener() {
        activeSlashEnabled.ifPresent(property -> property.setChangeListener(stack -> {
            stack.set(ModContent.EXECUTION_ENABLED.get(), property.copy());
            markDirty();
        }));
    }

    public boolean isActiveSlashEnabled() {
        return getOrCreateActiveSlashEnabled().getValue();
    }

    @Override
    public void saveEntityToStack(ItemStack stack, ModuleContext context) {
        stack.set(ModContent.EXECUTION_ENABLED.get(), getOrCreateActiveSlashEnabled().copy());
    }

    @Override
    public void loadEntityFromStack(ItemStack stack, ModuleContext context) {
        BooleanProperty property = stack.get(ModContent.EXECUTION_ENABLED.get());
        activeSlashEnabled = property == null ? Optional.empty() : Optional.of(property.copy());
        attachListener();
    }
}
