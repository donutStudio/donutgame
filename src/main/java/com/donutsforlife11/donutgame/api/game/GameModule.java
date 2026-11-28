package com.donutsforlife11.donutgame.api.game;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.bukkit.configuration.file.YamlConfiguration;
import com.donutsforlife11.donutgame.api.border.BorderManager;
import com.donutsforlife11.donutgame.api.data.GameData;
import com.donutsforlife11.donutgame.api.map.GameWorld;
import com.donutsforlife11.donutgame.api.map.MapManager;
import com.donutsforlife11.donutgame.api.player.PlayerManager;
import com.donutsforlife11.donutgame.api.storage.GameStorage;
import com.donutsforlife11.donutgame.api.team.TeamManager;
import com.donutsforlife11.donutgame.api.time.TimeManager;
import com.donutsforlife11.donutgame.api.ui.UIManager;
import com.donutsforlife11.donutgame.internal.game.ModuleLifecycleState;
import com.donutsforlife11.donutgame.internal.game.ModuleRuntime;

public abstract class GameModule {
    final ModuleRuntime runtime = new ModuleRuntime(this);

    public void beforeLoad() {
        String explicitMap = config().getString("map");
        if (explicitMap != null && !explicitMap.isBlank()) {
            mapManager().load(explicitMap);
            return;
        }

        List<String> maps = config().getStringList("maps");
        if (!maps.isEmpty()) {
            mapManager().load(maps.get(ThreadLocalRandom.current().nextInt(maps.size())));
        }
    }

    public void onLoad() {
    }

    // prepare the world before initial joins and after map resets
    // lifecycle continuations return to the server thread after the future completes
    protected final void prepareBeforeLoad(Supplier<CompletableFuture<Void>> preparation) {
        runtime.prepareBeforeLoad(preparation);
    }

    public void beforeReload() {
    }

    public void onStart() {
    }

    public void onReload() {
    }

    public void onUnload() {
    }

    public final String id() {
        return runtime.id();
    }

    public final String name() {
        return runtime.name();
    }

    public final int index() {
        return runtime.index();
    }

    public final YamlConfiguration config() {
        return runtime.config();
    }

    public final GameData data() {
        return runtime.data();
    }

    public final GameStorage storage() {
        return runtime.storage();
    }

    public final Path directory() {
        return runtime.directory();
    }

    public final MapManager mapManager() {
        return runtime.mapManager();
    }

    public final GameWorld world() {
        return runtime.world();
    }

    public final PlayerManager playerManager() {
        return runtime.playerManager();
    }

    public final TeamManager teamManager() {
        return runtime.teamManager();
    }

    public final TimeManager timeManager() {
        return runtime.timeManager();
    }

    public final UIManager uiManager() {
        return runtime.uiManager();
    }

    public final BorderManager borderManager() {
        return runtime.borderManager();
    }

    public final int initialPlayerCount() {
        return runtime.initialPlayerCount();
    }

    public final ModuleLifecycleState lifecycleState() {
        return runtime.lifecycleState();
    }

    public final long handleGeneration() {
        return runtime.handleGeneration();
    }

    public final boolean acceptsLiveOperations() {
        return runtime.acceptsLiveOperations();
    }

    public final boolean hasStarted() {
        return runtime.hasStarted();
    }

    public final boolean isHandleGenerationActive(long generation) {
        return runtime.isHandleGenerationActive(generation);
    }

    protected final void registerGameEventHandlers(Object target) {
        runtime.registerGameEventHandlers(target);
    }

    protected final CompletableFuture<GameModule> reload() {
        return runtime.reload();
    }

    protected final CompletableFuture<Void> unload() {
        return runtime.unload();
    }

    public final void log(String message) {
        runtime.log(message);
    }

    public final void logWarning(String message) {
        runtime.logWarning(message);
    }

    public final void logError(String message, Throwable throwable) {
        runtime.logError(message, throwable);
    }
}
