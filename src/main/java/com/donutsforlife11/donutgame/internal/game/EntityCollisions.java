package com.donutsforlife11.donutgame.internal.game;

import java.util.*;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import com.donutsforlife11.donutgame.api.map.GameWorld;
import com.donutsforlife11.donutgame.api.map.GameWorldHandle;

// keeps Paper entities pickable while excluding physical pushes in their game world
public final class EntityCollisions {
    static final class State {
        final GameWorld world;
        final Set<UUID> exemptions = new HashSet<>();
        Set<UUID> members = Set.of();

        State(GameWorld world) {
            this.world = world;
        }
    }

    private static final Map<LivingEntity, State> disabled = new WeakHashMap<>();
    private static final Map<World, Set<UUID>> snapshots = new WeakHashMap<>();

    private EntityCollisions() {
    }

    public static void set(GameWorld world, LivingEntity entity, boolean enabled) {
        clear(entity);
        entity.setCollidable(true);
        if (!enabled) {
            State state = new State(world);
            disabled.put(entity, state);
            update(entity, state, members(entity.getWorld()));
        }
    }

    public static void clear(LivingEntity entity) {
        State state = disabled.remove(entity);
        if (state != null) {
            entity.getCollidableExemptions().removeAll(state.exemptions);
        }
    }

    public static void tick() {
        if (disabled.isEmpty()) {
            snapshots.clear();
            return;
        }
        Map<World, Set<UUID>> entities = new HashMap<>();
        for (var entry : new ArrayList<>(disabled.entrySet())) {
            LivingEntity entity = entry.getKey();
            State state = entry.getValue();
            if (!entity.isValid() || !state.world.owner().acceptsLiveOperations() || entity.getWorld() != GameWorldHandle.bukkitWorld(state.world)) {
                clear(entity);
                continue;
            }
            update(entity, state, entities.computeIfAbsent(entity.getWorld(), EntityCollisions::members));
        }
        snapshots.keySet().retainAll(entities.keySet());
    }

    static Set<UUID> members(World world) {
        Set<UUID> result = new HashSet<>();
        for (LivingEntity entity : world.getLivingEntities()) {
            result.add(entity.getUniqueId());
        }
        Set<UUID> previous = snapshots.get(world);
        if (result.equals(previous)) {
            return previous;
        }
        snapshots.put(world, result);
        return result;
    }

    static void update(LivingEntity entity, State state, Set<UUID> current) {
        // all entities in a world share the snapshot Stable membership requires no
        // per-NPC rebuilding, copying or exemption writes on subsequent ticks
        if (state.members == current) {
            return;
        }
        var actual = entity.getCollidableExemptions();
        for (var iterator = state.exemptions.iterator(); iterator.hasNext();) {
            UUID id = iterator.next();
            if (!current.contains(id)) {
                actual.remove(id);
                iterator.remove();
            }
        }
        UUID self = entity.getUniqueId();
        for (UUID id : current) {
            if (!id.equals(self) && !state.members.contains(id) && actual.add(id)) {
                state.exemptions.add(id);
            }
        }
        state.members = current;
    }
}
