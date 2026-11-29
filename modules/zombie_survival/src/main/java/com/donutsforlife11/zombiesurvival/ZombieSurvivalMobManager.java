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
    private static final Set<EntityType> EQUIPPED_MELEE = Set.of(EntityType.ZOMBIE, EntityType.HUSK, EntityType.DROWNED, EntityType.WITHER_SKELETON);
    private static final Set<EntityType> SKELETONS = Set.of(EntityType.SKELETON, EntityType.STRAY, EntityType.BOGGED);
    private final ZombieSurvival game;
    private final Map<UUID, GameEntity> entities = new HashMap<>();
    private final ArrayDeque<GameEntity> rotation = new ArrayDeque<>();
    private final Map<UUID, Movement> movement = new HashMap<>();
    private final Map<UUID, UUID> phantomOwners = new HashMap<>();
    private final ArrayDeque<UUID> spectralRotation = new ArrayDeque<>();
    private final Map<DecayPosition, Decay> decay = new HashMap<>();
    private final Map<UUID, Integer> exposure = new HashMap<>(), phantomCooldown = new HashMap<>();
    private List<ZombieSurvivalMapSettings.Enemy> eligible = List.of();
    private List<GamePlayer> living = List.of();
    private int nextSpawn, nextPlayers, nextUpdate;
    private double budget;
    private double maxEnemyCost;
    private ZombieSurvivalMapSettings.Enemy pendingEnemy;

    private record DecayPosition(int x, int y, int z) {
    }

    private static final class Decay {
        final GameBlock block;
        final String state;
        double progress;
        int lastTouched;

        Decay(GameBlock block) {
            this.block = block;
            state = block.getBlockData().getAsString();
        }
    }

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
        spectralTick();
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
            if (game.night && !living.isEmpty() && game.config().getBoolean("gradual_mobs", false)) {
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

    private double spawnRate() {
        return SurvivalBalance.budget(game.day, living.size(), game.difficulty,
                Math.max(.01, game.config().getDouble("spawning.base_budget_per_second", .20)),
                Math.max(0, game.config().getDouble("spawning.daily_growth", .14)), Math.max(0, game.config().getDouble("spawning.player_scaling", .75)))
                * game.settings.difficultyMultiplier;
    }

    private void spawnInterval(int interval) {
        budget = Math.min(Math.max(12, maxEnemyCost), budget + spawnRate() * interval / 20.0 * (.5 + game.random.nextDouble()));
        int attempts = Math.max(1, Math.min(16, game.config().getInt("spawning.max_spawns_per_interval", 4)));
        spawnBatch(attempts);
    }

    private void spawnBatch(int attempts) {
        for (int i = 0; i < attempts && entities.size() < cap(); i++) {
            // choose the composition before spending so cheap enemies cannot starve expensive ones
            if (pendingEnemy == null) {
                pendingEnemy = choose();
            }
            var enemy = pendingEnemy;
            if (enemy == null || enemy.cost() > budget) {
                break;
            }
            var target = living.get(game.random.nextInt(living.size()));
            var at = spawnLocation(target, enemy.type());
            if (at == null) {
                // a mob with no suitable space must not block the rest of the wave
                pendingEnemy = null;
                continue;
            }
            var mob = game.world().summon(at, GameEntityType.of(enemy.type()));
            register(mob);
            equip(mob);
            mob.setTarget(target);
            budget -= enemy.cost();
            pendingEnemy = null;
        }
    }

    private ZombieSurvivalMapSettings.Enemy choose() {
        double total = 0;
        for (var enemy : eligible) {
            total += enemy.weight();
        }
        if (total == 0) {
            return null;
        }
        double roll = game.random.nextDouble() * total;
        for (var enemy : eligible) {
            if ((roll -= enemy.weight()) <= 0) {
                return enemy;
            }
        }
        return null;
    }

    private void updateEligible() {
        double age = SurvivalBalance.age(game.day, game.difficulty);
        eligible = game.settings.enemies.stream().filter(e -> e.minDay() <= age).toList();
        maxEnemyCost = eligible.stream().mapToDouble(ZombieSurvivalMapSettings.Enemy::cost).max().orElse(1);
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
                if (type != EntityType.PHANTOM && game.random.nextDouble() < game.config().getDouble("spawning.underground_weight", .1)) {
                    // sample around the target's tunnel level; never scan a column for caves
                    at = new GameLocation(game.world(), x + .5, center.blockY() + game.random.nextInt(-3, 4), z + .5);
                    if (game.world().blockAt(at).getLightFromBlocks() > 0) {
                        continue;
                    }
                } else {
                    at = game.world().surfaceAt(x, z);
                }
            }
            if (type == EntityType.PHANTOM) {
                at = offset(at, 0, 4, 0);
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
                if (type != EntityType.PHANTOM && (!floor.getType().isSolid() || floor.getType() == Material.BEDROCK || floor.getType().name().endsWith("LEAVES"))) {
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
        if (!EQUIPPED_MELEE.contains(type) && !SKELETONS.contains(type)) {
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
        if (EQUIPPED_MELEE.contains(type) && type != EntityType.WITHER_SKELETON) {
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
        boolean reaches = mob.pathReaches(destination, 1.25);
        if (progressing || reaches && distance < 9) {
            state.blocked = 0;
            state.bestDistance = distance;
            game.breaking.release(mob.uuid());
        } else {
            // searching around geometry buys time without resetting a siege indefinitely
            boolean repositioning = state.last != null && distanceSquared(current, state.last) > .5 && distance <= state.bestDistance + 4;
            state.blocked = Math.min(1200, state.blocked + Math.max(1, repositioning ? elapsed / 3 : elapsed));
        }
        state.last = current;
        if (mob.getType() == EntityType.CREEPER && !reaches && state.blocked >= game.config().getInt("mobs.creeper_obstruction_ticks", 80) * SurvivalBalance.obstructionGrace(game.difficulty) && distance < 100) {
            mob.ignite();
            return; // vanilla fuse, explosion and protection events
        }
        double obstructionDelay = Math.max(20, game.config().getInt("mobs.obstruction_delay_ticks", 40))
                * SurvivalBalance.obstructionGrace(game.difficulty) / ZombieSurvivalBlockBreaking.breachEfficiency(mob);
        if (!phantomOwners.containsKey(mob.uuid()) && state.blocked >= obstructionDelay && !reaches) {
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

    private void spectralTick() {
        if (!game.night || spectralRotation.isEmpty()) {
            return;
        }
        if (game.ticks % 20 == 0) {
            decay.entrySet().removeIf(entry -> game.ticks - entry.getValue().lastTouched > 40);
        }
        int count = Math.min(8, spectralRotation.size());
        for (int i = 0; i < count; i++) {
            UUID id = spectralRotation.removeFirst();
            UUID owner = phantomOwners.get(id);
            var phantom = entities.get(id);
            if (owner == null || phantom == null || phantom.isDead()) {
                continue;
            }
            spectralRotation.addLast(id);
            var player = game.playerManager().getPlayer(owner);
            if (!game.living(player)) {
                continue;
            }
            var at = player.getLocation();
            double limit = game.settings.phantomHeightAt(at, Math.max(3, game.config().getDouble("phantoms.height_above_terrain", 5)));
            if (at.y() < limit) {
                continue;
            }
            var from = offset(phantom.getLocation(), 0, .25, 0);
            game.world().particle(org.bukkit.Particle.SQUID_INK, from, 2);
            if (distanceSquared(from, at) > 32 * 32) {
                continue;
            }
            var block = decayObstruction(from, at);
            if (block == null) {
                continue;
            }
            var location = block.getLocation();
            var key = new DecayPosition(location.blockX(), location.blockY(), location.blockZ());
            var damage = decay.get(key);
            if (damage != null && !damage.state.equals(block.getBlockData().getAsString())) {
                decay.remove(key);
                damage = null;
            }
            if (damage == null) {
                if (decay.size() >= 64) {
                    continue;
                }
                damage = new Decay(block);
                decay.put(key, damage);
            }
            damage.lastTouched = game.ticks;
            double duration = SurvivalBalance.clamp(block.hardness()
                    * game.config().getDouble("phantoms.decay_seconds_per_hardness", .2), .5, 3);
            if (decayWeight(block, at) < 1) {
                duration *= 6;
            }
            damage.progress += .25 / duration;
            game.world().particle(org.bukkit.Particle.SQUID_INK, offset(location, .5, .5, .5), 3);
            if (damage.progress >= 1) {
                // spectral decay always suppresses drops, independently of ordinary mob mining settings
                block.destroy(false);
                game.world().particle(org.bukkit.Particle.SQUID_INK, offset(location, .5, .5, .5), 10);
                decay.remove(key);
            }
        }
    }

    private GameBlock decayObstruction(GameLocation from, GameLocation player) {
        var candidates = new ArrayList<GameBlock>(3);
        double total = 0;
        // sample nearby approaches toward the roof, upper body and feet without scanning a shelter
        for (double height : new double[] { 2.2, 1.2, .1 }) {
            var direction = new org.bukkit.util.Vector(player.x() - from.x(), player.y() + height - from.y(), player.z() - from.z());
            double distance = direction.length();
            if (distance < .1) {
                continue;
            }
            var block = game.world().rayTraceBlocks(from, direction.normalize(), Math.min(2.5, distance));
            if (block != null && !block.isLiquid() && !block.getType().isAir() && game.protection.canModify(block)) {
                candidates.add(block);
                total += decayWeight(block, player);
            }
        }
        double choice = game.random.nextDouble() * total;
        for (var block : candidates) {
            choice -= decayWeight(block, player);
            if (choice <= 0) {
                return block;
            }
        }
        return null;
    }

    private double decayWeight(GameBlock block, GameLocation player) {
        double center = block.getLocation().y() + .5;
        if (center >= player.y() + 1.8) {
            return 12;
        }
        if (center <= player.y() + .5) {
            return .15;
        }
        return 3;
    }

    @GameEventHandler(ignoreCancelled = true)
    public void elevatedMove(GameEvent<org.bukkit.event.player.PlayerMoveEvent> event) {
        if (game.running() && game.night && event.hasChangedBlock() && game.living(event.getPlayer())) {
            checkHeight(event.getPlayer(), event.getTo());
        }
    }

    private void phantoms() {
        for (var player : living) {
            if (game.living(player)) {
                checkHeight(player, player.getLocation());
            }
        }
    }

    private void checkHeight(GamePlayer player, GameLocation at) {
        if (!game.config().getBoolean("phantoms.enabled", true) || game.day < game.config().getInt("phantoms.min_day", 1)) {
            return;
        }
        double limit = game.settings.phantomHeightAt(at, Math.max(3, game.config().getDouble("phantoms.height_above_terrain", 5)));
        if (at.y() < limit) {
            exposure.remove(player.uuid());
            for (var entry : List.copyOf(phantomOwners.entrySet())) {
                if (entry.getValue().equals(player.uuid())) {
                    var phantom = entities.get(entry.getKey());
                    if (phantom != null) {
                        phantom.remove();
                    }
                    forget(entry.getKey());
                }
            }
            phantomCooldown.remove(player.uuid());
            return;
        }
        // movement triggers entry immediately, while ongoing pressure is limited to once per second
        if (game.ticks < exposure.getOrDefault(player.uuid(), -1)) {
            return;
        }
        exposure.put(player.uuid(), game.ticks + 20);
        game.uiManager().actionbar(player, net.kyori.adventure.text.Component.text("Too high! Descend below Y=" + (int) Math.ceil(limit),
                net.kyori.adventure.text.format.NamedTextColor.RED));
        int desired = Math.max(1, Math.min(6, game.config().getInt("phantoms.max_per_player", 3)));
        long owned = phantomOwners.values().stream().filter(player.uuid()::equals).count();
        if (game.ticks >= phantomCooldown.getOrDefault(player.uuid(), 0)) {
            for (int n = (int) owned; n < desired; n++) {
                for (int attempt = 0; attempt < 10; attempt++) {
                    double angle = 2 * Math.PI * n / desired + game.random.nextDouble();
                    var spawn = offset(at, Math.cos(angle) * (3 + attempt * .5), 1 + attempt / 2, Math.sin(angle) * (3 + attempt * .5));
                    if (!game.protection.inside(spawn) || !game.world().isChunkLoaded(spawn.blockX(), spawn.blockZ())
                            || !game.world().blockAt(spawn).getType().isAir() || !game.world().blockAt(offset(spawn, 0, 1, 0)).getType().isAir()) {
                        continue;
                    }
                    if (entities.size() >= cap()) {
                        var replace = entities.values().stream().filter(m -> !phantomOwners.containsKey(m.uuid())).findFirst().orElse(null);
                        if (replace == null) {
                            break;
                        }
                        replace.remove();
                        forget(replace.uuid());
                    }
                    var phantom = game.world().summon(spawn, GameEntityType.of(EntityType.PHANTOM));
                    register(phantom);
                    phantom.setTarget(player);
                    phantomOwners.put(phantom.uuid(), player.uuid());
                    spectralRotation.addLast(phantom.uuid());
                    phantom.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.INVISIBILITY,
                            org.bukkit.potion.PotionEffect.INFINITE_DURATION, 0, false, false, false));
                    phantom.setGlowing(true);
                    phantom.setGlowColor(net.kyori.adventure.text.format.NamedTextColor.BLACK);
                    phantom.setLootTable(org.bukkit.NamespacedKey.minecraft("empty"));
                    phantom.setVelocity(new org.bukkit.util.Vector(at.x() - spawn.x(), at.y() + 1 - spawn.y(), at.z() - spawn.z()).normalize().multiply(.9));
                    break;
                }
            }
            phantomCooldown.put(player.uuid(), game.ticks + game.seconds("phantoms.spawn_cooldown", 2));
        }
        for (var entry : phantomOwners.entrySet()) {
            if (entry.getValue().equals(player.uuid())) {
                var phantom = entities.get(entry.getKey());
                if (phantom != null && !phantom.isDead()) {
                    phantom.setTarget(player);
                    var from = phantom.getLocation();
                    var direction = new org.bukkit.util.Vector(at.x() - from.x(), at.y() + 1 - from.y(), at.z() - from.z());
                    if (direction.lengthSquared() > 1 && direction.lengthSquared() < 400) {
                        phantom.setVelocity(direction.normalize().multiply(1.1));
                    }
                }
            }
        }
        // roofs cannot turn the forbidden altitude band into a permanent shelter
        player.damage(SurvivalBalance.clamp(game.config().getDouble("phantoms.pressure_damage", 2), 0, 8));
    }

    @GameEventHandler(priority = EventPriority.HIGHEST)
    public void death(GameEvent<EntityDeathEvent> e) {
        var entity = entities.get(e.getEntity().uuid());
        if (entity == null) {
            return;
        }
        if (phantomOwners.containsKey(entity.uuid())) {
            e.clearDrops();
            e.setDroppedExp(0);
        }
        var killer = e.getKiller();
        if (game.running() && game.living(killer)) {
            game.participants.get(killer.uuid()).kills++;
            double chance = SurvivalBalance.clamp(game.config().getDouble("mobs.equipment_drop_chance", .04), 0, .25);
            // native gear drops were disabled at spawn, so manual rolls cannot duplicate them
            if (EQUIPPED_MELEE.contains(entity.getType()) || SKELETONS.contains(entity.getType())) {
                for (var slot : List.of(EquipmentSlot.HAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
                    var item = entity.getItem(slot);
                    if (item != null && !item.isEmpty() && game.random.nextDouble() < chance) {
                        e.addDrop(item);
                    }
                }
            }
            if (EQUIPPED_MELEE.contains(entity.getType())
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
        pendingEnemy = null;
        updateEligible();
        living = game.livingPlayers();
        if (!game.config().getBoolean("gradual_mobs", false) && !living.isEmpty()) {
            budget = spawnRate() * game.nightTicks / 20.0;
            // one bounded wave, without replenishment after kills during this night
            spawnBatch(cap());
            budget = 0;
            pendingEnemy = null;
        }
    }

    void dawn() {
        budget = 0;
        pendingEnemy = null;
        exposure.clear();
        for (UUID id : List.copyOf(phantomOwners.keySet())) {
            var phantom = entities.get(id);
            if (phantom != null) {
                phantom.remove();
            }
            forget(id);
        }
        spectralRotation.clear();
        decay.clear();
    } // survivors remain; sunlight is vanilla

    void stop() {
        for (var entity : entities.values()) {
            entity.remove();
        }
        entities.clear();
        rotation.clear();
        movement.clear();
        phantomOwners.clear();
        spectralRotation.clear();
        decay.clear();
        exposure.clear();
        phantomCooldown.clear();
        living = List.of();
        budget = 0;
        pendingEnemy = null;
    }
}
