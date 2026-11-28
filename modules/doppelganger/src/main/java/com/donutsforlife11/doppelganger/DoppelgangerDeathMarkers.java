package com.donutsforlife11.doppelganger;

import java.util.*;
import org.bukkit.Material;
import org.bukkit.block.data.BlockData;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.donutsforlife11.donutgame.api.map.GameLocation;
import static com.donutsforlife11.doppelganger.DoppelgangerPathfinder.offset;

// temporary evidence only replaces empty cells on solid ground
final class DoppelgangerDeathMarkers {
    private final Doppelganger game;
    private final Map<GameLocation, BlockData> originals = new LinkedHashMap<>();

    DoppelgangerDeathMarkers(Doppelganger game) {
        this.game = game;
    }

    void place(GameLocation death, PlayerProfile skin) {
        game.world().visualLightning(death);
        GameLocation head = ground(death);
        if (head == null) {
            return;
        }
        remember(head, Material.PLAYER_HEAD);
        game.world().blockAt(head).setSkullProfile(skin);
        for (int[] d : new int[][] { { 1, 0 }, { -1, 0 }, { 0, 1 }, { 0, -1 } }) {
            var dust = offset(head, d[0], 0, d[1]);
            if (available(dust)) {
                remember(dust, Material.REDSTONE_WIRE);
                break;
            }
        }
    }

    private GameLocation ground(GameLocation death) {
        int maxY = Math.min(death.blockY(), game.world().getMaxHeight() - 2);
        int minY = Math.max(game.world().getMinHeight() + 1, maxY - 64);
        for (int radius = 0; radius <= 3; radius++) {
            for (int y = maxY; y >= minY; y--) {
                for (int x = -radius; x <= radius; x++) {
                    for (int z = -radius; z <= radius; z++) {
                        if (Math.max(Math.abs(x), Math.abs(z)) != radius) {
                            continue;
                        }
                        var at = new GameLocation(game.world(), death.blockX() + x, y, death.blockZ() + z);
                        if (available(at)) {
                            return at;
                        }
                    }
                }
            }
        }
        return null;
    }

    private boolean available(GameLocation at) {
        return game.world().isChunkLoaded(at.blockX(), at.blockZ()) && !originals.containsKey(at) && game.world().blockAt(at).getType().isAir()
                && game.world().blockAt(offset(at, 0, -1, 0)).getType().isOccluding();
    }

    private void remember(GameLocation at, Material type) {
        originals.put(at, game.world().blockAt(at).getBlockData());
        game.world().setBlock(at, type);
    }

    void cleanup() {
        originals.forEach((at, data) -> game.world().setBlock(at, data));
        originals.clear();
    }
}
