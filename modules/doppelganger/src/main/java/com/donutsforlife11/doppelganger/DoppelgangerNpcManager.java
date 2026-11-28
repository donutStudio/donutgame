package com.donutsforlife11.doppelganger;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.data.BlockData;
import com.donutsforlife11.donutgame.api.entity.GameEntity;
import com.donutsforlife11.donutgame.api.map.*;
import com.donutsforlife11.donutgame.api.object.GameBlockType;
import com.donutsforlife11.donutgame.api.player.GamePlayer;
import com.donutsforlife11.donutgame.api.time.GameTimer;
import static com.donutsforlife11.doppelganger.DoppelgangerNpcState.*;
import static com.donutsforlife11.doppelganger.DoppelgangerPathfinder.*;

public final class DoppelgangerNpcManager {
    private final Doppelganger game;
    private final DoppelgangerPathfinder paths;
    private final Map<UUID, DoppelgangerNpc> npcs = new LinkedHashMap<>();
    private final Map<GameLocation, Set<UUID>> jobs = new LinkedHashMap<>();
    private final Map<GameLocation, BlockData> passages = new LinkedHashMap<>();
    private final Map<GameLocation, Integer> passageLeases = new HashMap<>();
    private final Map<UUID, Deque<GameLocation>> wanderPoints = new HashMap<>();
    private final List<GameEntity> displays = new ArrayList<>();

    private record Planning(DoppelgangerNpc npc, long revision, Runnable action) {
    }

    private final Deque<Planning> planning = new ArrayDeque<>();
    private final Map<UUID, Planning> pending = new HashMap<>();
    private final Map<UUID, Integer> wanderRemaining = new HashMap<>();
    private GameTimer brain, jobScan;
    private int tick;
    private boolean closed;

    DoppelgangerNpcManager(Doppelganger game) {
        this.game = game;
        paths = new DoppelgangerPathfinder(game);
    }

    void load(List<GamePlayer> players, List<GameLocation> spawns) {
        Set<Material> passageTypes = materials(game.config().getStringList("npc.passage_blocks"));
        int index = players.size();
        for (GamePlayer player : players) {
            for (int i = 0; i < game.config().getInt("npc_per_player", 3); i++) {
                var entity = game.world().newNpc(spawns.get(index++ % spawns.size()), player.playerProfile());
                entity.setInvulnerable(false);
                entity.setAttributeBase(Attribute.MAX_HEALTH, 20);
                entity.setHealth(20);
                entity.setCollidable(false);
                entity.setCustomNameVisible(false);
                entity.setDescriptionVisible(false);
                entity.setSneaking(false);
                entity.setSprinting(false);
                entity.setAttributeBase(Attribute.STEP_HEIGHT, 0.6);
                var npc = new DoppelgangerNpc(entity);
                paths.configure(npc);
                entity.controller().pathfindSettings().setPassageBlocks(passageTypes.stream().map(GameBlockType::of).toList());
                entity.controller().onPassage(this::openPassage);
                npc.untilTick = ThreadLocalRandom.current().nextInt(20, 100);
                npcs.put(entity.uuid(), npc);
            }
        }
    }

    private Set<Material> materials(List<String> entries) {
        var result = EnumSet.noneOf(Material.class);
        for (String entry : entries) {
            try {
                game.data().blockTypes(entry).forEach(block -> result.add(block.material()));
            } catch (IllegalArgumentException invalid) {
                game.logWarning("Skipping invalid NPC block entry " + entry + ": " + invalid.getMessage());
            }
        }
        return result;
    }

    void discoverJobs() {
        if (game.config().getInt("npc_per_player", 3) <= 0) {
            return;
        }
        var types = materials(game.config().getStringList("npc.job_blocks"));
        if (types.isEmpty()) {
            return;
        }
        var regions = game.world().getRegions("npc");
        if (regions.isEmpty() && game.world().getRegion("border") != null) {
            regions = List.of(game.world().getRegion("border"));
        }
        if (regions.isEmpty()) {
            var points = game.world().getPoints("spawn");
            int radius = Math.clamp(game.config().getInt("npc.scan_radius", 24), 1, 128);
            double minX = points.stream().mapToDouble(GameLocation::x).min().orElseThrow() - radius;
            double maxX = points.stream().mapToDouble(GameLocation::x).max().orElseThrow() + radius;
            double minY = points.stream().mapToDouble(GameLocation::y).min().orElseThrow() - 8;
            double maxY = points.stream().mapToDouble(GameLocation::y).max().orElseThrow() + 16;
            double minZ = points.stream().mapToDouble(GameLocation::z).min().orElseThrow() - radius;
            double maxZ = points.stream().mapToDouble(GameLocation::z).max().orElseThrow() + radius;
            regions = List.of(new GameRegion(new GameLocation(game.world(), minX, minY, minZ), new GameLocation(game.world(), maxX, maxY, maxZ)));
        }
        long volume = regions.stream().mapToLong(GameRegion::blockVolume).sum();
        long limit = game.config().getLong("npc.scan_block_limit", 2_000_000);
        if (limit > 0 && volume > limit) {
            game.logWarning("Skipping job scan of " + volume + " blocks (npc.scan_block_limit=" + limit
                    + "). NPCs will wander; use smaller npc regions or raise the limit (0 disables it).");
            return;
        }
        var cursor = new JobScan(regions.iterator());
        int blocksPerTick = Math.max(1, game.config().getInt("npc.scan_blocks_per_tick", 4096));
        jobScan = game.timeManager().newTimer().onTick(1, timer -> {
            if (closed) {
                timer.cancel();
                return;
            }
            long deadline = System.nanoTime() + 2_000_000L;
            for (int count = 0; count < blocksPerTick; count++) {
                var at = cursor.next();
                if (at == null) {
                    timer.cancel();
                    return;
                }
                // keep the complete scan, including unloaded chunks, but spread it
                // over ticks rather than blocking on the entire region in onLoad
                var block = game.world().blockAt(at);
                if (types.contains(block.getType()) && !jobs.containsKey(at)) {
                    jobs.put(at, new HashSet<>());
                    var display = game.world().blockDisplay(offset(at, 0.15, 0.15, 0.15), block.getBlockData(), 0.7f);
                    display.setGlowing(true);
                    displays.add(display);
                }
                if (System.nanoTime() >= deadline) {
                    break;
                }
            }
        }).start();
    }

    private final class JobScan {
        private final Iterator<GameRegion> regions;
        private GameRegion region;
        private int x, y, z, minY, maxY;

        JobScan(Iterator<GameRegion> regions) {
            this.regions = regions;
        }

        GameLocation next() {
            while (region == null) {
                if (!regions.hasNext()) {
                    return null;
                }
                region = regions.next();
                minY = Math.max(game.world().getMinHeight(), region.min().blockY());
                maxY = Math.min(game.world().getMaxHeight() - 1, region.max().blockY());
                if (minY > maxY) {
                    region = null;
                    continue;
                }
                x = region.min().blockX();
                z = region.min().blockZ();
                y = minY;
            }
            var at = new GameLocation(game.world(), x, y, z);
            if (++y > maxY) {
                y = minY;
                if (++z > region.max().blockZ()) {
                    z = region.min().blockZ();
                    if (++x > region.max().blockX()) {
                        region = null;
                    }
                }
            }
            return at;
        }
    }

    void start() {
        brain = game.timeManager().newTimer().onTick(1, timer -> {
            if (closed || !game.running()) {
                return;
            }
            tick++;
            if (tick % 5 == 0) {
                update();
            }
            // at most one full route search per tick, including arrival callbacks
            // and failed job candidates Stale plans cannot override a follower
            while (!planning.isEmpty()) {
                var plan = planning.removeFirst();
                if (!pending.remove(plan.npc.entity.uuid(), plan) || plan.revision != plan.npc.revision || !npcs.containsKey(plan.npc.entity.uuid())) {
                    continue;
                }
                if (plan.npc.entity.isDead()) {
                    died(plan.npc);
                    game.requestOutcome();
                    continue;
                }
                plan.action.run();
                break;
            }
        }).start();
    }

    private void plan(DoppelgangerNpc npc, Runnable action) {
        var plan = new Planning(npc, npc.revision, action);
        pending.put(npc.entity.uuid(), plan);
        planning.addLast(plan);
    }

    int aliveCount() {
        return npcs.size();
    }

    DoppelgangerNpc find(UUID id) {
        return npcs.get(id);
    }

    private void update() {
        if (closed || !game.running()) {
            return;
        }
        int decisions = 0;
        int budget = Math.max(1, game.config().getInt("npc.decisions_per_update", 2));
        for (var npc : List.copyOf(npcs.values())) {
            if (npc.entity.isDead()) {
                died(npc);
                game.requestOutcome();
                continue;
            }
            if (npc.state == FOLLOWING_PLAYER) {
                var player = game.playerManager().getPlayer(npc.follower);
                if (player == null || !game.alive(player)
                        || distance(npc.entity.getLocation(), player.getLocation()) > game.followRadius() * game.followRadius()) {
                    idle(npc, 20);
                }
                continue;
            }
            if (pending.containsKey(npc.entity.uuid())) {
                continue;
            }
            if ((npc.state == IDLE || npc.state == WORKING) && tick >= npc.untilTick && decisions < budget) {
                decisions++;
                choose(npc);
            } else if ((npc.state == WANDERING || npc.state == TRAVELING_TO_JOB) && tick >= npc.nextReconsiderTick && decisions < budget) {
                decisions++;
                npc.nextReconsiderTick = tick + 160 + ThreadLocalRandom.current().nextInt(120);
                if (ThreadLocalRandom.current().nextDouble() < game.config().getDouble("npc.change_destination_chance", 0.05)) {
                    choose(npc);
                }
            }
            if (tick % 40 == 0) {
                npc.entity.controller().setTurnSpeed(ThreadLocalRandom.current().nextDouble(9, 22));
                if (npc.state == IDLE || npc.state == WORKING) {
                    var here = npc.entity.getLocation();
                    npc.entity.setRotation(here.yaw() + ThreadLocalRandom.current().nextFloat(-40, 40), 0, 15);
                }
            }
        }
        closeUnusedPassages();
    }

    private void release(DoppelgangerNpc npc) {
        if (npc.reservedJob != null) {
            jobs.get(npc.reservedJob).remove(npc.entity.uuid());
        }
        npc.reservedJob = null;
        wanderPoints.remove(npc.entity.uuid());
        wanderRemaining.remove(npc.entity.uuid());
        pending.remove(npc.entity.uuid());
    }

    private void idle(DoppelgangerNpc npc, int ticks) {
        release(npc);
        npc.transition(IDLE);
        npc.untilTick = tick + ticks;
    }

    private void choose(DoppelgangerNpc npc) {
        release(npc);
        // destination planning can span ticks The old arrival callback must not
        // cancel or replace the new plan while a job candidate is being searched
        npc.transition(IDLE);
        double chance = ThreadLocalRandom.current().nextDouble();
        double idleWeight = Math.max(0, game.config().getDouble("npc.idle_chance", 0.2));
        double workWeight = Math.max(0, game.config().getDouble("npc.work_chance", 0.5));
        double wanderWeight = Math.max(0, game.config().getDouble("npc.wander_chance", 0.3));
        chance *= Math.max(0.001, idleWeight + workWeight + wanderWeight);
        int minIdle = Math.max(1, game.config().getInt("npc.idle_min_time", 5)) * 20;
        int maxIdle = Math.max(minIdle, game.config().getInt("npc.idle_max_time", 15) * 20);
        if (chance < idleWeight) {
            idle(npc, ThreadLocalRandom.current().nextInt(minIdle, maxIdle + 1));
            return;
        }
        if (chance < idleWeight + workWeight && !jobs.isEmpty()) {
            job(npc);
            return;
        }
        wander(npc);
    }

    private void wander(DoppelgangerNpc npc) {
        var destinations = paths.wander(npc, npcs.values());
        if (destinations.isEmpty()) {
            idle(npc, 100);
            return;
        }
        npc.transition(WANDERING);
        wanderPoints.put(npc.entity.uuid(), new ArrayDeque<>(destinations));
        wanderRemaining.put(npc.entity.uuid(), ThreadLocalRandom.current().nextInt(1, 5));
        nextWander(npc);
    }

    private void job(DoppelgangerNpc npc) {
        var candidates = new ArrayList<>(jobs.keySet());
        Collections.shuffle(candidates);
        candidates.sort(Comparator.comparingInt(p -> jobs.get(p).size()));
        tryJob(npc, candidates.iterator(), null, new ArrayDeque<>());
    }

    private void tryJob(DoppelgangerNpc npc, Iterator<GameLocation> candidates, GameLocation job, Deque<GameLocation> spots) {
        plan(npc, () -> {
            GameLocation selected = job;
            if (spots.isEmpty()) {
                if (!candidates.hasNext()) {
                    wander(npc);
                    return;
                }
                selected = candidates.next();
                spots.addAll(paths.standingSpots(selected));
            }
            final GameLocation chosen = selected;
            if (spots.isEmpty()) {
                tryJob(npc, candidates, chosen, spots);
                return;
            }
            var spot = spots.removeFirst();
            var route = paths.route(npc, spot);
            if (route.isEmpty()) {
                tryJob(npc, candidates, chosen, spots);
                return;
            }
            npc.transition(TRAVELING_TO_JOB);
            npc.reservedJob = chosen;
            jobs.get(chosen).add(npc.entity.uuid());
            navigate(npc, spot, route, () -> {
                npc.transition(WORKING);
                npc.untilTick = tick + Math.max(1, game.config().getInt("npc.work_time", 5)) * 20;
                npc.entity.setRotationTowards(offset(chosen, 0.5, 0.6, 0.5), 12);
            });
        });
    }

    private void nextWander(DoppelgangerNpc npc) {
        var points = wanderPoints.get(npc.entity.uuid());
        if (points == null || points.isEmpty() || wanderRemaining.getOrDefault(npc.entity.uuid(), 0) <= 0) {
            idle(npc, ThreadLocalRandom.current().nextInt(20, 80));
            return;
        }
        var original = points.removeFirst();
        var varied = offset(original, ThreadLocalRandom.current().nextDouble(-0.22, 0.22), 0, ThreadLocalRandom.current().nextDouble(-0.22, 0.22));
        tryWander(npc, varied, original);
    }

    private void tryWander(DoppelgangerNpc npc, GameLocation target, GameLocation fallback) {
        plan(npc, () -> {
            var route = paths.route(npc, target);
            if (route.isEmpty()) {
                if (fallback != null) {
                    tryWander(npc, fallback, null);
                } else {
                    nextWander(npc);
                }
                return;
            }
            wanderRemaining.computeIfPresent(npc.entity.uuid(), (id, count) -> count - 1);
            navigate(npc, target, route, () -> nextWander(npc));
        });
    }

    private void navigate(DoppelgangerNpc npc, GameLocation target, List<GameLocation> route, Runnable success) {
        npc.destination = target;
        npc.nextReconsiderTick = tick + 160 + ThreadLocalRandom.current().nextInt(120);
        long revision = npc.revision;
        npc.entity.controller().setArrivalDistance(0.35);
        npc.entity.controller().onNavigationSuccess(ignored -> {
            if (!closed && revision == npc.revision) {
                success.run();
            }
        });
        npc.entity.controller().onNavigationFail(ignored -> {
            if (!closed && revision == npc.revision) {
                idle(npc, 80);
            }
        });
        npc.entity.controller().pathfindAlong(route);
    }

    void sneak(GamePlayer player, boolean sneaking) {
        stopFollowing(player);
        if (!sneaking || !game.running() || !game.alive(player) || !game.isDoppelganger(player)) {
            return;
        }
        var npc = npcs.values().stream().filter(n -> n.state != FOLLOWING_PLAYER && !n.entity.isDead())
                .filter(n -> distance(n.entity.getLocation(), player.getLocation()) <= game.followRadius() * game.followRadius())
                .min(Comparator.comparingDouble(n -> distance(n.entity.getLocation(), player.getLocation()))).orElse(null);
        if (npc == null) {
            return;
        }
        release(npc);
        npc.transition(FOLLOWING_PLAYER);
        npc.follower = player.uuid();
        npc.entity.controller().setArrivalDistance(Math.max(0.5, game.config().getDouble("npc.follow_distance", 2)));
        npc.entity.controller().setNavigationRange(game.followRadius());
        npc.entity.controller().pathfindFollowing(player);
    }

    void stopFollowing(GamePlayer player) {
        for (var npc : npcs.values()) {
            if (player.uuid().equals(npc.follower)) {
                idle(npc, 20);
            }
        }
    }

    void died(DoppelgangerNpc npc) {
        if (npcs.remove(npc.entity.uuid()) == null) {
            return;
        }
        release(npc);
        npc.transition(DEAD);
    }

    private void openPassage(GameBlock block) {
        var parts = block.passageParts();
        // capture both original halves before mutating either one
        for (var part : parts) {
            var at = part.getLocation();
            if (!passages.containsKey(at)) {
                passages.put(at, part.getBlockData());
            }
            passageLeases.put(at, tick + 20);
        }
        parts.forEach(part -> part.setOpen(true));
    }

    private void closeUnusedPassages() {
        if (passageLeases.isEmpty()) {
            return;
        }
        var positions = npcs.values().stream().map(n -> n.entity.getLocation()).toList();
        for (var iterator = passageLeases.entrySet().iterator(); iterator.hasNext();) {
            var lease = iterator.next();
            if (lease.getValue() > tick) {
                continue;
            }
            var at = lease.getKey();
            var center = offset(at, 0.5, 0, 0.5);
            boolean occupied = false;
            for (var position : positions) {
                if (distance(position, center) < 4) {
                    occupied = true;
                    break;
                }
            }
            if (occupied) {
                continue;
            }
            var block = game.world().blockAt(at);
            if (block.getType() == passages.get(at).getMaterial()) {
                block.setBlockData(passages.get(at));
            }
            iterator.remove();
        }
    }

    void cleanup() {
        if (closed) {
            return;
        }
        closed = true;
        if (brain != null) {
            brain.cancel();
        }
        if (jobScan != null) {
            jobScan.cancel();
        }
        for (var npc : npcs.values()) {
            release(npc);
            npc.transition(DEAD);
            npc.entity.remove();
        }
        npcs.clear();
        displays.forEach(GameEntity::remove);
        displays.clear();
        passages.forEach((at, data) -> game.world().setBlock(at, data));
        passages.clear();
        passageLeases.clear();
        jobs.clear();
        wanderPoints.clear();
        wanderRemaining.clear();
        pending.clear();
        planning.clear();
    }
}
