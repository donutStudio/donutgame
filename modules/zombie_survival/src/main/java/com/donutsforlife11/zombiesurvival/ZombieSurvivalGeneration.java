package com.donutsforlife11.zombiesurvival;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.TreeType;
import org.bukkit.entity.EntityType;
import com.donutsforlife11.donutgame.api.item.*;
import com.donutsforlife11.donutgame.api.map.*;
import com.donutsforlife11.donutgame.api.object.GameEntityType;
import com.donutsforlife11.donutgame.api.time.GameTimer;
import static com.donutsforlife11.zombiesurvival.ZombieSurvival.*;

// bounded jobs during preparation and scheduled appearances; no full world scans
final class ZombieSurvivalGeneration {
    private final ZombieSurvival game;
    private final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
    private final Set<Integer> scheduled = new HashSet<>();
    private final List<GameLocation> hotspots = new ArrayList<>();
    private GameTimer worker;
    private CompletableFuture<Void> preparation;
    private int trees, waters, waterRequested;
    private Random random;

    ZombieSurvivalGeneration(ZombieSurvival game) {
        this.game = game;
    }

    CompletableFuture<Void> prepare() {
        cancel();
        scheduled.clear();
        hotspots.clear();
        trees = waters = 0;
        random = new Random(game.seed);
        preparation = new CompletableFuture<>();
        var result = preparation;
        waterRequested = count("generation.water.count", 1);
        // capture original terrain before trees or player builds, in bounded jobs
        for (var region : game.world().getRegions("playable")) {
            for (int x = region.min().blockX(); x <= region.max().blockX(); x += 16) {
                for (int z = region.min().blockZ(); z <= region.max().blockZ(); z += 16) {
                    final int startX = x, startZ = z;
                    enqueue(() -> {
                        for (int bx = startX; bx <= Math.min(startX + 15, region.max().blockX()); bx++) {
                            for (int bz = startZ; bz <= Math.min(startZ + 15, region.max().blockZ()); bz++) {
                                if (game.world().isChunkLoaded(bx, bz)) {
                                    game.settings.naturalGround.put(((long) bx << 32) | (bz & 0xffffffffL), game.world().surfaceAt(bx, bz).blockY());
                                }
                            }
                        }
                    });
                }
            }
        }
        for (int i = 0; i < 5; i++) {
            hotspots.add(randomPoint(regions("mining")));
        }
        planOres();
        int treeCount = count("generation.trees.count", 8);
        for (int i = 0; i < treeCount; i++) {
            enqueue(this::tree);
        }
        int grassCount = count("generation.vegetation.count", 80);
        for (int i = 0; i < grassCount; i++) {
            enqueue(this::vegetation);
        }
        for (Material material : List.of(Material.SAND, Material.CLAY, Material.GRAVEL)) {
            int count = count("generation.deposits." + material.name().toLowerCase(Locale.ROOT), 3);
            for (int i = 0; i < count; i++) {
                enqueue(() -> deposit(material));
            }
        }
        for (var point : game.world().getPoints("loot")) {
            enqueue(() -> loot(point));
        }
        onDay(1);
        // retry bounded placements Report an unusable map instead of silently starting without essentials
        enqueue(() -> {
            if (treeCount > 0 && trees == 0) {
                for (int i = 0; i < 8 && trees == 0; i++) {
                    tree();
                }
            }
            if (treeCount > 0 && trees == 0) {
                throw new IllegalStateException("No safe tree placement found; add tree points or existing wood and set tree count to 0");
            }
            if (game.settings.values.getInt("generation.water.day", 1) <= 1 && waterRequested > 0 && waters == 0) {
                throw new IllegalStateException("No safe water placement found; add water points");
            }
        });
        work();
        return result;
    }

    private List<GameRegion> regions(String name) {
        var regions = game.world().getRegions(name);
        return regions.isEmpty() ? game.world().getRegions("playable") : regions;
    }

    private int count(String path, int fallback) {
        return game.settings.count(path, fallback, random);
    }

    private void enqueue(Runnable job) {
        if (jobs.size() >= Math.max(100, game.config().getInt("generation.max_jobs", 30000))) {
            throw new IllegalArgumentException("Map exceeds generation.max_jobs");
        }
        jobs.addLast(job);
    }

    private void work() {
        if (worker != null && !worker.isCancelled() && !worker.isFinished()) {
            return;
        }
        worker = game.timeManager().newTimer().onTick(timer -> {
            long deadline = System.nanoTime() + (long) (SurvivalBalance.clamp(game.config().getDouble("generation.time_budget_ms", 2), .25, 5) * 1_000_000);
            int max = Math.max(1, Math.min(64, game.config().getInt("generation.max_jobs_per_tick", 8)));
            try {
                for (int i = 0; i < max && !jobs.isEmpty(); i++) {
                    jobs.removeFirst().run();
                    if (System.nanoTime() >= deadline) {
                        break;
                    }
                }
                if (jobs.isEmpty()) {
                    timer.cancel();
                    worker = null;
                    var completed = preparation;
                    preparation = null;
                    if (completed != null) {
                        completed.complete(null);
                    }
                }
            } catch (RuntimeException failure) {
                timer.cancel();
                var failed = preparation;
                preparation = null;
                cancel();
                if (failed != null) {
                    failed.completeExceptionally(failure);
                } else {
                    game.logError("Scheduled survival generation failed", failure);
                    game.finish(false);
                }
            }
        }).start();
    }

    private GameLocation randomPoint(List<GameRegion> regions) {
        // pick by volume, so disjoint small regions are not overrepresented
        double volume = regions.stream().mapToDouble(r -> Math.max(1, r.volume())).sum();
        double cursor = random.nextDouble() * volume;
        GameRegion selected = regions.getLast();
        for (var region : regions) {
            cursor -= Math.max(1, region.volume());
            if (cursor <= 0) {
                selected = region;
                break;
            }
        }
        var min = selected.min();
        var max = selected.max();
        return new GameLocation(game.world(), min.x() + random.nextDouble() * Math.max(1, max.x() - min.x()),
                min.y() + random.nextDouble() * Math.max(1, max.y() - min.y()), min.z() + random.nextDouble() * Math.max(1, max.z() - min.z()));
    }

    private GameLocation surface(String point, String region, int attempt) {
        var points = game.world().getPoints(point);
        if (!points.isEmpty() && attempt < 6) {
            return points.get(random.nextInt(points.size()));
        }
        var p = randomPoint(regions(region));
        if (!game.world().isChunkLoaded(p.blockX(), p.blockZ())) {
            return null;
        }
        return game.world().surfaceAt(p.blockX(), p.blockZ());
    }

    private boolean air(GameLocation at) {
        return game.protection.canGenerate(game.world().blockAt(at)) && game.world().blockAt(at).getType().isAir();
    }

    private static boolean soil(Material type) {
        return type == Material.GRASS_BLOCK || type == Material.DIRT || type == Material.COARSE_DIRT || type == Material.ROOTED_DIRT;
    }

    private void tree() {
        List<String> species = game.settings.values.getStringList("generation.trees.types");
        String speciesName = species.isEmpty() ? "oak" : species.get(random.nextInt(species.size()));
        TreeType type = switch (speciesName.toLowerCase(Locale.ROOT)) {
        case "birch" -> TreeType.BIRCH;
        case "spruce" -> TreeType.REDWOOD;
        case "acacia" -> TreeType.ACACIA;
        case "dark_oak" -> TreeType.DARK_OAK;
        case "cherry" -> TreeType.CHERRY;
        default -> TreeType.TREE;
        };
        for (int attempt = 0; attempt < 12; attempt++) {
            var at = surface("tree", "vegetation", attempt);
            if (at == null || !air(at) || !soil(game.world().blockAt(offset(at, 0, -1, 0)).getType())) {
                continue;
            }
            if (game.world().getPoints("spawn").stream().anyMatch(p -> distanceSquared(p, at) < 16)) {
                continue;
            }
            if (game.world().generateTree(at, random, type, b -> game.protection.canGenerate(b) && (b.getType().isAir() || Tag.LEAVES.isTagged(b.getType())
                    || soil(b.getType()) || b.getType() == Material.SHORT_GRASS || b.getType() == Material.TALL_GRASS))) {
                trees++;
                return;
            }
        }
    }

    private void vegetation() {
        var at = surface("vegetation_spawn", "vegetation", 10);
        if (at == null || !air(at) || !soil(game.world().blockAt(offset(at, 0, -1, 0)).getType())) {
            return;
        }
        game.world().setBlock(at, random.nextDouble() < .9 ? Material.SHORT_GRASS : Material.DANDELION);
    }

    private void deposit(Material material) {
        var at = surface("deposit", "vegetation", 10);
        if (at == null) {
            return;
        }
        // shallow patches replace only soil; sand/gravel rest on solid ground
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                var block = game.world().blockAt(offset(at, x, -1, z));
                if (game.protection.canGenerate(block) && soil(block.getType())
                        && game.world().blockAt(offset(block.getLocation(), 0, -1, 0)).getType().isSolid()) {
                    block.setType(material);
                }
            }
        }
    }

    private void planOres() {
        var mining = game.world().getRegions("mining");
        if (mining.isEmpty()) {
            return;
        } // builder may supply existing resources
        double volume = mining.stream().mapToDouble(GameRegion::volume).sum();
        double scale = game.config().getBoolean("generation.scale_resources_with_players", true)
                ? Math.min(4, 1 + .35 * Math.max(0, game.initialPlayerCount() - 1))
                : 1;
        scale *= SurvivalBalance.clamp(game.settings.number("generation.ores.multiplier", 1), 0, 10);
        record Ore(Material type, double density, int size, double depth) {
        }
        for (var ore : List.of(new Ore(Material.COAL_ORE, .0005, 7, 0), new Ore(Material.IRON_ORE, .00035, 5, .1), new Ore(Material.COPPER_ORE, .00022, 6, 0),
                new Ore(Material.GOLD_ORE, .00007, 4, .55), new Ore(Material.REDSTONE_ORE, .00008, 5, .5), new Ore(Material.LAPIS_ORE, .000045, 3, .35),
                new Ore(Material.DIAMOND_ORE, .000018, 2, .75))) {
            String key = ore.type().name().toLowerCase(Locale.ROOT).replace("_ore", "");
            int veins = (int) Math.min(10000, volume * ore.density() * scale * Math.max(0, game.settings.number("generation.ores." + key, 1)));
            for (int i = 0; i < veins; i++) {
                enqueue(() -> vein(mining, ore.type(), ore.size(), ore.depth()));
            }
        }
    }

    private void vein(List<GameRegion> mining, Material material, int size, double depth) {
        var at = randomPoint(mining);
        if (random.nextDouble() < .65 && !hotspots.isEmpty()) {
            var hot = hotspots.get(random.nextInt(hotspots.size()));
            at = offset(hot, random.nextInt(-12, 13), random.nextInt(-3, 4), random.nextInt(-12, 13));
        }
        GameRegion owner = null;
        for (var region : mining) {
            if (region.contains(at)) {
                owner = region;
                break;
            }
        }
        if (owner == null) {
            return;
        }
        double ceiling = owner.max().y() - depth * (owner.max().y() - owner.min().y());
        at = new GameLocation(game.world(), at.blockX(), Math.min(at.blockY(), (int) ceiling), at.blockZ());
        for (int i = 0; i < size; i++) {
            if (game.world().isChunkLoaded(at.blockX(), at.blockZ()) && owner.contains(at)) {
                var block = game.world().blockAt(at);
                if (game.protection.canGenerate(block) && (block.getType() == Material.STONE || block.getType() == Material.DEEPSLATE)) {
                    Material ore = block.getType() == Material.DEEPSLATE ? Material.valueOf("DEEPSLATE_" + material.name()) : material;
                    block.setType(ore);
                }
            }
            int axis = random.nextInt(3), direction = random.nextBoolean() ? 1 : -1;
            at = offset(at, axis == 0 ? direction : 0, axis == 1 ? direction : 0, axis == 2 ? direction : 0);
        }
    }

    private void water() {
        for (int attempt = 0; attempt < 20; attempt++) {
            var at = surface("water", "vegetation", attempt);
            if (at == null) {
                continue;
            }
            var source = game.world().blockAt(offset(at, 0, -1, 0));
            if (!game.protection.canGenerate(source) || !soil(source.getType())) {
                continue;
            }
            boolean enclosed = true;
            for (int[] d : new int[][] { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }) {
                var side = game.world().blockAt(offset(source.getLocation(), d[0], 0, d[1]));
                if (!side.getType().isSolid() || !game.protection.canGenerate(side)) {
                    enclosed = false;
                }
            }
            if (!enclosed || !game.world().blockAt(offset(source.getLocation(), 0, -1, 0)).getType().isSolid()) {
                continue;
            }
            source.setType(Material.WATER);
            waters++;
            // plant a renewable source of paper next to water, without a separate crop system
            var cane = offset(at, 1, 0, 0);
            if (air(cane) && soil(game.world().blockAt(offset(cane, 0, -1, 0)).getType())) {
                game.world().setBlock(cane, Material.SUGAR_CANE);
            }
            return;
        }
    }

    private void animal(EntityType type) {
        for (int attempt = 0; attempt < 12; attempt++) {
            var at = surface("animal_spawn", "vegetation", attempt);
            if (at == null || !air(at) || !air(offset(at, 0, 1, 0)) || !game.world().blockAt(offset(at, 0, -1, 0)).getType().isSolid()) {
                continue;
            }
            var animal = game.world().summon(at, GameEntityType.of(type));
            animal.setPersistent(true);
            return;
        }
    }

    private void loot(GameLocation at) {
        var block = game.world().blockAt(at);
        if (!block.isContainer() || !game.protection.canGenerate(block)) {
            return;
        }
        block.clearInventory();
        // vanilla village loot can be explicitly requested by a map; default is a small survival cache
        if (game.settings.values.getBoolean("generation.loot.vanilla", false)) {
            block.setLootTable(org.bukkit.NamespacedKey.minecraft("chests/village/village_plains_house"), random.nextLong());
            return;
        }
        Material[] pool = { Material.WHEAT_SEEDS, Material.CARROT, Material.POTATO, Material.TORCH, Material.COAL, Material.IRON_INGOT, Material.BONE,
                Material.LEATHER };
        var items = new ArrayList<GameItem>();
        for (int i = 0; i < 3; i++) {
            var item = GameItem.of(pool[random.nextInt(pool.length)]);
            item.setAmount(random.nextInt(1, 4));
            items.add(item);
        }
        block.addItems(items);
    }

    void onDay(int day) {
        int waterDay = Math.max(1, game.settings.values.getInt("generation.water.day", 1));
        if (day == waterDay && scheduled.add(-1)) {
            for (int i = 0; i < waterRequested; i++) {
                enqueue(this::water);
            }
        }
        var entries = game.settings.values.getMapList("animals");
        if (entries.isEmpty() && day == 1 && scheduled.add(-2)) {
            int pairs = count("generation.animals.pairs", 1);
            for (int i = 0; i < pairs; i++) {
                for (var type : List.of(EntityType.COW, EntityType.CHICKEN)) {
                    enqueue(() -> animal(type));
                    enqueue(() -> animal(type));
                }
            }
        }
        for (int i = 0; i < entries.size(); i++) {
            var entry = entries.get(i);
            int spawnDay = entry.get("day") instanceof Number n ? Math.max(1, n.intValue()) : 1;
            if (spawnDay != day || !scheduled.add(i)) {
                continue;
            }
            var type = EntityType.valueOf(String.valueOf(entry.get("type")).toUpperCase(Locale.ROOT));
            if (!Set.of(EntityType.COW, EntityType.CHICKEN, EntityType.PIG, EntityType.SHEEP, EntityType.RABBIT, EntityType.GOAT).contains(type)) {
                throw new IllegalArgumentException("Unsupported passive animal: " + type);
            }
            int count = entry.get("count") instanceof Number n ? Math.max(0, Math.min(64, n.intValue())) : 1;
            for (int j = 0; j < count; j++) {
                enqueue(() -> animal(type));
            }
        }
        if (preparation == null && !jobs.isEmpty()) {
            work();
        }
    }

    void cancel() {
        if (worker != null) {
            worker.cancel();
        }
        worker = null;
        jobs.clear();
        if (preparation != null) {
            preparation.completeExceptionally(new java.util.concurrent.CancellationException("World preparation cancelled"));
        }
        preparation = null;
    }
}
