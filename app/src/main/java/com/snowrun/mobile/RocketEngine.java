package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;

import com.snowrun.mobile.RocketVision.View;

/** Single owner (Android main looper or the replay clock). No sleeps or game memory. */
final class RocketEngine {
    enum Phase {
        IDLE,
        FIND_RACE_MENU,
        START_RACE,
        LOADING,
        COUNTDOWN,
        FLYING,
        MAX_MULTIPLIER_REACHED,
        EXIT_WAIT,
        END_RACE,
        CLAIM_REWARDS,
        RESTART,
        RECOVERY,
        STOPPED
    }

    static final int DEFAULT_TENTHS = 50;
    final RaceWatch watch = new RaceWatch();
    private int confirmations, newRaceFrames, reconnectFrames, reconnectAttempts;
    long reconnectAt = -1;
    private long firstNewRace = -1;
    private long unconfirmedFull = -1;
    private float reconnectX, reconnectY;
    boolean reconnectTap;
    private long delayMs = delay(DEFAULT_TENTHS);

    static long delay(int tenths) {
        return 100L * Math.max(0, Math.min(50, tenths));
    }

    // Only a deliberate change can adjust an armed deadline. Never restart
    // the interval from the edit time or postpone an exit already dispatched.
    void setLeaveDelay(int tenths) {
        delayMs = delay(tenths);
        if (deadline >= 0 && lastEnd < 0 && achieved >= 0) deadline = achieved + delayMs;
    }

    private static final long FRESH_MS = 520;
    Phase state = Phase.IDLE;
    private final boolean repeat;
    private final int sensitivity;
    RocketPilot pilot;
    private final RocketStats stats;
    private View last;
    private long observed = -1,
            lastInput = -1,
            lastSeen = -1,
            flightAt = -1,
            cycleAt = -1,
            firstGold = -1;
    private long lastYes = -1;
    private long achieved = -1, lastEnd = -1, lastStart = -1, lastLobby = -1, waitingSince;
    private long previousFrame = -1;
    private int retries, exitAttempts, approaches, finishFrames, goldFrames, lobbyFrames;
    private boolean counted, rewardSeen, inRace, startedHere;
    long deadline = -1;
    float fps;

    RocketEngine(boolean repeat, int sensitivity, RocketStats stats) {
        this.repeat = repeat;
        this.sensitivity = sensitivity;
        this.stats = stats;
        pilot = new RocketPilot(sensitivity);
    }

    void begin(long now) {
        if (state == Phase.IDLE) {
            watch.reset(now);
            state = Phase.FIND_RACE_MENU;
            waitingSince = now;
        }
    }

    void stop() {
        state = Phase.STOPPED;
        deadline = -1;
        last = null;
        pilot = new RocketPilot(sensitivity);
    }

    private void reset(long now) {
        watch.reset(now);
        confirmations = newRaceFrames = 0;
        unconfirmedFull = -1;
        inRace = counted = rewardSeen = startedHere = false;
        lastYes =
                achieved =
                        deadline =
                                firstGold =
                                        lastSeen = lastEnd = lastStart = lastLobby = flightAt = -1;
        finishFrames = goldFrames = lobbyFrames = retries = exitAttempts = approaches = 0;
        waitingSince = now;
        cycleAt = now;
        pilot = new RocketPilot(sensitivity);
    }

    private static Action waitFor(long ms) {
        return new Action(Kind.WAIT, 0, 0, ms, null);
    }

    private static Action tap(float x, float y) {
        return new Action(Kind.TAP, x, y, 90, null);
    }

    private void retried() {
        stats.recoveries++;
        watch.pending = true;
    }

    private void recover(long now) {
        if (state != Phase.RECOVERY || now - waitingSince > 8000) {
            waitingSince = now;
        }
        state = Phase.RECOVERY;
    }

    private void completion(long now) {
        if (inRace && !counted) {
            watch.progress(RaceWatch.Stage.RESULT, now);
            stats.complete(achieved >= 0, startedHere && achieved >= 0 ? achieved - flightAt : -1);
            counted = true;
            deadline = -1;
            pilot = new RocketPilot(sensitivity);
            waitingSince = now;
        }
        state = Phase.CLAIM_REWARDS;
    }

    private void returned(long now) {
        watch.progress(RaceWatch.Stage.RETURN, now);
        if (counted && startedHere) stats.cycle(now - cycleAt);
        reset(now);
        state = Phase.RESTART;
    }

    boolean hasExitFrameAt(long time) {
        return last != null
                && last.maximum()
                && last.health != 0
                && time >= observed
                && time - observed <= FRESH_MS;
    }

    /** Called both by the exact deadline alarm and when a new frame arrives late. */
    Action due(long now) {
        if (now < watch.resumeAt
                || deadline < 0
                || now < deadline
                || last == null
                || now - observed > FRESH_MS
                || counted
                || state == Phase.STOPPED
                || last.health == 0) return null;
        if (last.yesX > 0) {
            if (lastEnd < 0 || confirmations >= 2 || lastYes >= 0 && now - lastYes < 1800)
                return null;
            if (lastYes >= 0) retried();
            confirmations++;
            watch.progress(RaceWatch.Stage.YES, now);
            lastYes = now;
            state = Phase.END_RACE;
            return tap(last.yesX, last.yesY);
        }
        if (!last.maximum() || exitAttempts >= 3) return null;
        if (lastEnd >= 0 && now - lastEnd < (exitAttempts < 3 ? 1400 : 6500)) return null;
        if (exitAttempts > 0) retried();
        watch.progress(RaceWatch.Stage.END, now);
        lastEnd = now;
        exitAttempts++;
        state = Phase.END_RACE;
        return tap(last.endX, last.endY);
    }

    private Action start(View f, long now) {
        if (lastStart >= 0 && now - lastStart < 1600) return waitFor(120);
        if (retries >= 3) {
            recover(now);
            return waitFor(420);
        }
        if (retries++ > 0) retried();
        if (!startedHere) {
            startedHere = true;
            cycleAt = now;
        }
        watch.progress(RaceWatch.Stage.START, now);
        lastStart = waitingSince = now;
        state = Phase.START_RACE;
        return tap(f.startX, f.startY);
    }

    private Action approach(long now) {
        if (lobbyFrames < 2 || lastLobby >= 0 && now - lastLobby < 2100) return waitFor(130);
        if (approaches >= 2) {
            recover(now);
            return waitFor(450);
        }
        if (approaches++ > 0) retried();
        lastLobby = now;
        state = Phase.FIND_RACE_MENU;
        return new Action(Kind.MOVE, 0, 1, 310, null);
    }

    void invalidateFrame() {
        last = null;
        goldFrames = finishFrames = lobbyFrames = reconnectFrames = newRaceFrames = 0;
        firstGold = -1;
    }

    private Action halt(String reason) {
        stop();
        return new Action(Kind.STOP, 0, 0, 0, reason);
    }

    private Action timeout(long now, long delay) {
        invalidateFrame();
        if (delay < 0) return halt(watch.reason + " • Check Roblox");
        stats.recoveries++;
        // Permit one more verified button or short pull on a fresh pair of
        // lobby frames. Retain the completed result and the original ×12 time.
        approaches = Math.min(1, approaches);
        retries = Math.min(2, retries);
        exitAttempts = Math.min(2, exitAttempts);
        confirmations = Math.min(1, confirmations);
        pilot = new RocketPilot(sensitivity);
        state = Phase.RECOVERY;
        waitingSince = now;
        return waitFor(delay);
    }

    private Action reconnect(View v, long now) {
        state = Phase.RECOVERY;
        if (Math.abs(v.reconnectX - reconnectX) > .024f
                || Math.abs(v.reconnectY - reconnectY) > .04f) reconnectFrames = 0;
        reconnectX = v.reconnectX;
        reconnectY = v.reconnectY;
        if (++reconnectFrames < 2 || now < reconnectAt) return waitFor(360);
        if (reconnectAttempts >= 3) return halt("Roblox disconnected • Rejoin manually");
        if (!repeat && counted) return finish(now);
        if (reconnectAttempts == 0) {
            if (inRace && !counted) stats.interruptions++;
            // Rejoining a server must never carry an exit or Yes authorization.
            reset(now);
        }
        watch.network(now);
        stats.recoveries++;
        reconnectAt = now + (6000L << reconnectAttempts++);
        reconnectTap = true;
        return tap(v.reconnectX, v.reconnectY);
    }

    Action step(View f, long captured, long now) {
        reconnectTap = false;
        if (state == Phase.STOPPED || state == Phase.IDLE) return waitFor(0);
        if (now < watch.resumeAt) return waitFor(watch.resumeAt - now);
        long timeout = watch.poll(now);
        if (timeout != 0) return timeout(now, timeout);
        if (captured <= lastInput || captured > now || now - captured > FRESH_MS) {
            invalidateFrame();
            return waitFor(10);
        }
        lastInput = captured;
        observed = captured;
        last = f;
        if (previousFrame >= 0) {
            float rate = 1000f / (captured - previousFrame);
            fps = fps == 0 ? rate : fps * .76f + rate * .24f;
        }
        previousFrame = captured;
        if (f.reconnectX > 0) return reconnect(f, now);
        reconnectFrames = 0;
        if (reconnectAttempts > 0 && (f.menu || f.flight() || f.lobby)) {
            reconnectAttempts = 0;
            reconnectAt = -1;
            if (watch.pending) watch.successes++;
            watch.reset(now);
        }
        // A missing menu between two races must not strand the next flight
        // behind the old result latch. Only reuse this path AFTER observing
        // a result. An occluded gauge can read zero during a live ×12 flight.
        boolean freshRace =
                f.flight()
                        && !f.loading
                        && (f.countdown
                                || counted
                                        && !f.maximum()
                                        && (rewardSeen || f.fill < .07f && f.player != null));
        if (freshRace && newRaceFrames == 0) firstNewRace = captured;
        newRaceFrames = freshRace ? newRaceFrames + 1 : 0;
        boolean confirmedNext = newRaceFrames >= 2 && captured - firstNewRace >= 200;
        if (counted && confirmedNext) {
            if (!repeat) return finish(now);
            returned(now);
        }
        lobbyFrames = f.lobby ? lobbyFrames + 1 : 0;
        finishFrames = f.finished ? finishFrames + 1 : 0;
        if (!f.maximum() || lastSeen < 0 || captured - lastSeen > 850) {
            firstGold = -1;
            goldFrames = 0;
        }

        if (f.finished || f.rewards) {
            if (f.rewards || finishFrames >= 2) {
                watch.progress(RaceWatch.Stage.RESULT, now);
                completion(now);
            }
            if (f.rewards && counted && !rewardSeen) {
                stats.rewards++;
                rewardSeen = true;
            }
            return waitFor(125);
        }
        if (!inRace && watch.stage == RaceWatch.Stage.RESULT && (f.menu || f.flight()))
            watch.reset(now);
        if (f.menu) {
            if (inRace) {
                completion(now);
                if (!repeat) return finish(now);
                returned(now);
            }
            return start(f, now);
        }
        if (f.lobby) {
            if (inRace && !counted && lobbyFrames >= 2) completion(now);
            if (inRace && !counted) return waitFor(140);
            if (counted && !repeat)
                return rewardSeen || now - waitingSince > 8000 ? finish(now) : waitFor(150);
            if (counted && !rewardSeen && now - waitingSince < 6000) return waitFor(150);
            if (counted) {
                watch.progress(RaceWatch.Stage.RETURN, now);
                state = Phase.RESTART;
            }
            return approach(now);
        }
        if (counted) {
            if (!repeat && (rewardSeen || now - waitingSince > 10000)) return finish(now);
            if (rewardSeen) state = Phase.RESTART;
            if (now - waitingSince > 15000) recover(now);
            return waitFor(140);
        }
        if (f.yesX > 0) {
            Action yes = due(now);
            return yes != null ? yes : waitFor(100);
        }
        if (!f.flight() || f.loading) {
            if (f.loading) watch.progress(RaceWatch.Stage.LOADING, now);
            if (f.loading || state == Phase.START_RACE) state = Phase.LOADING;
            if ((inRace && now - lastSeen > 2800) || (!inRace && now - waitingSince > 18000))
                recover(now);
            return waitFor(state == Phase.RECOVERY ? 280 : 110);
        }
        long gap = lastSeen < 0 ? 0 : captured - lastSeen;
        lastSeen = captured;
        if (f.countdown) {
            // A new countdown after a lost return sequence invalidates the old exit alarm.
            if (inRace && (gap > 1500 || (achieved >= 0 && confirmedNext))) {
                completion(now);
                if (!repeat) return finish(now);
                returned(now);
            }
            if (!inRace) {
                pilot.calibrate(f);
                watch.progress(RaceWatch.Stage.COUNTDOWN, now);
                state = Phase.COUNTDOWN;
            }
            return waitFor(60);
        }
        if (!inRace) {
            // Guard against a missing countdown glyph at the first HUD frame.
            if (f.fill == 0 && f.rings.isEmpty() && f.player == null) {
                watch.progress(RaceWatch.Stage.COUNTDOWN, now);
                state = Phase.COUNTDOWN;
                return waitFor(40);
            }
            inRace = true;
            flightAt = captured;
            approaches = 0;
            lastLobby = -1;
            if (f.fill < .04) pilot.calibrate(f);
        }
        watch.flight(f.fill, now);
        if (achieved < 0) {
            // A nearly full gauge without a verified star is a reason to
            // recalibrate the viewport, never a substitute for the star.
            if (f.fill > .93f && !f.maximum() && watch.attempts == 0) {
                if (unconfirmedFull < 0) unconfirmedFull = now;
                if (now - unconfirmedFull > 6500) watch.expiry = Math.min(watch.expiry, now);
            } else unconfirmedFull = -1;
            state = Phase.FLYING;
            if (f.maximum()) {
                if (firstGold < 0) firstGold = captured;
                if (++goldFrames >= 2 && captured - firstGold >= 200) {
                    watch.progress(RaceWatch.Stage.MAXIMUM, now);
                    achieved = now;
                    deadline = achieved + delayMs;
                    state = Phase.MAX_MULTIPLIER_REACHED;
                }
            }
        } else if (now < deadline) state = Phase.EXIT_WAIT;
        if (deadline >= 0 && now >= deadline) {
            Action exit = due(now);
            if (exit != null) return exit;
            if (!f.maximum() || exitAttempts >= 3) recover(now);
            return waitFor(30);
        }
        long budget = deadline < 0 ? 290 : deadline - now - 95;
        return pilot.steer(f, captured, now - captured, achieved >= 0, budget);
    }

    private Action finish(long now) {
        returned(now);
        stop();
        return new Action(Kind.STOP, 0, 0, 0, "Race complete");
    }
}
