package com.donutsforlife11.zombiesurvival;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.event.world.StructureGrowEvent;
import com.donutsforlife11.donutgame.api.event.*;
import com.donutsforlife11.donutgame.api.map.*;
import static com.donutsforlife11.zombiesurvival.ZombieSurvival.offset;

// one policy for players, generation, enemy mining and indirect changes
final class ZombieSurvivalProtection {
    private final ZombieSurvival game;
    private List<GameRegion> playable = List.of(), protectedRegions = List.of(), noGeneration = List.of();
    private Set<Material> blacklist = Set.of();

    ZombieSurvivalProtection(ZombieSurvival game) {
        this.game = game;
    }

    void configure() {
        playable = game.world().getRegions("playable");
        protectedRegions = game.world().getRegions("protected");
        noGeneration = game.world().getRegions("no_generation");
        var blocked = EnumSet.noneOf(Material.class);
        for (String name : game.config().getStringList("block_breaking.blacklist")) {
            Material material = Material.matchMaterial(name);
            if (material == null) {
                throw new IllegalArgumentException("Unknown blacklisted block: " + name);
            }
            blocked.add(material);
        }
        blacklist = blocked;
    }

    boolean inside(GameLocation p) {
        return p.y() >= game.world().getMinHeight() && p.y() < game.world().getMaxHeight() && playable.stream().anyMatch(r -> r.contains(p));
    }

    boolean canModify(GameBlock block) {
        var at = block.getLocation();
        return (game.revives == null || !game.revives.contains(at)) && inside(at) && game.world().isChunkLoaded(at.blockX(), at.blockZ()) && !blacklist.contains(block.getType()) && block.hardness() >= 0
                && protectedRegions.stream().noneMatch(r -> r.contains(at));
    }

    boolean canGenerate(GameBlock block) {
        return canModify(block) && noGeneration.stream().noneMatch(r -> r.contains(block.getLocation()));
    }

    private boolean deny(GameBlock block) {
        return !game.running() || !canModify(block);
    }

    @GameEventHandler
    public void breaking(GameEvent<BlockBreakEvent> e) {
        if (deny(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void place(GameEvent<BlockPlaceEvent> e) {
        if (deny(e.getBlockPlaced())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void multiPlace(GameEvent<BlockMultiPlaceEvent> e) {
        if (e.getModifiedBlocks().stream().anyMatch(this::deny)) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void entityExplosion(GameEvent<EntityExplodeEvent> e) {
        e.removeBlocksIf(this::deny);
    }

    @GameEventHandler
    public void blockExplosion(GameEvent<BlockExplodeEvent> e) {
        e.removeBlocksIf(this::deny);
    }

    @GameEventHandler
    public void burn(GameEvent<BlockBurnEvent> e) {
        if (deny(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void ignite(GameEvent<BlockIgniteEvent> e) {
        if (deny(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void spread(GameEvent<BlockSpreadEvent> e) {
        if (deny(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void grow(GameEvent<BlockGrowEvent> e) {
        if (deny(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void form(GameEvent<BlockFormEvent> e) {
        if (deny(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void fade(GameEvent<BlockFadeEvent> e) {
        if (deny(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void decay(GameEvent<LeavesDecayEvent> e) {
        if (deny(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void flow(GameEvent<BlockFromToEvent> e) {
        if (deny(e.getBlock()) || deny(e.getToBlock())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void entityBlock(GameEvent<EntityChangeBlockEvent> e) {
        if (deny(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void tree(GameEvent<StructureGrowEvent> e) {
        if (e.getModifiedBlocks().stream().anyMatch(this::deny)) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void fertilize(GameEvent<BlockFertilizeEvent> e) {
        if (e.getModifiedBlocks().stream().anyMatch(this::deny)) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void pistonExtend(GameEvent<BlockPistonExtendEvent> e) {
        piston(e);
    }

    @GameEventHandler
    public void pistonRetract(GameEvent<BlockPistonRetractEvent> e) {
        piston(e);
    }

    private void piston(GameEvent<?> e) {
        BlockFace d = e.getDirection();
        var head = game.world().blockAt(offset(e.getBlock().getLocation(), d.getModX(), d.getModY(), d.getModZ()));
        if (deny(e.getBlock()) || deny(head)) {
            e.setCancelled(true);
            return;
        }
        for (var block : e.getModifiedBlocks()) {
            // both directions also protect retracting sticky pistons at region edges
            if (deny(block) || deny(game.world().blockAt(offset(block.getLocation(), d.getModX(), d.getModY(), d.getModZ())))
                    || deny(game.world().blockAt(offset(block.getLocation(), -d.getModX(), -d.getModY(), -d.getModZ())))) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @GameEventHandler
    public void emptyBucket(GameEvent<PlayerBucketEmptyEvent> e) {
        if (deny(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void fillBucket(GameEvent<PlayerBucketFillEvent> e) {
        if (deny(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @GameEventHandler
    public void portal(GameEvent<PlayerPortalEvent> e) {
        e.setCancelled(true);
    }

    @GameEventHandler
    public void entityPortal(GameEvent<EntityPortalEvent> e) {
        e.setCancelled(true);
    }

    @GameEventHandler
    public void move(GameEvent<PlayerMoveEvent> e) {
        if (!e.hasChangedBlock() || e.getPlayer().isSpectator()) {
            return;
        }
        if (!inside(e.getTo())) {
            e.setTo(inside(e.getFrom()) ? e.getFrom() : game.world().getSpawnLocation());
        }
    }

    @GameEventHandler
    public void spawn(GameEvent<CreatureSpawnEvent> e) {
        switch (e.getSpawnReason()) {
        case NATURAL, CHUNK_GEN, REINFORCEMENTS, PATROL, RAID, VILLAGE_INVASION, NETHER_PORTAL, SPAWNER -> e.setCancelled(true);
        default -> {
        } // breeding, eggs, custom spawns and player-created golems remain vanilla
        }
    }
}
