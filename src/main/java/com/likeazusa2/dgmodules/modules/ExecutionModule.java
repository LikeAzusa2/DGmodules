package com.likeazusa2.dgmodules.modules;

import com.brandon3055.draconicevolution.api.modules.data.NoData;
import com.brandon3055.draconicevolution.api.modules.lib.BaseModule;
import com.brandon3055.draconicevolution.api.modules.lib.ModuleContext;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;

import java.util.List;

/** Chaotic melee module that finishes targets below the configured health threshold. */
public class ExecutionModule extends BaseModule<NoData> {

    private final Item item;

    public ExecutionModule(Item item) {
        super(ExecutionModuleType.INSTANCE, ExecutionModuleType.PROPERTIES);
        this.item = item;
    }

    @Override
    public Item getItem() {
        return item;
    }

    @Override
    public int maxInstallable() {
        return 1;
    }

    @Override
    public void addInformation(List<Component> info, ModuleContext context) {
        super.addInformation(info, context);
        info.add(Component.translatable("module.dgmodules.execution.desc")
                .withStyle(ChatFormatting.GRAY));
        info.add(Component.translatable("module.dgmodules.execution.slash").withStyle(ChatFormatting.GRAY));
        info.add(Component.translatable("module.dgmodules.execution.uses").withStyle(ChatFormatting.GRAY));
        info.add(Component.translatable("module.dgmodules.execution.adjust").withStyle(ChatFormatting.GRAY));
        info.add(Component.translatable("module.dgmodules.execution.targets").withStyle(ChatFormatting.GRAY));
    }
}
