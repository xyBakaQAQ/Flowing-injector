package com.xybakaqaq.flowing.utils.combat;

/** Input-time cooldown used by Velocity's LiquidBounce-style JumpReset mode. */
public final class JumpResetState {
    private int limit;
    private boolean fallDamage;

    public void observeMotion(double x, double y, double z) {
        fallDamage = x == 0.0 && z == 0.0 && y < 0.0;
    }

    public boolean update(int hurtTime, boolean grounded, boolean sprinting,
                          boolean byHits, int hits, boolean byDelay, int ticks, boolean chancePassed) {
        boolean ready = byHits ? limit >= hits : !byDelay || limit >= ticks;
        if (hurtTime == 9 && grounded && sprinting && !fallDamage && ready && chancePassed) {
            limit = 0;
            return true;
        }
        // Hit mode takes precedence over the tick cooldown, as in LB.
        if (!byHits || hurtTime == 9) {
            if (limit < Integer.MAX_VALUE) limit++;
        }
        return false;
    }

    public void reset() {
        limit = 0;
        fallDamage = false;
    }
}
