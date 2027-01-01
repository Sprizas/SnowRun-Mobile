package com.snowrun.mobile;

/** One in-memory handoff. No boot receiver, persisted auto-start or permission changes. */
final class RebindWindow {
    private long until = -1, firstGame = -1, historyAt = -1;
    private int losses;

    static boolean recentSystemLoss(
            long now, long checkpoint, long lastRestore, boolean sameBoot, boolean lowMemory) {
        return sameBoot
                && lowMemory
                && checkpoint > 0
                && now >= checkpoint
                && now - checkpoint <= 60000
                && (lastRestore == 0 || now - lastRestore > 600000);
    }

    boolean waiting() {
        return until >= 0;
    }

    boolean open(long now, boolean enabled) {
        if (!enabled || waiting()) return false;
        if (historyAt < 0 || now - historyAt >= 600000) {
            historyAt = now;
            losses = 0;
        }
        if (++losses > 3) return false;
        until = now + 60000;
        firstGame = -1;
        return true;
    }

    boolean expired(long now) {
        return waiting() && now >= until;
    }

    boolean ready(long now, boolean enabled, boolean game) {
        if (!waiting()) return false;
        if (!enabled || expired(now)) {
            cancel();
            return false;
        }
        if (!game) {
            firstGame = -1;
            return false;
        }
        if (firstGame < 0) firstGame = now;
        if (now - firstGame < 450) return false;
        cancel();
        return true;
    }

    void cancel() {
        firstGame = until = -1;
    }
}
