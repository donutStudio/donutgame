package com.donutsforlife11.microrush;

import java.util.*;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerMoveEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import com.donutsforlife11.donutgame.api.entity.GameEntity;
import com.donutsforlife11.donutgame.api.event.GameEvent;
import com.donutsforlife11.donutgame.api.map.*;
import com.donutsforlife11.donutgame.api.player.GamePlayer;
import com.donutsforlife11.donutgame.api.time.GameTimer;
import com.donutsforlife11.donutgame.api.item.GameKits;
import com.donutsforlife11.donutgame.api.item.GameItem;

public abstract class Microgame {
    protected final MicroRush game;
    protected final GameMap map;
    private final String id;
    private final List<GameTimer> timers = new ArrayList<>();
    private final List<GameEntity> entities = new ArrayList<>();
    private final Map<UUID, GameItem> ammunition = new HashMap<>();

    protected Microgame(MicroRush game, GameMap map, String id) {
        this.game = game;
        this.map = map;
        this.id = id;
    }

    public final String name() {
        return MicroRush.displayName(id);
    }

    public void validate() {
    }

    public void start() {
    }

    public boolean beginOvertime() {
        return false;
    }

    public void setupPlayer(GamePlayer player) {
        player.setRestoreSprintingOnRespawn(true);
        player.setSpectatablePlayers(List::of);
        player.setSpectatableTeams(() -> game.teamManager().getTeams());
        GameLocation spawn = spawn(game.team(player));
        player.reset();
        player.setSpawnPoint(spawn);
        // respawn handles players whose vanilla death callback is still pending
        player.respawn(0, () -> {
            preparePlayer(player);
            return spawn;
        });
    }

    private void preparePlayer(GamePlayer player) {
        player.setGameMode(GameMode.SURVIVAL);
        player.clearActivePotionEffects();
        player.clearItems();
        player.heal();
        player.setFoodLevel(20);
        player.clearExperience();
        GameKits.give(game, player, game.kit(id));
        effects(player);
        game.prepareLayout(player);

        if (id.equals("sniper_showdown") || id.equals("terror_tower")) {
            player.inventory().contents().stream().filter(item -> item != null && item.getType() == Material.ARROW).findFirst()
                    .ifPresent(item -> ammunition.put(player.uuid(), item));
        }
    }

    protected void effects(GamePlayer player) {
    }

    public void lateJoin(GamePlayer player) {
        setupPlayer(player);
    }

    public void quit(GamePlayer player) {
    }

    public void death(GamePlayer player) {

        player.respawn(Math.max(0, game.config().getInt("respawn_delay", 1)) * 20, () -> {
            effects(player);
            return spawn(game.team(player));
        });
    }

    public void move(GameEvent<PlayerMoveEvent> event) {

        if (event.getTo().y() < map.getRegion("arena").min().y() - 2) {
            event.getPlayer().kill();
        }
    }

    public void breakBlock(GameEvent<BlockBreakEvent> event) {
        event.setCancelled(true);
    }

    public void placeBlock(GameEvent<BlockPlaceEvent> event) {
        event.setCancelled(true);
    }

    public void damage(GameEvent<EntityDamageEvent> event) {
    }

    public void attack(GameEvent<PrePlayerAttackEntityEvent> event) {
    }

    public void projectile(GameEvent<ProjectileHitEvent> event) {
    }

    public void explosion(GameEvent<EntityExplodeEvent> event) {
    }

    public void launched(GameEvent<ProjectileLaunchEvent> event) {
        GamePlayer player = event.getShooter();
        if (player != null && ammunition.containsKey(player.uuid())) {
            after(1, () -> {
                if (!player.isSpectator() && player.inventory().contents().stream().noneMatch(item -> item != null && item.getType() == Material.ARROW)) {
                    GameItem arrow = new GameItem(ammunition.get(player.uuid()).copyBukkitItem());
                    arrow.setAmount(1);
                    player.inventory().give(arrow);
                }
            });
        }
    }

    public void stop() {
        timers.forEach(GameTimer::cancel);
        timers.clear();
        entities.forEach(entity -> {
            if (!entity.isDead()) {
                entity.remove();
            }
        });
        entities.clear();
    }

    public final void track(GameEntity entity) {
        entities.add(entity);
    }

    protected final void after(int ticks, Runnable action) {
        timers.add(game.timeManager().newTimer(ticks).onFinish(ignored -> {
            if (active()) {
                action.run();
            }
        }).start());
    }

    protected final void every(int ticks, Runnable action) {
        timers.add(game.timeManager().newTimer().onTick(ticks, ignored -> {
            if (active()) {
                action.run();
            }
        }).start());
    }

    protected final boolean active() {
        return game.playing(this);
    }

    public GameLocation spawn(int team) {

        GameLocation point = map.getPoint(team == 0 ? "red_spawn" : "blue_spawn");
        GameLocation spawn = center(point);
        if (point.yaw() == 0 && point.pitch() == 0) {
            GameLocation middle = map.getRegion("arena").center();
            float yaw = (float) Math.toDegrees(Math.atan2(middle.z() - spawn.z(), middle.x() - spawn.x())) - 90;
            return new GameLocation(spawn.world(), spawn.x(), spawn.y(), spawn.z(), yaw, 0);
        }
        return spawn;
    }

    protected final void requirePoint(String name) {
        if (map.getPoint(name) == null) {
            throw new IllegalArgumentException(name() + " needs point " + name);
        }
    }

    protected final void requireRegion(String name) {
        if (map.getRegion(name) == null) {
            throw new IllegalArgumentException(name() + " needs region " + name);
        }
    }

    protected final boolean sameBlock(GameLocation a, GameLocation b) {
        return a.blockX() == b.blockX() && a.blockY() == b.blockY() && a.blockZ() == b.blockZ();
    }

    protected final double distance(GameLocation a, GameLocation b) {
        return Math.pow(a.x() - b.x(), 2) + Math.pow(a.y() - b.y(), 2) + Math.pow(a.z() - b.z(), 2);
    }

    protected final GameLocation center(GameLocation point) {
        return new GameLocation(point.world(), point.blockX() + 0.5, point.y(), point.blockZ() + 0.5, point.yaw(), point.pitch());
    }

    protected final boolean otherSide(GamePlayer player, GameLocation location) {
        if (game.team(player) < 0) {
            return false;
        }
        return distance(location, spawn(1 - game.team(player))) < distance(location, spawn(game.team(player)));
    }

    protected final boolean inSlimeGoal(GameEntity ball, int team) {
        String name = team == 0 ? "objective_a" : "objective_b";
        var hitbox = ball.getBoundingBox();
        // datapack dx=6,dy=6,dz=6 is a 7-block box testing hitbox intersection, without a radius
        for (GameLocation point : map.getPoints(name)) {
            if (new org.bukkit.util.BoundingBox(point.x(), point.y(), point.z(), point.x() + 7, point.y() + 7, point.z() + 7).overlaps(hitbox)) {
                return true;
            }
        }
        if (!map.getPoints(name).isEmpty()) {
            return false;
        }
        GameRegion region = map.getRegion(name);
        return region != null && new org.bukkit.util.BoundingBox(region.min().x(), region.min().y(), region.min().z(), region.max().x() + 1,
                region.max().y() + 1, region.max().z() + 1).overlaps(hitbox);
    }

    protected final boolean enemyHalf(GamePlayer player, GameLocation location) {

        GameRegion region = map.getRegion(game.team(player) == 0 ? "blue_spawn" : "red_spawn");
        return region != null && region.contains(location);
    }

    protected final boolean nearGoal(GameLocation position, int team, double radius) {
        String goal = team == 0 ? "objective_a" : "objective_b";
        int extent = id.equals("boom_ball") ? 4 : 6;
        for (var point : map.getPoints(goal)) {
            if (GoalBounds.near(position.x(), position.y(), position.z(), point.x(), point.y(), point.z(), point.x() + extent + 1, point.y() + extent + 1,
                    point.z() + extent + 1, radius)) {
                return true;
            }
        }
        var region = map.getRegion(goal);
        return region != null && GoalBounds.near(position.x(), position.y(), position.z(), region.min().x(), region.min().y(), region.min().z(),
                region.max().x() + 1, region.max().y() + 1, region.max().z() + 1, radius);
    }

    protected final boolean water(GameLocation at) {
        return game.world().blockAt(at).is(Material.WATER);
    }
}
