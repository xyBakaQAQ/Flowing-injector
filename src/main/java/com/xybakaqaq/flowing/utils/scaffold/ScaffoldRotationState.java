package com.xybakaqaq.flowing.utils.scaffold;

import com.xybakaqaq.flowing.utils.rotations.Rotation;

/** Holds a placement aim across short target gaps, then requests a smooth camera reset. */
public final class ScaffoldRotationState {
    private Rotation held;
    private int expiresAt;

    public void refresh(Rotation rotation, int tick, int ticksUntilReset) {
        held = rotation;
        expiresAt = tick + ticksUntilReset;
    }

    public void keep(int tick, int ticksUntilReset) {
        if (held != null) expiresAt = tick + ticksUntilReset;
    }

    public Rotation target(int tick, Rotation current, Rotation camera, double resetThreshold) {
        if (held == null) return null;
        if (tick < expiresAt) return held;
        if (current == null || current.distanceTo(camera) <= resetThreshold) {
            clear();
            return null;
        }
        return camera;
    }

    public void clear() { held = null; }
}
