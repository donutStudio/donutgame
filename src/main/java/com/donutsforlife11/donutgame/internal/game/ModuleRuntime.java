package com.donutsforlife11.donutgame.internal.game;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.logging.Level;
import java.util.function.Supplier;
import java.nio.file.Path;

import org.bukkit.event.HandlerList;
import org.bukkit.configuration.file.YamlConfiguration;

import com.donutsforlife11.donutgame.Donutgame;
import com.donutsforlife11.donutgame.api.game.GameModule;
import com.donutsforlife11.donutgame.api.border.BorderManager;
import com.donutsforlife11.donutgame.api.data.GameData;
import com.donutsforlife11.donutgame.api.storage.GameStorage;
import com.donutsforlife11.donutgame.internal.storage.StorageDatabase;
import com.donutsforlife11.donutgame.api.event.GameEventRegistrar;
import com.donutsforlife11.donutgame.api.map.GameWorld;
import com.donutsforlife11.donutgame.api.map.MapManager;
import com.donutsforlife11.donutgame.api.player.PlayerManager;
import com.donutsforlife11.donutgame.api.team.TeamManager;
import com.donutsforlife11.donutgame.api.time.TimeManager;
import com.donutsforlife11.donutgame.api.ui.UIManager;

public final class ModuleRuntime {
    private final GameModule module;
    private Donutgame plugin;
    private MapManager mapManager;
    private PlayerManager playerManager;
    private TeamManager teamManager;
    private TimeManager timeManager;
    private UIManager uiManager;
    private BorderManager borderManager;
    private GameData data;
    private GameStorage storage;
    private StorageDatabase database;
    private Path directory;
    private GameEventRegistrar eventRegistrar;
    private String id;
    private String name;
    private int index;
    private YamlConfiguration config;
    private ServerThread serverThread;
    private Supplier<CompletableFuture<Void>> loadPreparation = () -> CompletableFuture.completedFuture(null);
    private int initialPlayerCount;

    public final int initialPlayerCount() {
        return initialPlayerCount;
    }

    private volatile ModuleLifecycleState lifecycleState = ModuleLifecycleState.NEW;
    private final long handleGeneration = System.nanoTime();
    private CompletableFuture<Void> shutdownFuture;
    private final GameWorld world;
    private final GameCountdown countdown;

    public ModuleRuntime(GameModule module) {
        this.module = module;
        this.world = new GameWorld(module);
        this.countdown = new GameCountdown(module);
    }

    public void initialize(Donutgame plugin, GameModuleDescriptor descriptor, int index, YamlConfiguration config) {
        if (this.plugin != null) {
            throw new IllegalStateException("Module is already initialized");
        }
        this.plugin = plugin;
        this.serverThread = new ServerThread(plugin);
        this.id = descriptor.id();
        this.name = descriptor.name();
        this.index = index;
        this.config = config;
        this.mapManager = new MapManager(module, plugin.mapService(), plugin.worldService(), serverThread);
        this.playerManager = new PlayerManager(module, plugin);
        this.teamManager = new TeamManager(playerManager, plugin);
        this.timeManager = new TimeManager(module, plugin);
        this.uiManager = new UIManager(module);
        this.borderManager = new BorderManager(module);
        this.directory = descriptor.directory().toPath();
        this.data = new GameData(module, descriptor.directory());
        this.database = new StorageDatabase(directory.resolve("storage.db"));
        this.storage = new GameStorage(module, database);
        this.eventRegistrar = new GameEventRegistrar(module, plugin);
        teamManager.initialize();
    }

    public void prepareBeforeLoad(Supplier<CompletableFuture<Void>> preparation) {
        loadPreparation = java.util.Objects.requireNonNull(preparation, "preparation");
    }

    public CompletableFuture<GameModule> startLoadSequence(int initialPlayerCount, Supplier<CompletableFuture<?>> beforeCountdown) {
        return serverThread.call(() -> {
            requireState(ModuleLifecycleState.NEW);
            setLifecycleState(ModuleLifecycleState.LOADING);
            this.initialPlayerCount = initialPlayerCount;
            module.beforeLoad();
            return mapManager.whenReady();
        }).thenCompose(ready -> ready).thenComposeAsync(ignored -> prepareWorld(), serverThread).thenComposeAsync(ignored -> {
            GameScope.requireActive(module);
            return beforeCountdown.get();
        }, serverThread).thenApplyAsync(ignored -> enterCountdown(() -> {
            module.onLoad();
            registerGameEventHandlers(module);
        }, "load"), serverThread).whenCompleteAsync((ignored, failure) -> markFailed(failure), serverThread);
    }

    public CompletableFuture<Void> shutdown() {
        if (shutdownFuture != null) {
            return shutdownFuture.copy();
        }
        CompletableFuture<Void> result = new CompletableFuture<>();
        shutdownFuture = result;
        setLifecycleState(ModuleLifecycleState.UNLOADING);
        countdown.cancel();
        java.util.List<Throwable> failures = new java.util.ArrayList<>();
        serverThread.call(() -> {
            cleanup(failures, () -> {
                if (data != null) {
                    data.clearInteractions();
                }
            });
            cleanup(failures, () -> {
                if (borderManager != null) {
                    borderManager.clear();
                }
            });
            cleanup(failures, () -> {
                if (timeManager != null) {
                    timeManager.cancelAll();
                }
            });
            cleanup(failures, () -> {
                if (eventRegistrar != null) {
                    eventRegistrar.unregisterAll();
                }
                if (teamManager != null) {
                    HandlerList.unregisterAll(teamManager);
                }
            });
            cleanup(failures, () -> {
                if (teamManager != null) {
                    teamManager.clear();
                }
            });
            return playerManager == null ? CompletableFuture.<Void>completedFuture(null) : playerManager.clear();
        }).thenCompose(leaving -> leaving).handleAsync((ignored, failure) -> {
            if (failure != null) {
                failures.add(failure);
            }
            cleanup(failures, () -> {
                if (teamManager != null) {
                    teamManager.clear();
                }
            });
            return mapManager == null ? CompletableFuture.<Void>completedFuture(null) : mapManager.unloadWorld();
        }, serverThread).thenCompose(unloading -> unloading).whenCompleteAsync((ignored, failure) -> {
            if (failure != null) {
                failures.add(failure);
            }
            cleanup(failures, () -> {
                if (uiManager != null) {
                    uiManager.clear();
                }
            });
            cleanup(failures, () -> {
                if (database != null) {
                    database.close();
                }
            });
            if (failures.isEmpty()) {
                setLifecycleState(ModuleLifecycleState.UNLOADED);
                result.complete(null);
            } else {
                setLifecycleState(ModuleLifecycleState.FAILED);
                shutdownFuture = null;
                IllegalStateException error = new IllegalStateException("Game cleanup failed for " + id + ":" + index);
                failures.forEach(error::addSuppressed);
                result.completeExceptionally(error);
            }
        }, serverThread).exceptionally(failure -> {
            shutdownFuture = null;
            result.completeExceptionally(failure);
            return null;
        });
        return result.copy();
    }

    private void cleanup(java.util.List<Throwable> failures, Runnable action) {
        try {
            action.run();
        } catch (Throwable failure) {
            failures.add(failure);
        }
    }

    public CompletableFuture<GameModule> reload() {
        return serverThread.call(() -> {
            requireOneOf(ModuleLifecycleState.COUNTDOWN, ModuleLifecycleState.STARTED);
            setLifecycleState(ModuleLifecycleState.RELOADING);
            countdown.cancel();
            return CompletableFuture.completedFuture(null).thenCompose(ignored -> {
                module.beforeReload();
                return mapManager.resetMap();
            }).thenComposeAsync(ignored -> prepareWorld(), serverThread)
                .thenApplyAsync(ignored -> enterCountdown(module::onReload, "reload"), serverThread)
                .whenCompleteAsync((ignored, failure) -> markFailed(failure), serverThread);
        }).thenCompose(sequence -> sequence);
    }

    private CompletableFuture<Void> prepareWorld() {
        GameScope.requireActive(module);
        return loadPreparation.get();
    }

    private void markFailed(Throwable failure) {
        if (failure != null && acceptsLiveOperations()) {
            setLifecycleState(ModuleLifecycleState.FAILED);
        }
    }

    public CompletableFuture<Void> unload() {
        return plugin.moduleService().unloadModule(index).thenApply(ignored -> null);
    }

    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public int index() {
        return index;
    }

    public YamlConfiguration config() {
        return config;
    }

    public GameData data() {
        return data;
    }

    public GameStorage storage() {
        return storage;
    }

    public Path directory() {
        return directory;
    }

    public MapManager mapManager() {
        return mapManager;
    }

    public final GameWorld world() {
        return world;
    }

    public PlayerManager playerManager() {
        return playerManager;
    }

    public TeamManager teamManager() {
        return teamManager;
    }

    public TimeManager timeManager() {
        return timeManager;
    }

    public UIManager uiManager() {
        return uiManager;
    }

    public BorderManager borderManager() {
        return borderManager;
    }

    public void registerGameEventHandlers(Object target) {
        eventRegistrar.registerAnnotated(target);
    }

    public final ModuleLifecycleState lifecycleState() {
        return lifecycleState;
    }

    public final long handleGeneration() {
        return handleGeneration;
    }

    public final boolean isHandleGenerationActive(long generation) {
        return generation == handleGeneration && acceptsLiveOperations();
    }

    public final boolean acceptsLiveOperations() {
        return switch (lifecycleState) {
        case UNLOADING, UNLOADED, FAILED -> false;
        default -> true;
        };
    }

    public final boolean hasStarted() {
        return lifecycleState == ModuleLifecycleState.STARTED;
    }

    public final void log(String message) {
        plugin.getLogger().info("[" + id + ":" + index + "] " + message);
    }

    public final void logWarning(String message) {
        plugin.getLogger().warning("[" + id + ":" + index + "] " + message);
    }

    public final void logError(String message, Throwable throwable) {
        plugin.getLogger().log(Level.SEVERE, "[" + id + ":" + index + "] " + message, throwable);
    }

    private void requireState(ModuleLifecycleState expected) {
        if (lifecycleState != expected) {
            throw new IllegalStateException("Module " + id + " expected lifecycle state " + expected + " but was " + lifecycleState + ".");
        }
    }

    private void requireOneOf(ModuleLifecycleState... expectedStates) {
        for (ModuleLifecycleState expected : expectedStates) {
            if (lifecycleState == expected) {
                return;
            }
        }
        throw new IllegalStateException("Module " + id + " cannot perform this operation while " + lifecycleState + ".");
    }

    private void setLifecycleState(ModuleLifecycleState lifecycleState) {
        this.lifecycleState = lifecycleState;
    }

    private GameModule enterCountdown(Runnable beforeCountdown, String transition) {
        try {
            if (!acceptsLiveOperations()) {
                throw new IllegalStateException("Module stopped before countdown.");
            }
            beforeCountdown.run();
            GameScope.requireActive(module);
            setLifecycleState(ModuleLifecycleState.COUNTDOWN);
            startCountdownSequence(transition);
            return module;
        } catch (Throwable throwable) {
            if (acceptsLiveOperations()) {
                setLifecycleState(ModuleLifecycleState.FAILED);
            }
            throw new CompletionException(throwable);
        }
    }

    private void startCountdownSequence(String transition) {
        countdown.start(Math.max(0, config.getInt("countdown_ticks", 200)), () -> {
            if (lifecycleState != ModuleLifecycleState.COUNTDOWN) {
                return;
            }
            try {
                module.onStart();
                if (lifecycleState == ModuleLifecycleState.COUNTDOWN) {
                    setLifecycleState(ModuleLifecycleState.STARTED);
                }
            } catch (Throwable throwable) {
                markFailed(throwable);
                logError("Failed while starting module after " + transition + ".", throwable);
            }
        });
    }

}
