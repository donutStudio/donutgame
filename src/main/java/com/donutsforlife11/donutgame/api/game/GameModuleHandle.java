package com.donutsforlife11.donutgame.api.game;

import com.donutsforlife11.donutgame.internal.game.ModuleRuntime;

// framework access to lifecycle operations, excluded from the module API
public final class GameModuleHandle {
    private GameModuleHandle() {
    }

    public static ModuleRuntime runtime(GameModule module) {
        return module.runtime;
    }
}
