package com.donutsforlife11.doppelganger;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import com.donutsforlife11.donutgame.api.entity.npc.PathfindingMode;
import com.donutsforlife11.donutgame.api.map.GameLocation;

// destination choice is separate from the framework's collision-aware A* and validated rounding
public final class DoppelgangerPathfinder {
    private final Doppelganger game;

    DoppelgangerPathfinder(Doppelganger game) {
        this.game = game;
    }

    void configure(DoppelgangerNpc npc) {
        var controller = npc.entity.controller();
        controller.setPathfindingMode(PathfindingMode.ROUNDED);
        controller.setVerticalTolerance(0.6); // steps and slabs, never fence-height jumps
        controller.setNavigationTimeout(1200);
        controller.pathfindSettings().setRadius(Math.max(8, game.config().getDouble("npc.navigation_radius", 96)));
        controller.pathfindSettings().setOpenDoors(true);
        controller.pathfindSettings().setPassageCost(0.85);
        controller.setTurnSpeed(ThreadLocalRandom.current().nextDouble(9, 22));
    }

    List<GameLocation> route(DoppelgangerNpc npc, GameLocation destination) {
        return npc.entity.controller().findPath(destination);
    }

    List<GameLocation> standingSpots(GameLocation job) {
        var spots = new ArrayList<GameLocation>();
        for (int[] direction : new int[][] { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }) {
            GameLocation point = offset(job, direction[0] + 0.5, 0, direction[1] + 0.5);
            if (game.world().blockAt(point).isPassable() && game.world().blockAt(offset(point, 0, 1, 0)).isPassable()
                    && game.world().blockAt(offset(point, 0, -1, 0)).getType().isSolid()) {
                spots.add(point);
            }
        }
        Collections.shuffle(spots);
        return spots;
    }

    List<GameLocation> wander(DoppelgangerNpc npc, Collection<DoppelgangerNpc> npcs) {
        // locations are immutable snapshots; this must never turn into following a moving actor
        var candidates = new ArrayList<>(game.world().getPoints("spawn"));
        game.playerManager().getNonSpectators().forEach(p -> candidates.add(p.getLocation()));
        npcs.forEach(n -> {
            if (n.state != DoppelgangerNpcState.DEAD) {
                candidates.add(n.entity.getLocation());
            }
        });
        Collections.shuffle(candidates);
        var here = npc.entity.getLocation();
        candidates.removeIf(point -> distance(here, point) < 4);
        return candidates;
    }

    static GameLocation offset(GameLocation p, double x, double y, double z) {
        return new GameLocation(p.world(), p.x() + x, p.y() + y, p.z() + z, p.yaw(), p.pitch());
    }

    static double distance(GameLocation a, GameLocation b) {
        double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
