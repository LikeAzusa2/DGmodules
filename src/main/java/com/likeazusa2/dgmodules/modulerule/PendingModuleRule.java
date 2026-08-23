package com.likeazusa2.dgmodules.modulerule;

/**
 * Holds the module rule selected on the Create World screen until the
 * (integrated) server starts in the same JVM and consumes it. Shared between
 * client and server so the single-player world can be filtered before players
 * join and recipes are synced.
 */
public final class PendingModuleRule {

    private static ModuleRule pending;

    public static synchronized void set(ModuleRule rule) {
        pending = rule;
    }

    public static synchronized boolean hasPending() {
        return pending != null;
    }

    public static synchronized ModuleRule take() {
        ModuleRule result = pending;
        pending = null;
        return result;
    }

    private PendingModuleRule() {
    }
}
