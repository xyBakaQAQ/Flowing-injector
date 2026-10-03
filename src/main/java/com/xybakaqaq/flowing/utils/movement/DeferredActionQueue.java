package com.xybakaqaq.flowing.utils.movement;

import java.util.ArrayList;
import java.util.List;

/** Actions are released only after a full tick using paused input. */
public final class DeferredActionQueue<T> {
    private final List<T> pending = new ArrayList<>();
    private List<T> pausedBatch = List.of();

    public void add(T action) {
        pending.add(action);
    }

    public boolean hasActions() {
        return !pending.isEmpty() || !pausedBatch.isEmpty();
    }

    public boolean beginPause() {
        if (!pausedBatch.isEmpty()) return true;
        if (pending.isEmpty()) return false;
        pausedBatch = List.copyOf(pending);
        pending.clear();
        return true;
    }

    public List<T> finishPause() {
        List<T> batch = pausedBatch;
        pausedBatch = List.of();
        return batch;
    }

    public void clear() {
        pending.clear();
        pausedBatch = List.of();
    }
}
