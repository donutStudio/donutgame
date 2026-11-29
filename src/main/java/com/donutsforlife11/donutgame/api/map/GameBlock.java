package com.donutsforlife11.donutgame.api.map;

import java.util.Objects;
import java.util.function.Consumer;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.Container;
import org.bukkit.loot.LootTable;
import org.bukkit.loot.Lootable;

import com.donutsforlife11.donutgame.api.item.GameLootTable;
import com.donutsforlife11.donutgame.api.item.GameLootTableHandle;

import com.donutsforlife11.donutgame.api.object.GameBlockType;

public final class GameBlock extends PaperBlockMethods {
    private final GameWorld world;
    private final long generation;
    private final int x;
    private final int y;
    private final int z;

    GameBlock(GameWorld world, long generation, int x, int y, int z) {
        this.world = Objects.requireNonNull(world, "world");
        this.generation = generation;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    GameBlock(GameWorld world, long generation, Block block) {
        this(world, generation, block.getX(), block.getY(), block.getZ());
    }

    public GameWorld world() {
        return world;
    }

    public float hardness() {
        return block().getType().getHardness();
    }

    // vanilla tool speed, including item components/enchantments
    public float toolDestroySpeed(com.donutsforlife11.donutgame.api.item.GameItem tool) {
        return tool == null ? 1 : block().getDestroySpeed(tool.copyBukkitItem());
    }

    public boolean canHarvest(com.donutsforlife11.donutgame.api.item.GameItem tool) {
        var hand = tool == null ? new org.bukkit.inventory.ItemStack(Material.AIR) : tool.copyBukkitItem();
        return block().isValidTool(hand);
    }

    // native loot rules handle required tool tiers, silk touch, fortune and block contents
    public void destroy(boolean drops, com.donutsforlife11.donutgame.api.item.GameItem tool) {
        var hand = tool == null ? new org.bukkit.inventory.ItemStack(Material.AIR) : tool.copyBukkitItem();
        if (drops && block().isValidTool(hand)) {
            block().breakNaturally(hand, true, false, true);
        } else {
            destroy(false);
        }
    }

    public boolean isContainer() {
        return block().getState() instanceof Container;
    }

    public void addItems(java.util.List<com.donutsforlife11.donutgame.api.item.GameItem> items) {
        editState(Container.class, container -> {
            for (var item : items) {
                container.getSnapshotInventory().addItem(item.copyBukkitItem());
            }
        });
    }

    // client crack overlay A stable source id allows independent animations
    public void showDamage(float progress, int sourceId, java.util.Collection<com.donutsforlife11.donutgame.api.player.GamePlayer> viewers) {
        var at = block().getLocation();
        for (var viewer : viewers) {
            com.donutsforlife11.donutgame.internal.game.GameScope.requirePlayer(world.owner(), viewer);
            var player = com.donutsforlife11.donutgame.api.player.GamePlayerHandle.bukkitPlayer(viewer);
            if (player != null && player.getWorld() == at.getWorld() && player.getLocation().distanceSquared(at) < 4096) {
                player.sendBlockDamage(at, Math.max(0, Math.min(1, progress)), sourceId);
            }
        }
    }

    public void playHitEffect() {
        var block = block();
        var at = block.getLocation().add(.5, .5, .5);
        at.getWorld().playSound(at, block.getBlockData().getSoundGroup().getHitSound(), .65f, .85f);
        at.getWorld().spawnParticle(org.bukkit.Particle.BLOCK, at, 3, .2, .2, .2, block.getBlockData());
    }

    public void destroy(boolean drops) {
        var block = block();
        if (drops) {
            block.breakNaturally();
        } else {
            var center = block.getLocation().add(.5, .5, .5);
            block.getWorld().playSound(center, block.getBlockData().getSoundGroup().getBreakSound(), 1, 1);
            block.getWorld().spawnParticle(org.bukkit.Particle.BLOCK, center, 12, .3, .3, .3, block.getBlockData());
            block.setType(org.bukkit.Material.AIR, true);
        }
    }

    public GameLocation getLocation() {
        world.requireCurrentGeneration(generation, "GameBlock");
        return new GameLocation(world, x, y, z);
    }

    public boolean is(Material material) {
        return material != null && getType() == material;
    }

    public boolean is(GameBlockType type) {
        return type != null && is(type.material());
    }

    public void setType(GameBlockType type) {
        setType(Objects.requireNonNull(type, "type").material());
    }

    private <S extends BlockState> void editState(Class<S> stateType, Consumer<? super S> editor) {
        Objects.requireNonNull(stateType, "stateType");
        Objects.requireNonNull(editor, "editor");
        BlockState state = block().getState();
        if (!stateType.isInstance(state)) {
            throw new IllegalStateException("Block at " + x + ", " + y + ", " + z + " is not a " + stateType.getSimpleName() + ".");
        }
        editor.accept(stateType.cast(state));
        state.update(true, false);
    }

    public void setSkullProfile(com.destroystokyo.paper.profile.PlayerProfile profile) {
        editState(org.bukkit.block.Skull.class, skull -> skull.setPlayerProfile(profile));
    }

    // scoped parts of a passage Door halves are edited together; other openables have one part
    public java.util.List<GameBlock> passageParts() {
        var data = getBlockData();
        if (!(data instanceof org.bukkit.block.data.Openable)) {
            return java.util.List.of();
        }
        if (data instanceof org.bukkit.block.data.type.Door door) {
            var at = getLocation();
            int dy = door.getHalf() == org.bukkit.block.data.Bisected.Half.BOTTOM ? 1 : -1;
            var other = world.blockAt(new GameLocation(world, at.x(), at.y() + dy, at.z()));
            if (other.getType() == getType()) {
                return java.util.List.of(this, other);
            }
        }
        return java.util.List.of(this);
    }

    public void setOpen(boolean open) {
        if (getBlockData() instanceof org.bukkit.block.data.Openable data && data.isOpen() != open) {
            data.setOpen(open);
            setBlockData(data);
        }
    }

    public void clearInventory() {
        editState(Container.class, container -> container.getSnapshotInventory().clear());
    }

    public void setLootTable(GameLootTable lootTable) {
        setLootTable(lootTable, 0L);
    }

    // assign an existing server loot table (including built-in Minecraft tables)
    public void setLootTable(org.bukkit.NamespacedKey key, long seed) {
        var table = org.bukkit.Bukkit.getLootTable(Objects.requireNonNull(key, "key"));
        if (table == null) {
            throw new IllegalArgumentException("Unknown loot table: " + key);
        }
        editState(BlockState.class, state -> {
            if (!(state instanceof Lootable lootable)) {
                throw new IllegalStateException("Block is not lootable");
            }
            if (state instanceof Container container) {
                container.getSnapshotInventory().clear();
            }
            lootable.setLootTable(table);
            lootable.setSeed(seed);
        });
    }

    public void setLootTable(GameLootTable lootTable, long seed) {
        LootTable resolved = GameLootTableHandle.resolve(lootTable, world);
        editState(BlockState.class, state -> {
            if (!(state instanceof Lootable lootable)) {
                throw new IllegalStateException("Block at " + x + ", " + y + ", " + z + " cannot use a loot table.");
            }
            if (state instanceof Container container) {
                container.getSnapshotInventory().clear();
            }
            lootable.setLootTable(resolved);
            lootable.setSeed(seed);
        });
    }

    Block block() {
        return world.requireBukkitWorld(generation).getBlockAt(x, y, z);
    }
}
