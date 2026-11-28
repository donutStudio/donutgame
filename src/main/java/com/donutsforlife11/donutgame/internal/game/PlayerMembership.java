package com.donutsforlife11.donutgame.internal.game;

import java.util.Collection;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

import org.bukkit.entity.Player;

import com.donutsforlife11.donutgame.api.game.GameModule;
import com.donutsforlife11.donutgame.api.player.PlayerManagerHandle;

// coordinate transfers between game registries before attaching to the destination
final class PlayerMembership {
    private final ModuleService modules;
    private final Set<UUID> transferring = new HashSet<>();
    private final Map<UUID, GameModule> registered = new HashMap<>();

    PlayerMembership(ModuleService modules) {
        this.modules = modules;
    }

    GameModule currentGame(Player player) {
        if (player == null) {
            return null;
        }
        Integer index = modules.plugin().worldService().ownerIndex(player.getWorld());
        GameModule game = index == null ? null : modules.activeGame(index);
        return game != null && game.playerManager() != null && PlayerManagerHandle.owns(game.playerManager(), player) ? game : null;
    }

    GameModule registeredGame(UUID id) {
        return registered.get(id);
    }

    void remember(GameModule game, UUID id) {
        GameModule previous = registered.putIfAbsent(id, game);
        if (previous != null && previous != game) {
            throw new IllegalStateException("Player " + id + " already belongs to game " + previous.index());
        }
    }

    void forget(GameModule game, UUID id) {
        registered.remove(id, game);
    }

    void forget(GameModule game) {
        registered.values().removeIf(owner -> owner == game);
    }

    CompletableFuture<Integer> join(GameModule target, Collection<Player> players, boolean lateJoin) {
        return count(players, player -> transfer(player, () -> {
            GameScope.requireActive(target);
            GameModule current = currentGame(player);
            if (current == target && target.playerManager().getPlayer(player.getUniqueId()) != null) {
                return CompletableFuture.completedFuture(false);
            }
            GameModule registered = registeredGame(player.getUniqueId());
            CompletableFuture<?> leaving = CompletableFuture.completedFuture(null);
            if (current != null && current != target) {
                leaving = PlayerManagerHandle.leave(current.playerManager(), player);
            }
            if (registered != null && registered != current && registered != target) {
                leaving = leaving.thenCompose(ignored -> PlayerManagerHandle.leave(registered.playerManager(), player));
            }
            return leaving.thenCompose(ignored -> {
                GameScope.requireActive(target);
                if (!player.isOnline()) {
                    return CompletableFuture.completedFuture(false);
                }
                boolean fresh = !target.playerManager().ownsOffline(player.getUniqueId());
                return PlayerManagerHandle.join(target.playerManager(), player, lateJoin && fresh);
            });
        }));
    }

    CompletableFuture<Integer> leave(Collection<Player> players) {
        return count(players, player -> transfer(player, () -> {
            GameModule current = currentGame(player);
            GameModule game = current == null ? registeredGame(player.getUniqueId()) : current;
            return game == null ? CompletableFuture.completedFuture(false) : PlayerManagerHandle.leave(game.playerManager(), player);
        }));
    }

    private CompletableFuture<Boolean> transfer(Player player, Supplier<CompletableFuture<Boolean>> action) {
        UUID id = player.getUniqueId();
        if (!transferring.add(id)) {
            return CompletableFuture.failedFuture(new IllegalStateException("A game transfer is already in progress for " + player.getName()));
        }
        CompletableFuture<Boolean> result;
        try {
            result = action.get();
        } catch (Throwable failure) {
            result = CompletableFuture.failedFuture(failure);
        }
        return result.whenComplete((ignored, failure) -> transferring.remove(id));
    }

    private CompletableFuture<Integer> count(Collection<Player> players, Function<Player, CompletableFuture<Boolean>> action) {
        CompletableFuture<Integer> total = CompletableFuture.completedFuture(0);
        for (Player player : List.copyOf(players).stream().distinct().toList()) {
            total = total.thenCompose(count -> action.apply(player).thenApply(changed -> count + (changed ? 1 : 0)));
        }
        return total;
    }
}
