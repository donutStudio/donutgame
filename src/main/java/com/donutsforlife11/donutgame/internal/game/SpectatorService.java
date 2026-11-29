package com.donutsforlife11.donutgame.internal.game;

import com.donutsforlife11.donutgame.api.game.GameModule;

import java.util.EnumSet;
import java.util.ArrayList;
import java.util.List;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.protocol.player.TextureProperty;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.Action;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate.PlayerInfo;
import com.donutsforlife11.donutgame.Donutgame;
import com.donutsforlife11.donutgame.api.player.GamePlayer;
import com.donutsforlife11.donutgame.api.player.GamePlayerHandle;
import com.donutsforlife11.donutgame.api.player.PlayerManagerHandle;

import net.kyori.adventure.text.Component;

public class SpectatorService {
    private static final String SELF_SPECTATOR_PROFILE_PREFIX = "donutgame:self-spectator:";

    private final Donutgame plugin;
    private final java.util.Map<UUID, PhysicalState> physicalStates = new java.util.HashMap<>();

    private record PhysicalState(boolean affectsSpawning, boolean collidable) {
    }

    private void restorePhysicalState(Player player) {
        var state = physicalStates.remove(player.getUniqueId());
        if (state != null) {
            player.setAffectsSpawning(state.affectsSpawning());
            player.setCollidable(state.collidable());
        }
    }

    public SpectatorService(Donutgame plugin) {
        this.plugin = plugin;
    }

    public void enable() {
    }

    public void disable() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            restorePhysicalState(player);
        }
        physicalStates.clear();
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            for (Player hidden : Bukkit.getOnlinePlayers()) {
                viewer.showEntity(plugin, hidden);
                viewer.showPlayer(plugin, hidden);
                removeSelfSpectatorProfile(viewer, hidden);
            }
        }
    }

    public void showSpectator(GamePlayer spectator) {
        Player player = GamePlayerHandle.bukkitPlayer(spectator);
        if (player == null) {
            return;
        }
        physicalStates.putIfAbsent(player.getUniqueId(), new PhysicalState(player.getAffectsSpawning(), player.isCollidable()));
        player.setAffectsSpawning(false);
        player.setCollidable(false);
        // clear existing pursuit once on transition rather than scanning mobs every tick
        for (org.bukkit.entity.LivingEntity entity : player.getWorld().getLivingEntities()) {
            if (entity instanceof org.bukkit.entity.Mob mob && player.equals(mob.getTarget())) {
                mob.setTarget(null);
                mob.getPathfinder().stopPathfinding();
            }
        }
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (!viewer.equals(player)) {
                viewer.hidePlayer(plugin, player);
            }
            listSpectator(viewer, player);
        }
    }

    public void hideSpectator(Player player) {
        restorePhysicalState(player);
        for (Player viewer : Bukkit.getOnlinePlayers()) {
            viewer.showPlayer(plugin, player);
            listPlayer(viewer, player, false);
        }
    }

    public void refreshForViewer(Player viewer) {
        if (viewer == null) {
            return;
        }
        for (GameModule game : plugin.moduleService().activeGames().values()) {
            for (GamePlayer spectator : game.playerManager().getSpectators()) {
                Player player = GamePlayerHandle.bukkitPlayer(spectator);
                if (player == null) {
                    continue;
                }
                if (!viewer.equals(player)) {
                    viewer.hidePlayer(plugin, player);
                }
                listSpectator(viewer, player);
            }
        }
    }

    public boolean isSpectator(Player player) {
        GameModule game = plugin.moduleService().getGameOfPlayer(player);
        GamePlayer gamePlayer = game == null ? null : PlayerManagerHandle.getPlayer(game.playerManager(), player);
        return gamePlayer != null && gamePlayer.isSpectator();
    }

    public void refreshPlayerList(Player viewer, Player player) {
        listPlayer(viewer, player, isSpectator(player));
    }

    private void listSpectator(Player viewer, Player player) {
        listPlayer(viewer, player, true);
    }

    private void listPlayer(Player viewer, Player player, boolean spectator) {
        if (viewer == null || player == null) {
            return;
        }
        if (sendPlayerInfo(viewer, player, spectator)) {
            return;
        }
        try {
            viewer.listPlayer(player);
        } catch (IllegalArgumentException ignored) {
            // paper requires normal visibility here; PacketEvents handles hidden spectators when present
        }
    }

    private boolean sendPlayerInfo(Player viewer, Player player, boolean spectator) {
        try {
            var api = PacketEvents.getAPI();
            if (api == null) {
                return false;
            }
            var protocolManager = api.getProtocolManager();
            Object channel = protocolManager.getChannel(viewer.getUniqueId());
            if (channel == null) {
                return false;
            }
            if (viewer.equals(player)) {
                removeSelfSpectatorProfile(protocolManager, channel, player);
            }
            Component displayName = explicitPlayerListName(player);
            PlayerInfo info = new PlayerInfo(userProfile(player), !spectator || !viewer.equals(player), player.getPing(),
                    spectator && !viewer.equals(player) ? GameMode.SPECTATOR : packetGameMode(player), viewer.equals(player) ? displayName : null, null);
            EnumSet<Action> actions = EnumSet.of(Action.UPDATE_LISTED, Action.UPDATE_GAME_MODE, Action.UPDATE_LATENCY, Action.UPDATE_DISPLAY_NAME);
            if (!viewer.equals(player) || !spectator) {
                actions.add(Action.ADD_PLAYER);
            }
            protocolManager.sendPacket(channel, new WrapperPlayServerPlayerInfoUpdate(actions, List.of(info)));
            if (viewer.equals(player) && spectator) {
                sendSelfSpectatorProfile(protocolManager, channel, player, displayName);
            }
            return true;
        } catch (NoClassDefFoundError | RuntimeException exception) {
            return false;
        }
    }

    private void sendSelfSpectatorProfile(ProtocolManager protocolManager, Object channel, Player player, Component displayName) {
        PlayerInfo fakeInfo = new PlayerInfo(userProfile(player, selfSpectatorProfileId(player)), true, player.getPing(), GameMode.SPECTATOR, displayName,
                null);
        protocolManager.sendPacket(channel,
                new WrapperPlayServerPlayerInfoUpdate(
                        EnumSet.of(Action.ADD_PLAYER, Action.UPDATE_LISTED, Action.UPDATE_GAME_MODE, Action.UPDATE_LATENCY, Action.UPDATE_DISPLAY_NAME),
                        List.of(fakeInfo)));
    }

    private void removeSelfSpectatorProfile(ProtocolManager protocolManager, Object channel, Player player) {
        protocolManager.sendPacket(channel, new WrapperPlayServerPlayerInfoRemove(selfSpectatorProfileId(player)));
    }

    private void removeSelfSpectatorProfile(Player viewer, Player player) {
        try {
            var api = PacketEvents.getAPI();
            if (api == null) {
                return;
            }
            var protocolManager = api.getProtocolManager();
            Object channel = protocolManager.getChannel(viewer.getUniqueId());
            if (channel != null) {
                removeSelfSpectatorProfile(protocolManager, channel, player);
            }
        } catch (NoClassDefFoundError | RuntimeException ignored) {
        }
    }

    private GameMode packetGameMode(Player player) {
        return switch (player.getGameMode()) {
        case CREATIVE -> GameMode.CREATIVE;
        case ADVENTURE -> GameMode.ADVENTURE;
        case SPECTATOR -> GameMode.SPECTATOR;
        case SURVIVAL -> GameMode.SURVIVAL;
        };
    }

    private Component explicitPlayerListName(Player player) {
        Component name = player.playerListName();
        // let the client apply scoreboard-team formatting when the tab name is
        // just the vanilla username The fake profile keeps this username, so
        // the existing team entry can decorate it without a display override
        return Component.text(player.getName()).equals(name) ? null : name;
    }

    private UserProfile userProfile(Player player) {
        return userProfile(player, player.getUniqueId());
    }

    private UserProfile userProfile(Player player, UUID uuid) {
        List<TextureProperty> properties = new ArrayList<>();
        for (var property : player.getPlayerProfile().getProperties()) {
            properties.add(new TextureProperty(property.getName(), property.getValue(), property.getSignature()));
        }
        return new UserProfile(uuid, player.getName(), properties);
    }

    private UUID selfSpectatorProfileId(Player player) {
        return UUID.nameUUIDFromBytes((SELF_SPECTATOR_PROFILE_PREFIX + player.getUniqueId()).getBytes(StandardCharsets.UTF_8));
    }
}
