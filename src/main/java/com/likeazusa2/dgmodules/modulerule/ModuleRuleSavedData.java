package com.likeazusa2.dgmodules.modulerule;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

public class ModuleRuleSavedData extends SavedData {

    private static final String NAME = "dgmodules_module_rule";
    private static final int CURRENT_VERSION = 2;

    private ModuleRule rule = ModuleRule.ORIGINAL_DEFAULT;
    private boolean initialized = false;
    private int version = CURRENT_VERSION;
    private boolean loadedFromDisk = false;

    public ModuleRuleSavedData() {
    }

    public static ModuleRuleSavedData get(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new Factory<>(ModuleRuleSavedData::new, ModuleRuleSavedData::load),
                NAME);
    }

    public static ModuleRuleSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        ModuleRuleSavedData data = new ModuleRuleSavedData();
        if (tag.contains("rule", Tag.TAG_COMPOUND)) {
            data.rule = ModuleRule.load(tag.getCompound("rule"));
        }
        data.initialized = tag.getBoolean("initialized");
        data.version = tag.getInt("version");
        data.loadedFromDisk = true;
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.put("rule", rule.save());
        tag.putBoolean("initialized", initialized);
        tag.putInt("version", version);
        return tag;
    }

    public ModuleRule getRule() {
        return rule;
    }

    public void setRule(ModuleRule rule) {
        this.rule = rule;
        setDirty();
    }

    public boolean isInitialized() {
        return initialized;
    }

    public void setInitialized(boolean initialized) {
        this.initialized = initialized;
        setDirty();
    }

    public boolean isLegacy() {
        return loadedFromDisk && version < CURRENT_VERSION;
    }

    public boolean isOldSave(long gameTime) {
        return isLegacy() || (!loadedFromDisk && gameTime > 0L);
    }

    /** Marks an existing world as original-rule only and migrates its data. */
    public void resetToOriginal() {
        this.rule = ModuleRule.ORIGINAL_DEFAULT;
        this.initialized = true;
        this.version = CURRENT_VERSION;
        setDirty();
    }

}
