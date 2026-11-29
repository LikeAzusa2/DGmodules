package com.likeazusa2.dgmodules.client;

import codechicken.lib.gui.modular.elements.*;
import codechicken.lib.gui.modular.lib.Constraints;
import codechicken.lib.gui.modular.lib.TextState;
import codechicken.lib.gui.modular.lib.geometry.*;
import com.brandon3055.draconicevolution.api.capability.ModuleHost;
import com.brandon3055.draconicevolution.client.gui.modular.itemconfig.ConfigurableItemGui;
import com.brandon3055.draconicevolution.inventory.ConfigurableItemMenu;
import com.google.gson.JsonParser;
import com.likeazusa2.dgmodules.modules.ExecutionModuleEntity;
import com.likeazusa2.dgmodules.modules.ExecutionModuleType;
import com.likeazusa2.dgmodules.modules.ExecutionTargetRules;
import com.likeazusa2.dgmodules.modules.ExecutionTargetRules.Category;
import com.likeazusa2.dgmodules.modules.ExecutionTargetRules.Selection;
import com.likeazusa2.dgmodules.network.C2SExecutionTargets;
import com.likeazusa2.dgmodules.network.NetworkHandler;
import com.mojang.logging.LogUtils;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Supplier;

/** A modal child of the host GUI: editing a draft never closes or replaces the server menu. */
public final class ExecutionTargetDialog extends GuiDialog {
    private static final String PREFIX = "gui.dgmodules.execution_targets.";
    private final ConfigurableItemMenu menu;
    private final UUID providerId;
    private ExecutionTargetRules draft;
    private final List<TargetEntry> entries;
    private final GuiList<TargetEntry> list;
    private String query = "";
    private boolean customOnly;
    private boolean available = true;
    private int visibleCount;

    public ExecutionTargetDialog(GuiElement<?> parent, ConfigurableItemMenu menu, UUID providerId, ExecutionTargetRules rules) {
        super(parent);
        this.menu = menu;
        this.providerId = providerId;
        this.draft = rules;
        setOpaque(true);
        setSize(Math.min(440, parent.scaledScreenWidth() - 16), Math.min(350, parent.scaledScreenHeight() - 16));
        constrain(GeoParam.LEFT, Constraint.midPoint(getModularGui().get(GeoParam.LEFT), getModularGui().get(GeoParam.RIGHT), () -> -xSize() / 2));
        constrain(GeoParam.TOP, Constraint.midPoint(getModularGui().get(GeoParam.TOP), getModularGui().get(GeoParam.BOTTOM), () -> -ySize() / 2));
        Constraints.bind(GuiRectangle.toolTipBackground(this), this);

        GuiText title = new GuiText(this, Component.translatable("item_prop.dgmodules.execution_targets")).setTextColour(0xFFD780);
        position(title, this, 8, 7, xSize() - 16, 12);
        GuiText hint = new GuiText(this, text("hint")).setTextColour(0xAAAAAA);
        position(hint, this, 8, 23, xSize() - 16, 10);
        double categoryWidth = (xSize() - 24) / 3;
        int index = 0;
        for (Category category : Category.values()) {
            GuiButton toggle = button(this, () -> Component.translatable(PREFIX + category.key)
                    .append(Component.literal(": ")).append(Component.translatable(draft.enabled(category) ? "options.on" : "options.off")),
                    () -> draft = draft.toggle(category));
            toggle.setToggleMode(() -> draft.enabled(category));
            position(toggle, this, 8 + index++ * (categoryWidth + 4), 39, categoryWidth, 18);
        }
        GuiText customTitle = new GuiText(this, text("custom")).setAlignment(Align.LEFT).setTextColour(0xFFD780);
        position(customTitle, this, 8, 65, xSize() - 16, 10);
        customTitle.setTooltip(text("override_hint"));
        var search = ConfigurableItemGui.TOOLKIT.createTextField(this);
        position(search.container(), this, 8, 82, xSize() - 126, 18);
        search.field().setSuggestion(text("search")).setMaxLength(160);
        GuiButton only = button(this, () -> text(customOnly ? "custom_only" : "all_types"), () -> {
            customOnly = !customOnly;
            refreshList();
        });
        position(only, this, xSize() - 114, 82, 106, 18);
        only.setTooltip(text("show_hint"));

        entries = collectEntries();
        list = new GuiList<>(this);
        position(list, this, 8, 106, xSize() - 26, ySize() - 149);
        list.setDisplayBuilder(this::buildEntry).setFilter(this::matches).setItemSpacing(1);
        entries.forEach(list::add);
        var bar = GuiSlider.vanillaScrollBar(this, Axis.Y);
        position(bar.container(), this, xSize() - 15, 106, 7, ySize() - 149);
        bar.slider().setSliderState(list.scrollState()).setScrollableElement(list).bindSliderLength();
        bar.container().setEnabled(() -> list.hiddenSize() > 0);
        search.field().setTextState(TextState.create(() -> query, value -> {
            query = value;
            refreshList();
        }));
        GuiText empty = new GuiText(this, text("empty")).setTextColour(0xAAAAAA);
        Constraints.bind(empty, list);
        empty.setEnabled(() -> visibleCount == 0);

        GuiText status = new GuiText(this, () -> available
                ? Component.translatable(PREFIX + "count", visibleCount, draft.overrides().size()) : text("unavailable"))
                .setAlignment(Align.LEFT).setTextColour(() -> available ? 0xAAAAAA : 0xFF8888);
        position(status, this, 8, ySize() - 36, xSize() - 16, 10);
        GuiButton save = button(this, () -> text("save"), this::save);
        save.setDisabled(() -> !available);
        position(save, this, 8, ySize() - 23, (xSize() - 20) / 2, 16);
        GuiButton cancel = button(this, () -> Component.translatable("gui.cancel"), this::close);
        position(cancel, this, xSize() / 2 + 2, ySize() - 23, (xSize() - 20) / 2, 16);
        refreshList();
    }

    private GuiElement<?> buildEntry(GuiList<TargetEntry> parent, TargetEntry entry) {
        GuiElement<?> row = new GuiElement<>(parent).setHeight(28);
        Constraints.bind(new GuiRectangle(row).fill(0x80303030), row);
        GuiText name = new GuiText(row, entry.name).setAlignment(Align.LEFT).setTrim(true).setShadow(false);
        name.constrain(GeoParam.LEFT, Constraint.relative(row.get(GeoParam.LEFT), 4));
        name.constrain(GeoParam.RIGHT, Constraint.relative(row.get(GeoParam.RIGHT), -118));
        name.constrain(GeoParam.TOP, Constraint.relative(row.get(GeoParam.TOP), 3));
        name.setHeight(10);
        name.setTooltip(entry.name, Component.literal(entry.id.toString()));
        GuiText id = new GuiText(row, Component.literal(entry.id.toString())).setAlignment(Align.LEFT)
                .setTrim(true).setTextColour(0x999999).setShadow(false);
        id.constrain(GeoParam.LEFT, Constraint.relative(row.get(GeoParam.LEFT), 4));
        id.constrain(GeoParam.RIGHT, Constraint.relative(row.get(GeoParam.RIGHT), -118));
        id.constrain(GeoParam.TOP, Constraint.relative(row.get(GeoParam.TOP), 15));
        id.setHeight(10);
        id.setTooltip(entry.name, Component.literal(entry.id.toString()));
        GuiButton selection = button(row, () -> text(draft.selection(entry.id).key), () -> {
            draft = draft.withOverride(entry.id, draft.selection(entry.id).next());
            if (customOnly) refreshList();
        });
        selection.setTooltip(text("override_hint"));
        selection.getLabel().setTextColour(() -> switch (draft.selection(entry.id)) {
            case DEFAULT -> 0xCCCCCC;
            case ALLOW -> 0x88FFAA;
            case DENY -> 0xFF9999;
        });
        selection.setDisabled(() -> draft.selection(entry.id) == Selection.DEFAULT
                && draft.overrides().size() >= ExecutionTargetRules.MAX_OVERRIDES);
        selection.constrain(GeoParam.RIGHT, Constraint.relative(row.get(GeoParam.RIGHT), -3));
        selection.constrain(GeoParam.TOP, Constraint.relative(row.get(GeoParam.TOP), 5));
        selection.setSize(110, 18);
        return row;
    }

    private boolean matches(TargetEntry entry) {
        return (!customOnly || draft.overrides().containsKey(entry.id))
                && entry.search.contains(query.strip().toLowerCase(Locale.ROOT));
    }

    private void refreshList() {
        visibleCount = (int) entries.stream().filter(this::matches).count();
        list.markDirty();
        list.scrollState().setPos(0);
    }

    private List<TargetEntry> collectEntries() {
        Map<String, String> english = new HashMap<>();
        var resources = mc().getResourceManager();
        for (String namespace : resources.getNamespaces()) {
            for (var resource : resources.getResourceStack(ResourceLocation.fromNamespaceAndPath(namespace, "lang/en_us.json"))) {
                try (var reader = new InputStreamReader(resource.open(), StandardCharsets.UTF_8)) {
                    JsonParser.parseReader(reader).getAsJsonObject().entrySet().stream()
                            .filter(entry -> entry.getKey().startsWith("entity.") && entry.getValue().isJsonPrimitive())
                            .forEach(entry -> english.put(entry.getKey(), entry.getValue().getAsString()));
                } catch (IOException | IllegalStateException e) {
                    LogUtils.getLogger().warn("Could not read English entity names in {}", namespace, e);
                }
            }
        }
        Map<ResourceLocation, TargetEntry> targets = new HashMap<>();
        // Do not instantiate mod entities to inspect their class: factories may have world side effects.
        BuiltInRegistries.ENTITY_TYPE.forEach(type -> {
            ResourceLocation id = BuiltInRegistries.ENTITY_TYPE.getKey(type);
            Component name = type.getDescription();
            targets.put(id, new TargetEntry(id, name, (name.getString() + " " + id + " "
                    + id.getPath().replace('_', ' ') + " " + english.getOrDefault(type.getDescriptionId(), "")).toLowerCase(Locale.ROOT)));
        });
        draft.overrides().keySet().forEach(id -> targets.putIfAbsent(id, new TargetEntry(id, Component.literal(id.toString()), id.toString())));
        return targets.values().stream().sorted(Comparator.comparing((TargetEntry entry) -> entry.name.getString(), String.CASE_INSENSITIVE_ORDER)
                .thenComparing(entry -> entry.id.toString())).toList();
    }

    private void save() {
        if (available && mc().player != null && mc().player.containerMenu == menu) {
            NetworkHandler.sendToServer(new C2SExecutionTargets(menu.containerId, providerId, draft));
            close();
        }
    }

    @Override
    public void tick(double mouseX, double mouseY) {
        super.tick(mouseX, mouseY);
        if (mc().player == null || mc().player.containerMenu != menu) {
            close();
            return;
        }
        try (ModuleHost host = menu.findHost(providerId, mc().player.registryAccess())) {
            available = host != null && host.getEntitiesByType(ExecutionModuleType.INSTANCE).anyMatch(ExecutionModuleEntity.class::isInstance);
        }
    }

    @Override
    public boolean keyPressed(int key, int scancode, int modifiers) {
        if (key == GLFW.GLFW_KEY_ESCAPE) close();
        return true;
    }

    @Override
    public boolean keyReleased(int key, int scancode, int modifiers) { return true; }

    @Override
    public boolean charTyped(char character, int modifiers) { return true; }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) { return true; }

    @Override
    public boolean mouseReleased(double x, double y, int button) { return true; }

    private static Component text(String key) { return Component.translatable(PREFIX + key); }

    private static GuiButton button(GuiElement<?> parent, Supplier<Component> text, Runnable action) {
        return ConfigurableItemGui.TOOLKIT.createButton(parent, text).onPress(action);
    }

    private static void position(GuiElement<?> element, GuiElement<?> parent, double x, double y, double width, double height) {
        element.constrain(GeoParam.LEFT, Constraint.relative(parent.get(GeoParam.LEFT), x));
        element.constrain(GeoParam.TOP, Constraint.relative(parent.get(GeoParam.TOP), y));
        element.setSize(width, height);
    }

    private record TargetEntry(ResourceLocation id, Component name, String search) {}
}
