package com.likeazusa2.dgmodules.modules;

import com.brandon3055.draconicevolution.api.modules.Module;
import com.brandon3055.draconicevolution.api.modules.data.NoData;
import com.brandon3055.draconicevolution.api.modules.lib.ModuleEntity;
import com.brandon3055.draconicevolution.init.DEModules;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/** Stateless module entity; the debuff itself belongs to its target. */
public class GrievousWoundsModuleEntity extends ModuleEntity<NoData> {

    public static final Codec<GrievousWoundsModuleEntity> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            DEModules.codec().fieldOf("module").forGetter(entity -> (Module<?>) entity.getModule()),
            Codec.INT.fieldOf("gridx").forGetter(ModuleEntity::getGridX),
            Codec.INT.fieldOf("gridy").forGetter(ModuleEntity::getGridY)
    ).apply(instance, (module, x, y) -> new GrievousWoundsModuleEntity((Module<NoData>) module, x, y)));

    public static final StreamCodec<RegistryFriendlyByteBuf, GrievousWoundsModuleEntity> STREAM_CODEC =
            StreamCodec.composite(
                    DEModules.streamCodec(), entity -> (Module<?>) entity.getModule(),
                    ByteBufCodecs.INT, ModuleEntity::getGridX,
                    ByteBufCodecs.INT, ModuleEntity::getGridY,
                    (module, x, y) -> new GrievousWoundsModuleEntity((Module<NoData>) module, x, y)
            );

    public GrievousWoundsModuleEntity(Module<NoData> module) {
        super(module);
    }

    public GrievousWoundsModuleEntity(Module<NoData> module, int gridX, int gridY) {
        super(module, gridX, gridY);
    }

    @Override
    public ModuleEntity<?> copy() {
        return new GrievousWoundsModuleEntity((Module<NoData>) this.module, getGridX(), getGridY());
    }
}
