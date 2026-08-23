package com.likeazusa2.dgmodules.modulerule;

import com.brandon3055.draconicevolution.api.modules.Module;
import com.likeazusa2.dgmodules.ModContent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Central policy service. Builds id/item maps from the registered DGmodules
 * modules and evaluates the currently active {@link ModuleRule}.
 */
public final class ModulePolicy {

    private static volatile boolean initialized = false;
    private static final IdentityHashMap<Module<?>, ResourceLocation> MODULE_TO_ID = new IdentityHashMap<>();
    private static final HashMap<Item, ResourceLocation> ITEM_TO_ID = new HashMap<>();

    private static volatile ModuleRule currentRule = ModuleRule.ORIGINAL_DEFAULT;

    private ModulePolicy() {
    }

    public static synchronized void ensureInitialized() {
        if (initialized) {
            return;
        }
        for (var holder : ModContent.DG_MODULES.getEntries()) {
            Module<?> module = holder.get();
            ResourceLocation id = holder.getId();
            MODULE_TO_ID.put(module, id);
            ITEM_TO_ID.put(module.getItem(), id);
        }
        initialized = true;
    }

    public static void setRule(ModuleRule rule) {
        currentRule = rule == null ? ModuleRule.ORIGINAL_DEFAULT : rule;
    }

    public static ModuleRule getRule() {
        return currentRule;
    }

    public static boolean isAllowed(ResourceLocation id) {
        return currentRule.isAllowed(id);
    }

    public static boolean isAllowed(Module<?> module) {
        ensureInitialized();
        ResourceLocation id = MODULE_TO_ID.get(module);
        return id == null || currentRule.isAllowed(id);
    }

    public static boolean isAllowed(Item item) {
        ensureInitialized();
        ResourceLocation id = ITEM_TO_ID.get(item);
        return id == null || currentRule.isAllowed(id);
    }

    public static boolean isAllowed(ItemStack stack) {
        return isAllowed(stack.getItem());
    }

    public static boolean isDgModuleItem(Item item) {
        ensureInitialized();
        return ITEM_TO_ID.containsKey(item);
    }
}
