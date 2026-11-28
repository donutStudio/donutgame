package com.donutsforlife11.donutgame.api.player;

import com.donutsforlife11.donutgame.Donutgame;
import org.bukkit.plugin.java.JavaPlugin;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import com.donutsforlife11.donutgame.api.item.GameItemComponents;

import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

// project GamePlayer's in-memory spectator state without persisting it
final class SpectatorSession {
    private static final int MENU_SLOT = 0;

    private final GamePlayer owner;
    private boolean closed;

    private SpectatorSession(GamePlayer owner) {
        this.owner = owner;
    }

    static SpectatorSession open(GamePlayer owner, Player player) {
        SpectatorSession session = new SpectatorSession(owner);
        session.apply(player);
        return session;
    }

    void close(Player player) {
        if (closed) {
            return;
        }
        closed = true;
        detach(player);
    }

    // remove the physical overlay on disconnect while retaining the logical spectator session
    void detach(Player player) {
        if (player == null) {
            return;
        }
        JavaPlugin.getPlugin(Donutgame.class).spectatorService().hideSpectator(player);
        removeMenuItem(player);
    }

    void apply(Player player) {
        if (closed || player == null || !owner.isOnline() || !owner.uuid().equals(player.getUniqueId())) {
            return;
        }
        // spectator restrictions are authoritative in memory and enforced by
        // SpectatorGuardEvents and SpectatorService enforce them without Bukkit invulnerability,
        // invisibility, pickup, or game-mode flags that can be serialized to player.dat
        player.setAllowFlight(true);
        player.setFlying(true);
        player.setFallDistance(0.0f);
        PlayerInventory inventory = player.getInventory();
        inventory.setStorageContents(new ItemStack[36]);
        inventory.setArmorContents(new ItemStack[4]);
        inventory.setExtraContents(new ItemStack[1]);
        inventory.setHeldItemSlot(MENU_SLOT);
        inventory.setItem(MENU_SLOT, menuItem());
        player.updateInventory();
        JavaPlugin.getPlugin(Donutgame.class).spectatorService().showSpectator(owner);
    }

    private void removeMenuItem(Player player) {
        for (int slot = 0; slot < player.getInventory().getSize(); slot++) {
            ItemStack item = player.getInventory().getItem(slot);
            if (GameItemComponents.isSpectatorMenu(item)) {
                player.getInventory().setItem(slot, null);
            }
        }
        player.updateInventory();
    }

    private static ItemStack menuItem() {
        ItemStack item = new ItemStack(Material.COMPASS);
        item.setData(DataComponentTypes.ITEM_NAME, Component.text("Spectator Menu", NamedTextColor.AQUA));
        item.editPersistentDataContainer(pdc -> pdc.set(GameItemComponents.SPECTATOR_MENU.key(), GameItemComponents.SPECTATOR_MENU.type(), "menu"));
        return item;
    }
}
