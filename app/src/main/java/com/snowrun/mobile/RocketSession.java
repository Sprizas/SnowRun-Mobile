package com.snowrun.mobile;

import static com.snowrun.mobile.RocketVision.*;
import static com.snowrun.mobile.RunEngine.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import java.util.ArrayDeque;
import java.util.Locale;

/** Android session, counters and optional volatile debug view. Owned by the main looper. */
final class RocketSession {
    static final String SELECTED = "rocket_selected",
            REPEAT = "rocket_repeat",
            STEERING = "rocket_steering",
            DETECTION = "rocket_detection",
            DEBUG = "rocket_debug",
            DELAY = "rocket_leave_tenths";
    private static final String STORAGE = "rocket_race_history";
    static Bitmap preview;
    private static final ArrayDeque<String> trace = new ArrayDeque<>();
    private final RocketStats stats;
    private final SharedPreferences storage;
    final RocketEngine engine;
    final boolean debug;
    private long started,
            checkpoint,
            lastPreview = -1,
            lastHeartbeat = -1,
            lastSignal = -1,
            lastFailure = -1;
    private long savedAttempts, savedCompleted;
    private int rescans, successes;
    private String screen = "none";
    final RocketHealth health = new RocketHealth();
    private RocketEngine.Phase reported;
    private int displayed;
    private String detail = "";

    RocketSession(Context context, SharedPreferences prefs, long now, boolean resumed) {
        storage = storage(context);
        stats = read(context);
        debug = prefs.getBoolean(DEBUG, false);
        clearDebug();
        engine =
                new RocketEngine(
                        prefs.getBoolean(REPEAT, true), prefs.getInt(STEERING, 100), stats);
        engine.setLeaveDelay(prefs.getInt(DELAY, RocketEngine.DEFAULT_TENTHS));
        checkpoint = started = now;
        engine.begin(now);
        savedCompleted = stats.completed;
        savedAttempts = stats.recoveries;
        SharedPreferences.Editor marker = storage.edit();
        if (!resumed) {
            marker.putLong("base_runs", stats.completed)
                    .putLong("base_time", stats.elapsed)
                    .putLong("base_success", stats.success)
                    .putLong("base_auto", stats.automatic)
                    .putLong("session_start", System.currentTimeMillis());
        } else stats.automatic++;
        int boot = -1;
        try {
            boot =
                    android.provider.Settings.Global.getInt(
                            context.getContentResolver(),
                            android.provider.Settings.Global.BOOT_COUNT,
                            -1);
        } catch (RuntimeException denied) {
            RocketLog.failure("Cannot read boot count", denied);
        }
        marker.putInt("boot", boot)
                .putBoolean("open", true)
                .putInt("pid", android.os.Process.myPid())
                .putLong("checkpoint", System.currentTimeMillis())
                .putString("activity", summary())
                .commit();
        RocketLog.active(true);
        RocketLog.context(summary());
        RocketLog.event(
                (resumed ? "RESUME • Accessibility rebound" : "START")
                        + " • V0.26 Android API "
                        + android.os.Build.VERSION.SDK_INT
                        + " delayMs="
                        + RocketEngine.delay(prefs.getInt(DELAY, RocketEngine.DEFAULT_TENTHS))
                        + " repeat="
                        + prefs.getBoolean(REPEAT, true)
                        + " visibility="
                        + prefs.getString(ControlState.MODE, "EXPANDED"));
        lastHeartbeat = lastSignal = now;
    }

    static void clearDebug() {
        trace.clear();
        preview = null;
    }

    static String log() {
        return String.join("\n", trace);
    }

    static SharedPreferences storage(Context c) {
        return c.getSharedPreferences(STORAGE, Context.MODE_PRIVATE);
    }

    private String summary() {
        return "state="
                + engine.state
                + " stage="
                + engine.watch.stage
                + " screen="
                + screen
                + " completed="
                + stats.completed
                + " x12="
                + stats.success;
    }

    private static String time(long stamp) {
        return stamp <= 0
                ? "Unknown"
                : java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(stamp));
    }

    static String sessionSummary(Context context) {
        SharedPreferences p = storage(context);
        RocketStats s = read(context);
        long runs = s.completed - p.getLong("base_runs", s.completed);
        long successes = s.success - p.getLong("base_success", s.success);
        long duration = s.elapsed - p.getLong("base_time", s.elapsed);
        return (p.getBoolean("open", false) ? "Current session" : "Last session")
                + " • "
                + time(p.getLong("session_start", 0))
                + String.format(
                        Locale.getDefault(),
                        "\n"
                            + "Runtime %d:%02d:%02d  •  %d completed  •  %.1f runs/hour\n"
                            + "%d failed  •  %d automatic recoveries",
                        duration / 3600000,
                        duration / 60000 % 60,
                        duration / 1000 % 60,
                        runs,
                        duration <= 0 ? 0 : 3600000d * runs / duration,
                        runs - successes,
                        s.automatic - p.getLong("base_auto", s.automatic))
                + "\nLast successful run  "
                + time(s.lastSuccessful)
                + "\nLast error  "
                + p.getString("last_error", "None recorded")
                + "\nLast stop  "
                + p.getString("last_stop", "Unknown")
                + "\nLast activity  "
                + time(p.getLong("checkpoint", 0))
                + "  "
                + p.getString("activity", "");
    }

    static RocketStats read(Context context) {
        SharedPreferences p = context.getSharedPreferences(STORAGE, Context.MODE_PRIVATE);
        RocketStats s = new RocketStats();
        s.completed = p.getLong("completed", 0);
        s.success = p.getLong("success", 0);
        s.rewards = p.getLong("rewards", 0);
        s.recoveries = p.getLong("recoveries", 0);
        s.elapsed = p.getLong("active", 0);
        s.reachCount = p.getLong("reaches", 0);
        s.reachTime = p.getLong("reach_ms", 0);
        s.cycleCount = p.getLong("cycles", 0);
        s.cycleTime = p.getLong("cycle_ms", 0);
        s.interruptions = p.getLong("interruptions", 0);
        s.automatic = p.getLong("auto", 0);
        s.lastSuccessful = p.getLong("last_good", 0);
        return s;
    }

    private void save(long now) {
        stats.elapsed += Math.max(0, now - checkpoint);
        checkpoint = now;
        storage.edit()
                .putLong("auto", stats.automatic)
                .putLong("interruptions", stats.interruptions)
                .putLong("last_good", stats.lastSuccessful)
                .putString("activity", summary())
                .putLong("checkpoint", System.currentTimeMillis())
                .putLong("completed", stats.completed)
                .putLong("success", stats.success)
                .putLong("rewards", stats.rewards)
                .putLong("recoveries", stats.recoveries)
                .putLong("active", stats.elapsed)
                .putLong("reaches", stats.reachCount)
                .putLong("reach_ms", stats.reachTime)
                .putLong("cycles", stats.cycleCount)
                .putLong("cycle_ms", stats.cycleTime)
                .apply();
    }

    void stop(long now, String why) {
        String last = summary();
        engine.stop();
        if (debug) record(now, "STOPPED " + why);
        save(now);
        storage.edit()
                .putBoolean("open", false)
                .putString("last_stop", why)
                .putString("activity", last)
                .commit();
        RocketLog.context(last);
        RocketLog.event("STOP " + why + " sessionMs=" + (now - started));
        RocketLog.active(false);
    }

    void error(String reason) {
        storage.edit().putString("last_error", reason).apply();
        RocketLog.event(reason);
    }

    void attempt(String reason, long delay) {
        stats.recoveries++;
        savedAttempts = stats.recoveries;
        error(reason + (delay < 0 ? " • recovery exhausted" : " • retry in " + delay + " ms"));
    }

    void recovered(String reason) {
        stats.automatic++;
        RocketLog.event("Recovered • " + reason);
    }

    void heartbeat(long now) {
        if (now - lastHeartbeat < 15000) return;
        lastHeartbeat = now;
        save(now);
        Runtime runtime = Runtime.getRuntime();
        RocketLog.event(
                "Heartbeat • heapKiB="
                        + (runtime.totalMemory() - runtime.freeMemory()) / 1024
                        + " nativeKiB="
                        + android.os.Debug.getNativeHeapAllocatedSize() / 1024
                        + " lastSignalMs="
                        + (now - lastSignal));
    }

    private void observe(
            View v, Action a, long captured, long now, long prior, long previousSuccess) {
        boolean stale = captured > now || now - captured > 520;
        screen =
                stale
                        ? "stale"
                        : v.reconnectX > 0
                                ? "disconnect"
                                : v.menu
                                        ? "menu"
                                        : v.yesX > 0
                                                ? "confirmation"
                                                : v.finished
                                                        ? "finish"
                                                        : v.rewards
                                                                ? "rewards"
                                                                : v.lobby
                                                                        ? "lobby"
                                                                        : v.loading
                                                                                ? "loading"
                                                                                : v.countdown
                                                                                        ? "countdown"
                                                                                        : v.flight()
                                                                                                ? "flight"
                                                                                                : "unknown";
        if (!screen.equals("unknown") && !stale) lastSignal = now;
        RocketLog.context(summary());
        if (reported != engine.state)
            RocketLog.event("Transition " + reported + " -> " + engine.state);
        if (now - lastSignal >= 4500 && now - lastFailure >= 15000) {
            lastFailure = now;
            error(
                    "Detection gap "
                            + (now - lastSignal)
                            + " ms • frameAge="
                            + (now - captured)
                            + " button="
                            + v.buttonScore
                            + " bar="
                            + v.confidence);
        }
        if (prior < 0 && engine.deadline >= 0)
            RocketLog.event(
                    "Confirmed ×12 • delayMs="
                            + (engine.deadline - now)
                            + " confidence="
                            + v.confidence
                            + " fill="
                            + v.fill);
        if (a.kind == Kind.TAP)
            RocketLog.event(
                    "Tap requested • "
                            + (engine.reconnectTap
                                    ? "Reconnect"
                                    : v.menu ? "Start" : v.yesX > 0 ? "Yes" : "End"));
        if (engine.watch.rescans != rescans) {
            rescans = engine.watch.rescans;
            error(
                    "Timeout • "
                            + engine.watch.reason
                            + " attempt="
                            + engine.watch.attempts
                            + " backoffMs="
                            + a.ms);
        }
        if (engine.watch.successes != successes) {
            successes = engine.watch.successes;
            recovered("visual progress at " + engine.watch.stage);
        }
        if (stats.recoveries != savedAttempts) {
            savedAttempts = stats.recoveries;
            RocketLog.event("Recovery attempt total=" + stats.recoveries + " action=" + a.kind);
        }
        if (stats.success > previousSuccess) stats.lastSuccessful = System.currentTimeMillis();
        if (stats.completed != savedCompleted) {
            savedCompleted = stats.completed;
            RocketLog.event(
                    "Completed race • "
                            + (stats.success > previousSuccess ? "×12" : "early ending"));
            if (stats.success == previousSuccess) error("Race ended before confirmed ×12");
            save(now);
        }
    }

    private void record(long now, String value) {
        if (trace.size() >= 60) trace.removeFirst();
        trace.addLast(String.format(Locale.US, "%.2fs  %s", (now - started) / 1000f, value));
    }

    Action step(View v, Bitmap frame, long captured, long now) {
        long before = engine.deadline, previousSuccess = stats.success;
        Action a = engine.step(v, captured, now);
        observe(v, a, captured, now, before, previousSuccess);
        if (reported != engine.state || now - checkpoint >= 15000) save(now);
        if (debug) {
            RocketPilot p = engine.pilot;
            String target =
                    p.target == null
                            ? "—"
                            : String.format(Locale.US, "%.0f,%.0f", p.target.x, p.target.y);
            detail =
                    String.format(
                            Locale.US,
                            "×%s  bar %.0f%% conf  HP %s\n"
                                    + "ring %s   hazards %d\n"
                                    + "stick %+.2f,%+.2f  %.1f fps\n"
                                    + "×12 cycles  %d",
                            v.multiplier > 0 ? String.valueOf(v.multiplier) : "—",
                            100 * v.confidence,
                            v.health >= 0 ? String.valueOf(v.health) : "—",
                            target,
                            v.dangers.size(),
                            a.kind == Kind.MOVE ? a.x : 0,
                            a.kind == Kind.MOVE ? a.y : 0,
                            engine.fps,
                            stats.success);
            if (reported != engine.state || displayed != v.multiplier || a.kind == Kind.TAP) {
                record(
                        now,
                        engine.state
                                + "  ×"
                                + v.multiplier
                                + "  "
                                + a.kind
                                + (a.kind == Kind.TAP
                                        ? (v.yesX > 0 ? " Yes" : v.menu ? " Start" : " End")
                                        : ""));
            }
            if (v.flight() && !v.countdown && (lastPreview < 0 || now - lastPreview > 1000)) {
                lastPreview = now;
                annotate(frame, v, p);
            }
        }
        reported = engine.state;
        displayed = v.multiplier;
        return a;
    }

    void alarm(long now) {
        RocketLog.event("End Race deadline tap requested");
        if (debug) record(now, "END_RACE  deadline tap");
    }

    String debugLabel(long now) {
        long left = engine.deadline - now;
        return detail
                + (left > 0 ? String.format(Locale.US, "\nExit in %.1f s", left / 1000f) : "");
    }

    private void annotate(Bitmap frame, View f, RocketPilot p) {
        Bitmap b = preview;
        if (b == null || b.isRecycled())
            b = Bitmap.createBitmap(frame.getWidth(), frame.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawBitmap(frame, 0, 0, null);
        Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        ink.setStrokeWidth(2);
        ink.setStyle(Paint.Style.STROKE);
        ink.setColor(Color.GREEN);
        for (Mark ring : f.rings) c.drawCircle(ring.x, ring.y, ring.r, ink);
        ink.setColor(Color.RED);
        for (Mark hazard : f.dangers) c.drawCircle(hazard.x, hazard.y, hazard.r + 1, ink);
        ink.setColor(Color.YELLOW);
        if (p.target != null) c.drawCircle(p.target.x, p.target.y, p.target.r + 3, ink);
        if (f.player != null) {
            c.drawCircle(f.player.x, f.player.y, 13, ink);
            c.drawLine(f.player.x, f.player.y, f.player.x + 60 * p.dx, f.player.y + 60 * p.dy, ink);
        }
        ink.setColor(Color.CYAN);
        c.drawRect(f.barX - 10, f.barTop, f.barX + 10, f.barTop + f.barHeight, ink);
        preview = b;
    }
}
