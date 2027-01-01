package com.snowrun.mobile;

/** One instance per manual START. Operates on elapsed time only. */
final class RocketHealth {
    static final class Retry {
        private final int limit;
        private final long initial, ceiling;
        int failures;

        Retry(int limit, long initial, long ceiling) {
            this.limit = limit;
            this.initial = initial;
            this.ceiling = ceiling;
        }

        long fail() {
            if (failures >= limit) return -1;
            return Math.min(ceiling, initial << failures++);
        }

        boolean ok() {
            boolean recovered = failures > 0;
            failures = 0;
            return recovered;
        }
    }

    final Retry capture = new Retry(10, 500, 20000);
    final Retry gesture = new Retry(7, 300, 8000);
    final Retry loop = new Retry(3, 500, 4000);
    long analysisSince = -1, nextWork = -1, missingSince = -1;
    boolean warned;
    boolean suspended;

    boolean missing(long now) {
        if (missingSince < 0) missingSince = now;
        return now - missingSince < 20000;
    }

    boolean overdue(long now, boolean busy, boolean outstanding, boolean queued) {
        if (suspended || outstanding || queued) return false;
        if (busy) return analysisSince >= 0 && now - analysisSince >= 6000;
        return nextWork >= 0 && now - nextWork > 3000;
    }
}
