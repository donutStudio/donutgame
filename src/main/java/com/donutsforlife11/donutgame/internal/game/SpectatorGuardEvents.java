package com.donutsforlife11.donutgame.internal.game;

import com.donutsforlife11.donutgame.api.game.GameModule;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;

import com.donutsforlife11.donutgame.api.map.GameLocation;
import com.donutsforlife11.donutgame.api.map.GameLocationHandle;
import com.donutsforlife11.donutgame.api.player.GamePlayer;
import com.donutsforlife11.donutgame.api.player.PlayerManagerHandle;

public class SpectatorGuardEvents implements Listener {
    private final ModuleService moduleService;

    public SpectatorGuardEvents(ModuleService moduleService) {
        this.moduleService = moduleService;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommandGameMode(org.bukkit.event.player.PlayerGameModeChangeEvent event) {
        if (!event.getCause().name().equals("COMMAND")) {
            return;
        }
        var game = moduleService.getGameOfPlayer(event.getPlayer());
        if (game == null) {
            return;
        }
        var player = PlayerManagerHandle.getPlayer(game.playerManager(), event.getPlayer());
        if (player == null) {
            return;
        }
        var mode = event.getNewGameMode();
        org.bukkit.Bukkit.getScheduler().runTask(org.bukkit.plugin.java.JavaPlugin.getPlugin(com.donutsforlife11.donutgame.Donutgame.class), () -> {
            if (!game.acceptsLiveOperations() || !player.isOnline()) {
                return;
            }
            player.setSpectator(mode == org.bukkit.GameMode.SPECTATOR);
            if (mode != org.bukkit.GameMode.SPECTATOR) {
                player.setGameMode(mode);
            }
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventBlockBreak(BlockBreakEvent event) {
        if (isSpectator(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventBlockPlace(BlockPlaceEvent event) {
        if (isSpectator(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventBucketEmpty(PlayerBucketEmptyEvent event) {
        if (isSpectator(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventBucketFill(PlayerBucketFillEvent event) {
        if (isSpectator(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventInteract(PlayerInteractEvent event) {
        if (!isSpectator(event.getPlayer())) {
            return;
        }
        event.setCancelled(true);
        event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        event.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventPhysicalInteract(PlayerInteractEvent event) {
        if (event.getAction() == Action.PHYSICAL && isSpectator(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventEntityInteract(PlayerInteractEntityEvent event) {
        if (isSpectator(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventContainerOpen(InventoryOpenEvent event) {
        if (event.getInventory().getHolder() instanceof SpectatorMenuEvents.MenuHolder) {
            return;
        }
        if (event.getPlayer() instanceof Player player && isSpectator(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventInventoryClick(InventoryClickEvent event) {
        if (event.getInventory().getHolder() instanceof SpectatorMenuEvents.MenuHolder) {
            return;
        }
        if (event.getWhoClicked() instanceof Player player && isSpectator(player) && !isHotbarSelection(event)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventInventoryDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof SpectatorMenuEvents.MenuHolder) {
            return;
        }
        if (event.getWhoClicked() instanceof Player player && isSpectator(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventSwapHands(PlayerSwapHandItemsEvent event) {
        if (isSpectator(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventItemDrop(PlayerDropItemEvent event) {
        if (isSpectator(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventItemPickup(EntityPickupItemEvent event) {
        if (event.getEntity() instanceof Player player && isSpectator(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        var game = moduleService.getGameOfPlayer(player);
        GamePlayer protectedPlayer = game == null ? null : PlayerManagerHandle.getPlayer(game.playerManager(), player);
        if (protectedPlayer != null && (protectedPlayer.isSpectator() || protectedPlayer.isInvulnerable())) {
            event.setCancelled(true);
            player.setFireTicks(0);
            player.setFallDistance(0.0f);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void preventAttacks(EntityDamageByEntityEvent event) {
        Player attacker = attackingPlayer(event);
        if (attacker != null && isSpectator(attacker)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void rescueSpectatorsFromVoid(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        GamePlayer spectator = spectator(player);
        if (spectator == null) {
            return;
        }
        player.setFallDistance(0.0f);
        World world = player.getWorld();
        if (event.getTo().getY() >= world.getMinHeight()) {
            return;
        }
        GameLocation spawnPoint = spectator.spawnPoint();
        Location destination = spawnPoint == null ? world.getSpawnLocation() : GameLocationHandle.toBukkit(spawnPoint, spectator.world());
        player.teleport(destination);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventTarget(org.bukkit.event.entity.EntityTargetEvent event) {
        if (event.getTarget() instanceof Player player && isSpectator(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventPathfinding(com.destroystokyo.paper.event.entity.EntityPathfindEvent event) {
        if (event.getTargetEntity() instanceof Player player && isSpectator(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventExperience(org.bukkit.event.player.PlayerExpChangeEvent event) {
        if (isSpectator(event.getPlayer())) {
            event.setAmount(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventProjectileCollision(org.bukkit.event.entity.ProjectileHitEvent event) {
        if (event.getHitEntity() instanceof Player player && isSpectator(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventSculk(org.bukkit.event.block.BlockReceiveGameEvent event) {
        if (event.getEntity() instanceof Player player && isSpectator(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventArmorStand(org.bukkit.event.player.PlayerArmorStandManipulateEvent event) {
        if (isSpectator(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventFishing(org.bukkit.event.player.PlayerFishEvent event) {
        if (isSpectator(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventProjectileContact(com.destroystokyo.paper.event.entity.ProjectileCollideEvent event) {
        if (event.getCollidedWith() instanceof Player player && isSpectator(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventInsideBlock(io.papermc.paper.event.entity.EntityInsideBlockEvent event) {
        if (event.getEntity() instanceof Player player && isSpectator(player)) {
            event.setCancelled(true);
        }
    }

    private boolean isSpectator(Player player) {
        return spectator(player) != null;
    }

    private boolean isHotbarSelection(InventoryClickEvent event) {
        return event.getClick() == ClickType.NUMBER_KEY || event.getAction() == InventoryAction.HOTBAR_SWAP;
    }

    private GamePlayer spectator(Player player) {
        GameModule game = moduleService.getGameOfPlayer(player);
        GamePlayer gamePlayer = game == null ? null : PlayerManagerHandle.getPlayer(game.playerManager(), player);
        return gamePlayer != null && gamePlayer.isSpectator() ? gamePlayer : null;
    }

    private Player attackingPlayer(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        if (damager instanceof Player player) {
            return player;
        }
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player player) {
            return player;
        }
        return null;
    }
}
