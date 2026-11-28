package com.donutsforlife11.donutgame.internal.game;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

import org.bukkit.Bukkit;

import com.donutsforlife11.donutgame.Donutgame;

// complete server operations on the server thread, including asynchronous continuations
public final class ServerThread implements Executor {
    private final Donutgame plugin;

    public ServerThread(Donutgame plugin) {
        this.plugin = plugin;
    }

    @Override
    public void execute(Runnable action) {
        if (Bukkit.isPrimaryThread()) {
            action.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, action);
        }
    }

    public <T> CompletableFuture<T> call(Supplier<T> action) {
        try {
            return CompletableFuture.supplyAsync(action, this);
        } catch (RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }
}
