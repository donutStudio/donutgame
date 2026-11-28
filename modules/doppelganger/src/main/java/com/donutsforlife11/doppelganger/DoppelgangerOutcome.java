package com.donutsforlife11.doppelganger;

// stable precedence for conditions collected before the next tick's resolution
final class DoppelgangerOutcome {
    enum Result {
        SHERIFFS_ELIMINATED, STRIKES_EXHAUSTED, TOWNSPEOPLE_DEAD, DOPPELGANGERS_ELIMINATED, TIME_EXPIRED
    }

    static int sheriffCount(int players, int requested) {
        return players == 1 ? Math.clamp(requested, 0, 1) : Math.clamp(requested, 1, players - 1);
    }

    static Result resolve(int townspeople, int doppelgangers, int sheriffs, boolean sharedExhausted, boolean expired) {
        return resolve(townspeople, doppelgangers, sheriffs, sharedExhausted, expired, true, true);
    }

    static Result resolve(int townspeople, int doppelgangers, int sheriffs, boolean sharedExhausted, boolean expired, boolean hadDoppelgangers,
            boolean hadSheriffs) {
        if (sharedExhausted) {
            return Result.STRIKES_EXHAUSTED;
        }
        if (townspeople == 0) {
            return Result.TOWNSPEOPLE_DEAD;
        }
        if (hadDoppelgangers && doppelgangers == 0) {
            return Result.DOPPELGANGERS_ELIMINATED;
        }
        if (hadSheriffs && sheriffs == 0) {
            return Result.SHERIFFS_ELIMINATED;
        }
        return expired ? Result.TIME_EXPIRED : null;
    }
}
