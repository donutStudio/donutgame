package com.donutsforlife11.donutgame.api.player;

import java.util.concurrent.CompletableFuture;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import com.donutsforlife11.donutgame.Donutgame;
import com.donutsforlife11.donutgame.api.game.GameModule;
import com.donutsforlife11.donutgame.internal.game.ServerThread;

final class PlayerTeleporter {
    private final GameModule module;
    private final Donutgame plugin;
    private final ServerThread serverThread;

    PlayerTeleporter(GameModule module, Donutgame plugin) {
        this.module = module;
        this.plugin = plugin;
        this.serverThread = new ServerThread(plugin);
    }

    CompletableFuture<Boolean> teleport(Player player, Location destination) {
        return serverThread.call(() -> {
            player.closeInventory();
            if (!plugin.isEnabled()) {
                return CompletableFuture.completedFuture(player.teleport(destination));
            }
            return player.teleportAsync(destination);
        }).thenCompose(teleport -> teleport).thenApplyAsync(Boolean.TRUE::equals, serverThread);
    }

    Location fallbackLocation(World currentWorld) {
        for (World world : Bukkit.getWorlds()) {
            if (!world.equals(currentWorld) && !plugin.worldService().owns(world)) {
                return world.getSpawnLocation();
            }
        }
        throw new IllegalStateException("Cannot move player out of game " + module.index() + " because no destination world is loaded.");
    }
}
