package com.likeazusa2.dgmodules.modulerule;

import com.likeazusa2.dgmodules.network.S2CModuleRule;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

public final class ModuleRuleEventHandler {

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        MinecraftServer server = event.getServer();
        ServerLevel overworld = server.overworld();
        ModuleRuleSavedData data = ModuleRuleSavedData.get(overworld);

        ModuleRule rule;
        if (!server.isDedicatedServer() && PendingModuleRule.hasPending()) {
            rule = PendingModuleRule.take();
            data.setRule(rule);
            data.setInitialized(true);
        } else {
            rule = data.getRule();
            if (server.isDedicatedServer()) {
                data.setInitialized(true);
            }
        }

        applyRule(server, rule);
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer serverPlayer) {
            PacketDistributor.sendToPlayer(serverPlayer, new S2CModuleRule(ModulePolicy.getRule()));
        }
    }

    public static void applyRule(MinecraftServer server, ModuleRule rule) {
        ModulePolicy.setRule(rule);
        filterRecipes(server);
    }

    private static void filterRecipes(MinecraftServer server) {
        HolderLookup.Provider registries = server.registryAccess();
        List<RecipeHolder<?>> kept = new ArrayList<>();
        for (RecipeHolder<?> holder : server.getRecipeManager().getRecipes()) {
            ItemStack result = holder.value().getResultItem(registries);
            if (!ModulePolicy.isAllowed(result.getItem())) {
                continue;
            }
            kept.add(holder);
        }
        server.getRecipeManager().replaceRecipes(kept);
    }

    private ModuleRuleEventHandler() {
    }
}
