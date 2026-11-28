package com.donutsforlife11.doppelganger;

import com.donutsforlife11.donutgame.api.item.InventoryLayouts;

import java.util.*;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventPriority;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.*;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scoreboard.Team.OptionStatus;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import com.donutsforlife11.donutgame.api.event.*;
import com.donutsforlife11.donutgame.api.item.GameKits;
import com.donutsforlife11.donutgame.api.map.GameLocation;
import com.donutsforlife11.donutgame.api.player.GamePlayer;
import com.donutsforlife11.donutgame.api.team.GameTeam;
import com.donutsforlife11.donutgame.api.time.GameTimer;
import com.donutsforlife11.donutgame.api.ui.SidebarEntry;
import com.donutsforlife11.donutgame.api.game.GameModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

public final class Doppelganger extends GameModule {
    private final Map<UUID, DoppelgangerPlayerData> players = new LinkedHashMap<>();
    private final Map<UUID, GameLocation> startingSpawns = new LinkedHashMap<>();
    private final List<GameLocation> spawnOrder = new ArrayList<>();
    private GameTeam sheriffs, doppelgangers;
    private DoppelgangerNpcManager npcs;
    private DoppelgangerDeathMarkers markers;
    private InventoryLayouts sheriffLayouts, doppelgangerLayouts;
    private GameTimer clock, resolution, unloadTimer;
    private YamlConfiguration kits;
    private boolean running, ending, expired, cleaned;
    private boolean originalCollisions;
    private int sharedStrikes, sheriffCount, participantCount;

    @Override
    public void onLoad() {
        var spawns = world().getPoints("spawn");
        if (spawns.isEmpty()) {
            logWarning("No spawn points configured; using the world spawn for testing.");
            world().addPoint("spawn", world().getSpawnLocation());
            spawns = world().getPoints("spawn");
        }
        var participants = new ArrayList<>(playerManager().getNonSpectators());
        if (participants.isEmpty()) {
            throw new IllegalStateException("Doppelganger requires at least one player.");
        }
        participantCount = participants.size();

        world().setSpawnLocation(spawns.getFirst());
        spawnOrder.clear();
        spawnOrder.addAll(spawns);
        Collections.shuffle(spawnOrder);
        world().setHungerEnabled(false);
        originalCollisions = world().playerCollisionsEnabled();
        world().setPlayerCollisionsEnabled(false);
        world().gamerules().pvp(false);
        world().gamerules().showDeathMessages(true);
        world().gamerules().immediateRespawn(true);
        world().gamerules().spawnMobs(false);
        world().gamerules().blockDrops(false);
        sheriffs = newTeam("bow", config().getBoolean("sheriffs_know_each_other", true));
        doppelgangers = newTeam("redstone", config().getBoolean("doppelgangers_know_each_other", true));
        sheriffCount = DoppelgangerOutcome.sheriffCount(participantCount, config().getInt("sheriff_count", 1));
        sharedStrikes = Math.max(1, config().getInt("sheriff_strikes", 3));
        sheriffLayouts = new InventoryLayouts(this, "sheriff");
        doppelgangerLayouts = new InventoryLayouts(this, "doppelganger");
        // kits.yml is the edited workspace resource; support existing kit.yml deployments too
        try {
            kits = data().config("kits.yml");
        } catch (IllegalStateException missing) {
            try {
                kits = data().config("kit.yml");
            } catch (IllegalStateException alsoMissing) {
                kits = new YamlConfiguration();
                logWarning("No kit file available; starting with empty inventories.");
            }
        }
        if (!kits.isConfigurationSection("sheriff") || !kits.isConfigurationSection("doppelganger")) {
            logWarning("Missing role kit section(s); those roles will start with empty inventories.");
        }
        Collections.shuffle(participants);
        for (int i = 0; i < participants.size(); i++) {
            var player = participants.get(i);
            (i < sheriffCount ? sheriffs : doppelgangers).addPlayer(player);
            players.put(player.uuid(), new DoppelgangerPlayerData(player.playerProfile(), sharedStrikes));
            var spawn = spawnOrder.get(i % spawnOrder.size());
            startingSpawns.put(player.uuid(), spawn);
            player.setSpawnPoint(spawn);
            player.respawn(0, () -> {
                player.setGameMode(GameMode.SURVIVAL);
                player.clearActivePotionEffects();
                player.clearItems();
                player.setInvisible(false);
                effect(player, PotionEffectType.INVISIBILITY, PotionEffect.INFINITE_DURATION, 0);
                player.setAttributeBase(Attribute.MAX_HEALTH, 20);
                player.setHealth(20);
                player.setFoodLevel(20);
                player.setFireTicks(0);
                return spawn;
            });
        }
        playerManager().getPlayers().forEach(this::spectatorMenu);
        markers = new DoppelgangerDeathMarkers(this);
        npcs = new DoppelgangerNpcManager(this);
        npcs.discoverJobs();
        uiManager().newSidebar().setRefreshInterval(10).addEntry(SidebarEntry.time("Time", () -> clock == null ? durationTicks() : clock.remainingTicks()))
                .addEntry(SidebarEntry.integer("Townspeople", () -> npcs.aliveCount())).addEntry(SidebarEntry.integer("Sheriffs", () -> aliveCount(sheriffs)))
                .addEntry(SidebarEntry.integer("Doppelgangers", () -> aliveCount(doppelgangers)))
                .addEntry(SidebarEntry.integer("Strikes", p -> running() && isSheriff(p) ? strikes(p) : 0)).show();
    }

    private GameTeam newTeam(String item, boolean know) {
        return teamManager().newTeam().setColor(NamedTextColor.WHITE).setDisplayName(Component.text("Players")).setItem(data().item(item))
                .setNametagVisibility(OptionStatus.NEVER).setTeamGlow(false).setSeeFriendlyInvisibles(false).setFriendlyFire(!know)
                .setCollisionRule(OptionStatus.NEVER);
    }

    private void spectatorMenu(GamePlayer player) {
        player.setSpectatablePlayers(List.of());
        player.setSpectatableTeams(running() ? List.of(sheriffs, doppelgangers) : List.of());
    }

    private String names(GameTeam team) {
        return String.join(", ", team.getPlayers().stream().map(GamePlayer::name).toList());
    }

    @Override
    public void onStart() {
        npcs.load(players.keySet().stream().map(id -> playerManager().getPlayer(id)).filter(this::alive).toList(), spawnOrder);
        revealTeam(sheriffs, "SHERIFF", NamedTextColor.BLUE, config().getBoolean("sheriffs_know_each_other", true));
        revealTeam(doppelgangers, "DOPPELGANGER", NamedTextColor.RED, config().getBoolean("doppelgangers_know_each_other", true));
        running = true;
        playerManager().getPlayers().forEach(this::spectatorMenu);
        world().gamerules().pvp(true);
        for (var player : playerManager().getNonSpectators()) {
            player.removePotionEffect(PotionEffectType.INVISIBILITY);
            var spawn = startingSpawns.get(player.uuid());
            if (spawn != null) {
                player.teleport(spawn);
            }
            boolean sheriff = isSheriff(player);
            GameKits.give(this, player, kits.getConfigurationSection(sheriff ? "sheriff" : "doppelganger"));
            layout(player).prepare(player);
            uiManager().title(player,
                    Component.text(sheriff ? "SHERIFF" : "DOPPELGANGER", sheriff ? NamedTextColor.BLUE : NamedTextColor.RED, TextDecoration.BOLD));
            uiManager().subtitle(player,
                    Component.text(sheriff ? "Catch and kill all the Doppelgangers!" : "Blend in with and kill the NPC townspeople!", NamedTextColor.WHITE)
                            .decoration(TextDecoration.BOLD, false));
        }
        message("Sheriffs: " + names(sheriffs) + ". Doppelgangers: " + names(doppelgangers) + ".");
        for (var player : sheriffs.getNonSpectators()) {
            effect(player, PotionEffectType.RESISTANCE, PotionEffect.INFINITE_DURATION, 255);
            if (!config().getBoolean("hidden_sheriffs", true)) {
                players.get(player.uuid()).revealed = true;
                effect(player, PotionEffectType.GLOWING, PotionEffect.INFINITE_DURATION, 0);
            }
        }
        npcs.start();
        clock = timeManager().newTimer(durationTicks()).onFinish(ignored -> {
            expired = true;
            requestOutcome();
        }).start();
        requestOutcome();
    }

    private void revealTeam(GameTeam team, String name, NamedTextColor color, boolean know) {
        team.setColor(color).setDisplayName(Component.text(name, color, TextDecoration.BOLD)).setSeeFriendlyInvisibles(true)
                .setNametagVisibility(know ? OptionStatus.FOR_OTHER_TEAMS : OptionStatus.NEVER).setTeamGlow(know);
    }

    private int durationTicks() {
        return Math.max(1, config().getInt("game_duration", 180)) * 20;
    }

    private int exposureTicks() {
        return Math.max(0, config().getInt("expose_reveal", config().getInt("expose_reveal", 7))) * 20;
    }

    double followRadius() {
        return Math.max(1, config().getDouble("npc.follow_radius", config().getDouble("npc_follow_radius", 10)));
    }

    boolean running() {
        return running && !ending;
    }

    boolean isDoppelganger(GamePlayer player) {
        return player != null && player.getTeam() == doppelgangers;
    }

    private boolean isSheriff(GamePlayer player) {
        return player != null && player.getTeam() == sheriffs;
    }

    boolean alive(GamePlayer player) {
        var data = player == null ? null : players.get(player.uuid());
        return data != null && !data.eliminated && player.isOnline() && !player.isSpectator();
    }

    private int aliveCount(GameTeam team) {
        return (int) team.getPlayers().stream().filter(this::alive).count();
    }

    private int strikes(GamePlayer player) {
        var state = players.get(player.uuid());
        return config().getBoolean("shared_strikes", false) ? sharedStrikes : state == null ? 0 : state.strikes;
    }

    private InventoryLayouts layout(GamePlayer player) {
        return isSheriff(player) ? sheriffLayouts : doppelgangerLayouts;
    }

    private void effect(GamePlayer player, PotionEffectType type, int ticks, int amplifier) {
        if (ticks != 0) {
            player.addPotionEffect(new PotionEffect(type, ticks, amplifier, false, false, false));
        }
    }

    private boolean blocked(GamePlayer attacker) {
        if (attacker == null) {
            return false;
        }
        if (!alive(attacker)) {
            return true;
        }
        var state = players.get(attacker.uuid());
        if (!isDoppelganger(attacker) || !state.coolingDown()) {
            return false;
        }
        uiManager().actionbar(attacker,
                Component.text(String.format(Locale.ROOT, "Kill cooldown: %.1fs", state.cooldown.remainingSeconds()), NamedTextColor.RED));
        return true;
    }

    private void reveal(GamePlayer sheriff, GamePlayer attacker) {
        if (!alive(sheriff) || !config().getBoolean("hidden_sheriffs", true)) {
            return;
        }
        var state = players.get(sheriff.uuid());
        if (state.revealed) {
            return;
        }
        state.revealed = true;
        effect(sheriff, PotionEffectType.GLOWING, PotionEffect.INFINITE_DURATION, 0);
        message("Sheriff " + sheriff.name() + " has been revealed!");
        if (alive(attacker) && isDoppelganger(attacker)) {
            effect(attacker, PotionEffectType.SLOWNESS, exposureTicks(), 2);
        }
    }

    @GameEventHandler(priority = EventPriority.HIGHEST)
    public void attemptedMelee(GameEvent<PrePlayerAttackEntityEvent> event) {
        if (!running() || blocked(event.getPlayer())) {
            event.setCancelled(true);
            return;
        }
        if (event.isCancelled()) {
            return;
        }
        if (event.getAttacked() instanceof GamePlayer target && isSheriff(target)
                && (target.getTeam() != event.getPlayer().getTeam() || target.getTeam().friendlyFire())) {
            reveal(target, event.getPlayer());
        }
    }

    @GameEventHandler(priority = EventPriority.HIGHEST)
    public void damage(GameEvent<EntityDamageEvent> event) {
        if (!running()) {
            event.setCancelled(true);
            return;
        }
        GamePlayer attacker = event.getAttacker(); // damageSource preserves the original projectile shooter
        if (blocked(attacker)) {
            event.setCancelled(true);
            return;
        }
        if (event.getEntity() instanceof GamePlayer target) {
            if (!alive(target)) {
                event.setCancelled(true);
                return;
            }
            if (attacker != null && attacker.getTeam() == target.getTeam() && !target.getTeam().friendlyFire()) {
                event.setCancelled(true);
                return;
            }
            if (isSheriff(target)) {
                reveal(target, attacker);
            }
        }
    }

    @GameEventHandler
    public void projectile(GameEvent<ProjectileHitEvent> event) {
        var shooter = event.getShooter();
        if (!running() || blocked(shooter)) {
            event.setCancelled(true);
            return;
        }
        if (event.getHitEntity() instanceof GamePlayer target && isSheriff(target)
                && (shooter == null || shooter.getTeam() != target.getTeam() || target.getTeam().friendlyFire())) {
            reveal(target, shooter);
        }
    }

    @GameEventHandler
    public void npcDeath(GameEvent<EntityDeathEvent> event) {
        if (!running()) {
            return;
        }
        var npc = npcs.find(event.getEntity().uuid());
        if (npc == null) {
            return;
        }
        var at = npc.entity.getLocation();
        var skin = npc.entity.profile();
        npcs.died(npc);
        event.clearDrops();
        event.setDroppedExp(0);
        markers.place(at, skin);
        var killer = event.getKiller();
        if (alive(killer) && isDoppelganger(killer)) {
            var state = players.get(killer.uuid());
            killer.teleport(at);
            killer.setSkin(skin);
            state.currentSkin = skin.clone();
            effect(killer, PotionEffectType.GLOWING, exposureTicks(), 0);
            effect(killer, PotionEffectType.INVISIBILITY, exposureTicks() * 3, 0);
            state.clearCooldown();
            int ticks = Math.max(0, config().getInt("kill_cooldown", 15)) * 20;
            if (ticks > 0) {
                state.cooldown = timeManager().newTimer(ticks).start();
            }
        } else if (alive(killer) && isSheriff(killer)) {
            wasteStrike(killer);
        }
        requestOutcome();
    }

    private void wasteStrike(GamePlayer sheriff) {
        var state = players.get(sheriff.uuid());
        if (config().getBoolean("shared_strikes", false)) {
            sharedStrikes = Math.max(0, sharedStrikes - 1);
        } else {
            state.strikes = Math.max(0, state.strikes - 1);
        }
        effect(sheriff, PotionEffectType.SLOWNESS, exposureTicks(), 2);
        if (!state.revealed) {
            effect(sheriff, PotionEffectType.GLOWING, exposureTicks(), 0);
        }
        uiManager().actionbar(sheriff, Component.text("Strikes remaining: " + strikes(sheriff), NamedTextColor.RED));
        if (strikes(sheriff) == 0 && !config().getBoolean("shared_strikes", false)) {
            state.exhaustedStrikes = true;
            message("Sheriff " + sheriff.name() + " has wasted their strikes and is now eliminated!");
            sheriff.kill();
        }
    }

    @GameEventHandler
    public void death(GameEvent<PlayerDeathEvent> event) {
        var player = event.getPlayer();
        if (!running() || !players.containsKey(player.uuid()) || players.get(player.uuid()).eliminated) {
            return;
        }
        layout(player).save(player);
        markers.place(player.getLocation(), players.get(player.uuid()).currentSkin);
        eliminate(player);
        event.clearDrops();
        event.setDroppedExp(0);
        requestOutcome();
    }

    private void eliminate(GamePlayer player) {
        var state = players.get(player.uuid());
        if (state == null || state.eliminated) {
            return;
        }
        state.eliminated = true;
        state.clearCooldown();
        npcs.stopFollowing(player);
        player.removePotionEffect(PotionEffectType.GLOWING);
        player.removePotionEffect(PotionEffectType.SLOWNESS);
        player.removePotionEffect(PotionEffectType.RESISTANCE);
    }

    @GameEventHandler(ignoreCancelled = true)
    public void sneak(GameEvent<PlayerToggleSneakEvent> event) {
        npcs.sneak(event.getPlayer(), event.isSneaking());
    }

    @GameEventHandler
    public void quit(GameEvent<PlayerQuitEvent> event) {
        disconnect(event.getPlayer());
    }

    @GameEventHandler
    public void leave(GameEvent<GamePlayerLeaveEvent> event) {
        disconnect(event.getPlayer());
    }

    private void disconnect(GamePlayer player) {
        if (sheriffLayouts != null) {
            layout(player).save(player);
        }
        if (npcs != null) {
            eliminate(player);
        }
        requestOutcome();
    }

    @GameEventHandler
    public void lateJoin(GameEvent<GamePlayerLateJoinEvent> event) {
        event.setJoinAsSpectator(true);
        event.setSpectatorLocation(world().getSpawnLocation());
        spectatorMenu(event.getPlayer());
    }

    @GameEventHandler
    public void breakBlock(GameEvent<BlockBreakEvent> event) {
        event.setCancelled(true);
    }

    @GameEventHandler
    public void placeBlock(GameEvent<BlockPlaceEvent> event) {
        event.setCancelled(true);
    }

    @GameEventHandler
    public void fire(GameEvent<BlockIgniteEvent> event) {
        event.setCancelled(true);
    }

    void requestOutcome() {
        if (!running() || resolution != null) {
            return;
        }
        // gather every condition raised this tick, then apply fixed precedence once
        resolution = timeManager().newTimer(1).onFinish(ignored -> {
            resolution = null;
            if (!running()) {
                return;
            }
            var result = DoppelgangerOutcome.resolve(config().getInt("npc_per_player", 3) <= 0 ? -1 : npcs.aliveCount(), aliveCount(doppelgangers),
                    aliveCount(sheriffs), config().getBoolean("shared_strikes", false) && sharedStrikes == 0, expired, participantCount > sheriffCount,
                    sheriffCount > 0);
            if (result != null) {
                finish(result);
            }
        }).start();
    }

    private void finish(DoppelgangerOutcome.Result result) {
        if (ending) {
            return;
        }
        ending = true;
        running = false;
        var winner = switch (result) {
        case DOPPELGANGERS_ELIMINATED, TIME_EXPIRED -> sheriffs;
        default -> doppelgangers;
        };
        String reason = switch (result) {
        case STRIKES_EXHAUSTED -> sheriffCount == 1 ? "The Sheriff wasted their strikes!" : "The Sheriffs wasted their strikes!";
        case TOWNSPEOPLE_DEAD -> "All the townspeople have died!";
        case TIME_EXPIRED -> "Times up!";
        case DOPPELGANGERS_ELIMINATED -> "All Doppelgangers have been eliminated!";
        case SHERIFFS_ELIMINATED -> sheriffs.getPlayers().stream().allMatch(p -> players.get(p.uuid()).exhaustedStrikes)
                ? (sheriffCount == 1 ? "The Sheriff wasted their strikes!" : "The Sheriffs wasted their strikes!")
                : (sheriffCount == 1 ? "The Sheriff has been eliminated!" : "All Sheriffs have been eliminated!");
        };
        sheriffLayouts.saveAll();
        doppelgangerLayouts.saveAll();
        cleanup();
        for (var player : playerManager().getPlayers()) {
            player.setSpectator(true);
            uiManager().title(player, Component.text(player.getTeam() == winner ? "VICTORY" : "DEFEAT",
                    player.getTeam() == winner ? NamedTextColor.GOLD : NamedTextColor.RED, TextDecoration.BOLD));
            uiManager().subtitle(player, Component.text(reason));
        }
        unloadTimer = timeManager().newTimer(240).onFinish(ignored -> unload()).start();
    }

    private void message(String message) {
        uiManager().gameMessage(playerManager().getPlayers(), Component.text(message));
    }

    private void cleanup() {
        if (cleaned) {
            return;
        }
        cleaned = true;
        running = false;
        if (clock != null) {
            clock.cancel();
        }
        if (resolution != null) {
            resolution.cancel();
            resolution = null;
        }
        if (npcs != null) {
            npcs.cleanup();
        }
        if (markers != null) {
            markers.cleanup();
        }
        world().gamerules().pvp(false);
        world().setPlayerCollisionsEnabled(originalCollisions);
        for (var entry : players.entrySet()) {
            var state = entry.getValue();
            state.clearCooldown();
            var player = playerManager().getPlayer(entry.getKey());
            if (player == null) {
                continue;
            }
            player.removePotionEffect(PotionEffectType.GLOWING);
            player.removePotionEffect(PotionEffectType.SLOWNESS);
            player.removePotionEffect(PotionEffectType.RESISTANCE);
            player.removePotionEffect(PotionEffectType.INVISIBILITY);
            player.setSkin(state.originalSkin);
        }
        if (sheriffs != null) {
            sheriffs.setTeamGlow(false);
        }
        if (doppelgangers != null) {
            doppelgangers.setTeamGlow(false);
        }
        startingSpawns.clear();
        spawnOrder.clear();
    }

    @Override
    public void onUnload() {
        if (sheriffLayouts != null) {
            sheriffLayouts.saveAll();
        }
        if (doppelgangerLayouts != null) {
            doppelgangerLayouts.saveAll();
        }
        if (unloadTimer != null) {
            unloadTimer.cancel();
        }
        cleanup();
    }
}
