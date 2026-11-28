package com.donutsforlife11.donutgame.internal.game;

import com.donutsforlife11.donutgame.api.game.GameModule;
import com.donutsforlife11.donutgame.api.game.GameModuleHandle;

import java.util.List;
import java.util.HashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

import com.donutsforlife11.donutgame.Donutgame;

public class ModuleService {
    private final Donutgame plugin;
    private final Map<Integer, GameModule> activeGames = new HashMap<>();
    private final Queue<Integer> freeIndexes = new PriorityQueue<>();
    private int nextIndex;
    private Integer lockedGameIndex;
    private final Map<Integer, CompletableFuture<ModuleUnloadResult>> stopping = new HashMap<>();
    private final PlayerMembership membership = new PlayerMembership(this);

    public ModuleService(Donutgame plugin) {
        this.plugin = plugin;
    }

    public CompletableFuture<GameModule> loadModule(GameModuleDescriptor descriptor) throws ReflectiveOperationException {
        return loadModule(descriptor, descriptor.createConfig());
    }

    public CompletableFuture<GameModule> loadModule(GameModuleDescriptor descriptor, YamlConfiguration config) throws ReflectiveOperationException {
        return loadModule(descriptor, config, java.util.List.of());
    }

    public CompletableFuture<GameModule> loadModule(GameModuleDescriptor descriptor, YamlConfiguration config, java.util.Collection<Player> initialPlayers)
            throws ReflectiveOperationException {
        int maxActiveGames = Math.max(1, plugin.getConfig().getInt("max_active_games", 1));
        if (activeGames.size() >= maxActiveGames) {
            throw new IllegalStateException("Cannot load another game; max_active_games is " + maxActiveGames + ".");
        }

        List<Player> players = List.copyOf(initialPlayers);
        GameModule module = descriptor.createModule();
        int index = freeIndexes.isEmpty() ? nextIndex++ : freeIndexes.poll();
        activeGames.put(index, module);

        try {
            ModuleRuntime runtime = GameModuleHandle.runtime(module);
            runtime.initialize(plugin, descriptor, index, config);
            plugin.getLogger().info("Loading module " + descriptor.id() + " as active game " + index + ".");
            return runtime.startLoadSequence(players.size(), () -> membership.join(module, players, false)).thenApply(ignored -> {
                plugin.getLogger().info("Loaded module " + descriptor.id() + " as active game " + index + ".");
                return module;
            }).<CompletableFuture<GameModule>>handle((loaded, throwable) -> {
                if (throwable == null) {
                    return CompletableFuture.completedFuture(loaded);
                }
                plugin.getLogger().log(Level.SEVERE, "Failed to load module " + descriptor.id() + " as active game " + index + ".", throwable);
                return cleanupFailedLoad(module, index).handle((ignored, cleanupThrowable) -> {
                    if (cleanupThrowable != null) {
                        plugin.getLogger().log(Level.SEVERE, "Failed to clean up module " + descriptor.id() + " after load failure.", cleanupThrowable);
                    }
                    throw new CompletionException(throwable);
                });
            }).thenCompose(future -> future);
        } catch (RuntimeException exception) {
            cleanupFailedLoad(module, index).exceptionally(cleanupError -> {
                plugin.getLogger().log(Level.SEVERE, "Failed to clean up partially initialized game " + index, cleanupError);
                return null;
            });
            throw exception;
        }
    }

    public CompletableFuture<ModuleUnloadResult> unloadModule(int index) {
        CompletableFuture<ModuleUnloadResult> pending = stopping.get(index);
        if (pending != null) {
            return pending.copy();
        }
        GameModule module = activeGames.get(index);
        if (module == null) {
            return CompletableFuture.completedFuture(ModuleUnloadResult.missing());
        }
        CompletableFuture<ModuleUnloadResult> result = new CompletableFuture<>();
        stopping.put(index, result);
        if (java.util.Objects.equals(lockedGameIndex, index)) {
            lockedGameIndex = null;
        }
        Throwable hookFailure = null;
        try {
            module.onUnload();
        } catch (Throwable failure) {
            hookFailure = failure;
            plugin.getLogger().log(Level.SEVERE, "Module " + module.id() + " threw during onUnload()", failure);
        }
        boolean hookFailed = hookFailure != null;
        GameModuleHandle.runtime(module).shutdown().whenComplete((ignored, failure) -> {
            stopping.remove(index);
            if (failure != null) {
                plugin.getLogger().log(Level.SEVERE, "Failed to shut down game " + index + "; it remains registered for cleanup", failure);
                result.completeExceptionally(failure);
                return;
            }
            releaseModule(index, module);
            result.complete(ModuleUnloadResult.unloaded(hookFailed));
        });
        return result.copy();
    }

    public Map<Integer, GameModule> activeGames() {
        return Map.copyOf(activeGames);
    }

    public Donutgame plugin() {
        return plugin;
    }

    public GameModule activeGame(int index) {
        return activeGames.get(index);
    }

    public Integer lockedGameIndex() {
        return lockedGameIndex;
    }

    public GameModule lockedGame() {
        return lockedGameIndex == null ? null : activeGames.get(lockedGameIndex);
    }

    public CompletableFuture<Integer> lockGame(int index) {
        GameModule game = activeGames.get(index);
        if (game == null || stopping.containsKey(index) || !game.acceptsLiveOperations()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("No active game exists at index " + index + "."));
        }
        lockedGameIndex = index;
        List<Player> players = List.copyOf(Bukkit.getOnlinePlayers());
        return joinLockedGame(players);
    }

    public void unlockGame() {
        lockedGameIndex = null;
    }

    public GameModule getGameOfPlayer(Player player) {
        return membership.currentGame(player);
    }

    public GameModule getOfflineGameOfPlayer(java.util.UUID uuid) {
        return membership.registeredGame(uuid);
    }

    public void rememberPlayer(GameModule game, java.util.UUID id) {
        membership.remember(game, id);
    }

    public void forgetPlayer(GameModule game, java.util.UUID id) {
        membership.forget(game, id);
    }

    public CompletableFuture<Integer> joinGame(int index, java.util.Collection<Player> players) {
        GameModule game = activeGames.get(index);
        if (game == null || stopping.containsKey(index) || !game.acceptsLiveOperations()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("No active game exists at index " + index));
        }
        List<Player> snapshot = List.copyOf(players);
        return game.mapManager().whenReady().thenCompose(ignored -> membership.join(game, snapshot, true));
    }

    public CompletableFuture<Integer> leaveGames(java.util.Collection<Player> players) {
        return membership.leave(players);
    }

    public CompletableFuture<Boolean> joinLockedGame(Player player) {
        GameModule game = lockedGame();
        if (game == null) {
            return CompletableFuture.completedFuture(false);
        }
        return joinGame(game.index(), List.of(player)).thenApply(count -> count > 0);
    }

    public CompletableFuture<Integer> joinLockedGame(java.util.Collection<Player> players) {
        GameModule game = lockedGame();
        return game == null ? CompletableFuture.completedFuture(0) : joinGame(game.index(), players);
    }

    public void unloadAll() {
        for (int index : Set.copyOf(activeGames.keySet())) {
            try {
                CompletableFuture<ModuleUnloadResult> unload = unloadModule(index);
                if (Bukkit.isPrimaryThread()) {
                    unload.exceptionally(exception -> {
                        plugin.getLogger().log(Level.SEVERE, "Failed to unload active game " + index + ".", exception);
                        return ModuleUnloadResult.unloaded(true);
                    });
                } else {
                    unload.join();
                }
            } catch (RuntimeException exception) {
                plugin.getLogger().log(Level.SEVERE, "Failed to unload active game " + index + ".", exception);
            }
        }
    }

    private CompletableFuture<Void> cleanupFailedLoad(GameModule module, int index) {
        return GameModuleHandle.runtime(module).shutdown().thenRun(() -> releaseModule(index, module));
    }

    private void releaseModule(int index, GameModule module) {
        if (!activeGames.remove(index, module)) {
            return;
        }
        if (lockedGameIndex != null && lockedGameIndex == index) {
            lockedGameIndex = null;
        }
        membership.forget(module);
        freeIndexes.offer(index);
    }
}
