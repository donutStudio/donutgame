package com.donutsforlife11.zombiesurvival;

import java.util.*;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.*;
import org.bukkit.inventory.EquipmentSlot;
import com.donutsforlife11.donutgame.api.entity.*;
import com.donutsforlife11.donutgame.api.event.*;
import com.donutsforlife11.donutgame.api.map.*;
import com.donutsforlife11.donutgame.api.player.GamePlayer;
import static com.donutsforlife11.zombiesurvival.ZombieSurvival.*;

// shared block damage, bounded active work and native movement outside short mining pauses
final class ZombieSurvivalBlockBreaking {
    private record Key(int x, int y, int z) {
        static Key of(GameBlock block) {
            var at = block.getLocation();
            return new Key(at.blockX(), at.blockY(), at.blockZ());
        }
    }

    private static final class Damage {
        final GameBlock block;
        final String data;
        final int source;
        final Map<UUID, GameEntity> attackers = new HashMap<>();
        double progress;
        int lastAttack, lastTick;

        Damage(GameBlock block, int source, int now) {
            this.block = block;
            data = block.getBlockData().getAsString();
            this.source = source;
            lastAttack = lastTick = now;
        }
    }

    private final ZombieSurvival game;
    private final Map<Key, Damage> damaged = new HashMap<>();
    private final Map<UUID, Key> assignments = new HashMap<>();
    private int nextSource = 1_000_000;

    ZombieSurvivalBlockBreaking(ZombieSurvival game) {
        this.game = game;
    }

    static double breachEfficiency(GameEntity mob) {
        return switch (mob.getType()) {
            case ZOMBIE, HUSK, DROWNED, ZOMBIE_VILLAGER, ZOMBIFIED_PIGLIN, ZOGLIN -> 1;
            case SPIDER, CAVE_SPIDER -> .7;
            default -> .4;
        };
    }

    boolean obstruct(GameEntity mob, GamePlayer target) {
        if (!game.config().getBoolean("block_breaking.enabled", true)) {
            return false;
        }
        Key current = assignments.get(mob.uuid());
        if (current != null) {
            Damage damage = damaged.get(current);
            if (damage != null && validAttacker(mob, damage.block)) {
                return true;
            }
            release(mob.uuid());
        }
        if (damaged.size() >= Math.max(1, Math.min(80, game.config().getInt("block_breaking.max_active_blocks", 20)))) {
            return false;
        }
        var at = mob.getLocation();
        var goal = target.getLocation();
        var eye = offset(at, 0, 1, 0);
        var direction = new org.bukkit.util.Vector(goal.x() - eye.x(), goal.y() + .7 - eye.y(), goal.z() - eye.z());
        GameBlock candidate = null;
        if (direction.lengthSquared() > .01) {
            candidate = game.world().rayTraceBlocks(eye, direction.normalize(), 3);
        }
        if (candidate == null || !mineable(candidate) || !accessible(eye, candidate)) {
            candidate = alternative(at, goal, eye);
        }
        if (candidate == null) {
            return false;
        }
        Key key = Key.of(candidate);
        var selected = candidate;
        var damage = damaged.computeIfAbsent(key, ignored -> new Damage(selected, nextSource++, game.ticks));
        damage.attackers.put(mob.uuid(), mob);
        assignments.put(mob.uuid(), key);
        // stop only navigation, leaving melee, swimming and all vanilla AI enabled
        mob.stopNavigation();
        return true;
    }

    private GameBlock alternative(GameLocation at, GameLocation goal, GameLocation eye) {
        GameBlock best = null;
        double score = Double.MAX_VALUE;
        // only neighboring cells within arm reach Digging down is allowed only near a lower target
        boolean digDown = goal.y() < at.y() - 1 && Math.abs(goal.x() - at.x()) < 6 && Math.abs(goal.z() - at.z()) < 6;
        double dx = goal.x() - at.x(), dz = goal.z() - at.z();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = digDown ? -1 : 0; y <= 2; y++) {
                    if (y >= 0 && (x * dx + z * dz < -.1 || x == 0 && z == 0 && y < 2)) {
                        continue;
                    }
                    var block = game.world().blockAt(new GameLocation(game.world(), at.blockX() + x, at.blockY() + y, at.blockZ() + z));
                    if (!mineable(block) || !accessible(eye, block)) {
                        continue;
                    }
                    var center = offset(block.getLocation(), .5, .5, .5);
                    double value = distanceSquared(center, goal) + distanceSquared(center, eye) * 2;
                    if (value < score) {
                        score = value;
                        best = block;
                    }
                }
            }
        }
        return best;
    }

    private boolean mineable(GameBlock block) {
        return !block.getType().isAir() && !block.isLiquid() && game.protection.canModify(block);
    }

    private boolean accessible(GameLocation eye, GameBlock block) {
        var center = offset(block.getLocation(), .5, .5, .5);
        double reach = SurvivalBalance.clamp(game.config().getDouble("block_breaking.reach", 2.25), 1, 3);
        if (distanceSquared(eye, center) > reach * reach) {
            return false;
        }
        var delta = new org.bukkit.util.Vector(center.x() - eye.x(), center.y() - eye.y(), center.z() - eye.z());
        if (delta.lengthSquared() < .01) {
            return true;
        }
        var hit = game.world().rayTraceBlocks(eye, delta.clone().normalize(), delta.length() + .05);
        return hit == null || Key.of(hit).equals(Key.of(block));
    }

    private boolean validAttacker(GameEntity mob, GameBlock block) {
        if (mob.isDead()) {
            return false;
        }
        var target = mob.getTarget();
        if (!(target instanceof GamePlayer player) || !game.living(player)) {
            return false;
        }
        if (mob.pathReaches(player.getLocation(), 1.25)) {
            return false;
        }
        return accessible(offset(mob.getLocation(), 0, 1, 0), block);
    }

    void tick() {
        if (damaged.isEmpty()) {
            return;
        }
        var viewers = game.playerManager().getOnlinePlayers();
        boolean destructionDrops = game.config().getBoolean("mob_destruction_drops", true);
        var iterator = damaged.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var damage = entry.getValue();
            if (!mineable(damage.block) || !damage.data.equals(damage.block.getBlockData().getAsString())) {
                reset(damage, viewers);
                iterator.remove();
                continue;
            }
            int elapsed = Math.max(1, game.ticks - damage.lastTick);
            damage.lastTick = game.ticks;
            double toolSum = 0;
            double weightedToolSum = 0;
            com.donutsforlife11.donutgame.api.item.GameItem harvestTool = null;
            double harvestSpeed = -1;
            var attackers = damage.attackers.entrySet().iterator();
            while (attackers.hasNext()) {
                var attacker = attackers.next();
                var mob = attacker.getValue();
                if (!validAttacker(mob, damage.block)) {
                    assignments.remove(attacker.getKey());
                    attackers.remove();
                    continue;
                }
                // vanilla picks, axes and shovels affect the corresponding blocks Cap to keep walls meaningful
                var tool = mob.getItem(EquipmentSlot.HAND);
                double toolSpeed = Math.max(1, damage.block.toolDestroySpeed(tool));
                double contribution = Math.min(4, Math.sqrt(toolSpeed));
                toolSum += contribution;
                weightedToolSum += contribution * breachEfficiency(mob);
                // use one eligible active miner's tool for shared-block loot, never one roll per attacker
                if (destructionDrops && toolSpeed > harvestSpeed && damage.block.canHarvest(tool)) {
                    harvestTool = tool;
                    harvestSpeed = toolSpeed;
                }
                mob.stopNavigation();
                mob.swingMainHand();
            }
            if (toolSum > 0) {
                double seconds = game.config().getDouble("block_breaking.overrides." + damage.block.getType().name().toLowerCase(Locale.ROOT), -1);
                if (seconds <= 0) {
                    seconds = SurvivalBalance.breakSeconds(damage.block.hardness(), game.config().getDouble("block_breaking.hardness_multiplier", 5.5),
                            game.config().getDouble("block_breaking.min_duration", 2), game.config().getDouble("block_breaking.max_duration", 60));
                }
                double speed = SurvivalBalance.groupSpeed(toolSum, game.config().getDouble("block_breaking.group_breaking_exponent", .65))
                        * (weightedToolSum / toolSum) * SurvivalBalance.strength(game.difficulty);
                double effective = Math.max(game.config().getDouble("block_breaking.min_effective_duration", 1.5), seconds / speed);
                damage.progress += elapsed / (Math.max(.5, effective) * 20);
                damage.lastAttack = game.ticks;
                damage.block.playHitEffect();
                damage.block.showDamage((float) Math.min(.99, damage.progress), damage.source, viewers);
                if (damage.progress >= 1) {
                    reset(damage, viewers);
                    damage.block.destroy(destructionDrops, harvestTool);
                    iterator.remove();
                }
            } else if (game.ticks - damage.lastAttack > game.seconds("block_breaking.reset_delay", 8)) {
                damage.progress -= elapsed / 60.0;
                damage.block.showDamage((float) Math.max(0, damage.progress), damage.source, viewers);
                if (damage.progress <= 0) {
                    reset(damage, viewers);
                    iterator.remove();
                }
            }
        }
    }

    void release(UUID mob) {
        Key key = assignments.remove(mob);
        var damage = key == null ? null : damaged.get(key);
        if (damage != null) {
            damage.attackers.remove(mob);
        }
    }

    private void reset(Damage damage, Collection<GamePlayer> viewers) {
        damage.block.showDamage(0, damage.source, viewers);
        for (UUID id : damage.attackers.keySet()) {
            assignments.remove(id);
        }
        damage.attackers.clear();
    }

    private void invalidate(GameBlock block) {
        var damage = damaged.remove(Key.of(block));
        if (damage != null) {
            reset(damage, game.playerManager().getOnlinePlayers());
        }
    }

    @GameEventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void playerBreak(GameEvent<BlockBreakEvent> e) {
        invalidate(e.getBlock());
    }

    @GameEventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void playerPlace(GameEvent<BlockPlaceEvent> e) {
        invalidate(e.getBlock());
    }

    @GameEventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void piston(GameEvent<BlockPistonExtendEvent> e) {
        movedBlocks(e);
    }

    @GameEventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void retract(GameEvent<BlockPistonRetractEvent> e) {
        movedBlocks(e);
    }

    private void movedBlocks(GameEvent<?> e) {
        if (damaged.isEmpty()) {
            return;
        }
        var direction = e.getDirection();
        for (var block : e.getModifiedBlocks()) {
            invalidate(block);
            invalidate(game.world().blockAt(offset(block.getLocation(), direction.getModX(), direction.getModY(), direction.getModZ())));
            invalidate(game.world().blockAt(offset(block.getLocation(), -direction.getModX(), -direction.getModY(), -direction.getModZ())));
        }
    }

    void clear() {
        for (var damage : damaged.values()) {
            // a reload has already replaced the world generation; old overlays then no longer exist
            try {
                damage.block.showDamage(0, damage.source, game.playerManager().getOnlinePlayers());
            } catch (IllegalStateException staleWorld) {
            }
        }
        damaged.clear();
        assignments.clear();
    }
}
