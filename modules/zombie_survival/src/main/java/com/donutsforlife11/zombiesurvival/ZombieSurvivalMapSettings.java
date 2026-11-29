package com.donutsforlife11.zombiesurvival;

import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;

final class ZombieSurvivalMapSettings {
    record Enemy(EntityType type, int minDay, double weight, double cost) {
    }

    final YamlConfiguration values = new YamlConfiguration();
    final List<Enemy> enemies;
    final double phantomHeight;
    final double difficultyMultiplier;
    final Map<Long, Integer> naturalGround = new HashMap<>();

    double phantomHeightAt(com.donutsforlife11.donutgame.api.map.GameLocation at, double clearance) {
        long key = ((long) at.blockX() << 32) | (at.blockZ() & 0xffffffffL);
        int ground = naturalGround.getOrDefault(key, (int) phantomHeight);
        // a small cached footprint also allows stepping off a hill edge or adding a short overhang
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                long neighbor = ((long) (at.blockX() + x) << 32) | ((at.blockZ() + z) & 0xffffffffL);
                ground = Math.max(ground, naturalGround.getOrDefault(neighbor, ground));
            }
        }
        return Math.min(phantomHeight, ground + clearance);
    }

    ZombieSurvivalMapSettings(ZombieSurvival game) {
        Object metadata = game.mapManager().map().metadata("zombie_survival");
        if (metadata instanceof Map<?, ?> map) {
            load("", map);
        }
        phantomHeight = number("phantom_height", game.world().getPoint("spawn").y() + game.config().getDouble("phantoms.height_above_spawn", 20));
        difficultyMultiplier = SurvivalBalance.clamp(number("enemies.difficulty_multiplier", 1), .1, 4);
        List<Enemy> defaults = List.of(new Enemy(EntityType.ZOMBIE, 1, 12, 1), new Enemy(EntityType.SKELETON, 2, 3, 1.5),
                new Enemy(EntityType.SPIDER, 2, 2, 1.4), new Enemy(EntityType.HUSK, 5, 2, 1.3), new Enemy(EntityType.CREEPER, 6, .35, 3),
                new Enemy(EntityType.STRAY, 8, 1.1, 2), new Enemy(EntityType.WITCH, 10, .6, 4), new Enemy(EntityType.DROWNED, 12, 1.3, 1.8),
                new Enemy(EntityType.CAVE_SPIDER, 16, .65, 2.8), new Enemy(EntityType.PHANTOM, 20, .5, 3.5),
                new Enemy(EntityType.WITHER_SKELETON, 24, 1, 3.5), new Enemy(EntityType.BOGGED, 28, .8, 3),
                new Enemy(EntityType.VEX, 40, .22, 6), new Enemy(EntityType.ZOGLIN, 55, .18, 7));
        if (!values.contains("enemies.mobs")) {
            enemies = defaults;
            return;
        }
        List<Enemy> parsed = new ArrayList<>();
        Set<EntityType> supported = new HashSet<>();
        defaults.forEach(e -> supported.add(e.type()));
        for (Map<?, ?> entry : values.getMapList("enemies.mobs")) {
            EntityType type = EntityType.valueOf(String.valueOf(entry.get("type")).toUpperCase(Locale.ROOT));
            if (!supported.contains(type)) {
                throw new IllegalArgumentException("Unsupported survival enemy: " + type);
            }
            double weight = value(entry, "weight", 1), cost = value(entry, "cost", 1);
            if (weight <= 0 || cost < .1 || !Double.isFinite(weight) || !Double.isFinite(cost)) {
                throw new IllegalArgumentException("Enemy weights and costs must be positive finite numbers");
            }
            parsed.add(new Enemy(type, Math.max(1, (int) value(entry, "min_day", 1)), weight, cost));
        }
        if (parsed.stream().noneMatch(e -> e.minDay() == 1)) {
            throw new IllegalArgumentException("Map needs at least one day-one enemy");
        }
        enemies = List.copyOf(parsed);
    }

    private void load(String prefix, Map<?, ?> map) {
        map.forEach((key, value) -> {
            String path = prefix + key;
            if (value instanceof Map<?, ?> child) {
                load(path + ".", child);
            } else {
                values.set(path, value);
            }
        });
    }

    private static double value(Map<?, ?> map, String key, double fallback) {
        Object value = map.get(key);
        return value instanceof Number n ? n.doubleValue() : fallback;
    }

    double number(String path, double fallback) {
        return values.getDouble(path, fallback);
    }

    int count(String path, int fallback, Random random) {
        Object value = values.get(path);
        if (value instanceof List<?> list && list.size() == 2 && list.get(0) instanceof Number min && list.get(1) instanceof Number max) {
            int lower = Math.max(0, Math.min(10000, min.intValue()));
            return random.nextInt(lower, Math.max(lower, Math.min(10000, max.intValue())) + 1);
        }
        return Math.max(0, Math.min(10000, values.getInt(path, fallback)));
    }
}
