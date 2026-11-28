package com.donutsforlife11.donutgame.internal.game;

import java.lang.reflect.Proxy;
import java.util.*;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;

// regression checks for stable ticks, shared snapshots and exemption ownership
public final class EntityCollisionChecks {
    public static void run() {
        var population = new ArrayList<LivingEntity>();
        World world = (World) Proxy.newProxyInstance(EntityCollisionChecks.class.getClassLoader(), new Class<?>[] { World.class },
                (proxy, method, args) -> switch (method.getName()) {
                case "getLivingEntities" -> population;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> null;
                });
        var owned = new CountingSet();
        UUID self = UUID.randomUUID(), borrowed = UUID.randomUUID();
        LivingEntity npc = entity(self, owned);
        LivingEntity other = entity(borrowed, new CountingSet());
        population.add(npc);
        population.add(other);
        // an exemption owned by someone else must survive our cleanup
        owned.add(borrowed);
        var state = new EntityCollisions.State(null);
        var initial = EntityCollisions.members(world);
        EntityCollisions.update(npc, state, initial);
        require(!owned.contains(self), "Must not exempt self");
        require(!state.exemptions.contains(borrowed), "Borrowed exemption must not become owned");
        int writes = owned.writes;
        for (int tick = 0; tick < 100; tick++) {
            var current = EntityCollisions.members(world);
            require(current == initial, "Unchanged world must reuse one shared membership snapshot");
            EntityCollisions.update(npc, state, current);
        }
        require(owned.writes == writes, "Stable ticks must not rewrite exemptions");
        UUID arrival = UUID.randomUUID();
        LivingEntity added = entity(arrival, new CountingSet());
        population.add(added);
        EntityCollisions.update(npc, state, EntityCollisions.members(world));
        require(owned.contains(arrival) && state.exemptions.contains(arrival), "New arrivals must become non-pushing");
        population.remove(added);
        population.remove(other);
        EntityCollisions.update(npc, state, EntityCollisions.members(world));
        require(!owned.contains(arrival), "Departures must release owned exemptions");
        require(owned.contains(borrowed), "Departure must preserve borrowed exemptions");
        require(initial.contains(borrowed), "Previous snapshots must remain immutable");
    }

    private static LivingEntity entity(UUID id, Set<UUID> exemptions) {
        return (LivingEntity) Proxy.newProxyInstance(EntityCollisionChecks.class.getClassLoader(), new Class<?>[] { LivingEntity.class },
                (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "getCollidableExemptions" -> exemptions;
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == args[0];
                default -> null;
                });
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class CountingSet extends HashSet<UUID> {
        int writes;

        @Override
        public boolean add(UUID id) {
            writes++;
            return super.add(id);
        }

        @Override
        public boolean remove(Object id) {
            writes++;
            return super.remove(id);
        }
    }
}
