package com.likeazusa2.dgmodules.client;

import codechicken.lib.gui.modular.elements.GuiButton;
import codechicken.lib.gui.modular.elements.GuiRectangle;
import codechicken.lib.gui.modular.elements.GuiText;
import codechicken.lib.gui.modular.lib.Constraints;
import codechicken.lib.gui.modular.lib.geometry.Align;
import codechicken.lib.gui.modular.lib.geometry.Constraint;
import codechicken.lib.gui.modular.lib.geometry.GeoParam;
import com.brandon3055.brandonscore.BCConfig;
import com.brandon3055.draconicevolution.api.capability.ModuleHost;
import com.brandon3055.draconicevolution.client.gui.modular.itemconfig.ConfigurableItemGui;
import com.brandon3055.draconicevolution.client.gui.modular.itemconfig.PropertyData;
import com.brandon3055.draconicevolution.client.gui.modular.itemconfig.PropertyElement;
import com.brandon3055.draconicevolution.inventory.ConfigurableItemMenu;
import com.likeazusa2.dgmodules.modules.ExecutionModuleEntity;
import com.likeazusa2.dgmodules.modules.ExecutionModuleType;
import com.likeazusa2.dgmodules.modules.ExecutionTargetRules;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

import java.util.function.Supplier;

/** The property row shares DE's discovery, theme, availability and advanced-UI drag label. */
public final class ExecutionTargetConfig {
    private ExecutionTargetConfig() {}

    public static GuiText buildRow(PropertyElement row, PropertyData data, int index,
                                   Supplier<Boolean> suppressTooltip, Supplier<Integer> opacity) {
        Constraints.bind(new GuiRectangle(row).fill(() -> (index % 2 == 0
                ? (BCConfig.darkMode ? 0x101010 : 0x252525)
                : (BCConfig.darkMode ? 0x202020 : 0x404040)) | opacity.get()), row);
        GuiText label = new GuiText(row, data.displayName.copy().withStyle(ChatFormatting.GOLD))
                .setAlignment(Align.LEFT).setShadow(false);
        label.setEnableToolTip(() -> !suppressTooltip.get());
        label.setTooltip(Component.translatable("gui.dgmodules.execution_targets.open_hint"));
        label.constrain(GeoParam.LEFT, Constraint.relative(row.get(GeoParam.LEFT), 5));
        label.constrain(GeoParam.RIGHT, Constraint.relative(row.get(GeoParam.RIGHT), -23));
        label.constrain(GeoParam.TOP, Constraint.relative(row.get(GeoParam.TOP), 6));
        label.setHeight(10);
        GuiButton gear = ConfigurableItemGui.TOOLKIT.createThemedIconButton(row, 16, "gear");
        gear.setTooltip(Component.translatable("gui.dgmodules.execution_targets.open_hint"));
        gear.setDisabled(() -> !data.isPropertyAvailable());
        gear.constrain(GeoParam.RIGHT, Constraint.relative(row.get(GeoParam.RIGHT), -3));
        gear.constrain(GeoParam.TOP, Constraint.relative(row.get(GeoParam.TOP), 3));
        gear.onPress(() -> open(row, data));
        return label;
    }

    private static void open(PropertyElement row, PropertyData data) {
        if (row.mc().player == null || !(row.mc().player.containerMenu instanceof ConfigurableItemMenu menu)) return;
        ExecutionTargetRules rules;
        try (ModuleHost host = menu.findHost(data.providerID, row.mc().player.registryAccess())) {
            if (host == null) return;
            rules = host.getEntitiesByType(ExecutionModuleType.INSTANCE)
                    .filter(ExecutionModuleEntity.class::isInstance).map(ExecutionModuleEntity.class::cast)
                    .findFirst().map(ExecutionModuleEntity::getTargetRules).orElse(null);
        }
        if (rules != null) new ExecutionTargetDialog(row.getModularGui().getRoot(), menu, data.providerID, rules);
    }
}
