package com.donutsforlife11.doppelganger;

import java.util.ArrayList;
import java.util.Collections;

import com.donutsforlife11.donutgame.internal.game.GameModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

public final class Doppelganger extends GameModule {
    @Override public void onLoad() {
        var sheriffs = teamManager().newTeam()
            .setColor(NamedTextColor.BLUE)
            .setDisplayName(Component.text("SHERIFF", NamedTextColor.BLUE, TextDecoration.BOLD))
            .setTeamGlow(false);
        var doppelgangers = teamManager().newTeam()
            .setColor(NamedTextColor.RED)
            .setDisplayName(Component.text("DOPPELGANGER", NamedTextColor.RED, TextDecoration.BOLD))
            .setTeamGlow(false);

        for (var player : playerManager().getPlayers()) player.setSprinting(false);
        var players = new ArrayList<>(playerManager().getNonSpectators());
        Collections.shuffle(players);
        int sheriffCount = Math.clamp(config().getInt("sheriff_count", 1), 0,
            players.size() <= 1 ? players.size() : players.size() - 1);
        for (int i = 0; i < players.size(); i++) {
            (i < sheriffCount ? sheriffs : doppelgangers).addPlayer(players.get(i));
        }
    }

    @Override public void onStart() {
        for (var player : playerManager().getNonSpectators()) {
            var npc = world().newNpc(player.getLocation(), player.playerProfile());
            npc.setInvulnerable(false);
        }
    }
}
