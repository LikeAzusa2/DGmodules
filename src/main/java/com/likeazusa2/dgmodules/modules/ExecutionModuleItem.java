package com.likeazusa2.dgmodules.modules;

import com.brandon3055.draconicevolution.api.modules.Module;
import com.brandon3055.draconicevolution.api.modules.data.NoData;
import com.brandon3055.draconicevolution.api.modules.items.ModuleItem;
import net.minecraft.world.item.Item;

import java.util.function.Supplier;

public class ExecutionModuleItem extends ModuleItem<NoData> {

    public ExecutionModuleItem(Item.Properties properties, Supplier<Module<?>> moduleSupplier) {
        super(properties, moduleSupplier);
    }
}
