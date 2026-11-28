package com.donutsforlife11.donutgame.internal.game;

import org.bukkit.Sound;
import com.donutsforlife11.donutgame.api.game.GameModule;
import com.donutsforlife11.donutgame.api.ui.GameSound;
import com.donutsforlife11.donutgame.api.time.GameTimer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

final class GameCountdown {
    private static final NamedTextColor[] COUNTDOWN_COLORS = { NamedTextColor.DARK_RED, NamedTextColor.RED, NamedTextColor.GOLD, NamedTextColor.YELLOW,
            NamedTextColor.GREEN };

    private final GameModule module;
    private GameTimer timer;

    GameCountdown(GameModule module) {
        this.module = module;
    }

    void start(int countdownTicks, Runnable action) {
        cancel();
        after(50, () -> {
            module.uiManager().title(module.playerManager().getOnlinePlayers(), Component.text(module.name(), NamedTextColor.LIGHT_PURPLE));
            after(50, () -> {
                timer = module.timeManager().newTimer(countdownTicks);
                timer.onTick(20, clock -> sendCountdownTitle(clock.remainingTicks(), clock.maxTicks())).onFinish(ignored -> {
                    module.uiManager().title(module.playerManager().getOnlinePlayers(), Component.text("> START <", NamedTextColor.WHITE, TextDecoration.BOLD));
                    module.uiManager().playSound(module.playerManager().getOnlinePlayers(), GameSound.of(Sound.BLOCK_NOTE_BLOCK_PLING).volume(0.9f).pitch(2f));
                    timer = null;
                    action.run();
                }).start();
            });
        });
    }

    void cancel() {
        if (timer != null) {
            timer.cancel();
            timer = null;
        }
    }

    private void after(int ticks, Runnable action) {
        timer = module.timeManager().newTimer(ticks);
        timer.onFinish(ignored -> action.run()).start();
    }

    private void sendCountdownTitle(int remainingTicks, int totalTicks) {
        int seconds = Math.max(1, (int) Math.ceil(Math.max(0, remainingTicks) / 20.0));
        Component title = Component.text(seconds, countdownColor(remainingTicks, totalTicks), TextDecoration.BOLD);
        module.uiManager().title(module.playerManager().getOnlinePlayers(), title);
        module.uiManager().playSound(module.playerManager().getOnlinePlayers(), GameSound.of(Sound.UI_BUTTON_CLICK).volume(0.7f).pitch(1.1f));
    }

    private NamedTextColor countdownColor(int remainingTicks, int totalTicks) {
        int totalSeconds = Math.max(0, totalTicks / 20);
        int elapsedSeconds = Math.round(Math.max(0, totalTicks - remainingTicks) / 20.0f);
        int baseBandLength = totalSeconds / COUNTDOWN_COLORS.length;
        int extraSeconds = totalSeconds % COUNTDOWN_COLORS.length;

        int colorIndex;
        if (baseBandLength <= 0) {
            colorIndex = Math.min(elapsedSeconds, COUNTDOWN_COLORS.length - 1);
        } else if (elapsedSeconds < baseBandLength + extraSeconds) {
            colorIndex = 0;
        } else {
            colorIndex = 1 + ((elapsedSeconds - (baseBandLength + extraSeconds)) / baseBandLength);
        }
        return COUNTDOWN_COLORS[Math.min(colorIndex, COUNTDOWN_COLORS.length - 1)];
    }

}
