package com.likeazusa2.dgmodules.client.qa;

import com.brandon3055.draconicevolution.api.capability.DECapabilities;
import com.brandon3055.draconicevolution.api.modules.lib.StackModuleContext;
import com.brandon3055.draconicevolution.init.DEContent;
import com.likeazusa2.dgmodules.DGModules;
import com.likeazusa2.dgmodules.ModContent;
import com.likeazusa2.dgmodules.logic.ExecutionSlashGeometry;
import com.likeazusa2.dgmodules.logic.ExecutionSlashLogic;
import com.likeazusa2.dgmodules.modulerule.ModuleRuleSavedData;
import com.likeazusa2.dgmodules.modules.ExecutionModuleEntity;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.Husk;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@EventBusSubscriber(modid = DGModules.MODID, value = Dist.CLIENT)
public final class QuickTestClient {
    private static final Logger LOG = LoggerFactory.getLogger("DGmodules Quick Test");
    private static final boolean ENABLED = Boolean.getBoolean("dgmodules.quickTest");
    private static final String WORLD = "DGmodules Quick Test";
    private static final String TARGET_TAG = "dgmodules_quick_test_target";
    private static boolean opened;

    private QuickTestClient() {}

    @SubscribeEvent
    public static void openTestWorld(ClientTickEvent.Post event) {
        if (!ENABLED || opened) return;
        Minecraft game = Minecraft.getInstance();
        if (game.screen instanceof AccessibilityOnboardingScreen) {
            game.setScreen(new TitleScreen());
        }
        if (!(game.screen instanceof TitleScreen) || game.getOverlay() != null) return;

        opened = true;
        game.options.tutorialStep = TutorialSteps.NONE;
        game.options.setCameraType(CameraType.FIRST_PERSON);
        game.options.hideGui = false;
        var flows = game.createWorldOpenFlows();
        if (game.getLevelSource().levelExists(WORLD)) {
            flows.openWorld(WORLD, () -> game.setScreen(new TitleScreen()));
            return;
        }

        GameRules rules = new GameRules();
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
        var settings = new LevelSettings(WORLD, GameType.CREATIVE, false, Difficulty.NORMAL,
                true, rules, WorldDataConfiguration.DEFAULT);
        flows.createFreshLevel(WORLD, settings, new WorldOptions(915L, false, false),
                access -> access.registryOrThrow(Registries.WORLD_PRESET)
                        .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(), game.screen);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void chooseOriginalRules(ServerStartedEvent event) {
        var server = event.getServer();
        if (isTestWorld(server)) ModuleRuleSavedData.get(server.overworld()).resetToOriginal();
    }

    @SubscribeEvent
    public static void prepareRange(PlayerEvent.PlayerLoggedInEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || !isTestWorld(player.serverLevel().getServer())) return;

        ServerLevel level = player.serverLevel().getServer().overworld();
        level.setDayTime(1000);
        int floor = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 0, 0);
        player.setGameMode(GameType.CREATIVE);
        player.teleportTo(level, 0.5, floor, 0.5, 0, 12);
        var sword = new ItemStack(DEContent.SWORD_CHAOTIC.get());
        try (var host = DECapabilities.getHost(sword)) {
            if (host == null) throw new IllegalStateException("Chaotic sword host missing");
            host.addModule(new ExecutionModuleEntity(ModContent.EXECUTION_MODULE.get(), 0, 0),
                    new StackModuleContext(sword, player, EquipmentSlot.MAINHAND));
        }
        player.setItemInHand(InteractionHand.MAIN_HAND, sword);
        if (!ExecutionSlashLogic.hasEnabledExecutionSword(player)) {
            throw new IllegalStateException("Execution module installation failed");
        }

        for (Husk old : level.getEntitiesOfClass(Husk.class, new AABB(-6, floor - 3, -6, 7, floor + 5, 8),
                target -> target.getTags().contains(TARGET_TAG))) {
            old.discard();
        }
        spawnTarget(level, player, floor, -0.15, 3.05);
        spawnTarget(level, player, floor, 1.15, 3.75);
        player.sendSystemMessage(Component.literal("Hold right mouse to aim; release to slash. Stay at spawn to test the range."));
        LOG.info("Quick test ready: Original module rules, Chaotic Sword with Execution, and two range targets");
    }

    private static void spawnTarget(ServerLevel level, ServerPlayer player, int floor, double x, double z) {
        Husk target = EntityType.HUSK.create(level);
        if (target == null) throw new IllegalStateException("Could not create the range target");
        target.moveTo(x, floor, z, 180, 0);
        target.setNoAi(true);
        target.setPersistenceRequired();
        target.addTag(TARGET_TAG);
        double distance = player.getEyePosition().distanceTo(target.getBoundingBox().getCenter());
        String label = distance <= ExecutionSlashGeometry.RANGE ? "IN" : "OUT";
        target.setCustomName(Component.literal(String.format(java.util.Locale.ROOT, "%.2f blocks [%s]", distance, label)));
        target.setCustomNameVisible(true);
        if (!level.addFreshEntity(target)) throw new IllegalStateException("Could not spawn the range target");
    }

    private static boolean isTestWorld(MinecraftServer server) {
        return ENABLED && !server.isDedicatedServer()
                && server.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString().equals(WORLD);
    }
}
