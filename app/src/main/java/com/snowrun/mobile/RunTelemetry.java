package com.snowrun.mobile;

/** One instance per engine. All time inputs are monotonic milliseconds. */
final class RunTelemetry {
    static final int START_SECONDS = 100;

    static boolean startingClock(int seconds) {
        return seconds == 90 || seconds == START_SECONDS;
    }

    static final class Result {
        final RunEngine.Mode mode;
        final long score;
        final boolean atZero;
        final long durationMs;

        Result(RunEngine.Mode mode, long score, boolean atZero, long durationMs) {
            this.mode = mode;
            this.score = score;
            this.atZero = atZero;
            this.durationMs = durationMs;
        }
    }

    private long earliest, latest;
    private long start, clockAt, deadline, scoreAt, paceAt, paceBase;
    private long lastScore, zeroScore, zeroAt, lastVisible;
    private int clock, runOfGains;
    private long gainedAt, bonusAt;
    private double pace, peakPace;
    private boolean done, slow, settled;
    private int samples;
    private final boolean pacedFinish;
    private long expectedEnd, overhead;
    private long correctionAt;
    private int correctionSeconds;

    RunTelemetry() {
        this(false);
    }

    RunTelemetry(boolean pacedFinish) {
        this.pacedFinish = pacedFinish;
    }

    void reset(long now) {
        start = lastVisible = now;
        expectedEnd = correctionAt = -1;
        overhead = 85;
        earliest = latest = 0;
        deadline = now + 100_000;
        clockAt = scoreAt = paceAt = zeroAt = -1;
        clock = -1;
        gainedAt = bonusAt = -10000;
        runOfGains = 0;
        lastScore = zeroScore = paceBase = -1;
        pace = peakPace = 0;
        samples = 0;
        slow = done = settled = false;
    }

    void update(long now, int seconds, long points) {
        lastVisible = now;
        if (expectedEnd >= 0) {
            // Observe the actual delay from the end of our previous stroke
            // to analysis. Ignore interruptions and screen transitions.
            long lag = now - expectedEnd;
            if (lag >= 15 && lag <= 220) overhead = (overhead + 2 * lag) / 3;
            expectedEnd = -1;
        }
        // A genuine time award raises the clock. Only changing, plausible
        // readings can renew the stale-HUD guard. A frozen display cannot.
        if (seconds == clock) correctionAt = -1;
        if (seconds >= 0 && seconds <= START_SECONDS && seconds != clock) {
            // Support both starting clocks without treating the extra ten seconds
            // of a 1:40 start as a pickup. The first read may come after GO.
            long predicted =
                    clockAt < 0
                            ? (seconds > 90 ? START_SECONDS : 90) * 1000L - (now - start)
                            : clock * 1000L - (now - clockAt);
            long delta = seconds * 1000L - predicted;
            // An OCR jump can look like extra time. Accept the longer clock
            // immediately, but allow a pair of earlier, descending ticks to
            // restore the countdown. One low or frozen sample cannot cancel a bonus.
            boolean corrected = false;
            if (pacedFinish && delta < -2400 && now - start + seconds * 1000L >= 87_600) {
                long elapsed = now - correctionAt;
                corrected =
                        correctionAt >= 0
                                && elapsed >= 250
                                && elapsed <= 2600
                                && seconds < correctionSeconds
                                && Math.abs(1000L * (correctionSeconds - seconds) - elapsed)
                                        <= 1050;
                correctionAt = now;
                correctionSeconds = seconds;
            }
            if ((corrected || delta >= -2400 && delta <= 16_500)
                    && (seconds != 0 || now - start >= 87_000)) {
                if (corrected) earliest = latest = 0;
                correctionAt = -1;
                if (clockAt >= 0 && seconds > clock && delta >= 2800) bonusAt = now;
                clock = seconds;
                clockAt = now;
                deadline = Math.max(deadline, now + seconds * 1000L + 10_000);
                if (seconds == 0) zeroAt = now;
                else {
                    zeroAt = zeroScore = -1;
                    settled = false;
                }
            }
        }
        // Each reading narrows the possible instant the clock reaches zero.
        // Rebuild the interval after a bonus or a discontinuity.
        if (seconds == clock && seconds >= 0 && seconds <= 10) {
            long hi = now + seconds * 1000L;
            long lo = hi - 1000;
            // The HUD can paint the next second a few frames late. Retain
            // the prior boundary when the intervals only just miss. A real
            // time award still rebuilds the entire interval.
            if (pacedFinish && latest != 0 && lo > latest && lo - latest <= 125) {
                earliest = lo;
                latest = lo + 60;
            } else if (pacedFinish && latest != 0 && hi < earliest && earliest - hi <= 125) {
                earliest = hi - 60;
                latest = hi;
            } else if (hi < earliest || lo > latest || latest == 0) {
                earliest = lo;
                latest = hi;
            } else {
                earliest = Math.max(earliest, lo);
                latest = Math.min(latest, hi);
            }
        } else if (clock > 10) earliest = latest = 0;

        // With a hidden clock, fresh increases in actual points can still
        // confirm an extended run. A static HUD cannot keep the loop alive.
        if (seconds < 0 && points > lastScore && lastScore >= 0 && !scoreExpired(now)) {
            deadline = Math.max(deadline, now + 10_000);
        }
        // Never use an unreadable frame as zero or as evidence of a plateau.
        if (points < 0) return;
        if (zeroAt >= 0 && (seconds == 0 || seconds < 0 && now - zeroAt < 800)) {
            // The score can keep counting up during 0:00. Take the last read.
            if (points >= lastScore || scoreExpired(now)) {
                settled =
                        points == lastScore
                                || now - zeroAt >= 330 && seconds == 0
                                || now - estimatedZero() >= (pacedFinish ? 500 : 460)
                                        && seconds == 0;
                zeroScore = points;
            }
        }
        if (points < lastScore && now - scoreAt <= 2200) return;
        if (scoreExpired(now) || points < lastScore) {
            gainedAt = -10000;
            runOfGains = 0;
            paceAt = now;
            paceBase = points;
            samples = 1;
            slow = false;
            pace = 0;
        } else if (++samples >= 3 && now - paceAt >= 1450) {
            pace = 1000.0 * (points - paceBase) / (now - paceAt);
            peakPace = Math.max(peakPace * .74, pace);
            slow = pace <= Math.max(1.0, peakPace * .055);
            paceBase = points;
            paceAt = now;
            samples = 1;
        }
        if (points > lastScore && !scoreExpired(now)) {
            runOfGains = now - gainedAt <= 1750 ? runOfGains + 1 : 1;
            gainedAt = now;
        }
        lastScore = points;
        scoreAt = now;
    }

    private boolean scoreExpired(long now) {
        return scoreAt < 0 || now - scoreAt > 2200;
    }

    boolean chain(long now) {
        return runOfGains >= 2 && now - gainedAt <= 1450;
    }

    boolean gain(long now) {
        return gainedAt == now;
    }

    boolean bonus(long now) {
        return bonusAt == now;
    }

    boolean weakPace(long now) {
        return slow(now) || earning(now) && peakPace > 0 && pace < peakPace * .22;
    }

    boolean slow(long now) {
        return slow && now - scoreAt <= 1200 && now - paceAt <= 1800;
    }

    boolean earning(long now) {
        return !slow && pace > 0 && now - scoreAt <= 1200 && now - paceAt <= 1800;
    }

    boolean expired(long now) {
        return now > deadline;
    }

    boolean playedFullRun() {
        // Only used along with a confirmed return to the lobby and rewards.
        return lastVisible - start >= 87_000;
    }

    boolean atZero() {
        return zeroAt >= 0;
    }

    boolean finalSeconds(long now) {
        return clockAt >= 0 && clock <= 2 && now - clockAt < 4200;
    }

    private long estimatedZero() {
        return (earliest + latest) / 2;
    }

    long finishDelay(long now) {
        // Allow the last pickup animation to settle. The service also
        // enforces a 360 ms floor between screenshot requests.
        // Retain most of the final 0:00 animation without missing the
        // departure of the score. The last clock transition bounds its age.
        long lag = now - estimatedZero();
        if (pacedFinish) {
            // Wait actions omit the 15 ms gesture callback gap. Aim for
            // the settled digits while the departing HUD is still visible.
            // Score stars often clear near the end of the animation.
            // If recent ticks pin down zero to within one capture interval,
            // aim relative to zero. Waiting another half second after a late
            // first read can miss the whole settled score. With less evidence
            // keep the longer delay for a still-changing counter.
            long target =
                    settled
                            ? 530
                            : zeroScore < 0
                                    ? 575
                                    : latest - earliest < 360 ? 550 : Math.max(lag + 520, 650);
            return Math.max(275, Math.min(590, target - Math.max(0, lag) - overhead + 15));
        }
        // Include the next capture and processing time in the scheduling budget.
        // Tighten the estimate when zero arrives earlier than predicted.
        return Math.max(300, Math.min(550, 574 - Math.max(0, lag)));
    }

    long strokeDuration(long now) {
        if (pacedFinish) {
            // Split the last walk into strokes that leave room for an early
            // zero frame and another capture roughly half a second later.
            long gap = estimatedZero() + 85 - now;
            // If the last 0:01 frame arrived too late for two reads, aim
            // directly at the settled digits instead of a half-counted score.
            if (gap < 215) gap = Math.min(660, gap + 505);
            long parts = Math.max(1, (gap + 689) / 690);
            long ms = Math.max(290, Math.min(630, gap / parts - overhead));
            expectedEnd = now + ms;
            return ms;
        }
        // Leave room for one early and one late reading of the final score.
        long until = estimatedZero() + 145 - now;
        if (until > 720) return 315;
        if (until < 0) return 315;
        return Math.max(300, Math.min(660, until - 65));
    }

    long routeTime(long now) {
        if (clockAt < 0) return now - start;
        // Use the time left for short-horizon routing even during an extension.
        return Math.max(0, 90_000L - clock * 1000L + now - clockAt);
    }

    Result finish(RunEngine.Mode mode) {
        if (done) return null;
        done = true;
        boolean read = zeroScore >= 0;
        return new Result(mode, read ? zeroScore : lastScore, read && settled, lastVisible - start);
    }
}
