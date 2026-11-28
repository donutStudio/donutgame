package com.donutsforlife11.zombiesurvival;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.EntityType;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.meta.Damageable;
import com.donutsforlife11.donutgame.api.entity.*;
import com.donutsforlife11.donutgame.api.event.*;
import com.donutsforlife11.donutgame.api.item.GameItem;
import com.donutsforlife11.donutgame.api.map.*;
import com.donutsforlife11.donutgame.api.object.GameEntityType;
import com.donutsforlife11.donutgame.api.player.GamePlayer;
import static com.donutsforlife11.zombiesurvival.ZombieSurvival.*;

// native AI does combat Only a bounded rotating subset is inspected per update
final class ZombieSurvivalMobManager {
    private static final Set<EntityType> DIGGERS = Set.of(EntityType.ZOMBIE, EntityType.HUSK, EntityType.DROWNED, EntityType.WITHER_SKELETON);
    private static final Set<EntityType> SKELETONS = Set.of(EntityType.SKELETON, EntityType.STRAY, EntityType.BOGGED);
    private final ZombieSurvival game;
    private final Map<UUID, GameEntity> entities = new HashMap<>();
    private final ArrayDeque<GameEntity> rotation = new ArrayDeque<>();
    private final Map<UUID, Movement> movement = new HashMap<>();
    private final Map<UUID, UUID> phantomOwners = new HashMap<>();
    private final Map<UUID, Integer> exposure = new HashMap<>(), phantomCooldown = new HashMap<>();
    private List<ZombieSurvivalMapSettings.Enemy> eligible = List.of();
    private List<GamePlayer> living = List.of();
    private int nextSpawn, nextPlayers, nextUpdate;
    private double budget;

    private static final class Movement {
        GameLocation last;
        UUID target;
        int checked, blocked, lastRepath;
        double bestDistance = Double.MAX_VALUE;
    }

    ZombieSurvivalMobManager(ZombieSurvival game) {
        this.game = game;
    }

    void start() {
        stop();
        nextSpawn = nextPlayers = nextUpdate = 0;
        updateEligible();
        // one startup inventory, never a repeated world entity scan
        var supported = new HashSet<EntityType>();
        game.settings.enemies.forEach(e -> supported.add(e.type()));
        for (var entity : game.world().entities()) {
            if (supported.contains(entity.getType())) {
                if (entities.size() < cap()) {
                    register(entity);
                } else {
                    entity.remove();
                }
            }
        }
    }

    void tick() {
        if (game.ticks >= nextPlayers) {
            nextPlayers = game.ticks + 20;
            living = game.livingPlayers();
            if (game.night) {
                phantoms();
            }
        }
        if (game.ticks >= nextSpawn) {
            int interval = Math.max(5, Math.min(200, game.config().getInt("spawning.interval_ticks", 20)));
            nextSpawn = game.ticks + interval;
            if (game.night && !living.isEmpty()) {
                spawnInterval(interval);
            }
        }
        if (game.ticks < nextUpdate) {
            return;
        }
        nextUpdate = game.ticks + Math.max(5, game.config().getInt("mobs.update_interval_ticks", 5));
        int count = Math.min(rotation.size(), Math.max(1, Math.min(32, game.config().getInt("mobs.updates_per_batch", 4))));
        for (int i = 0; i < count; i++) {
            var mob = rotation.removeFirst();
            if (!entities.containsKey(mob.uuid())) {
                continue;
            }
            if (mob.isDead()) {
                forget(mob.uuid());
                continue;
            }
            rotation.addLast(mob);
            inspect(mob);
        }
    }

    private void register(GameEntity entity) {
        entity.setPersistent(true);
        entity.setCanPickupItems(false);
        entities.put(entity.uuid(), entity);
        rotation.addLast(entity);
    }

    private int cap() {
        return Math.max(1, Math.min(256, game.config().getInt("spawning.max_hostile_mobs", 80)));
    }

    private void spawnInterval(int interval) {
        double rate = SurvivalBalance.budget(game.day, living.size(), game.difficulty,
                Math.max(.01, game.config().getDouble("spawning.base_budget_per_second", .20)),
                Math.max(0, game.config().getDouble("spawning.daily_growth", .14)), Math.max(0, game.config().getDouble("spawning.player_scaling", .75)))
                * game.settings.difficultyMultiplier;
        budget = Math.min(12, budget + rate * interval / 20.0 * (.5 + game.random.nextDouble()));
        int attempts = Math.max(1, Math.min(16, game.config().getInt("spawning.max_spawns_per_interval", 4)));
        for (int i = 0; i < attempts && entities.size() < cap(); i++) {
            var enemy = choose();
            if (enemy == null) {
                break;
            }
            var target = living.get(game.random.nextInt(living.size()));
            var at = spawnLocation(target, enemy.type());
            if (at == null) {
                break;
            }
            var mob = game.world().summon(at, GameEntityType.of(enemy.type()));
            register(mob);
            equip(mob);
            mob.setTarget(target);
            budget -= enemy.cost();
        }
    }

    private ZombieSurvivalMapSettings.Enemy choose() {
        double total = 0;
        for (var enemy : eligible) {
            if (enemy.cost() <= budget) {
                total += enemy.weight();
            }
        }
        if (total == 0) {
            return null;
        }
        double roll = game.random.nextDouble() * total;
        for (var enemy : eligible) {
            if (enemy.cost() <= budget && (roll -= enemy.weight()) <= 0) {
                return enemy;
            }
        }
        return null;
    }

    private void updateEligible() {
        double age = SurvivalBalance.age(game.day, game.difficulty);
        eligible = game.settings.enemies.stream().filter(e -> e.minDay() <= age).toList();
    }

    private GameLocation spawnLocation(GamePlayer target, EntityType type) {
        var center = target.getLocation();
        double min = Math.max(6, game.config().getDouble("spawning.min_distance", 12));
        double max = Math.max(min + 1, Math.min(64, game.config().getDouble("spawning.max_distance", 40)));
        var points = game.world().getPoints("mob_spawn");
        int attempts = Math.max(1, Math.min(40, game.config().getInt("spawning.attempts_per_spawn", 12)));
        for (int i = 0; i < attempts; i++) {
            GameLocation at;
            if (!points.isEmpty() && i < attempts / 2) {
                at = points.get(game.random.nextInt(points.size()));
            } else {
                double angle = game.random.nextDouble() * Math.PI * 2, radius = min + game.random.nextDouble() * (max - min);
                int x = (int) Math.floor(center.x() + Math.cos(angle) * radius), z = (int) Math.floor(center.z() + Math.sin(angle) * radius);
                if (!game.world().isChunkLoaded(x, z)) {
                    continue;
                }
                if (game.random.nextDouble() < game.config().getDouble("spawning.underground_weight", .1)) {
                    // sample around the target's tunnel level; never scan a column for caves
                    at = new GameLocation(game.world(), x + .5, center.blockY() + game.random.nextInt(-3, 4), z + .5);
                    if (game.world().blockAt(at).getLightFromBlocks() > 0) {
                        continue;
                    }
                } else {
                    at = game.world().surfaceAt(x, z);
                }
            }
            if (!validSpace(at, type) || game.world().regionContainsPos("no_mob_spawn", at)) {
                continue;
            }
            double closest = Double.MAX_VALUE;
            for (var player : living) {
                closest = Math.min(closest, distanceSquared(at, player.getLocation()));
            }
            if (closest < min * min || closest > max * max) {
                continue;
            }
            if (game.world().blockAt(at).getLightFromBlocks() >= 8) {
                continue;
            }
            // prefer concealed approaches; permit distant visible spawns on open maps
            if (i < attempts / 2 && closest < 24 * 24) {
                var eye = offset(target.getLocation(), 0, 1.6, 0);
                var delta = new org.bukkit.util.Vector(at.x() - eye.x(), at.y() + 1 - eye.y(), at.z() - eye.z());
                if (game.world().rayTraceBlocks(eye, delta.clone().normalize(), delta.length()) == null) {
                    continue;
                }
            }
            return at;
        }
        return null;
    }

    private boolean validSpace(GameLocation at, EntityType type) {
        int height = type == EntityType.WITHER_SKELETON ? 3 : 2;
        int radius = type == EntityType.SPIDER || type == EntityType.CAVE_SPIDER || type == EntityType.ZOGLIN ? 1 : 0;
        if (!game.world().isChunkLoaded(at.blockX(), at.blockZ())) {
            return false;
        }
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                for (int y = 0; y < height; y++) {
                    var p = offset(at, x, y, z);
                    if (!game.protection.inside(p)) {
                        return false;
                    }
                    var block = game.world().blockAt(p);
                    if (!block.isPassable() || block.isLiquid()) {
                        return false;
                    }
                }
                var floor = game.world().blockAt(offset(at, x, -1, z));
                if (!floor.getType().isSolid() || floor.getType() == Material.BEDROCK || floor.getType().name().endsWith("LEAVES")) {
                    return false;
                }
            }
        }
        return true;
    }

    private void equip(GameEntity mob) {
        var type = mob.getType();
        double age = SurvivalBalance.age(game.day, game.difficulty);
        mob.setAttributeBase(Attribute.FOLLOW_RANGE, Math.max(16, Math.min(96, game.config().getDouble("mobs.follow_range", 48))));
        mob.setAttributeBase(Attribute.MAX_HEALTH, mob.attributeBase(Attribute.MAX_HEALTH) * (1 + Math.min(1.5, (age - 1) * .025)));
        mob.heal();
        if (!DIGGERS.contains(type) && !SKELETONS.contains(type)) {
            return;
        }
        mob.clearItems();
        if (SKELETONS.contains(type)) {
            item(mob, EquipmentSlot.HAND, Material.BOW);
        } else if (age >= 4 && game.random.nextDouble() < Math.min(.85, .16 + age * .025)) {
            String tier = age >= 32 && game.random.nextDouble() < .25 ? "DIAMOND" : age >= 12 ? "IRON" : "STONE";
            String tool = switch (game.random.nextInt(5)) {
            case 0, 1 -> "PICKAXE";
            case 2 -> "AXE";
            default -> "SWORD";
            };
            item(mob, EquipmentSlot.HAND, Material.valueOf(tier + "_" + tool));
        } else if (type == EntityType.WITHER_SKELETON) {
            item(mob, EquipmentSlot.HAND, Material.STONE_SWORD);
        } else if (game.random.nextDouble() < .06) {
            Material[] supplies = { Material.COAL, Material.IRON_INGOT, Material.COBBLESTONE };
            item(mob, EquipmentSlot.HAND, supplies[game.random.nextInt(supplies.length)]);
        }
        if (DIGGERS.contains(type) && type != EntityType.WITHER_SKELETON) {
            mob.setBaby(age >= 4 && game.random.nextDouble() < Math.min(.18, age * .006));
        }
        if (age >= 4) {
            String tier = age >= 35 && game.random.nextDouble() < .12 ? "DIAMOND" : age >= 14 ? "IRON" : age >= 8 ? "CHAINMAIL" : "LEATHER";
            String[] parts = { "HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS" };
            EquipmentSlot[] slots = { EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET };
            for (int i = 0; i < slots.length; i++) {
                if (game.random.nextDouble() < Math.min(.85, .06 + age * .018)) {
                    item(mob, slots[i], Material.valueOf(tier + "_" + parts[i]));
                }
            }
        }
    }

    private void item(GameEntity mob, EquipmentSlot slot, Material type) {
        var item = GameItem.of(type);
        if (type.getMaxDurability() > 0) {
            item.editMeta(Damageable.class, meta -> meta.setDamage((int) (type.getMaxDurability() * (.65 + game.random.nextDouble() * .25))));
        }
        mob.setItem(slot, item);
        // all equipment loot is awarded centrally on player-attributed death; never from automated traps
        mob.setEquipmentDropChance(slot, 0);
    }

    private void inspect(GameEntity mob) {
        var current = mob.getLocation();
        GamePlayer nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        for (var player : living) {
            if (game.living(player)) {
                double d = distanceSquared(current, player.getLocation());
                if (d < nearestDistance) {
                    nearestDistance = d;
                    nearest = player;
                }
            }
        }
        double despawn = Math.max(32, game.config().getDouble("spawning.despawn_distance", 72));
        // retain mobs while everyone is temporarily disconnected; never despawn to escape combat
        if (nearest != null && nearestDistance > despawn * despawn) {
            mob.remove();
            forget(mob.uuid());
            return;
        }
        if (nearest == null) {
            game.breaking.release(mob.uuid());
            return;
        }
        var state = movement.computeIfAbsent(mob.uuid(), id -> new Movement());
        int elapsed = state.checked == 0 ? 20 : Math.max(5, game.ticks - state.checked);
        if (game.ticks - state.checked < Math.max(5, game.config().getInt("mobs.target_update_ticks", 20))) {
            return;
        }
        state.checked = game.ticks;
        var old = mob.getTarget();
        var target = old instanceof GamePlayer player && game.living(player) && distanceSquared(current, player.getLocation()) <= nearestDistance * 1.8 + 16
                ? player
                : nearest;
        mob.setTarget(target);
        if (!target.uuid().equals(state.target)) {
            state.target = target.uuid();
            state.blocked = 0;
            state.bestDistance = Double.MAX_VALUE;
        }
        var destination = target.getLocation();
        double distance = distanceSquared(current, destination);
        boolean progressing = state.last == null || (distance < state.bestDistance - 1 && distanceSquared(current, state.last) > .2);
        boolean reaches = mob.pathReaches(destination, 2.5);
        if (progressing || reaches && distance < 9) {
            state.blocked = 0;
            state.bestDistance = distance;
            game.breaking.release(mob.uuid());
        } else {
            state.blocked = Math.min(1200, state.blocked + elapsed);
        }
        state.last = current;
        if (mob.getType() == EntityType.CREEPER && !reaches && state.blocked >= game.config().getInt("mobs.creeper_obstruction_ticks", 80) && distance < 100) {
            mob.ignite();
            return; // vanilla fuse, explosion and protection events
        }
        if (DIGGERS.contains(mob.getType()) && state.blocked >= Math.max(20, game.config().getInt("mobs.obstruction_delay_ticks", 40)) && !reaches) {
            if (game.breaking.obstruct(mob, target)) {
                return;
            }
        } else {
            game.breaking.release(mob.uuid());
        }
        if (!reaches && state.blocked >= 40 && game.ticks - state.lastRepath >= 60) {
            state.lastRepath = game.ticks;
            mob.moveTo(destination, 1);
        }
    }

    private void phantoms() {
        if (!game.config().getBoolean("phantoms.enabled", true) || game.day < game.config().getInt("phantoms.min_day", 1)) {
            return;
        }
        int required = Math.max(40, (int) (game.seconds("phantoms.exposure_duration", 6) / SurvivalBalance.strength(game.difficulty)));
        for (var player : living) {
            var at = player.getLocation();
            boolean exposed = at.y() >= game.settings.phantomHeight && game.world().blockAt(offset(at, 0, 1, 0)).getLightFromSky() == 15;
            if (!exposed) {
                exposure.remove(player.uuid());
                continue;
            }
            int duration = exposure.merge(player.uuid(), 20, Integer::sum);
            if (duration < required || game.ticks < phantomCooldown.getOrDefault(player.uuid(), 0) || entities.size() >= cap()) {
                continue;
            }
            long count = phantomOwners.values().stream().filter(player.uuid()::equals).count();
            if (count >= Math.max(0, game.config().getInt("phantoms.max_per_player", 2))) {
                continue;
            }
            for (int i = 0; i < 6; i++) {
                var spawn = offset(at, game.random.nextInt(-6, 7), 5 + game.random.nextInt(4), game.random.nextInt(-6, 7));
                if (!game.protection.inside(spawn) || !game.world().blockAt(spawn).getType().isAir()
                        || !game.world().blockAt(offset(spawn, 0, 1, 0)).getType().isAir()) {
                    continue;
                }
                var phantom = game.world().summon(spawn, GameEntityType.of(EntityType.PHANTOM));
                register(phantom);
                phantom.setTarget(player);
                phantomOwners.put(phantom.uuid(), player.uuid());
                phantomCooldown.put(player.uuid(), game.ticks + game.seconds("phantoms.spawn_cooldown", 10));
                break;
            }
        }
    }

    @GameEventHandler(priority = EventPriority.HIGHEST)
    public void death(GameEvent<EntityDeathEvent> e) {
        var entity = entities.get(e.getEntity().uuid());
        if (entity == null) {
            return;
        }
        var killer = e.getKiller();
        if (game.running() && game.living(killer)) {
            game.participants.get(killer.uuid()).kills++;
            double chance = SurvivalBalance.clamp(game.config().getDouble("mobs.equipment_drop_chance", .04), 0, .25);
            // native gear drops were disabled at spawn, so manual rolls cannot duplicate them
            if (DIGGERS.contains(entity.getType()) || SKELETONS.contains(entity.getType())) {
                for (var slot : List.of(EquipmentSlot.HAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
                    var item = entity.getItem(slot);
                    if (item != null && !item.isEmpty() && game.random.nextDouble() < chance) {
                        e.addDrop(item);
                    }
                }
            }
            if (DIGGERS.contains(entity.getType())
                    && game.random.nextDouble() < SurvivalBalance.clamp(game.config().getDouble("mobs.bonus_iron_chance", .07), 0, .3)) {
                e.addDrop(GameItem.of(Material.IRON_INGOT));
            }
        }
        forget(entity.uuid());
    }

    private void forget(UUID id) {
        entities.remove(id);
        movement.remove(id);
        phantomOwners.remove(id);
        game.breaking.release(id);
    }

    void dusk() {
        budget = 0;
        updateEligible();
    }

    void dawn() {
        budget = 0;
        exposure.clear();
    } // survivors remain; sunlight is vanilla

    void stop() {
        for (var entity : entities.values()) {
            entity.remove();
        }
        entities.clear();
        rotation.clear();
        movement.clear();
        phantomOwners.clear();
        exposure.clear();
        phantomCooldown.clear();
        living = List.of();
    }
}
