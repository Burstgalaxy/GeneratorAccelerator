package dev.sixik.generator_accelerator.common.utils;

import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Supplier;

/**
 * High-performance lock-free object pool.
 * Replaces heavy ThreadLocals to prevent memory inflation under high thread counts.
 */
public final class GAObjectPool<T> {
    private final ConcurrentLinkedQueue<T> pool = new ConcurrentLinkedQueue<>();
    private final Supplier<T> factory;

    public GAObjectPool(Supplier<T> factory) {
        this.factory = factory;
    }

    public T acquire() {
        T item = this.pool.poll();
        return item != null ? item : this.factory.get();
    }

    public void release(T item) {
        if (item != null) {
            this.pool.offer(item);
        }
    }
}