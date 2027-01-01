package com.snowrun.mobile;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.*;
import android.util.Log;
import android.widget.Toast;

import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Process-wide bounded writer. Logging never owns a service, bitmap, or Activity. */
final class RocketLog {
    private static volatile RollingLog log;
    private static final ThreadPoolExecutor writer =
            new ThreadPoolExecutor(
                    1,
                    1,
                    30,
                    TimeUnit.SECONDS,
                    new ArrayBlockingQueue<>(128),
                    r -> new Thread(r, "flight-log"));
    private static final AtomicInteger dropped = new AtomicInteger();
    private static volatile String current = "Idle";
    private static volatile boolean running;

    // Only the system's sticky-service restart can consume this once.
    private static long interruptedAt;
    private static int previousPid;

    static boolean claimLowMemoryRestart(Context c) {
        long since = interruptedAt;
        interruptedAt = 0;
        if (since == 0 || running || previousPid <= 0) return false;
        SharedPreferences p = RocketSession.storage(c);
        try {
            long now = System.currentTimeMillis();
            int boot =
                    android.provider.Settings.Global.getInt(
                            c.getContentResolver(),
                            android.provider.Settings.Global.BOOT_COUNT,
                            -1);
            for (ApplicationExitInfo info :
                    c.getSystemService(ActivityManager.class)
                            .getHistoricalProcessExitReasons(c.getPackageName(), previousPid, 3)) {
                if (info.getPid() != previousPid || info.getTimestamp() < since) continue;
                if (!RebindWindow.recentSystemLoss(
                        now,
                        since,
                        p.getLong("restored_at", 0),
                        boot >= 0 && boot == p.getInt("boot", -2),
                        info.getReason() == ApplicationExitInfo.REASON_LOW_MEMORY)) return false;
                if (!p.edit().putLong("restored_at", now).commit()) return false;
                event("Android confirmed low-memory exit • awaiting a fresh binding");
                return true;
            }
        } catch (RuntimeException failure) {
            failure("Process recovery unavailable", failure);
        }
        return false;
    }

    static void cancelRestore() {
        interruptedAt = 0;
    }

    static synchronized void init(Context c) {
        if (log != null) return;
        Context app = c.getApplicationContext();
        log = new RollingLog(new File(app.getFilesDir(), "rocket-diagnostics"));
        writer.allowCoreThreadTimeOut(true);
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        if (previous != null)
            Thread.setDefaultUncaughtExceptionHandler(
                    (thread, error) -> {
                        try {
                            if (running)
                                write(
                                        System.currentTimeMillis(),
                                        "UNCAUGHT "
                                                + thread.getName()
                                                + " "
                                                + current
                                                + "\n"
                                                + stack(error));
                        } finally {
                            previous.uncaughtException(thread, error);
                        }
                    });
        SharedPreferences p = RocketSession.storage(app);
        if (p.getBoolean("open", false)) {
            long since = p.getLong("checkpoint", 0);
            String reason = "Unknown • previous process ended without reporting a stop";
            String detail = p.getString("activity", "No checkpoint");
            int pid = p.getInt("pid", 0);
            interruptedAt = since;
            previousPid = pid;
            p.edit()
                    .putBoolean("open", false)
                    .putString("last_stop", reason)
                    .putString("last_error", reason)
                    .commit();
            event(
                    "Unclosed session. "
                            + reason
                            + ". Last activity at "
                            + new java.util.Date(since)
                            + " "
                            + detail);
            writer.execute(
                    () -> {
                        try {
                            ActivityManager am = app.getSystemService(ActivityManager.class);
                            for (ApplicationExitInfo info :
                                    am.getHistoricalProcessExitReasons(
                                            app.getPackageName(), pid, 5)) {
                                if (info.getTimestamp() < since || info.getPid() != pid) continue;
                                String value =
                                        "Android exit reason="
                                                + exitReason(info.getReason())
                                                + " ("
                                                + info.getReason()
                                                + ") status="
                                                + info.getStatus()
                                                + " at "
                                                + new java.util.Date(info.getTimestamp())
                                                + " pssKiB="
                                                + info.getPss()
                                                + " rssKiB="
                                                + info.getRss();
                                write(System.currentTimeMillis(), value);
                                // Never overwrite the result of a newer run.
                                new Handler(Looper.getMainLooper())
                                        .post(
                                                () -> {
                                                    if (!running
                                                            && p.getLong("checkpoint", 0) == since
                                                            && info.getReason()
                                                                    != ApplicationExitInfo
                                                                            .REASON_UNKNOWN)
                                                        p.edit()
                                                                .putString("last_stop", value)
                                                                .apply();
                                                });
                                break;
                            }
                        } catch (RuntimeException failure) {
                            failure("Exit history unavailable", failure);
                        }
                    });
            RocketNotice.attention(
                    app,
                    "Previous Rocket Race session ended unexpectedly. Check Accessibility and"
                        + " export logs.");
        }
    }

    private static String exitReason(int r) {
        return switch (r) {
            case ApplicationExitInfo.REASON_CRASH -> "Java crash";
            case ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash";
            case ApplicationExitInfo.REASON_ANR -> "App unresponsive";
            case ApplicationExitInfo.REASON_LOW_MEMORY -> "Low memory";
            case ApplicationExitInfo.REASON_USER_REQUESTED -> "User requested";
            case ApplicationExitInfo.REASON_SIGNALED -> "Signal";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Resource limit";
            default -> "Other or unknown";
        };
    }

    static void active(boolean value) {
        running = value;
        cancelRestore();
    }

    static void context(String detail) {
        current = detail;
    }

    static void event(String message) {
        if (log == null) return;
        long at = System.currentTimeMillis();
        String line = running ? current + " • " + message : message;
        try {
            writer.execute(
                    () -> {
                        int lost = dropped.getAndSet(0);
                        write(at, (lost == 0 ? "" : "Dropped " + lost + " log entries. ") + line);
                    });
        } catch (RejectedExecutionException full) {
            dropped.incrementAndGet();
        }
    }

    private static void write(long at, String line) {
        try {
            log.append(at, line);
        } catch (IOException | RuntimeException error) {
            Log.w("RocketRace", "Diagnostic write failed", error);
        }
    }

    static void failure(String label, Throwable t) {
        event(label + "\n" + stack(t));
    }

    private static String stack(Throwable t) {
        StringWriter buffer = new StringWriter();
        t.printStackTrace(new PrintWriter(buffer));
        return buffer.toString();
    }

    static void export(Context context, Uri target) {
        Context app = context.getApplicationContext();
        event(
                "Export requested • "
                        + RocketSession.read(app).summary()
                        + "\n"
                        + RocketSession.sessionSummary(app));
        try {
            writer.execute(
                    () -> {
                        String status;
                        try {
                            byte[] data = log.snapshot();
                            try (OutputStream out =
                                    app.getContentResolver().openOutputStream(target, "wt")) {
                                if (out == null) throw new IOException("No output stream");
                                out.write(data);
                            }
                            status = "Rocket Race diagnostic logs saved";
                        } catch (IOException | RuntimeException error) {
                            status = "Could not save logs. Choose another location.";
                        }
                        String result = status;
                        new Handler(Looper.getMainLooper())
                                .post(() -> Toast.makeText(app, result, Toast.LENGTH_LONG).show());
                    });
        } catch (RejectedExecutionException full) {
            Toast.makeText(app, "Log busy. Try again shortly.", Toast.LENGTH_SHORT).show();
        }
    }
}
