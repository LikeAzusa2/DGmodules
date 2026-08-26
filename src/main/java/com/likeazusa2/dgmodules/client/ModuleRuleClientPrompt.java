package com.likeazusa2.dgmodules.client;

import net.minecraft.client.Minecraft;

/** Opens the rule picker after the client has joined a world. */
public final class ModuleRuleClientPrompt {

    private static boolean pending;

    public static void request() {
        pending = true;
        tryShow();
    }

    public static void tryShow() {
        Minecraft minecraft = Minecraft.getInstance();
        if (!pending || minecraft.level == null || minecraft.player == null || minecraft.screen != null) {
            return;
        }
        pending = false;
        minecraft.setScreen(new ModuleRuleScreen(minecraft.screen, true));
    }

    private ModuleRuleClientPrompt() {
    }
}
