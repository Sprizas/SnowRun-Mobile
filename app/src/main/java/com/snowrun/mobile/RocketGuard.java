package com.snowrun.mobile;

import android.app.Service;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.provider.Settings;

/**
 * Keeps the user's STOP action available across a short system rebind. Never starts, enables or
 * simulates an Accessibility service. No gesture or capture loop here.
 */
public final class RocketGuard extends Service {
    private static RocketGuard instance;
    private static final RebindWindow handoff = new RebindWindow();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Runnable check;

    static boolean waiting() {
        return handoff.waiting();
    }

    static boolean authorized(Context c) {
        SharedPreferences p = c.getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        if (!p.getBoolean(MainActivity.CONSENT, false)
                || !p.getBoolean(RocketSession.SELECTED, false)
                || !p.getBoolean(MacroService.OVERLAY_ENABLED, true)
                || !p.getBoolean(RocketSession.REPEAT, true)) return false;
        return listed(c);
    }

    static boolean listed(Context c) {
        try {
            String list =
                    Settings.Secure.getString(
                            c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            ComponentName name = new ComponentName(c, MacroService.class);
            if (list != null)
                for (String id : list.split(":"))
                    if (name.equals(ComponentName.unflattenFromString(id))) return true;
        } catch (RuntimeException e) {
            RocketLog.failure("Cannot verify Accessibility setting", e);
        }
        return false;
    }

    // Independent of the per-frame callbacks. Android still owns the
    // Accessibility binding. This can only restore our own monitor.
    private final Runnable monitor =
            new Runnable() {
                public void run() {
                    if (instance != RocketGuard.this) return;
                    try {
                        if (!waiting()) RocketNotice.checkBinding(RocketGuard.this);
                    } catch (RuntimeException failure) {
                        RocketLog.failure("Connection monitor exception", failure);
                    } finally {
                        if (instance == RocketGuard.this) main.postDelayed(this, 5000);
                    }
                }
            };

    static void start(Context c) {
        RocketNotice.clearAttention(c);
        if (instance != null) return;
        try {
            c.startForegroundService(new Intent(c, RocketGuard.class));
        } catch (RuntimeException denied) {
            RocketLog.failure("Android denied foreground service launch", denied);
            RocketNotice.attention(
                    c, "Foreground protection unavailable. Check Android background restrictions.");
        }
    }

    static boolean hold(Context c) {
        Context app = c.getApplicationContext();
        if (!handoff.open(SystemClock.elapsedRealtime(), authorized(app))) return false;
        RocketLog.event(
                "Accessibility disconnected • waiting up to 60 seconds for an Android rebind");
        RocketNotice.publish(c, true, false);
        check =
                () -> {
                    if (!waiting()) return;
                    if (handoff.expired(SystemClock.elapsedRealtime()) || !authorized(app)) {
                        abandon(
                                app,
                                "Accessibility disconnected. Check the service in Android Settings,"
                                    + " then press START.");
                    } else main.postDelayed(check, 1500);
                };
        main.postDelayed(check, 1500);
        return true;
    }

    static boolean resume(Context c, boolean game) {
        if (!waiting()) return false;
        long now = SystemClock.elapsedRealtime();
        if (handoff.expired(now) || !authorized(c)) {
            abandon(c, "Accessibility reconnect expired. Check settings and press START.");
            return false;
        }
        if (!handoff.ready(now, true, game)) return false;
        clearWait();
        return true;
    }

    private static void clearWait() {
        handoff.cancel();
        if (check != null) main.removeCallbacks(check);
        check = null;
    }

    static void abandon(Context c, String why) {
        RocketLog.cancelRestore();
        if (!waiting()) return;
        finish();
        RocketSession.storage(c).edit().putString("last_stop", why).apply();
        RocketLog.event("Rebind cancelled • " + why);
        RocketNotice.cancel(c);
        if (!"Stopped".equals(why)) RocketNotice.attention(c, why);
    }

    static void finish() {
        clearWait();
        if (instance != null) {
            RocketGuard old = instance;
            instance = null;
            main.removeCallbacks(old.monitor);
            old.stopForeground(STOP_FOREGROUND_DETACH);
            old.stopSelf();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        RocketLog.init(this);
        if (intent == null
                && !RocketNotice.running()
                && !waiting()
                && authorized(this)
                && RocketLog.claimLowMemoryRestart(this)) hold(this);
        if (!RocketNotice.running() && !waiting()) {
            stopSelfResult(id);
            return START_NOT_STICKY;
        }
        try {
            android.app.Notification notification =
                    RocketNotice.build(
                            this,
                            true,
                            ControlState.Mode.HIDDEN
                                    .name()
                                    .equals(
                                            getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE)
                                                    .getString(ControlState.MODE, "")));
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(
                        RocketNotice.ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(RocketNotice.ID, notification);
            instance = this;
            main.removeCallbacks(monitor);
            main.postDelayed(monitor, 5000);
            RocketLog.event("Foreground service active");
        } catch (RuntimeException failure) {
            RocketLog.failure("Foreground promotion failed", failure);
            stopSelfResult(id);
            RocketNotice.attention(
                    this,
                    "Foreground protection unavailable. Check Android background restrictions.");
        }
        // A restart never sends input. Only a verified, rebound Accessibility service can resume.
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(monitor);
        if (instance == this) {
            instance = null;
            RocketLog.event("Foreground service destroyed by Android");
            if (RocketNotice.running() || waiting())
                RocketNotice.attention(
                        this, "Foreground protection lost. Check battery restrictions.");
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
