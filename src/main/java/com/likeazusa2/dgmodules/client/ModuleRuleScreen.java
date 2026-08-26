package com.likeazusa2.dgmodules.client;

import com.brandon3055.draconicevolution.api.modules.Module;
import com.likeazusa2.dgmodules.ModContent;
import com.likeazusa2.dgmodules.modulerule.ModuleRule;
import com.likeazusa2.dgmodules.modulerule.ModuleTier;
import com.likeazusa2.dgmodules.modulerule.ModuleTierRegistry;
import com.likeazusa2.dgmodules.network.C2SModuleRule;
import com.likeazusa2.dgmodules.network.NetworkHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public class ModuleRuleScreen extends Screen {

    private final Screen parent;
    private final boolean submitToServer;
    private final List<ModuleInfo> modules = new ArrayList<>();
    private final Set<ResourceLocation> selected = new LinkedHashSet<>();
    private boolean customMode = false;
    private boolean submitted = false;
    private ModuleList list;

    public ModuleRuleScreen(Screen parent, boolean submitToServer) {
        super(Component.translatable(submitToServer
                ? "screen.dgmodules.module_rule.prompt"
                : "screen.dgmodules.module_rule"));
        this.parent = parent;
        this.submitToServer = submitToServer;
        for (var holder : ModContent.DG_MODULES.getEntries()) {
            Module<?> module = holder.get();
            ResourceLocation id = holder.getId();
            modules.add(new ModuleInfo(id, ModuleTierRegistry.introducedAt(id), module.getItem()));
        }
    }

    private record ModuleInfo(ResourceLocation id, ModuleTier tier, Item item) {
    }

    @Override
    protected void init() {
        int centerX = this.width / 2 - 100;

        addRenderableWidget(Button.builder(
                        Component.translatable("module.dgmodules.tier.lightweight"),
                        b -> applyTier(ModuleTier.LIGHTWEIGHT))
                .bounds(centerX, 28, 200, 20).build());
        addRenderableWidget(Button.builder(
                        Component.translatable("module.dgmodules.tier.balanced"),
                        b -> applyTier(ModuleTier.BALANCED))
                .bounds(centerX, 50, 200, 20).build());
        addRenderableWidget(Button.builder(
                        Component.translatable("module.dgmodules.tier.original"),
                        b -> applyTier(ModuleTier.ORIGINAL))
                .bounds(centerX, 72, 200, 20).build());
        addRenderableWidget(Button.builder(
                        Component.translatable("screen.dgmodules.module_rule.custom"),
                        b -> toggleCustom())
                .bounds(centerX, 98, 200, 20).build());

        if (customMode) {
            int listTop = 124;
            int listBottom = this.height - 32;
            this.list = new ModuleList(this.minecraft, this.width, listBottom - listTop, listTop, 20);
            addRenderableWidget(this.list);

            int doneY = this.height - 26;
            addRenderableWidget(Button.builder(Component.translatable("gui.done"), b -> applyCustom())
                    .bounds(this.width / 2 - 104, doneY, 100, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), b -> onClose())
                    .bounds(this.width / 2 + 4, doneY, 100, 20).build());
        }
    }

    private void toggleCustom() {
        customMode = !customMode;
        if (customMode && selected.isEmpty()) {
            for (ModuleInfo info : modules) {
                selected.add(info.id());
            }
        }
        rebuildWidgets();
    }

    private void toggle(ResourceLocation id) {
        if (!selected.add(id)) {
            selected.remove(id);
        }
    }

    private void applyTier(ModuleTier tier) {
        submit(new ModuleRule(ModuleRule.RuleMode.TIER, tier, Set.of()));
        onClose();
    }

    private void applyCustom() {
        submit(new ModuleRule(ModuleRule.RuleMode.CUSTOM, ModuleTier.ORIGINAL, Set.copyOf(selected)));
        onClose();
    }

    private void submit(ModuleRule rule) {
        submitted = true;
        if (submitToServer) {
            NetworkHandler.sendToServer(new C2SModuleRule(rule));
        }
    }

    @Override
    public void onClose() {
        if (submitToServer && !submitted) {
            submit(ModuleRule.ORIGINAL_DEFAULT);
        }
        if (this.minecraft != null) {
            this.minecraft.setScreen(parent);
        }
    }

    @Override
    public void render(GuiGraphics guiGraphics, int mouseX, int mouseY, float partialTick) {
        super.render(guiGraphics, mouseX, mouseY, partialTick);
        guiGraphics.drawCenteredString(this.font, this.title, this.width / 2, 12, 0xFFFFFF);
    }

    private class ModuleList extends ObjectSelectionList<ModuleList.ModuleEntry> {

        ModuleList(Minecraft mc, int width, int height, int top, int itemHeight) {
            super(mc, width, height, top, itemHeight);
            for (ModuleInfo info : modules) {
                addEntry(new ModuleEntry(info));
            }
        }

        @Override
        public int getRowWidth() {
            return this.width - 20;
        }

        class ModuleEntry extends ObjectSelectionList.Entry<ModuleEntry> {
            private final ModuleInfo info;

            ModuleEntry(ModuleInfo info) {
                this.info = info;
            }

            @Override
            public Component getNarration() {
                return info.item().getName(new ItemStack(info.item()));
            }

            @Override
            public boolean mouseClicked(double mouseX, double mouseY, int button) {
                toggle(info.id());
                return true;
            }

            @Override
            public void render(GuiGraphics guiGraphics, int index, int top, int left, int width, int height,
                               int mouseX, int mouseY, boolean hovering, float partialTick) {
                boolean on = selected.contains(info.id());
                Component label = Component.literal(on ? "[X] " : "[ ] ")
                        .append(info.item().getName(new ItemStack(info.item())))
                        .append(Component.literal(" ("))
                        .append(Component.translatable(info.tier().getDisplayNameKey()))
                        .append(Component.literal(")"));
                guiGraphics.drawString(ModuleRuleScreen.this.font, label, left + 4, top + 2,
                        on ? 0xFFFFFF : 0xAAAAAA);
            }
        }
    }
}
