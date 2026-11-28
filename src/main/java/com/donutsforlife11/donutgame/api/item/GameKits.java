package com.donutsforlife11.donutgame.api.item;

import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import com.donutsforlife11.donutgame.api.player.GamePlayer;
import com.donutsforlife11.donutgame.api.game.GameModule;

// applies configured kit slots, armor, offhand, and extra items
public final class GameKits {
    private GameKits() {
    }

    public static void give(GameModule game, GamePlayer player, ConfigurationSection kit) {
        if (kit == null) {
            return;
        }

        slots(game, player, kit.getConfigurationSection("hotbar"), 0, 9);

        slots(game, player, kit.getConfigurationSection("inventory"), 9, 27);

        var armor = Map.of("feet", 36, "legs", 37, "chest", 38, "head", 39);
        armor.forEach((name, slot) -> {

            String value = kit.getString("armor." + name);
            if (value != null) {
                player.inventory().set(slot, game.data().item(value));
            }
        });

        String offhand = kit.getString("weapon.offhand");
        if (offhand != null) {
            player.inventory().set(40, game.data().item(offhand));
        }

        for (String value : kit.getStringList("items")) {
            player.inventory().give(game.data().item(value));
        }
    }

    private static void slots(GameModule game, GamePlayer player, ConfigurationSection section, int offset, int length) {
        if (section == null) {
            return;
        }
        for (String key : section.getKeys(false).stream().sorted(java.util.Comparator.comparingInt(Integer::parseInt)).toList()) {
            int slot = Integer.parseInt(key);
            if (slot < 0 || slot >= length) {
                throw new IllegalArgumentException("Invalid kit slot " + section.getCurrentPath() + "." + key);
            }
            player.inventory().set(offset + slot, game.data().item(section.getString(key)));
        }
    }
}
