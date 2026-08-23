package com.likeazusa2.dgmodules.modulerule;

public enum ModuleTier {
    LIGHTWEIGHT("lightweight", "module.dgmodules.tier.lightweight"),
    BALANCED("balanced", "module.dgmodules.tier.balanced"),
    ORIGINAL("original", "module.dgmodules.tier.original");

    private final String id;
    private final String displayNameKey;

    ModuleTier(String id, String displayNameKey) {
        this.id = id;
        this.displayNameKey = displayNameKey;
    }

    public String getId() {
        return id;
    }

    public String getDisplayNameKey() {
        return displayNameKey;
    }

    public static ModuleTier byId(String id) {
        for (ModuleTier tier : values()) {
            if (tier.id.equals(id)) {
                return tier;
            }
        }
        return ORIGINAL;
    }
}
