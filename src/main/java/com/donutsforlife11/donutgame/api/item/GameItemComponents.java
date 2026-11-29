package com.donutsforlife11.donutgame.api.item;

import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import com.donutsforlife11.donutgame.api.player.GamePlayer;
import com.donutsforlife11.donutgame.api.team.GameTeam;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.DyedItemColor;
import io.papermc.paper.datacomponent.item.UseCooldown;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

public final class GameItemComponents {
    public static final GameItemComponent<String> INTERACT_EVENT = string("interact_event");
    public static final GameItemComponent<Byte> INFINITE_BUILD = bool("infinite_build");
    public static final GameItemComponent<Byte> INFINITE_USE = bool("infinite_use");
    public static final GameItemComponent<Byte> TEAM_SYNC = bool("team_sync");
    public static final GameItemComponent<Byte> VANILLA_PROJECTILE = bool("vanilla_projectile");
    public static final GameItemComponent<Byte> UNDROPPABLE = bool("undroppable");
    public static final GameItemComponent<Byte> PLAYER_VISIBILITY_TOGGLE = bool("player_visibility_toggle");
    public static final GameItemComponent<String> PLAYER_VISIBILITY_MODE = string("player_visibility_mode");
    public static final GameItemComponent<Byte> PLAYER_VISIBILITY_DEFAULT_NAME = bool("player_visibility_default_name");
    public static final GameItemComponent<Integer> AUTO_IGNITE = integer("auto_ignite");
    public static final GameItemComponent<String> SPECTATOR_MENU = string("spectator_menu");

    private static final String NAMESPACE = "donutgame";
    private static final DyeColor[] DYE_COLORS = DyeColor.values();

    private GameItemComponents() {
    }

    public static GameItemComponent<Byte> bool(String key) {
        return of(key, PersistentDataType.BYTE);
    }

    public static GameItemComponent<Integer> integer(String key) {
        return of(key, PersistentDataType.INTEGER);
    }

    public static GameItemComponent<String> string(String key) {
        return of(key, PersistentDataType.STRING);
    }

    public static <T> GameItemComponent<T> of(String key, PersistentDataType<?, T> type) {
        return new GameItemComponent<>(new NamespacedKey(NAMESPACE, key), type);
    }

    public static <T> GameItemComponent<T> of(NamespacedKey key, PersistentDataType<?, T> type) {
        return new GameItemComponent<>(key, type);
    }

    public static boolean hasInfiniteBuild(ItemStack item) {
        return booleanValue(item, INFINITE_BUILD);
    }

    public static boolean hasInfiniteUse(ItemStack item) {
        return booleanValue(item, INFINITE_USE);
    }

    public static boolean hasTeamSync(ItemStack item) {
        return booleanValue(item, TEAM_SYNC);
    }

    public static boolean hasVanillaProjectile(ItemStack item) {
        return booleanValue(item, VANILLA_PROJECTILE);
    }

    public static boolean hasUndroppable(ItemStack item) {
        return booleanValue(item, UNDROPPABLE);
    }

    public static boolean hasPlayerVisibilityToggle(ItemStack item) {
        return booleanValue(item, PLAYER_VISIBILITY_TOGGLE);
    }

    public static int autoIgniteFuse(ItemStack item) {
        if (item == null) {
            return 0;
        }
        return Math.max(0, integerValue(item.getPersistentDataContainer(), AUTO_IGNITE.key()));
    }

    // loot-table SNBT/JSON can encode small integers as byte or short tags
    static int integerValue(io.papermc.paper.persistence.PersistentDataContainerView data, NamespacedKey key) {
        if (data.has(key, PersistentDataType.INTEGER)) {
            return data.get(key, PersistentDataType.INTEGER);
        }
        if (data.has(key, PersistentDataType.BYTE)) {
            return data.get(key, PersistentDataType.BYTE);
        }
        if (data.has(key, PersistentDataType.SHORT)) {
            return data.get(key, PersistentDataType.SHORT);
        }
        if (data.has(key, PersistentDataType.LONG)) {
            return (int) Math.clamp(data.get(key, PersistentDataType.LONG), Integer.MIN_VALUE, Integer.MAX_VALUE);
        }
        return 0;
    }

    public static PlayerVisibilityMode playerVisibilityMode(ItemStack item) {
        if (item == null) {
            return PlayerVisibilityMode.EVERYONE;
        }
        String value = item.getPersistentDataContainer().get(PLAYER_VISIBILITY_MODE.key(), PLAYER_VISIBILITY_MODE.type());
        return PlayerVisibilityMode.fromKey(value);
    }

    public static void setPlayerVisibilityMode(ItemStack item, PlayerVisibilityMode mode) {
        if (item == null || item.getType().isAir()) {
            return;
        }
        PlayerVisibilityMode nextMode = mode == null ? PlayerVisibilityMode.EVERYONE : mode;
        item.editPersistentDataContainer(pdc -> pdc.set(PLAYER_VISIBILITY_MODE.key(), PLAYER_VISIBILITY_MODE.type(), nextMode.key()));
        if (hasPlayerVisibilityToggle(item)) {
            item.setData(DataComponentTypes.ITEM_NAME, playerVisibilityName(nextMode));
            item.editPersistentDataContainer(pdc -> pdc.set(PLAYER_VISIBILITY_DEFAULT_NAME.key(), PLAYER_VISIBILITY_DEFAULT_NAME.type(), (byte) 1));
        }
    }

    public static boolean isSpectatorMenu(ItemStack item) {
        if (item == null) {
            return false;
        }
        return item.getPersistentDataContainer().has(SPECTATOR_MENU.key(), SPECTATOR_MENU.type());
    }

    public static ItemStack normalize(ItemStack item) {
        return normalize(null, item);
    }

    public static ItemStack normalize(GamePlayer player, ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return item;
        }
        if (player != null && hasTeamSync(item)) {
            item = applyTeamSync(player.getTeam(), item);
        }
        if (item.getPersistentDataContainer().has(INTERACT_EVENT.key(), INTERACT_EVENT.type()) && !item.isDataOverridden(DataComponentTypes.CONSUMABLE)) {
            item.setData(DataComponentTypes.CONSUMABLE,
                    io.papermc.paper.datacomponent.item.Consumable.consumable().consumeSeconds(3600).hasConsumeParticles(false)
                            .animation(io.papermc.paper.datacomponent.item.consumable.ItemUseAnimation.NONE)
                            .sound(net.kyori.adventure.key.Key.key("minecraft:intentionally_empty")));
        }
        if ((hasInfiniteBuild(item) || hasInfiniteUse(item)) && !item.isDataOverridden(DataComponentTypes.MAX_STACK_SIZE)) {
            item.unsetData(DataComponentTypes.DAMAGE);
            item.unsetData(DataComponentTypes.MAX_DAMAGE);
            item.setData(DataComponentTypes.MAX_STACK_SIZE, 65);
        }
        if (autoIgniteFuse(item) > 0 && !hasExplicitItemName(item)) {
            Component name = item.getData(DataComponentTypes.ITEM_NAME);
            item.setData(DataComponentTypes.ITEM_NAME, Component.text("Auto Ignite ").append(name == null ? Component.empty() : name));
        }
        if (hasPlayerVisibilityToggle(item)) {
            PlayerVisibilityMode mode = playerVisibilityMode(item);
            if (!item.isDataOverridden(DataComponentTypes.USE_COOLDOWN)) {
                item.setData(DataComponentTypes.USE_COOLDOWN, UseCooldown.useCooldown(0.5f));
            }
            if (usesDefaultPlayerVisibilityName(item)) {
                item.setData(DataComponentTypes.ITEM_NAME, playerVisibilityName(mode));
                item.editPersistentDataContainer(pdc -> pdc.set(PLAYER_VISIBILITY_DEFAULT_NAME.key(), PLAYER_VISIBILITY_DEFAULT_NAME.type(), (byte) 1));
            }
        }
        return item;
    }

    public static DyeColor teamDyeColor(GamePlayer player) {
        return teamDyeColor(player == null ? null : player.getTeam());
    }

    public static DyeColor teamDyeColor(GameTeam team) {
        if (team == null) {
            return DyeColor.WHITE;
        }
        NamedTextColor color = team.color();
        if (color == NamedTextColor.BLACK) {
            return DyeColor.BLACK;
        }
        if (color == NamedTextColor.DARK_BLUE) {
            return DyeColor.BLUE;
        }
        if (color == NamedTextColor.BLUE) {
            return DyeColor.BLUE;
        }
        if (color == NamedTextColor.DARK_GREEN) {
            return DyeColor.GREEN;
        }
        if (color == NamedTextColor.GREEN) {
            return DyeColor.LIME;
        }
        if (color == NamedTextColor.DARK_AQUA) {
            return DyeColor.CYAN;
        }
        if (color == NamedTextColor.AQUA) {
            return DyeColor.LIGHT_BLUE;
        }
        if (color == NamedTextColor.DARK_RED) {
            return DyeColor.BROWN;
        }
        if (color == NamedTextColor.RED) {
            return DyeColor.RED;
        }
        if (color == NamedTextColor.DARK_PURPLE) {
            return DyeColor.PURPLE;
        }
        if (color == NamedTextColor.LIGHT_PURPLE) {
            return DyeColor.PINK;
        }
        if (color == NamedTextColor.GOLD) {
            return DyeColor.ORANGE;
        }
        if (color == NamedTextColor.YELLOW) {
            return DyeColor.YELLOW;
        }
        if (color == NamedTextColor.DARK_GRAY) {
            return DyeColor.GRAY;
        }
        if (color == NamedTextColor.GRAY) {
            return DyeColor.LIGHT_GRAY;
        }
        return DyeColor.WHITE;
    }

    private static ItemStack applyTeamSync(GameTeam team, ItemStack item) {
        String originalMaterial = item.getType().name();
        item.editPersistentDataContainer(pdc -> pdc.set(string("team_sync_material").key(), PersistentDataType.STRING, originalMaterial));
        DyeColor dyeColor = teamDyeColor(team);
        Material dyedType = dyedVariant(dyeColor, item.getType());
        if (dyedType != null) {
            item = item.withType(dyedType);
        } else if (item.hasData(DataComponentTypes.DYED_COLOR) || item.getType().name().startsWith("LEATHER_") || item.getType() == Material.WOLF_ARMOR) {
            item.setData(DataComponentTypes.DYED_COLOR, DyedItemColor.dyedItemColor(teamColor(team)));
        }
        item.editPersistentDataContainer(pdc -> pdc.remove(TEAM_SYNC.key()));
        return item;
    }

    private static Color teamColor(GameTeam team) {
        return team == null ? Color.WHITE : Color.fromRGB(team.color().value());
    }

    private static Material dyedVariant(DyeColor dyeColor, Material material) {
        String materialName = material.name();
        for (DyeColor current : DYE_COLORS) {
            String prefix = current.name() + "_";
            if (materialName.startsWith(prefix)) {
                return Material.matchMaterial(dyeColor.name() + "_" + materialName.substring(prefix.length()));
            }
        }
        return null;
    }

    private static boolean booleanValue(ItemStack item, GameItemComponent<Byte> component) {
        if (item == null) {
            return false;
        }
        var data = item.getPersistentDataContainer();
        // paper throws on mismatched reads; item notation and older kits may store flags as integers
        if (data.has(component.key(), PersistentDataType.BYTE)) {
            return data.get(component.key(), PersistentDataType.BYTE) != 0;
        }
        if (data.has(component.key(), PersistentDataType.INTEGER)) {
            return data.get(component.key(), PersistentDataType.INTEGER) != 0;
        }
        return false;
    }

    private static boolean hasExplicitItemName(ItemStack item) {
        return item.isDataOverridden(DataComponentTypes.ITEM_NAME) || item.isDataOverridden(DataComponentTypes.CUSTOM_NAME);
    }

    private static boolean usesDefaultPlayerVisibilityName(ItemStack item) {
        return !hasExplicitItemName(item) || booleanValue(item, PLAYER_VISIBILITY_DEFAULT_NAME);
    }

    private static Component playerVisibilityName(PlayerVisibilityMode mode) {
        return Component.text("Player Visibility").append(Component.space())
                .append(Component.text("(" + mode.displayName() + ")").decorate(TextDecoration.ITALIC));
    }

    public enum PlayerVisibilityMode {
        EVERYONE("everyone", "Everyone"), TEAM_ONLY("team_only", "Team Only"), SELF_ONLY("self_only", "Self Only");

        private final String key;
        private final String displayName;

        PlayerVisibilityMode(String key, String displayName) {
            this.key = key;
            this.displayName = displayName;
        }

        public String key() {
            return key;
        }

        public String displayName() {
            return displayName;
        }

        public static PlayerVisibilityMode fromKey(String key) {
            if (key != null) {
                for (PlayerVisibilityMode mode : values()) {
                    if (mode.key.equalsIgnoreCase(key)) {
                        return mode;
                    }
                }
            }
            return EVERYONE;
        }
    }
}
