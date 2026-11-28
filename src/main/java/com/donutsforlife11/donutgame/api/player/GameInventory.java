package com.donutsforlife11.donutgame.api.player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import com.donutsforlife11.donutgame.api.item.GameItem;
import com.donutsforlife11.donutgame.api.item.GameItemComponents;
import com.donutsforlife11.donutgame.api.item.GameItemType;
import com.donutsforlife11.donutgame.internal.game.GameScope;

// the playing inventory remains authoritative while the player is offline or spectating
public final class GameInventory {
    public static final int STORAGE_SIZE = 36;
    public static final int HOTBAR_SIZE = 9;
    public static final int SIZE = 41;

    private final GamePlayer owner;
    private final PlayerSnapshot state;

    GameInventory(GamePlayer owner, PlayerSnapshot state) {
        this.owner = owner;
        this.state = state;
    }

    public List<GameItem> contents() {
        return contents(STORAGE_SIZE);
    }

    public List<GameItem> hotbar() {
        return contents(HOTBAR_SIZE);
    }

    private List<GameItem> contents(int size) {
        Player player = owner.visiblePlayer();
        if (player != null) {
            state.inventory = PlayerSnapshot.cloneItems(player.getInventory().getStorageContents());
        }
        List<GameItem> items = new ArrayList<>(size);
        for (int slot = 0; slot < size; slot++) {
            items.add(GameItem.from(state.inventory[slot]));
        }
        return Collections.unmodifiableList(items);
    }

    public GameItem get(int slot) {
        checkSlot(slot, SIZE);
        if (slot >= STORAGE_SIZE) {
            return getItem(equipmentSlot(slot));
        }
        Player player = owner.visiblePlayer();
        if (player != null) {
            state.inventory[slot] = copy(player.getInventory().getItem(slot));
        }
        return GameItem.from(state.inventory[slot]);
    }

    public void set(int slot, GameItem item) {
        requireOwner();
        checkSlot(slot, SIZE);
        if (slot >= STORAGE_SIZE) {
            setItem(equipmentSlot(slot), item);
            return;
        }
        ItemStack stack = normalize(item);
        state.inventory[slot] = copy(stack);
        Player player = owner.visiblePlayer();
        if (player != null) {
            player.getInventory().setItem(slot, copy(stack));
            player.updateInventory();
        }
    }

    public GameItem getHotbar(int slot) {
        checkSlot(slot, HOTBAR_SIZE);
        return get(slot);
    }

    public void setHotbar(int slot, GameItem item) {
        checkSlot(slot, HOTBAR_SIZE);
        set(slot, item);
    }

    public void give(GameItemType item) {
        if (item != null) {
            give(item.create());
        }
    }

    public void give(GameItem item) {
        give(item, false);
    }

    public void giveOrDrop(GameItem item) {
        give(item, true);
    }

    private void give(GameItem item, boolean dropOverflow) {
        requireOwner();
        if (item == null) {
            return;
        }
        ItemStack stack = normalize(item);
        Player player = owner.visiblePlayer();
        if (player == null) {
            state.addItem(stack);
            return;
        }
        var overflow = player.getInventory().addItem(stack);
        if (dropOverflow) {
            for (ItemStack remainder : overflow.values()) {
                player.getWorld().dropItemNaturally(player.getLocation(), remainder);
            }
        }
        player.updateInventory();
        owner.capturePlayingState(player);
    }

    public void clear() {
        clear(null);
    }

    public void clear(GameItem matching) {
        requireOwner();
        ItemStack match = matching == null ? null : matching.copyBukkitItem();
        state.clearItems(item -> match == null || item != null && item.isSimilar(match));
        Player player = owner.visiblePlayer();
        if (player != null) {
            ItemStack[] items = player.getInventory().getContents();
            for (int slot = 0; slot < items.length; slot++) {
                if (match == null || items[slot] != null && items[slot].isSimilar(match)) {
                    items[slot] = null;
                }
            }
            player.getInventory().setContents(items);
            player.updateInventory();
            owner.capturePlayingState(player);
        }
    }

    void setItem(EquipmentSlot slot, GameItem item) {
        requireOwner();
        Objects.requireNonNull(slot, "slot");
        ItemStack stack = normalize(item);
        Player player = owner.visiblePlayer();
        if (player != null) {
            state.heldItemSlot = player.getInventory().getHeldItemSlot();
            player.getInventory().setItem(slot, stack);
            player.updateInventory();
        }
        state.setItem(slot, stack);
    }

    GameItem getItem(EquipmentSlot slot) {
        Objects.requireNonNull(slot, "slot");
        Player player = owner.visiblePlayer();
        return GameItem.from(player == null ? state.getItem(slot) : player.getInventory().getItem(slot));
    }

    private ItemStack normalize(GameItem item) {
        return item == null ? null : GameItemComponents.normalize(owner, item.copyBukkitItem());
    }

    private void requireOwner() {
        GameScope.requireActive(owner.module());
        GameScope.requirePlayer(owner.module(), owner);
    }

    private static ItemStack copy(ItemStack item) {
        return item == null ? null : item.clone();
    }

    private static void checkSlot(int slot, int size) {
        if (slot < 0 || slot >= size) {
            throw new IllegalArgumentException("Inventory slot must be between 0 and " + (size - 1));
        }
    }

    private static EquipmentSlot equipmentSlot(int slot) {
        return switch (slot) {
        case 36 -> EquipmentSlot.FEET;
        case 37 -> EquipmentSlot.LEGS;
        case 38 -> EquipmentSlot.CHEST;
        case 39 -> EquipmentSlot.HEAD;
        case 40 -> EquipmentSlot.OFF_HAND;
        default -> throw new IllegalArgumentException("Not an equipment slot: " + slot);
        };
    }
}
