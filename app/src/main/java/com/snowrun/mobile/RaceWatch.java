package com.snowrun.mobile;

/**
 * Monotonic progress, independent of the displayed phase. In particular toggling LOADING/RECOVERY
 * or seeing the same button again doesn't buy a fresh timeout.
 */
final class RaceWatch {
    enum Stage {
        SEARCH(20000),
        START(12000),
        LOADING(35000),
        COUNTDOWN(16000),
        FLIGHT(65000),
        MAXIMUM(13000),
        END(12000),
        YES(12000),
        RESULT(25000),
        RETURN(15000);
        final long limit;

        Stage(long limit) {
            this.limit = limit;
        }
    }

    private static final long[] BACKOFF = {1000, 3500, 10000, 25000};
    Stage stage;
    long expiry, resumeAt, flightAt;
    int attempts;
    private float best;
    boolean pending;
    int rescans, successes;
    String reason;

    void reset(long now) {
        stage = Stage.SEARCH;
        expiry = now + stage.limit;
        flightAt = -1;
        best = 0;
        attempts = 0;
        pending = false;
        resumeAt = 0;
        reason = null;
    }

    void progress(Stage next, long now) {
        if (next.ordinal() <= stage.ordinal()) return;
        stage = next;
        if (next == Stage.FLIGHT) flightAt = now;
        advanced(now);
    }

    private void advanced(long now) {
        if (pending) successes++;
        pending = false;
        attempts = 0;
        expiry = now + stage.limit;
        resumeAt = 0;
    }

    void flight(float fill, long now) {
        progress(Stage.FLIGHT, now);
        if (stage == Stage.FLIGHT && fill > best + .055f && fill <= 1.02f) {
            best = fill;
            advanced(now);
        }
        // An oscillating gauge cannot extend flight forever.
        if (stage == Stage.FLIGHT && attempts == 0) expiry = Math.min(expiry, flightAt + 210000);
    }

    // One new observation window per attempt. Negative means that all
    // attempts have expired and a human needs to check the game.
    long poll(long now) {
        if (now < expiry) return 0;
        reason = stage + " stalled";
        if (attempts >= BACKOFF.length) return -1;
        long wait = BACKOFF[attempts++];
        resumeAt = now + wait;
        expiry = resumeAt + Math.min(stage.limit, stage == Stage.FLIGHT ? 25000 : 15000);
        pending = true;
        rescans++;
        return wait;
    }

    // A disconnected game may need longer to rejoin than a normal return.
    void network(long now) {
        expiry = Math.max(expiry, now + 35000);
        pending = true;
        resumeAt = 0;
    }
}
