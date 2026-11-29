package com.donutsforlife11.zombiesurvival;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.block.data.BlockData;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.donutsforlife11.donutgame.api.entity.GameEntity;
import com.donutsforlife11.donutgame.api.event.*;
import com.donutsforlife11.donutgame.api.item.GameItem;
import com.donutsforlife11.donutgame.api.map.*;
import com.donutsforlife11.donutgame.api.player.GamePlayer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import static com.donutsforlife11.zombiesurvival.ZombieSurvival.*;

// event-created, single-owner recovery transactions Deposits are refunded on abandonment
final class ZombieSurvivalRevives {
    private record Marker(UUID fallen, GameLocation at, GameBlock head, BlockData original, PlayerProfile profile, GameEntity hitbox, GameEntity dust, GameLocation dustOffset) {
        void restoreHead() {
            if (head.getType() == Material.PLAYER_HEAD) {
                head.setBlockData(original);
            }
        }

        void remove() {
            restoreHead();
            hitbox.remove();
            dust.remove();
        }
    }

    private record Attempt(UUID rescuer, UUID fallen, com.donutsforlife11.donutgame.api.ui.GameInventoryGui menu) {
    }

    private final ZombieSurvival game;
    private final Map<UUID, Marker> markers = new HashMap<>();
    private final Map<UUID, UUID> hitboxes = new HashMap<>();
    private final Map<UUID, Attempt> attempts = new HashMap<>();
    private final Map<UUID, UUID> locks = new HashMap<>();
    private int successes;

    ZombieSurvivalRevives(ZombieSurvival game) {
        this.game = game;
    }

    int cost() {
        return (int) Math.min(Integer.MAX_VALUE,
                Math.max(1, game.config().getInt("revive.initial_cost", 4)) + (long) successes * Math.max(0, game.config().getInt("revive.cost_increment", 2)));
    }

    boolean hasFallen() {
        return !markers.isEmpty();
    }

    void fall(GamePlayer player) {
        fall(player, false);
    }

    void fall(GamePlayer player, boolean atSpawn) {
        cancel(player.uuid());
        if (!game.config().getBoolean("revive.enabled", true) || markers.containsKey(player.uuid())) {
            return;
        }
        var at = recoverable(atSpawn ? game.world().getSpawnLocation() : player.getLocation());
        var head = game.world().blockAt(at);
        var original = head.getBlockData();
        var profile = player.playerProfile();
        head.setType(Material.PLAYER_HEAD);
        head.setSkullProfile(profile);
        var hitbox = game.world().interaction(at, .8f, .9f);
        hitbox.setInvulnerable(true);
        // display-only redstone cannot drop loot, power circuits or overwrite a player's build
        var dustOffset = new GameLocation(.1, .01, -.5);
        for (int[] direction : new int[][] { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }) {
            var neighbor = offset(at, direction[0], 0, direction[1]);
            if (safe(neighbor)) {
                dustOffset = new GameLocation(direction[0] - .5, .01, direction[1] - .5);
                break;
            }
        }
        var dust = game.world().blockDisplay(offset(at, dustOffset.x(), dustOffset.y(), dustOffset.z()), Material.REDSTONE_WIRE.createBlockData(), 1f);
        dust.setInvulnerable(true);
        var marker = new Marker(player.uuid(), at, head, original, profile, hitbox, dust, dustOffset);
        markers.put(player.uuid(), marker);
        hitboxes.put(hitbox.uuid(), player.uuid());
    }

    private GameLocation recoverable(GameLocation death) {
        // bounded local search; do not fill holes, overwrite builds or scan the whole column/world
        for (int radius = 0; radius <= 4; radius++) {
            for (int dy = 1; dy >= -8; dy--) {
                for (int x = -radius; x <= radius; x++) {
                    for (int z = -radius; z <= radius; z++) {
                        if (Math.max(Math.abs(x), Math.abs(z)) != radius) {
                            continue;
                        }
                        var at = new GameLocation(game.world(), death.blockX() + x + .5, death.blockY() + dy, death.blockZ() + z + .5);
                        if (safe(at) && markers.values().stream().noneMatch(m -> sameBlock(m.at(), at))) {
                            return at;
                        }
                    }
                }
            }
        }
        var spawn = game.world().getSpawnLocation();
        for (int radius = 0; radius <= 16; radius++) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != radius) {
                        continue;
                    }
                    if (!game.world().isChunkLoaded(spawn.blockX() + x, spawn.blockZ() + z)) {
                        continue;
                    }
                    var surface = game.world().surfaceAt(spawn.blockX() + x, spawn.blockZ() + z);
                    for (int dy = 8; dy >= -16; dy--) {
                        var at = new GameLocation(game.world(), spawn.blockX() + x + .5, spawn.blockY() + dy, spawn.blockZ() + z + .5);
                        if (available(at)) {
                            return at;
                        }
                    }
                    if (available(surface)) {
                        return surface;
                    }
                }
            }
        }
        throw new IllegalStateException("No unoccupied revive marker position near spawn");
    }

    boolean contains(GameLocation at) {
        return markers.values().stream().anyMatch(marker -> sameBlock(marker.at(), at));
    }

    private boolean available(GameLocation at) {
        return safe(at) && markers.values().stream().noneMatch(marker -> sameBlock(marker.at(), at));
    }

    private boolean safe(GameLocation at) {
        return at.blockY() > game.world().getMinHeight() && at.blockY() < game.world().getMaxHeight() - 1
                && game.protection.inside(at) && game.world().isChunkLoaded(at.blockX(), at.blockZ()) && (game.world().blockAt(at).getType().isAir() || (contains(at) && game.world().blockAt(at).getType() == Material.PLAYER_HEAD))
                && !game.world().blockAt(at).isLiquid() && game.world().blockAt(offset(at, 0, 1, 0)).isPassable()
                && !game.world().blockAt(offset(at, 0, 1, 0)).isLiquid()
                && game.world().blockAt(offset(at, 0, -1, 0)).getType().isOccluding()
                && game.world().blockAt(offset(at, 0, -1, 0)).getType() != Material.MAGMA_BLOCK;
    }

    @GameEventHandler
    public void interact(GameEvent<PlayerInteractEntityEvent> e) {
        UUID fallen = hitboxes.get(e.getRightClicked().uuid());
        if (fallen == null) {
            return;
        }
        e.setCancelled(true);
        var player = e.getPlayer();
        if (!game.running() || !game.living(player) || e.getHand() != EquipmentSlot.HAND) {
            return;
        }
        open(player, fallen);
    }

    @GameEventHandler
    public void interactBlock(GameEvent<PlayerInteractEvent> e) {
        if (!e.isRightClick() || e.getClickedBlock() == null) {
            return;
        }
        var at = e.getClickedBlock().getLocation();
        var marker = markers.values().stream().filter(value -> sameBlock(value.at(), at)).findFirst().orElse(null);
        if (marker == null) {
            return;
        }
        e.setCancelled(true);
        if (game.running() && game.living(e.getPlayer()) && e.getHand() == EquipmentSlot.HAND) {
            open(e.getPlayer(), marker.fallen());
        }
    }

    private void open(GamePlayer player, UUID fallen) {
        Marker marker = markers.get(fallen);
        var victim = game.playerManager().getPlayer(fallen);
        if (victim == null || !victim.isOnline()) {
            message(player, "This teammate must reconnect before revival.");
            return;
        }
        if (distanceSquared(player.getLocation(), marker.at()) > radiusSquared()) {
            return;
        }
        if (locks.containsKey(fallen) && !locks.get(fallen).equals(player.uuid())) {
            message(player, "A teammate is already reviving this player.");
            return;
        }
        if (attempts.containsKey(player.uuid())) {
            cancel(player.uuid());
        }
        int rows = Math.min(6, 1 + (cost() - 1) / 576);
        var menu = game.uiManager().newInventoryGui(rows, Component.text("Place rotten flesh to revive"))
                .acceptItems(item -> item.getType() == Material.ROTTEN_FLESH);
        var attempt = new Attempt(player.uuid(), fallen, menu);
        attempts.put(player.uuid(), attempt);
        locks.put(fallen, player.uuid());
        menu.onViewerClose(ignored -> complete(attempt));
        menu.open(player);
        message(player, "Cost: " + cost() + " rotten flesh. Close the inventory to revive.");
    }

    private static boolean sameBlock(GameLocation a, GameLocation b) {
        return a.blockX() == b.blockX() && a.blockY() == b.blockY() && a.blockZ() == b.blockZ();
    }

    private double radiusSquared() {
        double radius = SurvivalBalance.clamp(game.config().getDouble("revive.radius", 2.5), 1, 5);
        return radius * radius;
    }

    @GameEventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void damage(GameEvent<EntityDamageEvent> e) {
        if (e.getFinalDamage() > 0 && e.getEntity() instanceof GamePlayer player) {
            cancel(player.uuid());
        }
    }

    // placement and explosions trigger bounded marker recovery checks, rather than polling every marker
    @GameEventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void place(GameEvent<org.bukkit.event.block.BlockPlaceEvent> e) {
        terrainChanged(e.getBlockPlaced().getLocation());
    }

    @GameEventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void breakBlock(GameEvent<org.bukkit.event.block.BlockBreakEvent> e) {
        terrainChanged(e.getBlock().getLocation());
    }

    private void terrainChanged(GameLocation at) {
        if (markers.isEmpty()) {
            return;
        }
        // run once after the event has actually changed the terrain
        for (var marker : List.copyOf(markers.values())) {
            if (distanceSquared(at, marker.at()) < 9) {
                game.timeManager().newTimer(1).onFinish(timer -> relocate(marker.fallen())).start();
            }
        }
    }

    private void relocate(UUID id) {
        var marker = markers.get(id);
        if (marker == null || safe(marker.at())) {
            return;
        }
        var at = recoverable(marker.at());
        marker.restoreHead();
        var head = game.world().blockAt(at);
        var original = head.getBlockData();
        head.setType(Material.PLAYER_HEAD);
        head.setSkullProfile(marker.profile());
        marker.hitbox().teleport(at);
        marker.dust().teleport(offset(at, marker.dustOffset().x(), marker.dustOffset().y(), marker.dustOffset().z()));
        markers.put(id, new Marker(id, at, head, original, marker.profile(), marker.hitbox(), marker.dust(), marker.dustOffset()));
        var rescuer = locks.get(id);
        if (rescuer != null) {
            cancel(rescuer);
        }
    }

    private void complete(Attempt attempt) {
        if (!attempts.remove(attempt.rescuer(), attempt)) {
            return;
        }
        locks.remove(attempt.fallen());
        var items = attempt.menu().takeItems();
        attempt.menu().close();
        var player = game.playerManager().getPlayer(attempt.rescuer());
        var fallen = game.playerManager().getPlayer(attempt.fallen());
        var marker = markers.get(attempt.fallen());
        int required = cost();
        int deposited = items.stream().filter(i -> i.getType() == Material.ROTTEN_FLESH).mapToInt(GameItem::getAmount).sum();
        boolean valid = game.running() && game.living(player) && fallen != null && fallen.isOnline() && marker != null
                && distanceSquared(player.getLocation(), marker.at()) <= radiusSquared() && safe(marker.at()) && !game.participants.get(attempt.fallen()).alive;
        if (valid && deposited >= required && markers.remove(attempt.fallen(), marker)) {
            int remaining = required;
            for (var item : items) {
                if (item.getType() == Material.ROTTEN_FLESH) {
                    int consume = Math.min(remaining, item.getAmount());
                    item.setAmount(item.getAmount() - consume);
                    remaining -= consume;
                }
            }
            hitboxes.remove(marker.hitbox().uuid());
            marker.remove();
            successes++;
            var state = game.participants.get(attempt.fallen());
            state.alive = true;
            state.lastLocation = marker.at();
            game.participants.get(attempt.rescuer()).revives++;
            fallen.respawn(0, () -> {
                fallen.clearItems();
                fallen.clearExperience();
                fallen.setHealth(SurvivalBalance.clamp(game.config().getDouble("revive.health", 6), 1, 20));
                fallen.setFoodLevel((int) SurvivalBalance.clamp(game.config().getInt("revive.hunger", 6), 0, 20));
                fallen.setSaturation(0);
                game.protectBriefly(fallen);
                return marker.at();
            });
            game.uiManager().gameMessage(game.playerManager().getPlayers(), Component.text(fallen.name() + " has been revived.", NamedTextColor.GRAY));
        } else if (game.living(player)) {
            message(player, "Revive requires " + required + " rotten flesh. Deposits refunded.");
        }
        refund(player, marker, items);
    }

    private void refund(GamePlayer player, Marker marker, List<GameItem> items) {
        for (var item : items) {
            if (!item.isEmpty()) {
                if (game.living(player)) {
                    player.inventory().giveOrDrop(item);
                } else {
                    game.world().dropItem(marker == null ? game.world().getSpawnLocation() : marker.at(), item);
                }
            }
        }
    }

    private void message(GamePlayer player, String text) {
        game.uiManager().actionbar(player, Component.text(text, NamedTextColor.GRAY));
    }

    void cancel(UUID rescuer) {
        var attempt = attempts.remove(rescuer);
        if (attempt == null) {
            return;
        }
        locks.remove(attempt.fallen());
        var items = attempt.menu().takeItems();
        attempt.menu().close();
        refund(game.playerManager().getPlayer(rescuer), markers.get(attempt.fallen()), items);
    }

    void clear() {
        // refund deposits before removing temporary heads and their interaction entities
        for (UUID id : List.copyOf(attempts.keySet())) {
            cancel(id);
        }
        for (var marker : markers.values()) {
            marker.remove();
        }
        markers.clear();
        hitboxes.clear();
        locks.clear();
        successes = 0;
    }
}
