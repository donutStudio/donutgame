package com.donutsforlife11.donutgame.api.item;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import com.donutsforlife11.donutgame.internal.item.InventoryLayoutPlan;
import com.donutsforlife11.donutgame.internal.item.InventoryLayoutPlan.Placement;
import com.donutsforlife11.donutgame.api.player.GamePlayer;
import com.donutsforlife11.donutgame.api.game.GameModule;

public final class InventoryLayouts {
    private static final GameItemComponent<Integer> INDEX = GameItemComponents.integer("layout_index");
    private static final GameItemComponent<String> TEAM_MATERIAL = GameItemComponents.string("team_sync_material");
    private final GameModule game;
    private final String key;
    private final List<GameItem> identities = new ArrayList<>();
    private final Map<UUID, Map<Integer, Integer>> starts = new HashMap<>();

    public InventoryLayouts(GameModule game, String key) {
        this.game = game;
        this.key = "inventory_layout." + key;
        GameItem[] saved = game.storage().get(this.key + ".items", GameItem[].class);
        if (saved != null) {
            identities.addAll(List.of(saved));
        }
    }

    public void prepare(GamePlayer player) {
        // refresh the shared registry so simultaneous instances cannot assign the same index to different kits
        GameItem[] latest = game.storage().get(key + ".items", GameItem[].class);
        if (latest != null) {
            identities.clear();
            identities.addAll(List.of(latest));
        }
        Map<Integer, Integer> amounts = new HashMap<>();
        java.util.Set<Integer> used = new java.util.HashSet<>();
        Map<Integer, GameItem> kit = new LinkedHashMap<>();
        boolean changed = false;
        for (int slot = 0; slot <= 40; slot++) {
            GameItem item = player.inventory().get(slot);
            if (item == null || item.isEmpty()) {
                continue;
            }
            item.removeData(INDEX);
            GameItem canonical = canonical(item);
            int id = -1;
            // duplicate starting stacks get separate indices, while each player's matching kit reuses those indices
            for (int i = 0; i < identities.size(); i++) {
                GameItem identity = identities.get(i);
                GameItem comparable = item.getData(TEAM_MATERIAL) == null ? canonical(identity) : teamIdentity(identity);
                if (!used.contains(i) && comparable.getAmount() == canonical.getAmount() && comparable.isSimilar(canonical)) {
                    id = i;
                    break;
                }
            }
            if (id < 0) {
                id = identities.size();
                identities.add(canonical);
                changed = true;
            }
            used.add(id);
            item.setData(INDEX, id);
            kit.put(slot, item);
            amounts.merge(id, item.getAmount(), Integer::sum);
        }
        if (changed) {
            game.storage().set(key + ".items", identities.toArray(GameItem[]::new));
        }
        starts.put(player.uuid(), amounts);
        Placement[] layout = game.storage().player(player).get(key, Placement[].class);
        if (layout == null) {
            kit.forEach(player.inventory()::set);
            return;
        }
        // only rearrange this round's kit Saved items never create items or restore old kits
        List<InventoryLayoutPlan.Start> initial = new ArrayList<>();
        Map<Integer, GameItem> sources = new HashMap<>();
        kit.forEach((slot, item) -> {
            int id = item.getData(INDEX);
            sources.put(id, item);
            initial.add(new InventoryLayoutPlan.Start(id, slot, item.getAmount(), item.getMaxStackSize()));
        });
        List<Placement> compatible = new ArrayList<>();
        for (Placement entry : layout) {
            if (entry == null) {
                continue;
            }
            int id = entry.id();
            if (!sources.containsKey(id) && id >= 0 && id < identities.size()) {
                for (Map.Entry<Integer, GameItem> source : sources.entrySet()) {
                    if (source.getValue().getData(TEAM_MATERIAL) != null
                            && teamIdentity(identities.get(id)).isSimilar(canonical(source.getValue()))) {
                        id = source.getKey();
                        break;
                    }
                }
            }
            compatible.add(new Placement(id, entry.slot(), entry.count()));
        }
        List<Placement> result = InventoryLayoutPlan.restore(initial, compatible.toArray(Placement[]::new));
        player.clearItems();
        for (Placement entry : result) {
            GameItem item = new GameItem(sources.get(entry.id()).copyBukkitItem());
            item.setAmount(entry.count());
            player.inventory().set(entry.slot(), item);
        }
    }

    public void save(GamePlayer player) {
        Map<Integer, Integer> remaining = starts.remove(player.uuid());
        if (remaining == null) {
            return;
        }
        List<Placement> layout = new ArrayList<>();
        for (int slot = 0; slot <= 40; slot++) {
            GameItem item = player.inventory().get(slot);
            if (item == null) {
                continue;
            }
            Integer id = item.getData(INDEX);
            if (id == null) {
                continue;
            }
            int count = Math.min(item.getAmount(), remaining.getOrDefault(id, 0));
            if (count > 0) {
                layout.add(new Placement(id, slot, count));
                remaining.merge(id, -count, Integer::sum);
            }
        }
        if (!layout.isEmpty()) {
            game.storage().player(player).set(key, layout.toArray(Placement[]::new));
        }
    }

    public void saveAll() {
        game.playerManager().getPlayers().forEach(this::save);
    }

    private GameItem canonical(GameItem source) {
        GameItem item = new GameItem(source.copyBukkitItem());
        item.removeData(INDEX);
        if (GameItemComponents.hasTeamSync(item.copyBukkitItem()) || item.getData(TEAM_MATERIAL) != null) {
            return teamIdentity(item);
        }
        return item;
    }

    private GameItem teamIdentity(GameItem source) {
        GameItem item = new GameItem(source.copyBukkitItem());
        item.removeData(INDEX);
        item.removeData(TEAM_MATERIAL);
        item.removeData(GameItemComponents.TEAM_SYNC);
        // team colors are presentation; identical starting stacks share IDs across teams and players
        String name = item.getType().name();
        for (org.bukkit.DyeColor color : org.bukkit.DyeColor.values()) {
            if (!name.startsWith(color.name() + "_")) {
                continue;
            }
            org.bukkit.Material white = org.bukkit.Material.matchMaterial("WHITE_" + name.substring(color.name().length() + 1));
            if (white != null) {
                item.setType(white);
            }
            break;
        }
        item.unsetData(io.papermc.paper.datacomponent.DataComponentTypes.DYED_COLOR);
        return item;
    }

}
