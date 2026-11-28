package com.donutsforlife11.doppelganger;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.donutsforlife11.donutgame.api.time.GameTimer;

public final class DoppelgangerPlayerData {
    final PlayerProfile originalSkin;
    PlayerProfile currentSkin;
    int strikes;
    boolean eliminated;
    boolean revealed;
    boolean exhaustedStrikes;
    GameTimer cooldown;

    DoppelgangerPlayerData(PlayerProfile skin, int strikes) {
        originalSkin = skin.clone();
        currentSkin = skin.clone();
        this.strikes = strikes;
    }

    boolean coolingDown() {
        return cooldown != null && !cooldown.isCancelled() && cooldown.remainingTicks() > 0;
    }

    void clearCooldown() {
        if (cooldown != null) {
            cooldown.cancel();
        }
        cooldown = null;
    }
}
