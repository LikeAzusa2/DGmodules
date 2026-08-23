package com.likeazusa2.dgmodules.client;

import com.likeazusa2.dgmodules.modulerule.ModulePolicy;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

public final class ModuleRuleClientEvents {

    @SubscribeEvent
    public static void onItemTooltip(ItemTooltipEvent event) {
        var item = event.getItemStack().getItem();
        if (!ModulePolicy.isDgModuleItem(item)) {
            return;
        }
        if (!ModulePolicy.isAllowed(item)) {
            event.getToolTip().add(Component.translatable("module.dgmodules.disabled")
                    .withStyle(ChatFormatting.RED));
        }
    }

    private ModuleRuleClientEvents() {
    }
}
