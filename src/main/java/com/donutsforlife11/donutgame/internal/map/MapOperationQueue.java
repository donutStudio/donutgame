package com.donutsforlife11.donutgame.internal.map;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

// loads, placements and unloading share one queue and cannot mutate the world concurrently
public final class MapOperationQueue {
    private final Executor serverThread;
    private CompletableFuture<Void> tail = CompletableFuture.completedFuture(null);
    private CompletableFuture<Void> readiness = tail;

    public MapOperationQueue(Executor serverThread) {
        this.serverThread = serverThread;
    }

    public synchronized <T> CompletableFuture<T> submit(Supplier<CompletableFuture<T>> action) {
        CompletableFuture<Void> gate = new CompletableFuture<>();
        CompletableFuture<Void> previous = tail;
        CompletableFuture<T> result = gate.thenComposeAsync(ignored -> action.get(), serverThread);
        tail = result.handle((ignored, failure) -> null);
        readiness = result.thenApply(ignored -> null);
        previous.whenComplete((ignored, failure) -> gate.complete(null));
        return result.copy();
    }

    public synchronized CompletableFuture<Void> whenReady() {
        return readiness.copy();
    }
}
