package com.donutsforlife11.zombiesurvival;

import com.donutsforlife11.donutgame.api.ui.SidebarEntry;
import com.donutsforlife11.donutgame.api.ui.GameSidebar;
import net.kyori.adventure.text.Component;

final class ZombieSurvivalSidebar {
    private final ZombieSurvival game;
    private GameSidebar sidebar;

    ZombieSurvivalSidebar(ZombieSurvival game) {
        this.game = game;
    }

    void show() {
        if (sidebar != null) {
            sidebar.show();
            return;
        }
        sidebar = game.uiManager().newSidebar().addEntry(SidebarEntry.blank()).addEntry(SidebarEntry.custom(() -> Component.text("Day " + game.day)))
                .addEntry(SidebarEntry.time("Day", game::remaining).setLabel(() -> game.night ? "Night" : "Day")).addEntry(SidebarEntry.blank())
                .addEntry(SidebarEntry.fraction("Survivors", () -> (int) game.participants.values().stream().filter(p -> p.alive && !p.expired).count(),
                        () -> game.participants.size()))
                .addEntry(SidebarEntry
                        .custom(() -> game.revives.hasFallen() ? Component.text("Revive: " + game.revives.cost() + " rotten flesh") : Component.empty()))
                .setRefreshInterval(20).show();
    }

    void hide() {
        if (sidebar != null) {
            sidebar.hide();
        }
    }
}
