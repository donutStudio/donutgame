package com.donutsforlife11.donutgame.api.entity.npc;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import com.donutsforlife11.donutgame.api.entity.GameEntityBase;
import com.donutsforlife11.donutgame.api.map.GameLocation;
import com.donutsforlife11.donutgame.internal.game.GameScope;

public final class GameNpcController {
    private static int searchTick = Integer.MIN_VALUE;
    private static int searchesThisTick;

    private static boolean canRepath() {
        int now = org.bukkit.Bukkit.getCurrentTick();
        if (searchTick != now) {
            searchTick = now;
            searchesThisTick = 0;
        }
        return searchesThisTick < 2;
    }

    private final GameNpc npc;
    private PathfindingMode pathfindingMode = PathfindingMode.DEFAULT;
    private final PathfindSettings settings = new PathfindSettings();
    private List<GameLocation> route = List.of();
    private int waypoint;
    private Supplier<GameLocation> following;
    private GameLocation target;
    private boolean pathfinding;
    private boolean navigating;
    private boolean paused;
    private int elapsed;
    private int repathTicks;
    private int retryTicks;
    private int timeout = 200;
    private double arrivalDistance = 0.35;
    private double navigationRange = 32;
    private double verticalTolerance = 1;
    private Consumer<GameNpc> successAction;
    private Consumer<GameNpc> failAction;
    private Consumer<com.donutsforlife11.donutgame.api.map.GameBlock> passageAction;
    private double turnSpeed = 180;
    private double headOffset;
    private double headTarget;

    // maximum body turn in degrees per tick Movement still follows the collision-checked route
    public void setTurnSpeed(double degrees) {
        if (!Double.isFinite(degrees) || degrees <= 0) {
            throw new IllegalArgumentException("Turn speed must be positive.");
        }
        turnSpeed = degrees;
    }

    // a module may own coordinated opening, closing and restoration of passages
    public void onPassage(Consumer<com.donutsforlife11.donutgame.api.map.GameBlock> action) {
        passageAction = action;
    }

    private record BlockCell(int x, int y, int z) {
    }

    private record CollisionBlock(org.bukkit.Material material, List<BoundingBox> shapes) {
    }

    // scoped to a search or steering tick: edits and passage changes are never stale
    private Map<BlockCell, CollisionBlock> collisionShapes = new HashMap<>();

    private void clearCollisionShapes() {
        // hashMap.clear retains its largest bucket array A long search must not
        // make every subsequent tiny steering tick clear thousands of buckets
        if (collisionShapes.size() > 256) {
            collisionShapes = new HashMap<>();
        } else {
            collisionShapes.clear();
        }
    }

    private CollisionBlock collisionBlock(World world, int x, int y, int z) {
        BlockCell key = new BlockCell(x, y, z);
        CollisionBlock cached = collisionShapes.get(key);
        if (cached != null) {
            return cached;
        }
        Block block = world.getBlockAt(x, y, z);
        org.bukkit.Material material = block.getType();
        List<BoundingBox> boxes = material.isAir() ? List.of() : shapes(block);
        // store world-space boxes once, instead of cloning them on every edge probe
        boxes = boxes.stream().map(box -> box.clone().shift(x, y, z)).toList();
        cached = new CollisionBlock(material, boxes);
        collisionShapes.put(key, cached);
        return cached;
    }

    GameNpcController(GameNpc npc) {
        this.npc = npc;
    }

    public void setPathfindingMode(PathfindingMode mode) {
        pathfindingMode = Objects.requireNonNull(mode);
    }

    public PathfindingMode pathfindingMode() {
        return pathfindingMode;
    }

    public void moveTo(GameLocation location) {
        navigate(List.of(Objects.requireNonNull(location, "location")), null, false);
    }

    public void moveAlong(List<GameLocation> locations) {
        navigate(List.copyOf(locations), null, false);
    }

    // follow a prevalidated route, replanning if temporary collision geometry blocks it
    public void pathfindAlong(List<GameLocation> locations) {
        navigate(List.copyOf(locations), null, false);
        pathfinding = true;
    }

    public void follow(Supplier<GameLocation> location) {
        navigate(List.of(), Objects.requireNonNull(location, "location"), false);
    }

    public void follow(GameEntityBase entity) {
        Objects.requireNonNull(entity, "entity");
        if (entity.world() != npc.world()) {
            throw new IllegalArgumentException("NPC target belongs to another game world.");
        }
        follow(() -> entity.isDead() || (entity instanceof com.donutsforlife11.donutgame.api.player.GamePlayer player && !player.isOnline()) ? null
                : entity.getLocation());
    }

    public void pathfindTo(GameLocation location) {
        navigate(List.of(Objects.requireNonNull(location, "location")), null, true);
    }

    public void pathfindFollowing(Supplier<GameLocation> location) {
        navigate(List.of(), Objects.requireNonNull(location, "location"), true);
    }

    public void pathfindFollowing(GameEntityBase entity) {
        Objects.requireNonNull(entity, "entity");
        if (entity.world() != npc.world()) {
            throw new IllegalArgumentException("NPC target belongs to another game world.");
        }
        pathfindFollowing(() -> entity.isDead() || (entity instanceof com.donutsforlife11.donutgame.api.player.GamePlayer player && !player.isOnline()) ? null
                : entity.getLocation());
    }

    private void navigate(List<GameLocation> locations, Supplier<GameLocation> following, boolean pathfinding) {
        npc.requireCurrentWorld();
        for (GameLocation location : locations) {
            GameScope.requireLocation(npc.world(), location);
            if (!Double.isFinite(location.x()) || !Double.isFinite(location.y()) || !Double.isFinite(location.z())) {
                throw new IllegalArgumentException("Navigation locations must be finite and in the NPC's world.");
            }
        }
        cancelNavigation();
        this.following = following;
        this.pathfinding = pathfinding;
        target = locations.isEmpty() ? null : locations.getLast().inWorld(npc.world());
        navigating = true;
        if (npc.isImmovable()) {
            this.following = null;
            finishNavigation(false);
        } else if (following == null) {
            route = pathfinding ? findPath(target) : locations;
            if (route.isEmpty()) {
                finishNavigation(locations.isEmpty());
            }
        } else {
            navigating = false; // the first supplied destination starts the first attempt
        }
    }

    public void cancelNavigation() {
        npc.requireCurrentWorld();
        cancelNavigationInternal();
    }

    void cancelNavigationInternal() {
        clearCollisionShapes();
        following = null;
        target = null;
        route = List.of();
        waypoint = 0;
        elapsed = 0;
        retryTicks = 0;
        repathTicks = 0;
        boolean wasNavigating = navigating;
        navigating = false;
        if (wasNavigating && npc.isInCurrentWorld()) {
            Vector velocity = npc.mannequin.getVelocity();
            npc.mannequin.setVelocity(velocity.setX(0).setZ(0));
            npc.mannequin.setJumping(false);
        }
    }

    public void pause() {
        npc.requireCurrentWorld();
        paused = true;
        if (navigating) {
            npc.mannequin.setVelocity(npc.mannequin.getVelocity().setX(0).setZ(0));
            npc.mannequin.setJumping(false);
        }
    }

    public void resume() {
        npc.requireCurrentWorld();
        paused = false;
    }

    public boolean isPaused() {
        return paused;
    }

    public boolean isNavigating() {
        return navigating;
    }

    public GameLocation navigationTarget() {
        return target;
    }

    public void setArrivalDistance(double range) {
        if (!Double.isFinite(range) || range <= 0) {
            throw new IllegalArgumentException("Arrival distance must be finite and positive.");
        }
        arrivalDistance = range;
    }

    public double arrivalDistance() {
        return arrivalDistance;
    }

    public void setNavigationRange(double range) {
        if (!Double.isFinite(range) || range <= 0) {
            throw new IllegalArgumentException("Navigation range must be finite and positive.");
        }
        navigationRange = range;
    }

    public double navigationRange() {
        return navigationRange;
    }

    public void setNavigationTimeout(int ticks) {
        if (ticks < -1) {
            throw new IllegalArgumentException("Navigation timeout must be -1 or nonnegative.");
        }
        timeout = ticks;
    }

    public int navigationTimeout() {
        return timeout;
    }

    public void setVerticalTolerance(double height) {
        if (!Double.isFinite(height) || height < 0) {
            throw new IllegalArgumentException("Vertical tolerance must be finite and nonnegative.");
        }
        verticalTolerance = height;
    }

    public double verticalTolerance() {
        return verticalTolerance;
    }

    public PathfindSettings pathfindSettings() {
        return settings;
    }

    public void onNavigationSuccess(Consumer<GameNpc> action) {
        successAction = action;
    }

    public void onNavigationFail(Consumer<GameNpc> action) {
        failAction = action;
    }

    void finishNavigation(boolean success) {
        navigating = false;
        target = null;
        route = List.of();
        waypoint = 0;
        elapsed = 0;
        retryTicks = success ? 0 : 40;
        npc.mannequin.setVelocity(npc.mannequin.getVelocity().setX(0).setZ(0));
        npc.mannequin.setJumping(false);
        Consumer<GameNpc> action = success ? successAction : failAction;
        if (action != null) {
            action.accept(npc);
        }
    }

    void tick() {
        clearCollisionShapes();
        if (paused || (!navigating && following == null)) {
            return;
        }
        if (npc.isImmovable()) {
            following = null;
            if (navigating) {
                finishNavigation(false);
            }
            return;
        }
        Location position = npc.mannequin.getLocation();
        if (following != null) {
            GameLocation supplied = following.get();
            boolean valid = supplied != null && (supplied.world() == null || supplied.world() == npc.world()) && Double.isFinite(supplied.x())
                    && Double.isFinite(supplied.y()) && Double.isFinite(supplied.z());
            double distance = valid ? position.toVector().distanceSquared(new Vector(supplied.x(), supplied.y(), supplied.z())) : Double.POSITIVE_INFINITY;
            if (distance > navigationRange * navigationRange) {
                if (navigating) {
                    finishNavigation(false);
                }
                return;
            }
            if (!navigating && distance <= arrivalDistance * arrivalDistance) {
                return;
            }
            if (!navigating && retryTicks > 0) {
                retryTicks--;
                return;
            }
            boolean changed = target == null
                    || new Vector(target.x(), target.y(), target.z()).distanceSquared(new Vector(supplied.x(), supplied.y(), supplied.z())) > 0.25;
            boolean needsRoute = !navigating || (changed && (!pathfinding || --repathTicks <= 0));
            // keep steering a valid route while waiting for the shared search
            // budget A busy tick is not a navigation failure or an arrival
            if (needsRoute && (!pathfinding || canRepath())) {
                target = supplied.inWorld(npc.world());
                if (!navigating) {
                    elapsed = 0;
                }
                navigating = true;
                repathTicks = 10;
                route = pathfinding ? findPath(target) : List.of(target);
                waypoint = 0;
                if (route.isEmpty()) {
                    finishNavigation(false);
                    return;
                }
            }
        }
        if (!navigating) {
            return;
        }
        if (pathfindingMode == PathfindingMode.ROUNDED) {
            while (waypoint + 1 < route.size()) {
                GameLocation point = route.get(waypoint);
                if (Math.hypot(point.x() - position.getX(), point.z() - position.getZ()) > 0.35 || Math.abs(point.y() - position.getY()) > 0.2) {
                    break;
                }
                waypoint++;
            }
        }
        GameLocation next = route.get(waypoint);
        double dx = next.x() - position.getX();
        double dy = next.y() - position.getY();
        double dz = next.z() - position.getZ();
        double horizontal = Math.hypot(dx, dz);
        double range = waypoint == route.size() - 1 ? arrivalDistance : Math.min(0.2, arrivalDistance);
        if (horizontal * horizontal + dy * dy <= range * range) {
            if (++waypoint == route.size()) {
                finishNavigation(true);
            }
            return;
        }
        if (timeout != -1 && elapsed++ >= timeout) {
            finishNavigation(false);
            return;
        }
        if (horizontal < 1.0E-6) {
            return;
        }
        double ux = dx / horizontal;
        double uz = dz / horizontal;
        if (settings.openDoors()) {
            openPassages(position, ux, uz);
        }
        // probe the full hitbox ahead The same geometry is used by A* and direct steering
        double probe = Math.min(horizontal, 0.45);
        double floor = standingHeight(position.getX() + ux * probe, position.getY(), position.getZ() + uz * probe);
        if (!Double.isFinite(floor)
                || !canTraverse(position.getX(), position.getY(), position.getZ(), position.getX() + ux * probe, floor, position.getZ() + uz * probe)) {
            npc.mannequin.setVelocity(npc.mannequin.getVelocity().setX(0).setZ(0));
            if (pathfinding && --repathTicks <= 0 && canRepath()) {
                repathTicks = 10;
                route = findPath(target);
                waypoint = 0;
                if (route.isEmpty()) {
                    finishNavigation(false);
                }
            }
            return;
        }
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        double delta = ((yaw - npc.mannequin.getBodyYaw() + 540) % 360) - 180;
        yaw = npc.mannequin.getBodyYaw() + (float) Math.clamp(delta, -turnSpeed, turnSpeed);
        if (turnSpeed < 180) {
            if (java.util.concurrent.ThreadLocalRandom.current().nextDouble() < 0.008) {
                headTarget = java.util.concurrent.ThreadLocalRandom.current().nextDouble(-18, 18);
            }
            headOffset += Math.clamp(headTarget - headOffset, -1.5, 1.5);
        }
        npc.mannequin.setRotation(yaw + (float) headOffset, position.getPitch());
        npc.mannequin.setBodyYaw(yaw);
        double rise = floor - position.getY();
        double step = Math.min(verticalTolerance, npc.attributeValue(Attribute.STEP_HEIGHT));
        if (rise > step + 1.0E-5 && npc.mannequin.isOnGround()) {
            npc.jump();
        }
        // match vanilla ground acceleration; the mannequin applies native friction, gravity,
        // collisions and jumping No teleports or replacement physics loop are used
        Block below = position.getWorld().getBlockAt(position.getBlockX(), (int) Math.floor(position.getY() - 0.500001), position.getBlockZ());
        double friction = below.getType().getSlipperiness();
        double speed = npc.attributeValue(Attribute.MOVEMENT_SPEED) * (npc.isSprinting() && !npc.isSneaking() ? 1.3 : 1.0);
        double acceleration = npc.mannequin.isInWater() ? 0.02
                : npc.mannequin.isOnGround() ? speed * 0.216 / (friction * friction * friction) : npc.isSprinting() ? 0.026 : 0.02;
        acceleration *= 0.98 * (npc.isSneaking() ? npc.attributeValue(Attribute.SNEAKING_SPEED) : 1.0);
        Vector velocity = npc.mannequin.getVelocity();
        velocity.setX(velocity.getX() + ux * acceleration).setZ(velocity.getZ() + uz * acceleration);
        // brake near a waypoint without replacing vertical momentum or overshooting a turn
        double horizontalSpeed = Math.hypot(velocity.getX(), velocity.getZ());
        if (horizontalSpeed > horizontal) {
            velocity.setX(ux * horizontal).setZ(uz * horizontal);
        }
        npc.mannequin.setVelocity(velocity);
    }

    // bounded A*: cardinal edges avoid diagonal corner cutting; no chunks are loaded
    public List<GameLocation> findPath(GameLocation location) {
        npc.requireCurrentWorld();
        GameScope.requireLocation(npc.world(), location);
        Objects.requireNonNull(location, "location");
        if ((location.world() != null && location.world() != npc.world()) || !Double.isFinite(location.x()) || !Double.isFinite(location.y())
                || !Double.isFinite(location.z())) {
            throw new IllegalArgumentException("Path destination must be finite and in the NPC's world.");
        }
        canRepath(); // reset per-tick accounting; explicit synchronous API calls still complete
        searchesThisTick++;
        Location start = npc.mannequin.getLocation();
        clearCollisionShapes();
        double destinationHeight = standingHeight(location.x(), location.y(), location.z());
        if (!Double.isFinite(destinationHeight) || Math.abs(destinationHeight - location.y()) > arrivalDistance) {
            clearCollisionShapes();
            return List.of();
        }
        Vector destination = new Vector(location.x(), location.y(), location.z());
        double radiusSquared = settings.radius() * settings.radius();
        if (start.toVector().distanceSquared(destination) > radiusSquared) {
            clearCollisionShapes();
            return List.of();
        }
        GameLocation origin = new GameLocation(npc.world(), start.getX(), start.getY(), start.getZ());
        // discounted passage routes still need A*: a clear straight line must
        // not bypass the module's preference for using doors and gates
        if (settings.passageCost() == 1 && traversableSegment(origin, location)) {
            clearCollisionShapes();
            return List.of(location.inWorld(npc.world()));
        }
        // each cell's collision surface is evaluated once per search, including failed cells
        record Cell(int x, long y, int z) {
        }
        record Node(GameLocation location, Cell cell, Node parent, double cost, double score) {
        }
        Map<Cell, Double> heights = new HashMap<>();
        Map<Cell, Double> costs = new HashMap<>();
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::score));
        Cell startCell = new Cell(start.getBlockX(), Math.round(start.getY() * 16), start.getBlockZ());
        open.add(new Node(new GameLocation(npc.world(), start.getX(), start.getY(), start.getZ()), startCell, null, 0, start.toVector().distance(destination)));
        costs.put(startCell, 0.0);
        int expanded = 0;
        while (!open.isEmpty() && expanded++ < 4096) {
            Node current = open.poll();
            if (current.cost() > costs.getOrDefault(current.cell(), Double.POSITIVE_INFINITY)) {
                continue;
            }
            GameLocation at = current.location();
            // connect to the exact destination rather than silently accepting a nearby block
            if (current.cell().x() == location.blockX() && current.cell().z() == location.blockZ() && Math.abs(at.y() - destinationHeight) <= arrivalDistance
                    && canTraverse(at.x(), at.y(), at.z(), location.x(), destinationHeight, location.z())) {
                List<GameLocation> path = new ArrayList<>();
                path.add(new GameLocation(npc.world(), location.x(), destinationHeight, location.z()));
                for (Node node = current; node.parent() != null; node = node.parent()) {
                    path.add(node.location());
                }
                Collections.reverse(path);
                if (pathfindingMode == PathfindingMode.ROUNDED) {
                    path = roundPath(path);
                }
                clearCollisionShapes();
                return List.copyOf(path);
            }
            for (int direction = 0; direction < 4; direction++) {
                int x = current.cell().x() + (direction == 0 ? 1 : direction == 1 ? -1 : 0);
                int z = current.cell().z() + (direction == 2 ? 1 : direction == 3 ? -1 : 0);
                double px = x + 0.5;
                double pz = z + 0.5;
                if ((px - start.getX()) * (px - start.getX()) + (pz - start.getZ()) * (pz - start.getZ()) > radiusSquared) {
                    continue;
                }
                Cell probe = new Cell(x, Math.round(at.y() * 16), z);
                double y = heights.computeIfAbsent(probe, ignored -> standingHeight(px, at.y(), pz));
                if (!Double.isFinite(y) || (px - start.getX()) * (px - start.getX()) + (y - start.getY()) * (y - start.getY())
                        + (pz - start.getZ()) * (pz - start.getZ()) > radiusSquared) {
                    continue;
                }
                Cell cell = new Cell(x, Math.round(y * 16), z);
                Block foot = start.getWorld().getBlockAt(x, (int) Math.floor(y), z);
                double weight = passage(foot) ? settings.passageCost() : 1;
                double cost = current.cost() + weight * Math.hypot(Math.hypot(px - at.x(), pz - at.z()), y - at.y());
                if (cost >= costs.getOrDefault(cell, Double.POSITIVE_INFINITY)) {
                    continue;
                }
                if (!canTraverse(at.x(), at.y(), at.z(), px, y, pz)) {
                    continue;
                }
                costs.put(cell, cost);
                double heuristic = Math
                        .sqrt((px - location.x()) * (px - location.x()) + (y - location.y()) * (y - location.y()) + (pz - location.z()) * (pz - location.z()));
                open.add(new Node(new GameLocation(npc.world(), px, y, pz), cell, current, cost, cost + heuristic * settings.passageCost()));
            }
        }
        clearCollisionShapes();
        return List.of();
    }

    private List<GameLocation> roundPath(List<GameLocation> path) {
        // remove redundant waypoints only after sampling floor support and the complete hitbox
        var simplified = new ArrayList<GameLocation>();
        GameLocation anchor = npc.getLocation();
        for (int index = 0; index < path.size();) {
            int farthest = index;
            for (int candidate = Math.min(path.size() - 1, index + 12); candidate > index; candidate--) {
                if (traversableSegment(anchor, path.get(candidate))) {
                    farthest = candidate;
                    break;
                }
            }
            anchor = path.get(farthest);
            simplified.add(anchor);
            index = farthest + 1;
        }
        path = simplified;
        List<GameLocation> corners = new ArrayList<>();
        corners.add(npc.getLocation());
        // merge straight runs so turns can sweep over several blocks rather than every A* cell
        for (int i = 0; i < path.size(); i++) {
            GameLocation previous = corners.getLast(), current = path.get(i);
            if (i + 1 < path.size()) {
                GameLocation next = path.get(i + 1);
                double ax = current.x() - previous.x(), az = current.z() - previous.z();
                double bx = next.x() - current.x(), bz = next.z() - current.z();
                if (Math.abs(previous.y() - current.y()) < 0.001 && Math.abs(current.y() - next.y()) < 0.001 && Math.abs(ax * bz - az * bx) < 0.001
                        && ax * bx + az * bz > 0) {
                    continue;
                }
            }
            corners.add(current);
        }
        List<GameLocation> rounded = new ArrayList<>();
        rounded.add(corners.getFirst());
        for (int i = 1; i + 1 < corners.size(); i++) {
            GameLocation before = corners.get(i - 1), corner = corners.get(i), after = corners.get(i + 1);
            double incoming = Math.hypot(corner.x() - before.x(), corner.z() - before.z());
            double outgoing = Math.hypot(after.x() - corner.x(), after.z() - corner.z());
            if (incoming < 0.01 || outgoing < 0.01 || Math.abs(before.y() - corner.y()) > 0.001 || Math.abs(after.y() - corner.y()) > 0.001) {
                rounded.add(corner);
                continue;
            }
            double radius = Math.min(1.8, Math.min(incoming, outgoing) * 0.45);
            GameLocation entry = interpolate(corner, before, radius / incoming);
            GameLocation exit = interpolate(corner, after, radius / outgoing);
            rounded.add(entry);
            int samples = Math.max(4, (int) Math.ceil(radius * 8));
            for (int sample = 1; sample <= samples; sample++) {
                double t = sample / (double) samples;
                rounded.add(interpolate(interpolate(entry, corner, t), interpolate(corner, exit, t), t));
            }
        }
        rounded.add(corners.getLast());
        // validate the full hitbox along every segment; tight corners retain the original safe route
        GameLocation previous = rounded.getFirst();
        for (GameLocation next : rounded.subList(1, rounded.size())) {
            double length = Math.hypot(next.x() - previous.x(), next.z() - previous.z());
            int samples = Math.max(1, (int) Math.ceil(length / 0.2));
            GameLocation step = previous;
            for (int sample = 1; sample <= samples; sample++) {
                GameLocation probe = interpolate(previous, next, sample / (double) samples);
                double floor = standingHeight(probe.x(), probe.y(), probe.z());
                if (!Double.isFinite(floor) || Math.abs(floor - probe.y()) > 0.1
                        || !canTraverse(step.x(), step.y(), step.z(), probe.x(), probe.y(), probe.z())) {
                    return path;
                }
                step = probe;
            }
            previous = next;
        }
        return List.copyOf(rounded.subList(1, rounded.size()));
    }

    private GameLocation interpolate(GameLocation a, GameLocation b, double t) {
        return new GameLocation(npc.world(), a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t, a.z() + (b.z() - a.z()) * t);
    }

    private boolean traversableSegment(GameLocation from, GameLocation to) {
        if (Math.abs(from.y() - to.y()) > 0.001) {
            return false;
        }
        int samples = Math.max(1, (int) Math.ceil(Math.hypot(to.x() - from.x(), to.z() - from.z()) / 0.2));
        GameLocation previous = from;
        for (int i = 1; i <= samples; i++) {
            GameLocation point = interpolate(from, to, i / (double) samples);
            double floor = standingHeight(point.x(), point.y(), point.z());
            if (!Double.isFinite(floor) || Math.abs(floor - point.y()) > 0.1
                    || !canTraverse(previous.x(), previous.y(), previous.z(), point.x(), point.y(), point.z())) {
                return false;
            }
            previous = point;
        }
        return true;
    }

    // find a safe collision surface under the NPC's footprint, including partial blocks
    private double standingHeight(double x, double fromY, double z) {
        World world = npc.mannequin.getWorld();
        double halfWidth = npc.mannequin.getWidth() / 2 - 1.0E-5;
        double maximum = fromY + Math.min(verticalTolerance, 1.25);
        double minimum = fromY - 3;
        double highest = Double.NEGATIVE_INFINITY;
        boolean safe = false;
        for (int bx = (int) Math.floor(x - halfWidth); bx <= (int) Math.floor(x + halfWidth); bx++) {
            for (int bz = (int) Math.floor(z - halfWidth); bz <= (int) Math.floor(z + halfWidth); bz++) {
                if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
                    return Double.NaN;
                }
                for (int by = Math.max(world.getMinHeight(), (int) Math.floor(minimum) - 1); by <= Math.min(world.getMaxHeight() - 1,
                        (int) Math.floor(maximum)); by++) {
                    CollisionBlock block = collisionBlock(world, bx, by, bz);
                    var shapes = block.shapes();
                    for (BoundingBox shape : shapes) {
                        double top = shape.getMaxY();
                        if (top < minimum || top > maximum + 1.0E-5 || top < highest - 1.0E-5 || shape.getMaxX() <= x - halfWidth
                                || shape.getMinX() >= x + halfWidth || shape.getMaxZ() <= z - halfWidth || shape.getMinZ() >= z + halfWidth) {
                            continue;
                        }
                        // unsafe supports must win over a safe floor underneath them
                        if (top > highest + 1.0E-5) {
                            highest = top;
                            safe = settings.walkable.contains(block.material());
                        } else {
                            safe &= settings.walkable.contains(block.material());
                        }
                    }
                }
            }
        }
        return safe && Double.isFinite(highest) && canTraverse(x, highest, z, x, highest, z) ? highest : Double.NaN;
    }

    // sweep a standing hitbox over an edge, checking headroom, hazards and real shapes
    private boolean canTraverse(double x, double y, double z, double tx, double ty, double tz) {
        if (ty - y > Math.min(verticalTolerance, 1.25) + 1.0E-5 || y - ty > 3.0) {
            return false;
        }
        World world = npc.mannequin.getWorld();
        double halfWidth = npc.mannequin.getWidth() / 2 - 1.0E-5;
        double height = npc.mannequin.getHeight();
        double topY = Math.max(y, ty);
        if (Math.min(y, ty) < world.getMinHeight() || topY + height >= world.getMaxHeight()) {
            return false;
        }
        BoundingBox swept = new BoundingBox(Math.min(x, tx) - halfWidth, topY + 1.0E-5, Math.min(z, tz) - halfWidth, Math.max(x, tx) + halfWidth,
                topY + height - 1.0E-5, Math.max(z, tz) + halfWidth);
        BoundingBox landing = new BoundingBox(tx - halfWidth, ty + 1.0E-5, tz - halfWidth, tx + halfWidth, ty + height - 1.0E-5, tz + halfWidth);
        BoundingBox lift = new BoundingBox(x - halfWidth, y + 1.0E-5, z - halfWidth, x + halfWidth, topY + height - 1.0E-5, z + halfWidth);
        for (int bx = (int) Math.floor(swept.getMinX()); bx <= (int) Math.floor(swept.getMaxX()); bx++) {
            for (int bz = (int) Math.floor(swept.getMinZ()); bz <= (int) Math.floor(swept.getMaxZ()); bz++) {
                if (!world.isChunkLoaded(bx >> 4, bz >> 4)) {
                    return false;
                }
                for (int by = Math.max(world.getMinHeight(), (int) Math.floor(Math.min(y, ty)) - 1); by <= Math.min(world.getMaxHeight() - 1,
                        (int) Math.floor(swept.getMaxY())); by++) {
                    CollisionBlock block = collisionBlock(world, bx, by, bz);
                    var shapes = block.shapes();
                    if (!settings.crossable.contains(block.material())) {
                        BoundingBox blockBox = new BoundingBox(bx, by, bz, bx + 1, by + 1, bz + 1);
                        if (blockBox.overlaps(swept) || blockBox.overlaps(landing) || blockBox.overlaps(lift)) {
                            return false;
                        }
                    }
                    for (BoundingBox shape : shapes) {
                        if (shape.overlaps(swept) || shape.overlaps(landing) || shape.overlaps(lift)) {
                            return false;
                        }
                    }
                }
            }
        }
        return true;
    }

    private boolean passage(Block block) {
        return settings.openDoors() && settings.allowsPassage(block.getType()) && block.getBlockData() instanceof org.bukkit.block.data.Openable;
    }

    private List<BoundingBox> shapes(Block block) {
        // evaluate the actual open geometry, including trapdoors' support and orientation
        // planning never mutates blocks; steering opens only passages on the selected route
        if (passage(block) && block.getBlockData() instanceof org.bukkit.block.data.Openable open) {
            open.setOpen(true);
            return List.copyOf(open.getCollisionShape(block.getLocation()).getBoundingBoxes());
        }
        return List.copyOf(block.getCollisionShape().getBoundingBoxes());
    }

    private void openPassages(Location position, double dx, double dz) {
        int x = (int) Math.floor(position.getX() + dx);
        int z = (int) Math.floor(position.getZ() + dz);
        boolean changed = false;
        for (int y = position.getBlockY(); y <= position.getBlockY() + 1; y++) {
            Block block = position.getWorld().getBlockAt(x, y, z);
            if (!passage(block) || !(block.getBlockData() instanceof org.bukkit.block.data.Openable open)) {
                continue;
            }
            changed = true;
            if (passageAction != null) {
                passageAction.accept(npc.world().blockAt(new GameLocation(npc.world(), x, y, z)));
                continue;
            }
            if (open.isOpen()) {
                continue;
            }
            org.bukkit.Material type = block.getType();
            open.setOpen(true);
            block.setBlockData(open, true);
            npc.world().owner().timeManager().newTimer(80).onFinish(ignored -> {
                if (!npc.isInCurrentWorld() || block.getType() != type || !(block.getBlockData() instanceof org.bukkit.block.data.Openable current)) {
                    return;
                }
                current.setOpen(false);
                block.setBlockData(current, true);
            }).start();
        }
        if (changed) {
            clearCollisionShapes();
        }
    }
}
