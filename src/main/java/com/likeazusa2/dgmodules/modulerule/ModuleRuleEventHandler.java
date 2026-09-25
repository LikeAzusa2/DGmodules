package com.likeazusa2.dgmodules.modulerule;

import com.likeazusa2.dgmodules.network.S2CModuleRule;
import com.likeazusa2.dgmodules.network.S2CModuleRulePrompt;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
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
        if (data.isOldSave(overworld.getGameTime())) {
            data.resetToOriginal();
        }
        ModuleRule rule = data.getRule();
        ModulePolicy.setRule(rule);
        if (data.isInitialized()) {
            filterRecipes(server);
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer serverPlayer) {
            PacketDistributor.sendToPlayer(serverPlayer, new S2CModuleRule(ModulePolicy.getRule()));
            ModuleRuleSavedData data = ModuleRuleSavedData.get(serverPlayer.serverLevel().getServer().overworld());
            if (!data.isInitialized()) {
                PacketDistributor.sendToPlayer(serverPlayer, new S2CModuleRulePrompt());
            }
        }
    }

    public static void acceptRule(ServerPlayer player, ModuleRule rule) {
        MinecraftServer server = player.serverLevel().getServer();
        ModuleRuleSavedData data = ModuleRuleSavedData.get(server.overworld());
        if (data.isInitialized()) {
            return;
        }

        ModuleRule selected = rule == null ? ModuleRule.ORIGINAL_DEFAULT : rule;
        data.setRule(selected);
        data.setInitialized(true);
        applyRule(server, selected);

        ClientboundUpdateRecipesPacket recipes =
                new ClientboundUpdateRecipesPacket(server.getRecipeManager().getRecipes());
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            PacketDistributor.sendToPlayer(online, new S2CModuleRule(selected));
            online.connection.send(recipes);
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
            // Some recipe implementations have no single item result. Keep those
            // recipes available and only apply module filtering to concrete items.
            if (result == null || result.isEmpty()) {
                kept.add(holder);
                continue;
            }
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
