package com.donutsforlife11.donutgame.api.player;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.entity.Player;

import com.donutsforlife11.donutgame.api.game.GameModule;
import com.donutsforlife11.donutgame.internal.game.ModuleService;

final class PlayerRegistry {
    private final GameModule module;
    private final ModuleService modules;
    private final Map<UUID, GamePlayer> playersById = new LinkedHashMap<>();

    PlayerRegistry(GameModule module, ModuleService modules) {
        this.module = module;
        this.modules = modules;
    }

    GamePlayer get(UUID uuid) {
        return playersById.get(uuid);
    }

    boolean contains(UUID uuid) {
        return playersById.containsKey(uuid);
    }

    GamePlayer register(Player player) {
        modules.rememberPlayer(module, player.getUniqueId());
        boolean freshSession = !playersById.containsKey(player.getUniqueId());
        GamePlayer gamePlayer = playersById.computeIfAbsent(player.getUniqueId(), uuid -> new GamePlayer(module, uuid));
        gamePlayer.captureExternalScoreboard(player);
        if (freshSession) {
            gamePlayer.startFreshSession(player);
        } else {
            gamePlayer.reattach(player);
        }
        return gamePlayer;
    }

    void remove(Player player) {
        if (player != null) {
            playersById.remove(player.getUniqueId());
            modules.forgetPlayer(module, player.getUniqueId());
        }
    }

    void clear() {
        playersById.keySet().forEach(id -> modules.forgetPlayer(module, id));
        playersById.clear();
    }

    Collection<GamePlayer> players() {
        return Collections.unmodifiableCollection(playersById.values());
    }

    Collection<GamePlayer> onlinePlayers() {
        Set<GamePlayer> players = new LinkedHashSet<>();
        for (GamePlayer player : playersById.values()) {
            if (player.isOnline()) {
                players.add(player);
            }
        }
        return Collections.unmodifiableSet(players);
    }

    Collection<Player> onlineBukkitPlayers() {
        Set<Player> players = new LinkedHashSet<>();
        for (GamePlayer gamePlayer : playersById.values()) {
            Player player = gamePlayer.playerInCurrentWorld();
            if (player != null) {
                players.add(player);
            }
        }
        return Collections.unmodifiableSet(players);
    }

}
