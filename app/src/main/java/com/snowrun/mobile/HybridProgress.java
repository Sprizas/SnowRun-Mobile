package com.snowrun.mobile;

/** Short, per-run evidence windows for Hybrid 0.20. Missing readings never count as zero. */
final class HybridProgress {
    private static final long PAIR_MS = 2400, WINDOW_MS = 4200;
    private static final int CAP = 12;
    private final long[] time = new long[CAP], score = new long[CAP];
    private long strongUntil, slowSince, lastRateAt;
    private double typicalRate;
    int feedback;
    private int next, count, pending = -1;
    private long pendingAt, burstUntil, weakUntil;
    boolean accepted, resample;

    void reset() {
        next = count = 0;
        pending = -1;
        accepted = resample = false;
        burstUntil = weakUntil = strongUntil = 0;
        lastRateAt = slowSince = -1;
        typicalRate = 0;
        feedback = 0;
    }

    boolean burst(long now) {
        return now < burstUntil;
    }

    boolean weak(long now) {
        return now < weakUntil;
    }

    boolean earning(long now) {
        return !weak(now) && now < strongUntil;
    }

    // Allow a wider slope as the ball grows. A large change still needs a
    // second compatible label, even when points jump or a banner is visible.
    private boolean confirm(long now, int cm, int current, long seenAt, boolean losing) {
        if (cm < 0) return false;
        long age = now - seenAt;
        if (current >= 0 && cm >= current && cm - current <= 35) {
            pending = -1;
            return true;
        }

        long dt = now - pendingAt;
        int previous = pending;
        pending = cm;
        pendingAt = now;
        // A fast pickup chain can hide two consecutive samples under stars.
        // Allow one more stroke for rising labels on a developed ball only.
        long pairLimit = current >= 500 && previous > current && cm >= previous ? 3650 : PAIR_MS;
        if (previous < 0 || dt < 250 || dt > pairLimit) return false;
        int change = cm - previous;
        if (current >= 0 && cm < current) {
            // Recover from real losses sooner when the score also fell.
            // Never interpret one dropped digit as a smaller ball.
            if (previous >= current || Math.abs(change) > 35) return false;
            if (age <= 3200 && (!losing || current - cm > Math.max(50, current / 5))) return false;
        } else {
            if (previous < current) return false;
            long rate = 55 + Math.min(165, Math.max(0, current) / 4);
            if (change < -12 || change > 20 + dt * rate / 1000) return false;
            if (current >= 0 && cm - current > 35 + rate * age / 1000) return false;
        }
        pending = -1;
        return true;
    }

    void observe(long now, long points, int cm, int current, long seenAt) {
        boolean losing = updatePoints(now, points);
        accepted = confirm(now, cm, current, seenAt, losing);
        // Keep the stick moving. Only shorten a stroke to verify a jump or
        // to reacquire a label briefly obscured by award animations.
        long age = now - seenAt;
        resample =
                !accepted
                        && current >= 0
                        && (cm > current || cm < 0 && current >= 500 && age >= 1300 && age < 5500);
        if (!accepted) return;
        if (current >= 0 && cm > current && now > seenAt && now - seenAt <= 7500) {
            long gain = cm - current;
            if (gain >= 24 && gain * 1000 >= 32 * (now - seenAt)) {
                burstUntil = now + 1900;
            }
        }
    }

    // Use real elapsed time, including missed reads. The short window
    // compares points per second against this run's recent scoring rate.
    // Growth and the animation of the progress bar cannot override a plateau.
    private boolean updatePoints(long now, long points) {
        feedback = 0;
        if (points < 0) return false;
        int previous = (next + CAP - 1) % CAP;
        if (count > 0 && now - time[previous] > WINDOW_MS) {
            count = 0;
            slowSince = -1;
            typicalRate = 0;
        }
        int start = -1, gains = 0;
        long newer = points;
        boolean losing = false;
        for (int n = 0; n < count; n++) {
            int k = (previous + CAP - n) % CAP;
            long age = now - time[k];
            if (age > WINDOW_MS) break;
            if (newer > score[k]) gains++;
            newer = score[k];
            if (points < score[k] && age <= 3000) losing = true;
            if (n >= 1 && age >= 2200) {
                start = k;
                break;
            }
        }
        if (start >= 0) {
            long delta = points - score[start];
            double rate = 1000.0 * delta / (now - time[start]);
            boolean falling = points < score[previous];
            boolean stalled = rate <= 1 || rate < typicalRate * .20;
            // Do not turn on the first downward digit. Require a second
            // low reading or a sustained flat window. End a diversion as
            // soon as points recover, even if the size is still hidden.
            if (stalled) {
                if (slowSince < 0) slowSince = now;
                if (now - slowSince >= 550
                        || delta <= 0 && !falling
                        || falling && score[previous] < score[start]) {
                    weakUntil = now + 1450;
                    strongUntil = 0;
                }
            } else {
                slowSince = -1;
                weakUntil = 0;
                if (gains >= 2 && !falling && rate >= typicalRate * .55) strongUntil = now + 1600;
            }
            // Only score non-overlapping intervals for pickup feedback.
            // A single jackpot must not set the pace for the rest of the run.
            if (lastRateAt < 0 || time[start] >= lastRateAt) {
                if (typicalRate > 0 && !falling) {
                    if (weak(now)) feedback = -1;
                    else if (gains >= 2 && rate > typicalRate * 1.5) feedback = 1;
                }
                typicalRate =
                        typicalRate == 0
                                ? Math.max(0, rate)
                                : .60 * typicalRate
                                        + .40 * Math.max(0, Math.min(3 * typicalRate, rate));
                lastRateAt = now;
            }
        }
        time[next] = now;
        score[next] = points;
        next = (next + 1) % CAP;
        if (count < CAP) count++;
        return losing;
    }
}
