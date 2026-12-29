/* SPDX-License-Identifier: MIT */
package com.ruoyi.vlstream.test.vlstream.cloudai;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Per stream, measured from the start of one analysis to the end of that same analysis. */
final class VisionCadence {
    // Keep windows short enough for the model and leave headroom for event review and traffic bursts.
    static final int MAX_INTERVAL_MS = 7000;
    private static final double TARGET_LOAD = 0.80;
    // Match the local deployment. For unknown relays, start conservatively instead of
    // assuming that each new camera also adds another inference slot.
    private static final int SLOTS = 2;

    static final class Pools {
        private final Map<String, Pool> active = new HashMap<>();

        synchronized Pool join(String key) {
            Pool pool = active.computeIfAbsent(key, ignored -> new Pool());
            pool.streams++;
            return pool;
        }

        synchronized void leave(String key) {
            Pool pool = active.get(key);
            if (--pool.streams == 0) active.remove(key);
        }
    }

    static final class Pool {
        private final Semaphore slots = new Semaphore(SLOTS, true);
        private volatile int streams;
        private volatile double serviceMs;

        boolean acquire() throws InterruptedException {
            return slots.tryAcquire(1500, TimeUnit.MILLISECONDS);
        }

        void release() {
            slots.release();
        }

        synchronized void sample(long occupiedMs) {
            double bounded = Math.min(MAX_INTERVAL_MS, occupiedMs);
            serviceMs = serviceMs == 0 ? bounded : 0.8 * serviceMs + 0.2 * bounded;
        }

        double shareMs() {
            return serviceMs * streams / SLOTS;
        }
    }

    private final int floorMs;
    private double intervalMs;

    VisionCadence(boolean builtInVision) {
        this(builtInVision, 0);
    }

    VisionCadence(boolean builtInVision, int targetMs) {
        if (!validTarget(targetMs)) throw new IllegalArgumentException("Invalid analysis interval");
        // The target is a minimum spacing, not permission to overrun the shared service.
        floorMs = targetMs == 0 ? (builtInVision ? 1500 : 2500) : targetMs;
        intervalMs = floorMs;
    }

    static boolean validTarget(int targetMs) {
        return targetMs == 0 || (targetMs >= 1000 && targetMs <= MAX_INTERVAL_MS);
    }

    int after(long elapsedMs, Pool pool) {
        // A queue alone is a late signal: N streams can saturate the entire pool
        // even if each stream still finishes before its own next request.
        double demand = Math.max(elapsedMs, pool.shareMs());
        double target = Math.max(floorMs, Math.min(MAX_INTERVAL_MS, demand / TARGET_LOAD));
        // Slow down immediately on pressure. Smooth the return to faster checks so
        // alternating slow and fast responses do not oscillate between the extremes.
        intervalMs = target >= intervalMs ? target : 0.75 * intervalMs + 0.25 * target;
        if (intervalMs - floorMs < 50) intervalMs = floorMs;
        return (int) Math.ceil(intervalMs);
    }
}
