package com.donutsforlife11.microrush;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import com.donutsforlife11.donutgame.api.map.GameMap;
import com.donutsforlife11.microrush.microgames.BoomBall;
import com.donutsforlife11.microrush.microgames.CrystalClash;
import com.donutsforlife11.microrush.microgames.KingKongKombo;
import com.donutsforlife11.microrush.microgames.SlimeShot;
import com.donutsforlife11.microrush.microgames.SniperShowdown;
import com.donutsforlife11.microrush.microgames.TerrorTower;

enum MicrogameType {
    SLIME_SHOT("Slime Shot", SlimeShot::new), KING_KONG_KOMBO("King Kong Kombo", KingKongKombo::new), CRYSTAL_CLASH("Crystal Clash", CrystalClash::new),
    TERROR_TOWER("Terror Tower", TerrorTower::new), SNIPER_SHOWDOWN("Sniper Showdown", SniperShowdown::new), BOOM_BALL("Boom Ball", BoomBall::new);

    private static final Map<String, MicrogameType> TYPES = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(type -> type.name().toLowerCase(Locale.ROOT), type -> type));
    private final String displayName;
    private final BiFunction<MicroRush, GameMap, Microgame> factory;

    MicrogameType(String displayName, BiFunction<MicroRush, GameMap, Microgame> factory) {
        this.displayName = displayName;
        this.factory = factory;
    }

    static MicrogameType find(String id) {
        return TYPES.get(id);
    }

    String displayName() {
        return displayName;
    }

    Microgame create(MicroRush game, GameMap map) {
        return factory.apply(game, map);
    }
}
