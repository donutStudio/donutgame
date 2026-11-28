package com.donutsforlife11.donutgame.api.ui;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import org.bukkit.Bukkit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.java.JavaPlugin;
import com.donutsforlife11.donutgame.Donutgame;
import com.donutsforlife11.donutgame.api.item.GameItem;
import com.donutsforlife11.donutgame.api.player.GamePlayer;
import com.donutsforlife11.donutgame.api.player.GamePlayerHandle;
import com.donutsforlife11.donutgame.api.game.GameModule;
import com.donutsforlife11.donutgame.internal.game.GameScope;
import net.kyori.adventure.text.Component;

public final class GameInventoryGui implements InventoryHolder, Listener {
    private final GameModule module;
    private final Inventory inventory;

    public record Click(boolean right, boolean shift) {
    }

    private final Map<Integer, BiConsumer<GamePlayer, Click>> actions = new HashMap<>();
    private boolean closed;
    private final Runnable onClose;
    private java.util.function.Predicate<GameItem> accepted;
    private java.util.function.Consumer<GamePlayer> viewerClosed;
    private java.util.UUID closingViewer;

    // turn this menu into a deposit inventory; ordinary vanilla inventory transfers are retained
    public GameInventoryGui acceptItems(java.util.function.Predicate<GameItem> accepted) {
        GameScope.requireActive(module);
        this.accepted = java.util.Objects.requireNonNull(accepted);
        return this;
    }

    public GameInventoryGui onViewerClose(java.util.function.Consumer<GamePlayer> callback) {
        GameScope.requireActive(module);
        viewerClosed = java.util.Objects.requireNonNull(callback);
        return this;
    }

    // atomically remove and return deposited items
    public java.util.List<GameItem> takeItems() {
        GameScope.requireActive(module);
        var result = new java.util.ArrayList<GameItem>();
        for (var stack : inventory.getContents()) {
            if (stack != null && !stack.isEmpty()) {
                result.add(GameItem.from(stack));
            }
        }
        inventory.clear();
        return result;
    }

    @EventHandler
    public void viewerClosed(org.bukkit.event.inventory.InventoryCloseEvent event) {
        if (event.getInventory() != inventory || viewerClosed == null || !module.acceptsLiveOperations()) {
            return;
        }
        var player = module.playerManager().getPlayer(event.getPlayer().getUniqueId());
        if (player != null) {
            var previous = closingViewer;
            closingViewer = player.uuid();
            try {
                viewerClosed.accept(player);
            } finally {
                closingViewer = previous;
            }
        }
    }

    private boolean accepts(org.bukkit.inventory.ItemStack stack) {
        return stack == null || stack.isEmpty() || accepted.test(GameItem.from(stack));
    }

    GameInventoryGui(GameModule module, int rows, Component title, java.util.function.Consumer<GameInventoryGui> onClose) {
        if (rows < 1 || rows > 6) {
            throw new IllegalArgumentException("Chest menus need 1 to 6 rows.");
        }
        this.module = module;
        this.onClose = () -> onClose.accept(this);
        inventory = Bukkit.createInventory(this, rows * 9, title);
        Bukkit.getPluginManager().registerEvents(this, JavaPlugin.getPlugin(Donutgame.class));
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    public GameInventoryGui setItem(int slot, GameItem item, BiConsumer<GamePlayer, Click> action) {
        GameScope.requireActive(module);
        if (closed) {
            throw new IllegalStateException("Menu is closed.");
        }
        inventory.setItem(slot, item == null ? null : item.copyBukkitItem());
        if (action == null) {
            actions.remove(slot);
        } else {
            actions.put(slot, action);
        }
        return this;
    }

    public void open(GamePlayer player) {
        GameScope.requirePlayer(module, player);
        if (closed) {
            throw new IllegalStateException("Menu is closed.");
        }
        var online = GamePlayerHandle.bukkitPlayer(player);
        if (online != null) {
            online.openInventory(inventory);
        }
    }

    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        for (var viewer : java.util.List.copyOf(inventory.getViewers())) {
            if (!viewer.getUniqueId().equals(closingViewer)) {
                viewer.closeInventory();
            }
        }
        actions.clear();
        HandlerList.unregisterAll(this);
        onClose.run();
    }

    void closeViewer(org.bukkit.entity.Player player) {
        if (inventory.getViewers().contains(player)) {
            player.closeInventory();
        }
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        if (event.getView().getTopInventory() != inventory) {
            return;
        }
        if (accepted != null && !closed && module.acceptsLiveOperations() && module.playerManager().getPlayer(event.getWhoClicked().getUniqueId()) != null) {
            boolean top = event.getRawSlot() >= 0 && event.getRawSlot() < inventory.getSize();
            boolean valid = switch (event.getAction()) {
            case PLACE_ALL, PLACE_ONE, PLACE_SOME, SWAP_WITH_CURSOR -> !top || accepts(event.getCursor());
            case MOVE_TO_OTHER_INVENTORY -> top || accepts(event.getCurrentItem());
            case HOTBAR_SWAP, HOTBAR_MOVE_AND_READD ->
                !top || accepts(event.getHotbarButton() >= 0 ? event.getWhoClicked().getInventory().getItem(event.getHotbarButton())
                        : event.getWhoClicked().getInventory().getItemInOffHand());
            case CLONE_STACK, UNKNOWN -> false;
            default -> true;
            };
            if (!valid) {
                event.setCancelled(true);
            }
            return;
        }
        // cancel the whole view, including shift clicks and number-key transfers from the player's inventory
        event.setCancelled(true);
        if (closed || !module.acceptsLiveOperations()) {
            return;
        }
        GamePlayer player = module.playerManager().getPlayer(event.getWhoClicked().getUniqueId());
        var action = actions.get(event.getRawSlot());
        if (player != null && action != null && (event.isLeftClick() || event.isRightClick())) {
            Click click = new Click(event.isRightClick(), event.isShiftClick());
            // run after inventory dispatch so callbacks can safely close or replace a menu
            module.timeManager().newTimer(1).onFinish(ignored -> {
                if (!closed && player.isOnline()) {
                    action.accept(player, click);
                }
            }).start();
        }
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory() != inventory) {
            return;
        }
        if (accepted != null && !closed && module.acceptsLiveOperations() && module.playerManager().getPlayer(event.getWhoClicked().getUniqueId()) != null) {
            if (event.getNewItems().entrySet().stream().anyMatch(e -> e.getKey() < inventory.getSize() && !accepts(e.getValue()))) {
                event.setCancelled(true);
            }
        } else {
            event.setCancelled(true);
        }
    }
}
