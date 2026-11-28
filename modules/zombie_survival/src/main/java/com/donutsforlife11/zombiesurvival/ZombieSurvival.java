package com.donutsforlife11.zombiesurvival;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.event.EventPriority;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import com.donutsforlife11.donutgame.api.game.GameModule;
import com.donutsforlife11.donutgame.api.event.*;
import com.donutsforlife11.donutgame.api.map.*;
import com.donutsforlife11.donutgame.api.player.GamePlayer;
import com.donutsforlife11.donutgame.api.team.GameTeam;
import com.donutsforlife11.donutgame.api.time.GameTimer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

public final class ZombieSurvival extends GameModule {
    static final class Participant {
        final UUID id;
        boolean alive = true;
        boolean expired;
        int offlineSince = -1;
        GameLocation lastLocation;
        int deaths, kills, revives;

        Participant(GamePlayer player) {
            id = player.uuid();
            lastLocation = player.getLocation();
        }
    }

    final Map<UUID, Participant> participants = new LinkedHashMap<>();
    ZombieSurvivalMapSettings settings;
    ZombieSurvivalProtection protection;
    ZombieSurvivalGeneration generation;
    ZombieSurvivalMobManager mobs;
    ZombieSurvivalBlockBreaking breaking;
    ZombieSurvivalRevives revives;
    private ZombieSurvivalSidebar sidebar;
    private GameTeam team;
    private GameTimer loop;
    private final Map<UUID, Boolean> dark = new HashMap<>();
    private final Map<UUID, Integer> protectionUntil = new HashMap<>();
    private boolean running, ending;
    private Set<UUID> resetParticipants = Set.of();
    boolean night;
    int day, nightsSurvived, ticks, periodStarted;
    int dayTicks, nightTicks;
    double difficulty;
    long seed;
    Random random;

    @Override
    public void beforeLoad() {
        super.beforeLoad();
        protection = new ZombieSurvivalProtection(this);
        revives = new ZombieSurvivalRevives(this);
        mobs = new ZombieSurvivalMobManager(this);
        breaking = new ZombieSurvivalBlockBreaking(this);
        generation = new ZombieSurvivalGeneration(this);
        registerGameEventHandlers(protection);
        registerGameEventHandlers(revives);
        registerGameEventHandlers(mobs);
        registerGameEventHandlers(breaking);
        registerGameEventHandlers(this);
        prepareBeforeLoad(this::prepareTerrain);
    }

    @Override
    public void onLoad() {
        preparePlayers();
        sidebar = new ZombieSurvivalSidebar(this);
    }

    private CompletableFuture<Void> prepareTerrain() {
        if (world().getPoint("spawn") == null || world().getRegions("playable").isEmpty()) {
            throw new IllegalArgumentException("Zombie Survival requires spawn point(s) and a playable region in map.yml");
        }
        running = ending = night = false;
        day = 1;
        nightsSurvived = ticks = periodStarted = 0;
        dayTicks = seconds("day_duration", 120);
        nightTicks = seconds("night_duration", 120);
        difficulty = SurvivalBalance.clamp(config().getDouble("difficulty", .5), 0, 1);
        settings = new ZombieSurvivalMapSettings(this);
        protection.configure();
        String configuredSeed = config().getString("generation.seed", "random");
        seed = "random".equalsIgnoreCase(configuredSeed) ? new Random().nextLong() : Long.parseLong(configuredSeed);
        random = new Random(seed);
        log("Zombie Survival resource seed: " + seed);
        world().setSpawnLocation(world().getPoint("spawn"));
        world().setDifficulty(Difficulty.HARD);
        world().setHungerEnabled(true);
        var rules = world().gamerules();
        rules.advanceTime(false);
        rules.advanceWeather(true);
        rules.spawnMobs(false); // module spawn events still allow breeding and custom generation
        rules.spawnPatrols(false);
        rules.spawnPhantoms(false);
        rules.spawnWanderingTraders(false);
        rules.spawnerBlocksWork(false);
        rules.mobGriefing(true);
        rules.keepInventory(false);
        rules.naturalHealthRegeneration(true);
        rules.immediateRespawn(true);
        rules.playersSleepingPercentage(101);
        rules.randomTickSpeed(Math.max(0, Math.min(128, config().getInt("random_tick_speed", 32))));
        world().setTime(1000);
        chooseWeather();
        participants.clear();
        dark.clear();
        protectionUntil.clear();
        return world().loadChunks(world().getRegions("playable")).thenCompose(ignored -> generation.prepare())
                .whenComplete((ignored, failure) -> world().releasePreparedChunks());
    }

    private void preparePlayers() {
        team = teamManager().newTeam();
        team.setFriendlyFire(config().getBoolean("friendly_fire", false));
        team.setFriendlyFireDamageTypes(List.of());
        team.setTeamGlow(config().getBoolean("team_glow", true));
        int index = 0;
        var spawns = world().getPoints("spawn");
        for (GamePlayer player : playerManager().getPlayers()) {
            if (player.isSpectator() && !resetParticipants.contains(player.uuid())) {
                continue;
            }
            var spawn = spawns.get(index++ % spawns.size());
            team.addPlayer(player);
            player.setSpectator(false, spawn);
            player.reset();
            player.clearItems();
            player.clearExperience();
            player.setGameMode(GameMode.ADVENTURE);
            player.setInvulnerable(true);
            player.setSpawnPoint(spawn);
            player.setSpectatablePlayers(this::livingPlayers);
            var participant = new Participant(player);
            participant.lastLocation = spawn;
            participants.put(player.uuid(), participant);
        }
        if (participants.isEmpty()) {
            throw new IllegalStateException("Zombie Survival needs at least one participant");
        }
        resetParticipants = Set.of();
    }

    @Override
    public void onStart() {
        begin();
    }

    private void begin() {
        if (running || ending) {
            return;
        }
        running = true;
        sidebar.show();
        for (var p : participants.values()) {
            var player = playerManager().getPlayer(p.id);
            if (player == null) {
                continue;
            }
            player.setGameMode(GameMode.SURVIVAL);
            player.setInvulnerable(false);
            player.heal();
            player.setFoodLevel(20);
            player.setSaturation(5);
        }
        mobs.start();
        announceDay();
        loop = timeManager().newTimer().onTick(5, timer -> tick(timer.elapsedTicks())).start();
    }

    private void tick(int now) {
        ticks = now;
        if (!running) {
            return;
        }
        if (ticks % 20 == 0) {
            checkConnections();
            if (!running) {
                return;
            }
            if (ticks - periodStarted >= (night ? nightTicks : dayTicks)) {
                nextPeriod();
            }
            if (!running) {
                return;
            }
            double fraction = Math.min(1, (double) (ticks - periodStarted) / (night ? nightTicks : dayTicks));
            world().setTime(night ? 13000 + (long) (fraction * 10000) : 1000 + (long) (fraction * 11000));
            visibility();
        }
        mobs.tick();
        if (ticks % Math.max(5, config().getInt("block_breaking.update_interval_ticks", 10) / 5 * 5) == 0) {
            breaking.tick();
        }
        if (!protectionUntil.isEmpty()) {
            protectionUntil.entrySet().removeIf(entry -> {
                if (ticks < entry.getValue()) {
                    return false;
                }
                var player = playerManager().getPlayer(entry.getKey());
                if (player != null) {
                    player.setInvulnerable(false);
                }
                return true;
            });
        }
    }

    private void nextPeriod() {
        periodStarted = ticks;
        if (night) {
            nightsSurvived++;
            int maxDays = Math.max(0, config().getInt("max_days", 0));
            if (maxDays > 0 && nightsSurvived >= maxDays) {
                finish(true);
                return;
            }
            night = false;
            day++;
            mobs.dawn();
            generation.onDay(day);
            chooseWeather();
            announceDay();
        } else {
            night = true;
            mobs.dusk();
        }
    }

    private void checkConnections() {
        int grace = seconds("reconnect_grace_period", 60);
        for (var state : participants.values()) {
            var player = playerManager().getPlayer(state.id);
            if (!state.alive || state.expired) {
                continue;
            }
            if (player != null && player.isOnline()) {
                state.offlineSince = -1;
            } else if (state.offlineSince < 0) {
                state.offlineSince = ticks;
            } else if (ticks - state.offlineSince >= grace) {
                state.alive = false;
                state.expired = true;
            }
        }
        if (participants.values().stream().noneMatch(p -> p.alive && !p.expired)) {
            finish(false);
        }
    }

    private void visibility() {
        String mode = config().getString("night_visibility", "blindness").toLowerCase(Locale.ROOT);
        for (var player : livingPlayers()) {
            boolean dim = night && !mode.equals("none");
            if (dim && mode.equals("adaptive")) {
                int light = world().blockAt(offset(player.getLocation(), 0, 1, 0)).getLightFromBlocks();
                // hysteresis keeps lighting transitions from flickering
                dim = light < (dark.getOrDefault(player.uuid(), false) ? 8 : 5);
            }
            if (dim) {
                var effect = mode.equals("blindness") ? PotionEffectType.BLINDNESS : PotionEffectType.DARKNESS;
                // keep one stable effect; refreshing a short duration repeatedly restarts client fading
                if (!player.hasPotionEffect(effect)) {
                    player.addPotionEffect(new PotionEffect(effect, PotionEffect.INFINITE_DURATION, 0, true, false, false));
                }
            } else if (dark.getOrDefault(player.uuid(), false)) {
                player.removePotionEffect(PotionEffectType.DARKNESS);
                player.removePotionEffect(PotionEffectType.BLINDNESS);
            }
            dark.put(player.uuid(), dim);
        }
    }

    private void announceDay() {
        var players = playerManager().getPlayers();
        uiManager().gameMessage(players, Component.text("Day " + day, NamedTextColor.GRAY));
        uiManager().title(players, Component.text("Day " + day, NamedTextColor.WHITE).decoration(TextDecoration.BOLD, false));
    }

    private void chooseWeather() {
        double thunder = SurvivalBalance.clamp(settings.number("weather.thunder_chance", .02), 0, 1);
        double rain = SurvivalBalance.clamp(settings.number("weather.rain_chance", .08), 0, 1);
        double roll = random.nextDouble();
        world().setWeather(roll < thunder ? GameWeather.THUNDER : roll < thunder + rain ? GameWeather.RAIN : GameWeather.CLEAR);
    }

    @GameEventHandler(priority = EventPriority.HIGH)
    public void death(GameEvent<PlayerDeathEvent> event) {
        var player = event.getPlayer();
        var state = participants.get(player.uuid());
        if (!running || state == null || !state.alive) {
            return;
        }
        state.alive = false;
        state.deaths++;
        event.setKeepInventory(false);
        event.setKeepLevel(false);
        revives.fall(player);
        // disconnected survivors can return during their grace period
        if (participants.values().stream().noneMatch(p -> p.alive && !p.expired)) {
            finish(false);
        }
    }

    @GameEventHandler(priority = EventPriority.LOWEST)
    public void quit(GameEvent<PlayerQuitEvent> event) {
        disconnected(event.getPlayer(), false);
    }

    @GameEventHandler
    public void leave(GameEvent<GamePlayerLeaveEvent> event) {
        disconnected(event.getPlayer(), true);
    }

    private void disconnected(GamePlayer player, boolean explicitLeave) {
        var state = participants.get(player.uuid());
        if (state == null) {
            return;
        }
        state.lastLocation = player.getLocation();
        if (state.offlineSince < 0) {
            state.offlineSince = ticks;
        }
        if (explicitLeave) {
            state.expired = true;
            state.alive = false;
        }
        revives.cancel(player.uuid());
    }

    @GameEventHandler
    public void join(GameEvent<GamePlayerLateJoinEvent> event) {
        var player = event.getPlayer();
        var state = participants.get(player.uuid());
        if (state == null && running && !ending && config().getBoolean("revivable_new_joins", true) && config().getBoolean("revive.enabled", true)) {
            state = new Participant(player);
            state.alive = false;
            state.lastLocation = world().getSpawnLocation();
            participants.put(player.uuid(), state);
            team.addPlayer(player);
            player.setSpawnPoint(state.lastLocation);
            player.setSpectatablePlayers(this::livingPlayers);
            revives.fall(player, true);
            event.setJoinAsSpectator(true);
            event.setSpectatorLocation(state.lastLocation);
            return;
        }
        boolean reconnect = state != null && !state.expired && !ending
                && (state.offlineSince < 0 || ticks - state.offlineSince < seconds("reconnect_grace_period", 60));
        event.setJoinAsSpectator(!reconnect || !state.alive);
        if (reconnect) {
            state.offlineSince = -1;
            team.addPlayer(player);
            if (state.alive) {
                player.teleport(state.lastLocation);
            }
        } else {
            event.setSpectatorLocation(world().getSpawnLocation());
        }
    }

    @GameEventHandler
    public void bed(GameEvent<PlayerBedEnterEvent> event) {
        event.setCancelled(true);
    }

    @GameEventHandler
    public void interact(GameEvent<org.bukkit.event.player.PlayerInteractEvent> event) {
        if (!running) {
            event.setCancelled(true);
        }
    }

    @GameEventHandler
    public void interactEntity(GameEvent<org.bukkit.event.player.PlayerInteractEntityEvent> event) {
        if (!running) {
            event.setCancelled(true);
        }
    }

    @GameEventHandler
    public void openInventory(GameEvent<org.bukkit.event.inventory.InventoryOpenEvent> event) {
        if (!running) {
            event.setCancelled(true);
        }
    }

    @GameEventHandler
    public void clickInventory(GameEvent<org.bukkit.event.inventory.InventoryClickEvent> event) {
        if (!running) {
            event.setCancelled(true);
        }
    }

    @GameEventHandler
    public void dragInventory(GameEvent<org.bukkit.event.inventory.InventoryDragEvent> event) {
        if (!running) {
            event.setCancelled(true);
        }
    }

    @GameEventHandler
    public void damage(GameEvent<org.bukkit.event.entity.EntityDamageEvent> event) {
        if (!running) {
            event.setCancelled(true);
        }
    }

    @GameEventHandler
    public void pickup(GameEvent<org.bukkit.event.entity.EntityPickupItemEvent> event) {
        if (!running) {
            event.setCancelled(true);
        }
    }

    @GameEventHandler
    public void drop(GameEvent<org.bukkit.event.player.PlayerDropItemEvent> event) {
        if (!running) {
            event.setCancelled(true);
        }
    }

    @GameEventHandler
    public void consume(GameEvent<org.bukkit.event.player.PlayerItemConsumeEvent> event) {
        if (!running) {
            event.setCancelled(true);
        }
    }

    @GameEventHandler
    public void itemDamage(GameEvent<org.bukkit.event.player.PlayerItemDamageEvent> event) {
        if (!running) {
            event.setCancelled(true);
        }
    }

    @GameEventHandler
    public void hunger(GameEvent<org.bukkit.event.entity.FoodLevelChangeEvent> event) {
        if (!running) {
            event.setCancelled(true);
        }
    }

    @GameEventHandler
    public void combust(GameEvent<org.bukkit.event.entity.EntityCombustEvent> event) {
        if (!running) {
            event.setCancelled(true);
        }
    }

    void protectBriefly(GamePlayer player) {
        player.setInvulnerable(true);
        protectionUntil.put(player.uuid(), ticks + seconds("revive.protection", 2));
    }

    List<GamePlayer> livingPlayers() {
        var result = new ArrayList<GamePlayer>();
        for (var state : participants.values()) {
            if (!state.alive || state.expired) {
                continue;
            }
            var player = playerManager().getPlayer(state.id);
            if (player != null && player.isOnline() && !player.isSpectator()) {
                result.add(player);
            }
        }
        return result;
    }

    boolean living(GamePlayer player) {
        var state = player == null ? null : participants.get(player.uuid());
        return state != null && state.alive && !state.expired && player.isOnline() && !player.isSpectator();
    }

    boolean running() {
        return running;
    }

    int seconds(String key, int fallback) {
        return Math.max(1, Math.min(86400, config().getInt(key, fallback))) * 20;
    }

    int remaining() {
        return Math.max(0, (night ? nightTicks : dayTicks) - (ticks - periodStarted));
    }

    void finish(boolean victory) {
        if (ending) {
            return;
        }
        ending = true;
        running = false;
        if (loop != null) {
            loop.cancel();
        }
        mobs.stop();
        breaking.clear();
        revives.clear();
        generation.cancel();
        clearEffects();
        var players = playerManager().getPlayers();
        uiManager().title(players,
                Component.text(victory ? "VICTORY" : "DEFEAT", victory ? NamedTextColor.GOLD : NamedTextColor.DARK_RED, TextDecoration.BOLD));
        uiManager().subtitle(players, Component.text(nightsSurvived + " nights survived"));
        for (var player : players) {
            player.setInvulnerable(true);
            player.setSpectator(true);
        }
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("nights", nightsSurvived);
        record.put("duration_seconds", ticks / 20);
        record.put("map", mapManager().map().id());
        record.put("players", participants.size());
        record.put("seed", seed);
        record.put("kills", participants.values().stream().mapToInt(p -> p.kills).sum());
        record.put("deaths", participants.values().stream().mapToInt(p -> p.deaths).sum());
        record.put("revives", participants.values().stream().mapToInt(p -> p.revives).sum());
        storage().set("last_game", record);
        timeManager().newTimer(seconds("postgame_duration", 10)).onFinish(timer -> unload()).start();
    }

    private void clearEffects() {
        for (var player : playerManager().getPlayers()) {
            player.removePotionEffect(PotionEffectType.DARKNESS);
            player.removePotionEffect(PotionEffectType.BLINDNESS);
            player.setInvulnerable(false);
        }
        dark.clear();
        protectionUntil.clear();
    }

    @Override
    public void beforeReload() {
        resetParticipants = Set.copyOf(participants.keySet());
        cleanup();
        if (team != null) {
            team.remove();
        }
    }

    @Override
    public void onReload() {
        preparePlayers();
    }

    @Override
    public void onUnload() {
        cleanup();
    }

    private void cleanup() {
        running = false;
        if (loop != null) {
            loop.cancel();
        }
        if (generation != null) {
            generation.cancel();
        }
        if (breaking != null) {
            breaking.clear();
        }
        if (mobs != null) {
            mobs.stop();
        }
        if (revives != null) {
            revives.clear();
        }
        if (sidebar != null) {
            sidebar.hide();
        }
        clearEffects();
    }

    static GameLocation offset(GameLocation p, double x, double y, double z) {
        return new GameLocation(p.world(), p.x() + x, p.y() + y, p.z() + z);
    }

    static double distanceSquared(GameLocation a, GameLocation b) {
        double x = a.x() - b.x(), y = a.y() - b.y(), z = a.z() - b.z();
        return x * x + y * y + z * z;
    }
}
