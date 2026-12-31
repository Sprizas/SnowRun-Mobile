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
    private long started, checkpoint, lastPreview = -1;
    private RocketEngine.Phase reported;
    private int displayed;
    private String detail = "";

    RocketSession(Context context, SharedPreferences prefs, long now) {
        storage = context.getSharedPreferences(STORAGE, Context.MODE_PRIVATE);
        stats = read(context);
        debug = prefs.getBoolean(DEBUG, false);
        clearDebug();
        engine =
                new RocketEngine(
                        prefs.getBoolean(REPEAT, true), prefs.getInt(STEERING, 100), stats);
        engine.setLeaveDelay(prefs.getInt(DELAY, RocketEngine.DEFAULT_TENTHS));
        checkpoint = started = now;
        engine.begin(now);
    }

    static void clearDebug() {
        trace.clear();
        preview = null;
    }

    static String log() {
        return String.join("\n", trace);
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
        return s;
    }

    private void save(long now) {
        stats.elapsed += Math.max(0, now - checkpoint);
        checkpoint = now;
        storage.edit()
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

    void stop(long now) {
        engine.stop();
        if (debug) record(now, "STOPPED");
        save(now);
    }

    private void record(long now, String value) {
        if (trace.size() >= 60) trace.removeFirst();
        trace.addLast(String.format(Locale.US, "%.2fs  %s", (now - started) / 1000f, value));
    }

    Action step(View v, Bitmap frame, long captured, long now) {
        Action a = engine.step(v, captured, now);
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
        if (debug) record(now, "END_RACE  deadline tap");
    }

    String debugLabel(long now) {
        long left = engine.deadline - now;
        return detail
                + (left > 0 ? String.format(Locale.US, "\nExit in %.1f s", left / 1000f) : "");
    }

    private void annotate(Bitmap frame, View f, RocketPilot p) {
        Bitmap b = frame.copy(Bitmap.Config.ARGB_8888, true);
        Canvas c = new Canvas(b);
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
