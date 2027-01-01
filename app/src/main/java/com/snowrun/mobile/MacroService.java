package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.*;
import android.hardware.HardwareBuffer;
import android.os.*;
import android.view.*;
import android.view.accessibility.*;
import android.widget.Button;
import android.widget.Toast;

import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Snow Run Mobile V0.26. Only the main thread may change permissions, UI or gestures. */
public class MacroService extends AccessibilityService {
    private static final float JOY_X = .214f, JOY_Y = .72f;
    private final Handler h = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private Button overlay;
    private SharedPreferences prefs;
    private boolean uncertain, captureWindow, handingOff;
    private long nextWindowProbe, noticeCheck, panelCheck;
    private final RocketHealth.Retry panelFailures = new RocketHealth.Retry(5, 500, 8000);
    private final java.util.concurrent.atomic.AtomicBoolean processing =
            new java.util.concurrent.atomic.AtomicBoolean();
    private boolean monitoringError;

    private RocketSession rocket;
    private RocketPanel panel;
    private boolean noticePosted, noticeRunning, noticeHidden, shade, windowCaptureFailed;
    private long pendingStartUntil, lastGameAt = -1;
    private int gameWindow = -1;
    private String rocketLabel = "START • Rocket Race";
    private final Runnable exitAlarm = this::exitRocket;
    private long scheduledExit = -1;
    public static final String OVERLAY_ENABLED = "overlay_enabled";
    // Display connection status in the activity without retaining a Service or Activity.
    // Both components run on the main thread in the same process.
    static AccessSetup.Connection connection = AccessSetup.Connection.IDLE;
    private boolean connected = false;
    private boolean active = false, busy = false;
    private long gestureUntil = 0;
    private final Runnable overlayMonitor =
            new Runnable() {
                @Override
                public void run() {
                    if (!connected) return;
                    try {
                        refreshOverlay();
                        watchdog();
                        monitoringError = false;
                    } catch (RuntimeException e) {
                        if (!monitoringError) RocketLog.failure("Overlay monitor error", e);
                        if (monitoringError && rocketActive()) stop("Android window monitor error");
                        monitoringError = true;
                    } finally {
                        if (connected) h.postDelayed(this, 500);
                    }
                }
            };
    private final Runnable captureTask = this::capture;
    private final SharedPreferences.OnSharedPreferenceChangeListener consentListener =
            (p, key) -> {
                if (MainActivity.CONSENT.equals(key) && !hasConsent()) {
                    RocketGuard.abandon(this, "Consent revoked");
                    stop("Consent revoked");
                    RocketSession.clearDebug();
                    removeOverlay();
                    disableSelf();
                } else if (RocketSession.SELECTED.equals(key)) {
                    RocketGuard.abandon(this, "Macro changed");
                    stop("Macro changed");
                    rocketLabel = startLabel();
                    windowAccess();
                    refreshOverlay();
                } else if (RocketSession.DELAY.equals(key) && rocket != null) {
                    rocket.engine.setLeaveDelay(p.getInt(key, RocketEngine.DEFAULT_TENTHS));
                    RocketLog.event(
                            "Leave delay edited • ms=" + RocketEngine.delay(p.getInt(key, 50)));
                    armExit();
                    showRocket();
                } else if (ControlState.MODE.equals(key)) {
                    panelCheck = 0;
                    panelFailures.ok();
                    if (rocketSelected()) RocketLog.event("Controls " + mode());
                    // Visibility changes are presentation only. In particular a touch
                    // should never be interpreted as a change of foreground app.
                    updateNotice();
                    if (mode() == ControlState.Mode.HIDDEN && panel != null) panel.remove();
                    else if (active || panel != null && panel.bounds() != null) showRocket();
                } else if (OVERLAY_ENABLED.equals(key)) {
                    if (!overlayEnabled()) RocketGuard.abandon(this, "Master switch off");
                    panelCheck = 0;
                    panelFailures.ok();
                    refreshOverlay();
                } else if (MODE_KEY.equals(key) && !active && overlay != null)
                    overlay.setText(startLabel());
            };

    boolean rocketActive() {
        return active && rocket != null;
    }

    void noticeRemoved() {
        noticePosted = false;
        noticeCheck = 0;
    }

    private void watchdog() {
        long now = SystemClock.elapsedRealtime();
        if (noticePosted && rocketSelected() && now >= noticeCheck) {
            noticeCheck = now + 10000;
            if (!RocketNotice.present(this)) {
                noticeRemoved();
                RocketLog.event("Control notification missing • reposting");
                updateNotice();
            }
        }
        if (!rocketActive()) return;
        RocketHealth health = rocket.health;
        rocket.heartbeat(now);
        if (health.overdue(now, busy, callbacks.outstanding(), h.hasCallbacks(captureTask))) {
            if (busy) {
                // Never queue a second hardware buffer behind a stalled worker.
                if (!health.warned) {
                    health.warned = true;
                    rocket.error("Vision worker has not returned in 6 seconds");
                }
                if (now - health.analysisSince >= 20000) stop("Vision worker timed out");
            } else {
                long delay = health.loop.fail();
                rocket.attempt("Lost capture scheduling", delay);
                if (delay < 0) stop("Capture loop stalled");
                else schedule(delay);
            }
        }
    }

    private boolean transientLoss() {
        if (!rocketActive() || (!shade && !uncertain)) return false;
        long now = SystemClock.elapsedRealtime();
        RocketHealth health = rocket.health;
        if (!health.missing(now) && (!shade || now - health.missingSince >= 120000)) return false;
        if (!health.suspended) {
            health.suspended = true;
            rocket.engine.invalidateFrame();
            RocketLog.event(
                    shade
                            ? "Notification shade • withholding input"
                            : "Temporary Accessibility window loss • waiting");
        }
        return true;
    }

    private void foregroundRestored() {
        if (!rocketActive() || !rocket.health.suspended) return;
        RocketHealth health = rocket.health;
        health.suspended = false;
        health.missingSince = -1;
        RocketLog.event("Roblox foreground verified • fresh frame required");
        if (!busy && !callbacks.outstanding()) schedule(0);
    }

    private void gestureFailed(String reason) {
        if (!rocketActive()) {
            stop(reason);
            return;
        }
        panel.touchable();
        rocket.engine.invalidateFrame();
        long delay = rocket.health.gesture.fail();
        rocket.attempt(reason, delay);
        if (delay < 0) stop(reason);
        else schedule(delay);
    }

    private void problem(String reason, RuntimeException failure) {
        RocketLog.failure(reason, failure);
        if (!rocketActive()) {
            stop(reason);
            return;
        }
        h.removeCallbacks(alarm);
        callbacks.reset();
        busy = false;
        panel.touchable();
        rocket.engine.invalidateFrame();
        long delay = rocket.health.loop.fail();
        rocket.attempt(reason, delay);
        if (delay < 0) stop(reason);
        else schedule(Math.max(delay, gestureUntil - SystemClock.elapsedRealtime()));
    }

    private void panelFailure(String why) {
        long delay = panelFailures.fail();
        panelCheck = delay < 0 ? Long.MAX_VALUE : SystemClock.elapsedRealtime() + delay;
        if (rocketActive()) rocket.attempt(why, delay);
        else RocketLog.event(why);
        if (delay < 0) {
            RocketNotice.attention(
                    this,
                    "Floating controls unavailable. Use notification STOP and reconnect"
                        + " Accessibility.");
            if (!noticePosted && rocketActive()) stop("Floating controls unavailable");
        }
    }

    private boolean hasConsent() {
        return prefs != null && prefs.getBoolean(MainActivity.CONSENT, false);
    }

    private boolean overlayEnabled() {
        return prefs != null && prefs.getBoolean(OVERLAY_ENABLED, true);
    }

    private void removeOverlay() {
        removeSnowButton();
        if (panel != null) panel.remove();
    }

    private void removeSnowButton() {
        if (wm != null && overlay != null) {
            try {
                wm.removeViewImmediate(overlay);
            } catch (RuntimeException ignored) {
            }
        }
        overlay = null;
    }

    private void updateNotice() {
        if (RocketGuard.waiting()) return;
        if (!connected || !hasConsent() || !overlayEnabled() || !rocketSelected()) {
            pendingStartUntil = 0;
            if (noticePosted) RocketNotice.cancel(this);
            noticePosted = false;
            return;
        }
        boolean hidden = mode() == ControlState.Mode.HIDDEN;
        boolean on = active || pendingStartUntil > 0;
        if (noticePosted
                && noticeRunning == on
                && noticeHidden == hidden
                && RocketNotice.allowed(this)) return;
        noticePosted = RocketNotice.publish(this, on, hidden);
        noticeCheck = SystemClock.elapsedRealtime() + 10000;
        noticeRunning = on;
        noticeHidden = hidden;
        if (!noticePosted && hidden) setMode(ControlState.Mode.EXPANDED);
    }

    private ControlState.Mode mode() {
        return ControlState.Mode.read(prefs.getString(ControlState.MODE, ""), true);
    }

    private void setMode(ControlState.Mode choice) {
        if (choice == ControlState.Mode.HIDDEN && (!noticePosted || !RocketNotice.allowed(this))) {
            Toast.makeText(
                            this,
                            "Enable notifications in the Rocket Race tab before hiding controls.",
                            Toast.LENGTH_LONG)
                    .show();
            choice = ControlState.Mode.EXPANDED;
        }
        prefs.edit().putString(ControlState.MODE, choice.name()).apply();
    }

    private final ControlState.Actions notificationCommands =
            new ControlState.Actions() {
                public void startFromNotice() {
                    if (roblox()) begin();
                    else if (shade) {
                        // A notification action may arrive while System UI still owns focus.
                        pendingStartUntil = SystemClock.elapsedRealtime() + 10000;
                    } else {
                        Toast.makeText(
                                        MacroService.this,
                                        "Open Roblox in landscape before starting.",
                                        Toast.LENGTH_SHORT)
                                .show();
                    }
                }

                public void stopFromNotice() {
                    stop("Stopped");
                }

                public void visibility(ControlState.Mode choice) {
                    setMode(choice);
                }
            };

    void notificationAction(ControlState.Command command) {
        if (!connected || !hasConsent() || !rocketSelected() || !overlayEnabled()) return;
        if (command == ControlState.Command.DISMISS) noticePosted = false;
        ControlState.dispatch(
                command, active || pendingStartUntil > 0, mode(), notificationCommands);
        updateNotice();
    }

    private void refreshOverlay() {
        if (!connected) return;
        updateNotice();
        if (!hasConsent() || !overlayEnabled()) {
            if (active) stop("Master switch off");
            removeOverlay();
            return;
        }
        boolean game = roblox();
        if (RocketGuard.waiting()) {
            if (!game && !uncertain && !shade) {
                RocketGuard.abandon(
                        this, "Roblox is no longer in the foreground. Press START when ready.");
                noticeRemoved();
                removeOverlay();
                return;
            }
            if (RocketGuard.resume(this, game)) {
                noticeRemoved();
                begin(true);
            } else return;
        }
        if (game) foregroundRestored();
        if (pendingStartUntil > 0
                && (!shade || SystemClock.elapsedRealtime() >= pendingStartUntil)) {
            boolean launch = game && SystemClock.elapsedRealtime() < pendingStartUntil;
            pendingStartUntil = 0;
            if (launch && !active) begin();
            updateNotice();
        }
        if (!game && transientLoss()) return;
        if (!game && shade && rocketActive()) {
            stop("Notification shade open too long");
            return;
        }
        if (!game && !shade) {
            if (active)
                stop(
                        uncertain
                                ? "Accessibility window unavailable"
                                : "Paused • left Roblox or screen locked");
            removeOverlay();
            return;
        }
        if (rocketSelected()) {
            removeSnowButton();
            showRocket();
            return;
        }
        if (panel != null && panel.bounds() != null) panel.remove();
        if (overlay != null || wm == null) return;
        Button button = new Button(this);
        button.setText(startLabel());
        button.setTextSize(11);
        WindowManager.LayoutParams p =
                new WindowManager.LayoutParams(
                        -2,
                        -2,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                        PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.RIGHT;
        p.y = Math.round(getResources().getDisplayMetrics().heightPixels * .09f);
        button.setOnClickListener(
                v -> {
                    if (active) stop("Stopped");
                    else begin();
                });
        try {
            wm.addView(button, p);
            overlay = button;
        } catch (RuntimeException ignored) {
        }
    }

    private boolean rocketSelected() {
        return prefs != null && prefs.getBoolean(RocketSession.SELECTED, false);
    }

    private boolean permitted() {
        if (active && rocketSelected() != (rocket != null)) {
            stop("Macro changed");
            return false;
        }
        if (!hasConsent()) {
            stop("Consent required");
            disableSelf();
            return false;
        }
        if (!overlayEnabled() || !roblox()) {
            if (overlayEnabled() && transientLoss()) {
                if (!callbacks.outstanding()) {
                    busy = false;
                    schedule(110);
                }
                return false;
            }
            stop(
                    uncertain
                            ? "Accessibility window unavailable"
                            : shade
                                    ? "Notification shade open too long"
                                    : "Paused • left Roblox or screen locked");
            return false;
        }
        foregroundRestored();
        return true;
    }

    private final ExecutorService vision = Executors.newSingleThreadExecutor();
    private final CallbackWatch callbacks = new CallbackWatch();
    private final Runnable alarm = this::callbackExpired;
    private int generation, errors;
    private long nextCapture;
    private Template start, menu, running, lobby;
    private GameHud.Patterns patterns;
    private RunHistory history;

    // Both the launcher and the service can be the first component after an upgrade.
    static Mode selectedMode(SharedPreferences prefs) {
        String saved = prefs.getString(MODE_KEY, Mode.SMART.name());
        Mode selection = Mode.parse(saved);
        if (Mode.retired(saved)) {
            SharedPreferences.Editor change = prefs.edit();
            for (var entry : Mode.migrateTuning(saved, prefs.getAll()).entrySet()) {
                Object value = entry.getValue();
                if (value instanceof Integer number) change.putInt(entry.getKey(), number);
                else if (value instanceof Boolean flag) change.putBoolean(entry.getKey(), flag);
            }
            change.putString(MODE_KEY, selection.name()).apply();
        }
        return selection;
    }

    private String startLabel() {
        return "START 0.26 • " + (rocketSelected() ? "Rocket Race" : selectedMode(prefs).label);
    }

    private Frames frames;
    private RunEngine.State displayedState;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        RocketLog.init(this);
        if (rocketActive()) handingOff = RocketGuard.hold(this);
        RocketLog.event("Accessibility connected");
        connection = AccessSetup.Connection.IDLE;
        connected = false;
        h.removeCallbacks(overlayMonitor);
        stop("Reconnected");
        handingOff = false;
        panelFailures.ok();
        panelCheck = 0;
        absentBinding = 0;
        removeOverlay();
        if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(consentListener);
        prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        prefs.registerOnSharedPreferenceChangeListener(consentListener);
        if (!hasConsent()) {
            Toast.makeText(
                            this,
                            "Open Snow Run Mobile and review the disclosure before enabling"
                                    + " Accessibility.",
                            Toast.LENGTH_LONG)
                    .show();
            disableSelf();
            return;
        }
        try {
            start = load("start");
            menu = load("menu");
            running = load("running");
            lobby = load("lobby");
            patterns = new GameHud.Patterns(getAssets().open("hud.txt"));
            if (history == null) history = new RunHistory(getApplicationContext());
        } catch (Exception e) {
            RocketLog.failure("Template load failed", e);
            RocketNotice.attention(this, "Could not load controls. Check the installed version.");
            connection = AccessSetup.Connection.FAILED;
            stopSelf();
            return;
        }
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        panel =
                new RocketPanel(
                        this,
                        wm,
                        prefs,
                        new RocketPanel.Commands() {
                            public void toggleRace() {
                                if (active) stop("Stopped");
                                else begin();
                            }

                            public void visibility(ControlState.Mode choice) {
                                setMode(choice);
                            }
                        });
        rocketLabel = startLabel();
        windowCaptureFailed = false;
        RocketNotice.bind(this);
        windowAccess();
        connected = true;
        connection = AccessSetup.Connection.CONNECTED;
        refreshOverlay();
        h.postDelayed(overlayMonitor, 500);
    }

    private boolean roblox() {
        shade = false;
        uncertain = false;
        try {
            KeyguardManager keyguard = getSystemService(KeyguardManager.class);
            PowerManager power = getSystemService(PowerManager.class);
            if (keyguard == null
                    || keyguard.isKeyguardLocked()
                    || power == null
                    || !power.isInteractive()) return false;
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null) {
                uncertain = true;
                return rocketSelected() && checkWindows(null);
            }
            try {
                String pkg = String.valueOf(root.getPackageName());
                if ("com.roblox.client".equals(pkg)) return gameForeground(root);
                // Touching the panel can briefly make our overlay the active accessibility
                // window. Check the actual application below it before authorizing input.
                if (rocketSelected()
                        && (getPackageName().equals(pkg) || "com.android.systemui".equals(pkg)))
                    return checkWindows(pkg);
                lastGameAt = -1;
                return false;
            } finally {
                root.recycle();
            }
        } catch (RuntimeException e) {
            uncertain = true;
            if (rocketActive() && !rocket.health.suspended)
                RocketLog.failure("Foreground verification failed", e);
            return false;
        }
    }

    private boolean gameForeground(AccessibilityNodeInfo root) {
        lastGameAt = SystemClock.elapsedRealtime();
        uncertain = false;
        if (windowCaptureFailed && lastGameAt >= nextWindowProbe) windowCaptureFailed = false;
        gameWindow = -1;
        if (rocketSelected() && Build.VERSION.SDK_INT >= 34 && !windowCaptureFailed) {
            Rect bounds = new Rect();
            root.getBoundsInScreen(bounds);
            // The input mapper assumes physical screen coordinates. A smaller
            // app window must go through the existing display viewport mapper.
            if (bounds.equals(wm.getCurrentWindowMetrics().getBounds()))
                gameWindow = root.getWindowId();
        }
        return true;
    }

    // Only keep the session alive behind the notification shade. Never
    // authorize a screenshot or touch while the shade has focus.
    private boolean checkWindows(String activePackage) {
        java.util.List<AccessibilityWindowInfo> windows = getWindows();
        boolean system = "com.android.systemui".equals(activePackage);
        boolean controls = false;
        try {
            for (AccessibilityWindowInfo w : windows) {
                if (w.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                        && (w.isActive() || getPackageName().equals(activePackage))
                        && panel.bounds() != null) {
                    AccessibilityNodeInfo node = w.getRoot();
                    if (node == null) continue;
                    try {
                        controls =
                                getPackageName()
                                        .contentEquals(String.valueOf(node.getPackageName()));
                    } finally {
                        node.recycle();
                    }
                }
                if (w.getType() == AccessibilityWindowInfo.TYPE_SYSTEM
                        && (w.isFocused() || w.isActive())) {
                    AccessibilityNodeInfo node = w.getRoot();
                    if (node == null) continue;
                    try {
                        system |=
                                "com.android.systemui"
                                        .equals(String.valueOf(node.getPackageName()));
                    } finally {
                        node.recycle();
                    }
                }
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo app = w.getRoot();
                if (app == null) break;
                try {
                    if (!"com.roblox.client".equals(String.valueOf(app.getPackageName()))) {
                        lastGameAt = -1;
                        uncertain = false;
                        return false;
                    }
                    shade = system;
                    uncertain = !system;
                    return !system
                            && (controls || activePackage == null)
                            && w.isFocused()
                            && gameForeground(app);
                } finally {
                    app.recycle();
                }
            }
        } finally {
            for (AccessibilityWindowInfo w : windows) w.recycle();
        }
        // Some launchers hide underlying windows while the shade expands.
        shade = system && lastGameAt >= 0 && SystemClock.elapsedRealtime() - lastGameAt < 15000;
        return false;
    }

    private void windowAccess() {
        android.accessibilityservice.AccessibilityServiceInfo info = getServiceInfo();
        if (info == null) return;
        int flag =
                android.accessibilityservice.AccessibilityServiceInfo
                        .FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        if (rocketSelected()) info.flags |= flag;
        else info.flags &= ~flag;
        setServiceInfo(info);
    }

    private Template load(String name) throws java.io.IOException {
        try (java.io.InputStream in = getAssets().open(name + ".png")) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b == null) throw new java.io.IOException(name);
            int w = b.getWidth(), h = b.getHeight();
            int[] p = new int[w * h];
            b.getPixels(p, 0, w, 0, 0, w, h);
            b.recycle();
            return new Template(w, h, p);
        }
    }

    private void begin() {
        begin(false);
    }

    private void begin(boolean resumed) {
        if (active || RocketGuard.waiting()) return;
        pendingStartUntil = 0;
        if (!permitted()) {
            if (resumed) {
                RocketGuard.finish();
                RocketNotice.attention(
                        this, "Roblox unavailable after reconnect. Press START when ready.");
            }
            return;
        }
        if (processing.get() || SystemClock.elapsedRealtime() < gestureUntil) {
            if (overlay != null) overlay.setText("START • Try again");
            if (resumed) {
                RocketGuard.finish();
                RocketNotice.attention(this, "Previous input still releasing. Press START again.");
            }
            rocketLabel = "START • Try again";
            return;
        }
        active = true;
        generation++;
        busy = false;
        errors = 0;
        if (rocketSelected()) {
            try {
                frames =
                        new Frames(
                                new RocketVision(
                                        this::load, prefs.getInt(RocketSession.DETECTION, 100)));
                rocket = new RocketSession(this, prefs, SystemClock.elapsedRealtime(), resumed);
                panelFailures.ok();
                panelCheck = 0;
                RocketGuard.start(this);
                updateNotice();
                showRocket();
                schedule(60);
            } catch (java.io.IOException | RuntimeException e) {
                RocketLog.failure("Rocket setup failed", e);
                RocketGuard.finish();
                RocketNotice.attention(this, "Rocket Race setup failed. Export diagnostics.");
                stop("Rocket setup failed");
            }
            return;
        }
        Mode mode = selectedMode(prefs);
        frames =
                new Frames(
                        new RunEngine(
                                start,
                                menu,
                                running,
                                lobby,
                                SystemClock.elapsedRealtime(),
                                mode,
                                prefs.getInt(mode.key(RADIUS_KEY), mode.radius()),
                                prefs.getInt(mode.key(GAIN_KEY), mode.gain())),
                        patterns,
                        prefs.getBoolean(mode.key(REVERSE_KEY), mode.adaptive()));
        showState(State.APPROACH);
        schedule(450);
    }

    private void stop(String why) {
        pendingStartUntil = 0;
        active = false;
        generation++;
        busy = false;
        h.removeCallbacks(exitAlarm);
        scheduledExit = -1;
        if (rocket != null) {
            boolean normal =
                    why.equals("Stopped")
                            || why.equals("Race complete")
                            || why.equals("Macro changed")
                            || why.equals("Master switch off")
                            || why.equals("Consent revoked")
                            || why.startsWith("Paused");
            if (!handingOff) RocketGuard.finish();
            if (!normal) rocket.error(why);
            rocket.stop(SystemClock.elapsedRealtime(), why);
            if (!normal && !handingOff)
                RocketNotice.attention(
                        this, why + ". Check Roblox and Accessibility, then press START.");
            rocket = null;
        }
        if (panel != null) panel.touchable();
        Frames old = frames;
        if (old != null && !vision.isShutdown()) vision.execute(old::release);
        frames = null;
        displayedState = null;
        h.removeCallbacks(captureTask);
        h.removeCallbacks(alarm);
        callbacks.reset();
        rocketLabel = "START • " + why;
        if (overlay != null) overlay.setText(rocketLabel);
        updateNotice();
        if (panel != null && panel.bounds() != null) showRocket();
    }

    private void showRocket() {
        if (panel == null || !connected || !rocketSelected() || !overlayEnabled() || !hasConsent())
            return;
        long now = SystemClock.elapsedRealtime();
        if (panel.detached(mode(), now)) {
            panel.remove();
            panelFailure("Floating window detached");
            return;
        }
        if (panel.attached() && panelFailures.ok()) {
            if (rocketActive()) rocket.recovered("Floating controls reattached");
            else RocketLog.event("Floating controls restored");
        }
        if (now < panelCheck && mode() != ControlState.Mode.HIDDEN) return;
        String label =
                rocket == null
                        ? rocketLabel
                        : "STOP • Rocket • " + rocket.engine.state.name().replace('_', ' ');
        boolean diagnostics = rocket != null && rocket.debug;
        try {
            panel.show(
                    mode(),
                    rocket != null,
                    diagnostics,
                    gameWindow < 0,
                    label,
                    diagnostics ? rocket.debugLabel(SystemClock.elapsedRealtime()) : "");
        } catch (RuntimeException failure) {
            RocketLog.failure("Control window exception", failure);
            panel.remove();
        }
        if (mode() != ControlState.Mode.HIDDEN && panel.bounds() == null)
            panelFailure("Cannot add floating window");
    }

    private void armExit() {
        long deadline = rocket.engine.deadline;
        if (deadline == scheduledExit) return;
        h.removeCallbacks(exitAlarm);
        scheduledExit = deadline;
        if (deadline >= 0 && rocket.engine.state != RocketEngine.Phase.END_RACE)
            h.postDelayed(exitAlarm, Math.max(0, deadline - SystemClock.elapsedRealtime()));
    }

    // Only the main looper can issue an action. A capture already in progress
    // will check the deadline on delivery. Never supersede a gesture callback.
    private void exitRocket() {
        if (!active || rocket == null || scheduledExit != rocket.engine.deadline) return;
        long now = SystemClock.elapsedRealtime();
        if (now < scheduledExit) {
            h.postDelayed(exitAlarm, scheduledExit - now);
            return;
        }
        if (busy) return;
        if (callbacks.outstanding()) {
            h.postDelayed(exitAlarm, 12);
            return;
        }
        if (!permitted()) return;
        now = SystemClock.elapsedRealtime();
        Action exit = rocket.engine.due(now);
        if (exit == null) return;
        h.removeCallbacks(captureTask);
        rocket.alarm(now);
        showRocket();
        try {
            executeAction(exit);
        } catch (RuntimeException e) {
            problem("Gesture error", e);
        }
    }

    private void showState(State state) {
        if (state == displayedState) return;
        displayedState = state;
        if (overlay != null)
            overlay.setText("STOP • " + frames.engine.mode.label + " • " + state.name());
    }

    private void schedule(long ms) {
        if (active) {
            h.removeCallbacks(captureTask);
            if (rocket != null) rocket.health.nextWork = SystemClock.elapsedRealtime() + ms;
            h.postDelayed(captureTask, ms);
        }
    }

    private void captureFailed(int ticket, String reason) {
        if (!active || ticket != generation) return;
        busy = false;
        if (rocketActive()) {
            rocket.health.analysisSince = -1;
            rocket.engine.invalidateFrame();
            long wait = rocket.health.capture.fail();
            rocket.attempt(reason, wait);
            if (wait < 0) stop("Screenshot recovery exhausted • " + reason);
            else schedule(wait);
        } else if (++errors >= 5) stop(reason);
        else schedule(550);
    }

    // Main looper only. Limit the wait for Android, without racing a second
    // frame against the worker or assuming that a missed gesture succeeded.
    private long watch(boolean gesture, long waitMs) {
        long id = callbacks.begin(gesture);
        h.postDelayed(alarm, waitMs);
        return id;
    }

    private boolean received(long id) {
        if (!callbacks.complete(id)) return false;
        h.removeCallbacks(alarm);
        return true;
    }

    private void callbackExpired() {
        CallbackWatch.Result result = callbacks.expire();
        if (result == CallbackWatch.Result.NONE || !active) return;
        if (rocket != null) panel.touchable();
        if (!permitted()) return;
        switch (result) {
            case CAPTURE_FAILED:
                if (rocketActive() && captureWindow) fallbackCapture("Window capture timeout");
                else captureFailed(generation, "Capture timeout");
                break;
            case RESCAN:
                // The finite stroke and its grace interval have both elapsed.
                // Only a new screenshot can authorize the next action.
                if (rocketActive()) gestureFailed("Gesture callback timeout");
                else schedule(70);
                break;
            case STOP:
                if (rocketActive()) gestureFailed("Repeated gesture callback timeout");
                else stop("Gesture timeout");
                break;
            default:
                break;
        }
    }

    private void capture() {
        if (!active || busy || callbacks.outstanding() || !permitted()) return;
        long now = SystemClock.elapsedRealtime();
        if (nextCapture > now) {
            schedule(nextCapture - now);
            return;
        }
        // Avoid starting another capture just before a fresh, authorized exit.
        if (rocket != null
                && scheduledExit > now
                && scheduledExit - now < 115
                && rocket.engine.hasExitFrameAt(scheduledExit)) {
            schedule(scheduledExit - now + 1);
            return;
        }
        busy = true;
        nextCapture = now + 360;
        final int ticket = generation;
        final long id = watch(false, 1200);
        final int target = rocket != null ? gameWindow : -1;
        captureWindow = target >= 0;
        final Rect obscured = target < 0 && rocket != null ? panel.bounds() : null;
        try {
            TakeScreenshotCallback callback =
                    new TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(ScreenshotResult s) {
                            HardwareBuffer buf = s.getHardwareBuffer();
                            boolean submitted = false;
                            try {
                                if (!received(id)
                                        || !active
                                        || ticket != generation
                                        || !permitted()) return;
                                int w = buf.getWidth(), height = buf.getHeight();
                                if (rocketActive()
                                        && (frames.width != w || frames.height != height))
                                    RocketLog.event(
                                            "Capture "
                                                    + w
                                                    + "x"
                                                    + height
                                                    + " "
                                                    + (target >= 0 ? "game window" : "display"));
                                if (target >= 0) {
                                    Rect bounds = wm.getCurrentWindowMetrics().getBounds();
                                    if (target != gameWindow
                                            || w != bounds.width()
                                            || height != bounds.height()) {
                                        fallbackCapture("Roblox window changed");
                                        return;
                                    }
                                }
                                if (!GameLayout.landscape(w, height)) {
                                    if (rocketActive()) captureFailed(ticket, "Landscape/layout");
                                    else stop("Landscape/layout");
                                    return;
                                }
                                // A drag may have moved the window during an asynchronous capture.
                                Rect latest = target < 0 && rocket != null ? panel.bounds() : null;
                                Rect extra =
                                        latest != null && !latest.equals(obscured) ? latest : null;
                                Frames session = frames;
                                ColorSpace space = s.getColorSpace();
                                if (rocketActive())
                                    rocket.health.analysisSince = SystemClock.elapsedRealtime();
                                if (!processing.compareAndSet(false, true)) {
                                    captureFailed(ticket, "Worker still processing");
                                    return;
                                }
                                try {
                                    vision.execute(
                                            () -> {
                                                try {
                                                    analyzeFrame(
                                                            session, buf, space, ticket, now,
                                                            obscured, extra);
                                                } finally {
                                                    processing.set(false);
                                                }
                                            });
                                } catch (RuntimeException rejected) {
                                    processing.set(false);
                                    throw rejected;
                                }
                                submitted = true;
                            } catch (RuntimeException e) {
                                if (rocketActive()) RocketLog.failure("Screenshot delivery", e);
                                captureFailed(ticket, "Capture error");
                            } finally {
                                if (!submitted) buf.close();
                            }
                        }

                        @Override
                        public void onFailure(int code) {
                            if (!received(id)) return;
                            if (target >= 0 && code != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT)
                                fallbackCapture("Window capture error " + code);
                            else if (rocketActive()
                                    && code == ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS)
                                stop("Screenshot permission lost");
                            else captureFailed(ticket, "Capture " + code);
                        }
                    };
            if (target >= 0 && Build.VERSION.SDK_INT >= 34)
                takeScreenshotOfWindow(target, getMainExecutor(), callback);
            else takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), callback);
        } catch (RuntimeException e) {
            if (!received(id)) return;
            if (rocketActive()) RocketLog.failure("Screenshot request", e);
            if (target >= 0) fallbackCapture("Window capture exception");
            else captureFailed(ticket, "Capture error");
        }
    }

    private void fallbackCapture(String why) {
        nextWindowProbe = SystemClock.elapsedRealtime() + 120000;
        windowCaptureFailed = true;
        gameWindow = -1;
        captureFailed(generation, why + " • switching to masked display capture");
        showRocket();
    }

    // A previous session may finish after STOP. Its private buffers and engine
    // are never used by a new session. No screenshots are stored on disk.
    private void analyzeFrame(
            Frames session,
            HardwareBuffer buf,
            ColorSpace space,
            int ticket,
            long captured,
            Rect obscured,
            Rect extra) {
        Bitmap hw = null, software = null;
        try {
            hw = Bitmap.wrapHardwareBuffer(buf, space);
            if (hw == null) throw new IllegalStateException("No bitmap");
            boolean maskPanel = obscured != null || extra != null;
            software = hw.copy(Bitmap.Config.ARGB_8888, maskPanel);
            if (maskPanel) {
                Paint mask = new Paint();
                mask.setColor(0xff161e25);
                Canvas c = new Canvas(software);
                if (obscured != null) c.drawRect(obscured, mask);
                if (extra != null) c.drawRect(extra, mask);
            }
            if (session.rocketVision != null) {
                RocketVision.View view = session.readRocket(software);
                h.post(
                        () -> {
                            if (!active || ticket != generation || !permitted() || rocket == null)
                                return;
                            busy = false;
                            errors = 0;
                            try {
                                RocketHealth health = rocket.health;
                                health.analysisSince = -1;
                                health.warned = false;
                                if (health.capture.ok()) rocket.recovered("Screenshot received");
                                if (!view.flight()
                                        && !view.loading
                                        && !view.menu
                                        && !view.lobby
                                        && !view.rewards
                                        && !view.finished
                                        && view.yesX <= 0)
                                    checkReconnect(view, session.screen, captured);
                                int prior = rocket.engine.watch.rescans;
                                Action a =
                                        rocket.step(
                                                view,
                                                session.scaled,
                                                captured,
                                                SystemClock.elapsedRealtime());
                                if (prior != rocket.engine.watch.rescans) {
                                    session.misses = 3;
                                    if (rocket.engine.watch.attempts >= 2 && gameWindow >= 0) {
                                        windowCaptureFailed = true;
                                        nextWindowProbe = SystemClock.elapsedRealtime() + 30000;
                                        gameWindow = -1;
                                        RocketLog.event(
                                                "Trying full display and recalibrating HUD");
                                    }
                                }
                                armExit();
                                showRocket();
                                executeAction(a);
                                if (rocketActive() && health.loop.ok())
                                    rocket.recovered("Capture loop responsive");
                            } catch (RuntimeException e) {
                                problem("Rocket control error", e);
                            }
                        });
                return;
            }
            Action action = session.analyze(software);
            State state = session.engine.state;
            RunTelemetry.Result result = session.engine.takeResult();
            h.post(
                    () -> {
                        if (!active || ticket != generation || !permitted()) return;
                        busy = false;
                        errors = 0;
                        showState(state);
                        if (result != null) history.add(result);
                        try {
                            executeAction(action);
                        } catch (RuntimeException e) {
                            stop("Gesture error");
                        }
                    });
        } catch (RuntimeException e) {
            if (session.rocketVision != null) RocketLog.failure("Vision exception", e);
            h.post(() -> captureFailed(ticket, "Screenshot error"));
        } finally {
            if (software != null) software.recycle();
            if (hw != null) hw.recycle();
            buf.close();
        }
    }

    private static ReconnectPrompt promptPatterns() {
        ReconnectPrompt prompt = new ReconnectPrompt();
        Bitmap bitmap = Bitmap.createBitmap(260, 42, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(bitmap);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setTextSize(30);
            paint.setColor(Color.WHITE);
            int[] pixels = new int[260 * 42];
            for (int i = 0; i < 6; i++) {
                paint.setTypeface(
                        i < 3
                                ? Typeface.DEFAULT_BOLD
                                : Typeface.create("sans-serif-medium", Typeface.NORMAL));
                c.drawColor(Color.BLACK);
                c.drawText(ReconnectPrompt.WORDS[i % 3], 2, 32, paint);
                bitmap.getPixels(pixels, 0, 260, 0, 0, 260, 42);
                prompt.reference(i, pixels, 260, 42);
            }
        } finally {
            bitmap.recycle();
        }
        return prompt;
    }

    private long nextReconnectCheck;

    private Rect visibleLabel(AccessibilityNodeInfo root, String label) {
        java.util.List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(label);
        Rect result = null;
        try {
            for (AccessibilityNodeInfo n : nodes) {
                if (!n.isVisibleToUser()
                        || !n.isEnabled()
                        || !"com.roblox.client".equals(String.valueOf(n.getPackageName())))
                    continue;
                if (!label.equalsIgnoreCase(String.valueOf(n.getText()).trim())
                        && !label.equalsIgnoreCase(
                                String.valueOf(n.getContentDescription()).trim())) continue;
                if (result != null) return null;
                result = new Rect();
                n.getBoundsInScreen(result);
                if (result.isEmpty()) return null;
            }
            return result;
        } finally {
            for (AccessibilityNodeInfo n : nodes) n.recycle();
        }
    }

    // Only inspect a short allowlist of Roblox UI labels on unrecognized screens.
    // Do not store window content or interact with the underlying Settings UI.
    private void checkReconnect(RocketVision.View v, GameLayout g, long captured) {
        if (v.reconnectX > 0 || captured < nextReconnectCheck) return;
        nextReconnectCheck = captured + 900;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return;
        try {
            if (!"com.roblox.client".equals(String.valueOf(root.getPackageName()))) return;
            Rect title = visibleLabel(root, "Disconnected");
            if (title == null) return;
            Rect leave = visibleLabel(root, "Leave"), retry = visibleLabel(root, "Reconnect");
            if (leave == null
                    || retry == null
                    || retry.width() > g.w * .4f
                    || retry.height() > g.h * .20f) return;
            ReconnectPrompt.accept(
                    v,
                    (title.exactCenterX() - g.x) / g.w,
                    (title.exactCenterY() - g.y) / g.h,
                    (leave.exactCenterX() - g.x) / g.w,
                    (leave.exactCenterY() - g.y) / g.h,
                    (retry.exactCenterX() - g.x) / g.w,
                    (retry.exactCenterY() - g.y) / g.h);
        } catch (RuntimeException failure) {
            RocketLog.failure("Cannot read reconnect labels", failure);
            nextReconnectCheck = captured + 30000;
        } finally {
            root.recycle();
        }
    }

    private void executeAction(Action action) {
        switch (action.kind) {
            case WAIT:
                schedule(action.ms);
                break;
            case STOP:
                stop(action.reason);
                break;
            case TAP:
                tap(action.x, action.y);
                break;
            case MOVE:
                // Android cancels a real finger drag if a new stroke is injected over it.
                if (rocket != null && panel.touching()) schedule(35);
                else joystick(action.x, action.y, action.ms, action.yaw);
                break;
            case TURN:
                cameraSweep((int) action.x, action.ms, action.y);
                break;
        }
    }

    private static final class Frames {
        final RunEngine engine;
        final RocketVision rocketVision;
        ReconnectPrompt disconnectPrompt;
        final int[][] pixels = {new int[WIDTH * HEIGHT], new int[WIDTH * HEIGHT]};
        final int[] hud = new int[OCR_W * OCR_H];
        final SizeReader reader = new SizeReader();
        final boolean reverse;
        final GameHud labels;
        final int[] strip = new int[GameHud.W * GameHud.H],
                alternate = new int[GameHud.W * GameHud.H];
        final Bitmap crop = Bitmap.createBitmap(GameHud.W, GameHud.H, Bitmap.Config.ARGB_8888);
        final Canvas cropCanvas = new Canvas(crop);
        final Rect sourceRect = new Rect(), hudRect = new Rect(0, 0, GameHud.W, GameHud.H);
        final Bitmap scaled = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        final Canvas canvas = new Canvas(scaled);
        final RectF dst = new RectF();
        final Rect sizeRect = new Rect(0, 0, OCR_W, OCR_H);
        final Bitmap sizeBitmap = Bitmap.createBitmap(OCR_W, OCR_H, Bitmap.Config.ARGB_8888);
        final Canvas sizeCanvas = new Canvas(sizeBitmap);
        GameLayout screen, ui;
        GameLayout[] layouts;
        int width, height, misses;
        boolean locked;
        final Paint filter = new Paint(Paint.FILTER_BITMAP_FLAG);
        int next;

        Frames(RunEngine engine, GameHud.Patterns patterns, boolean reverse) {
            rocketVision = null;
            labels = new GameHud(patterns);
            this.reverse = reverse;
            this.engine = engine;
        }

        Frames(RocketVision rocketVision) {
            this.rocketVision = rocketVision;
            disconnectPrompt = promptPatterns();
            labels = null;
            engine = null;
            reverse = false;
        }

        void release() {
            scaled.recycle();
            crop.recycle();
            sizeBitmap.recycle();
        }

        RocketVision.View readRocket(Bitmap source) {
            int w = source.getWidth(), h = source.getHeight();
            if (screen == null || width != w || height != h || misses >= 3) {
                width = w;
                height = h;
                screen = ui = GameLayout.viewport(w, h, source::getPixel);
                misses = 0;
            }
            render(source, screen, pixels[0]);
            RocketVision.View v = rocketVision.read(pixels[0], .45f * screen.w / screen.h);
            if (v.flight() || v.menu || v.rewards || v.lobby || v.yesX > 0) misses = 0;
            else {
                if (!v.loading && !v.finished) disconnectPrompt.detect(pixels[0], v);
                misses++;
            }
            return v;
        }

        private void render(Bitmap source, GameLayout layout, int[] p) {
            // Mask the bars and the out-of-view portion of a height-scaled HUD.
            float sx = WIDTH / layout.w, sy = HEIGHT / layout.h;
            dst.set(
                    (screen.x - layout.x) * sx, (screen.y - layout.y) * sy,
                    (screen.x + screen.w - layout.x) * sx, (screen.y + screen.h - layout.y) * sy);
            sourceRect.set(
                    (int) screen.x,
                    (int) screen.y,
                    (int) (screen.x + screen.w),
                    (int) (screen.y + screen.h));
            if (screen != layout) canvas.drawColor(Color.WHITE);
            canvas.drawBitmap(source, sourceRect, dst, filter);
            scaled.getPixels(p, 0, WIDTH, 0, 0, WIDTH, HEIGHT);
        }

        private void calibrate(Bitmap source, int[] p) {
            int w = source.getWidth(), h = source.getHeight();
            if (width != w || height != h || misses >= 3) {
                width = w;
                height = h;
                screen = GameLayout.viewport(w, h, source::getPixel);
                layouts = screen.variants();
                ui = screen;
                locked = false;
                misses = 0;
                engine.invalidateLayout();
            }
            if (locked || layouts.length == 1) {
                render(source, ui, p);
                return;
            }
            GameLayout choice =
                    GameLayout.select(
                            layouts,
                            candidate -> {
                                render(source, candidate, p);
                                return engine.layoutScore(p);
                            });
            if (choice != null) {
                ui = choice;
                locked = true;
            }
            if (layouts[layouts.length - 1] != ui) render(source, ui, p);
        }

        private boolean region(GameLayout layout, float l, float t, float r, float b) {
            sourceRect.set(
                    Math.round(layout.px(l)),
                    Math.round(layout.py(t)),
                    Math.round(layout.px(r)),
                    Math.round(layout.py(b)));
            return !sourceRect.isEmpty()
                    && screen.contains(sourceRect.left, sourceRect.top)
                    && screen.contains(sourceRect.right - 1, sourceRect.bottom - 1);
        }

        private boolean readStrip(Bitmap source, GameLayout layout, int[] out) {
            if (!region(
                    layout,
                    GameHud.X / 1280f,
                    GameHud.Y / 576f,
                    (GameHud.X + GameHud.W) / 1280f,
                    (GameHud.Y + GameHud.H) / 576f)) return false;
            cropCanvas.drawBitmap(source, sourceRect, hudRect, filter);
            crop.getPixels(out, 0, GameHud.W, 0, 0, GameHud.W, GameHud.H);
            return true;
        }

        Action analyze(Bitmap software) {
            int[] p = pixels[next];
            next ^= 1;
            calibrate(software, p);
            int size = -1, seconds = -1;
            long score = -1;
            if (engine.needsHud() && readStrip(software, ui, strip)) {
                int[] input = strip;
                GameLayout layout = ui;
                seconds = labels.seconds(strip);
                if (seconds < 0 && (engine.state == State.RUN || engine.state == State.COUNTDOWN)) {
                    // A device can shift the whole HUD to clear a cutout. Only accept
                    // a shifted crop when the clock positively identifies that alignment.
                    GameLayout shifted = engine.hudLayout(ui, p);
                    if (shifted != ui && readStrip(software, shifted, alternate)) {
                        int time = labels.seconds(alternate);
                        if (time >= 0) {
                            seconds = time;
                            layout = shifted;
                            input = alternate;
                        }
                    }
                }
                if (engine.state == State.RUN || engine.state == State.COUNTDOWN || seconds >= 0) {
                    if (region(layout, 1260f / 2712, 296f / 1220, 1455f / 2712, 322f / 1220)) {
                        sizeCanvas.drawBitmap(software, sourceRect, sizeRect, filter);
                        sizeBitmap.getPixels(hud, 0, OCR_W, 0, 0, OCR_W, OCR_H);
                        size = reader.read(hud, engine.allowLargeLabel());
                    }
                    score =
                            engine.mode.adaptive()
                                    ? labels.hybridScore(input, seconds)
                                    : labels.score(input);
                }
            }
            State before = engine.state;
            Action a = engine.step(p, size, seconds, score, SystemClock.elapsedRealtime());
            // The centered entrance panel and top-anchored arena can use different
            // scales. Probe each once on transition, then keep the chosen geometry.
            if (before != engine.state
                    && (engine.state == State.ENTER
                            || engine.state == State.COUNTDOWN
                            || engine.state == State.REWARDS
                            || engine.state == State.APPROACH)) locked = false;
            if (engine.needsCalibration(a)) misses++;
            else misses = 0;
            return a;
        }
    }

    private void cameraSweep(int direction, long ms, float fraction) {
        // Keep both swipe endpoints on-screen and away from edge navigation.
        float end = Math.max(.36f, Math.min(.94f, .66f + direction * fraction));
        Path p = new Path();
        p.moveTo(frames.screen.px(.66f), frames.screen.py(.59f));
        p.lineTo(frames.screen.px(end), frames.screen.py(.59f));
        dispatch(p, ms);
    }

    private void tap(float x, float y) {
        Path p = new Path();
        float tx = frames.ui.px(x), ty = frames.ui.py(y);
        if (!frames.screen.contains(tx, ty)) {
            stop("Check game layout");
            return;
        }
        if (rocket != null) panel.passThrough(tx, ty);
        p.moveTo(tx, ty);
        dispatch(p, 90);
    }

    private void joystick(float dx, float dy, long ms, float yaw) {
        Path p = new Path();
        float len = (float) Math.hypot(dx, dy);
        boolean flight = rocket != null;
        if (len > 0 && !flight) {
            dx /= len;
            dy /= len;
        }
        boolean longPull =
                !flight && frames.engine.mode.adaptive() && frames.engine.state == State.RUN;
        float x = frames.screen.px(flight ? rocket.engine.pilot.originX : JOY_X),
                y = frames.screen.py(flight ? rocket.engine.pilot.originY : JOY_Y),
                r =
                        flight
                                ? Math.min(
                                        frames.screen.h * .155f * rocket.engine.pilot.scale,
                                        Math.min(
                                                x - frames.screen.x - 4,
                                                frames.screen.y + frames.screen.h - y - 4))
                                : stickRadius(frames.screen, longPull),
                ex = x + dx * r,
                ey = y + dy * r;
        if (flight) panel.passThrough(x, y);
        p.moveTo(x, y);
        p.lineTo(ex, ey);
        // Bound each stroke so STOP never leaves a finger held down.
        float distance = (float) Math.hypot(ex - x, ey - y);
        final int ramp = flight ? 45 : longPull ? 70 : 90;
        if (distance > 0 && ms > ramp) {
            float ux = (ex - x) / distance, uy = (ey - y) / distance;
            // Android samples paths by length. Scale the hold segment with travel
            // so the 512-segment cap cannot consume the full-deflection hold.
            float wiggle = longPull ? distance * .04f : Math.max(1f, Math.min(4f, distance * .06f)),
                    remaining = distance * (ms - ramp) / ramp,
                    pos = 0;
            boolean inward = true;
            for (int i = 0; i < 512 && remaining > .01f; i++) {
                float step = Math.min(wiggle, remaining);
                pos += inward ? -step : step;
                p.lineTo(ex + ux * pos, ey + uy * pos);
                remaining -= step;
                inward = !inward;
            }
        }
        GestureDescription.Builder gesture = stroke(p, ms);
        if (yaw != 0) {
            // A second dispatch cancels the first one on Android. Send both
            // fingers together and release the camera before the joystick.
            float drag = frames.reverse ? yaw : -yaw;
            Path camera = new Path();
            camera.moveTo(frames.screen.px(.66f), frames.screen.py(.59f));
            camera.lineTo(frames.screen.px(cameraEnd(drag)), frames.screen.py(.59f));
            long start = 45;
            long length =
                    longPull
                            ? ms - start - 30
                            : Math.min(ms - start - 15, Math.abs(yaw) > .12 ? ms - 90 : 250);
            if (length > 0)
                gesture.addStroke(new GestureDescription.StrokeDescription(camera, start, length));
        }
        dispatch(gesture, ms);
    }

    private GestureDescription.Builder stroke(Path p, long ms) {
        return new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, ms));
    }

    private void dispatch(Path p, long ms) {
        dispatch(stroke(p, ms), ms);
    }

    private void dispatch(GestureDescription.Builder gesture, long ms) {
        if (!active || !permitted()) {
            if (panel != null) panel.touchable();
            return;
        }
        final int ticket = generation;
        gestureUntil = SystemClock.elapsedRealtime() + ms + 100;
        final long id = watch(true, ms + 450);
        boolean ok =
                dispatchGesture(
                        gesture.build(),
                        new GestureResultCallback() {
                            @Override
                            public void onCompleted(GestureDescription g) {
                                if (!received(id) || !active || ticket != generation) return;
                                if (rocket != null) {
                                    panel.touchable();
                                    if (rocket.health.gesture.ok())
                                        rocket.recovered("Gesture delivered");
                                }
                                schedule(
                                        rocket == null
                                                        && frames.engine.mode == Mode.SMART
                                                        && ms > 360
                                                ? 70
                                                : 15);
                            }

                            @Override
                            public void onCancelled(GestureDescription g) {
                                if (!received(id) || !active || ticket != generation) return;
                                if (rocket != null) {
                                    panel.touchable();
                                    // A real finger touching the controls cancels an injected
                                    // stroke.
                                    // Re-read the HUD before attempting any further input.
                                    if (panel.touching() || shade) schedule(70);
                                    else gestureFailed("Gesture cancelled");
                                } else stop("Gesture cancelled");
                            }
                        },
                        h);
        if (!ok && received(id)) gestureFailed("Gesture rejected");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (connected) {
            if (rocketSelected()) {
                h.removeCallbacks(overlayMonitor);
                h.post(overlayMonitor);
            } else refreshOverlay();
        }
    }

    @Override
    public void onInterrupt() {
        if (rocketActive()) {
            RocketLog.event("Accessibility interrupted • request fresh screen");
            rocket.engine.invalidateFrame();
            if (!busy && !callbacks.outstanding()) schedule(500);
        } else stop("Interrupted");
    }

    private int absentBinding;

    void checkBinding() {
        if (!rocketActive() || !connected) return;
        if (!h.hasCallbacks(overlayMonitor)) {
            RocketLog.event("Re-arming missing overlay monitor");
            h.post(overlayMonitor);
        }
        if (getServiceInfo() != null) {
            absentBinding = 0;
            return;
        }
        if (++absentBinding >= 2) disconnect();
    }

    void disconnect() {
        if (!connected && !active) return;
        if (rocketSelected()) RocketLog.event("Accessibility disconnected");
        if (rocketActive()) handingOff = RocketGuard.hold(this);
        if (connection == AccessSetup.Connection.CONNECTED)
            connection = AccessSetup.Connection.IDLE;
        connected = false;
        h.removeCallbacks(overlayMonitor);
        stop("Accessibility disconnected");
        handingOff = false;
        RocketNotice.unbind(this);
        if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(consentListener);
        removeOverlay();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        disconnect();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        disconnect();
        vision.shutdown();
        super.onDestroy();
    }
}

// The decision engine has no Android dependencies. A frame yields exactly
// one finite action. The service rechecks permission before carrying it out.
final class RunEngine {
    // One callback can be outstanding at a time. Invalidate its token before
    // retrying, including when STOP and a new START occur in quick succession.
    static final class CallbackWatch {
        enum Result {
            NONE,
            CAPTURE_FAILED,
            RESCAN,
            STOP
        }

        private long sequence, pending;
        private boolean gesture;
        private int missedGestures;

        boolean outstanding() {
            return pending != 0;
        }

        long begin(boolean gesture) {
            this.gesture = gesture;
            pending = ++sequence;
            return pending;
        }

        boolean complete(long id) {
            if (pending == 0 || pending != id) return false;
            pending = 0;
            if (gesture) missedGestures = 0;
            return true;
        }

        Result expire() {
            if (pending == 0) return Result.NONE;
            pending = 0;
            if (!gesture) return Result.CAPTURE_FAILED;
            return ++missedGestures >= 3 ? Result.STOP : Result.RESCAN;
        }

        void reset() {
            pending = 0;
            missedGestures = 0;
        }
    }

    private static final long APPROACH_LIMIT = 12000,
            TELEPORT_LIMIT = 20000,
            COUNTDOWN = 3000,
            RETURN_LIMIT = 35000,
            REWARD_WAIT = 7000;
    static final int WIDTH = 678, HEIGHT = 305;
    private static final double CONF = .83;
    // Gameplay tuning: risk-aware lanes, progress watchdog and longer movement bursts.
    static final int LANES = 7, GRID_W = WIDTH / 2, GRID_H = 96;
    private static final long TARGET_BLOCK_MS = 5500;
    private static final long MOVE_MS = 1100, RETREAT_MS = 420, TURN_MS = 300;
    private static final long EARLY_STALL_MS = 3000;
    private static final long MID_STALL_MS = 3200;
    private static final double TURN_ROUTE_GAIN = 1.65;
    static final double LOW_MOTION_THRESHOLD = 2.2, MAX_LANE_RISK = .76;
    private final long[] blockedUntil = new long[LANES];
    private final byte[] mask = new byte[GRID_W * GRID_H];
    private final int[] queue = new int[GRID_W * GRID_H];

    static final String MODE_KEY = "navigation_mode",
            RADIUS_KEY = "circle_radius",
            GAIN_KEY = "camera_gain",
            REVERSE_KEY = "camera_reverse";

    enum Mode {
        SMART("Smart"),
        CIRCLE("Circle"),
        // Preserve the published selection and tuning keys across releases.
        HYBRID_020("Hybrid");

        boolean adaptive() {
            return this == HYBRID_020;
        }

        String key(String key) {
            return adaptive() ? "hybrid020_" + key : key;
        }

        static boolean retired(String saved) {
            return "HYBRID".equals(saved) || "ADAPTIVE".equals(saved);
        }

        // Copy only explicitly saved values, leaving Circle and newer Hybrid tuning intact.
        static Map<String, Object> migrateTuning(String saved, Map<String, ?> stored) {
            Map<String, Object> changes = new HashMap<>();
            if (!retired(saved)) return changes;
            String prefix = "ADAPTIVE".equals(saved) ? "adaptive_" : "";
            for (String key : new String[] {RADIUS_KEY, GAIN_KEY, REVERSE_KEY}) {
                String dest = HYBRID_020.key(key);
                if (stored.containsKey(dest)) continue;
                Object value = stored.get(prefix + key);
                if (key.equals(REVERSE_KEY) ? value instanceof Boolean : value instanceof Integer)
                    changes.put(dest, value);
            }
            return changes;
        }

        // Keep comparisons between planners independent, with no rewrite
        // of existing SQLite rows or the selected mode in preferences.
        String scoreKey() {
            return adaptive() ? "HYBRID_023" : name();
        }

        static boolean archivedScore(String id) {
            return retired(id) || HYBRID_020.name().equals(id);
        }

        // Never apply selection migration to score history.
        static String scoreLabel(String id) {
            if ("HYBRID".equals(id)) return "Hybrid 0.18 (archived)";
            if ("ADAPTIVE".equals(id)) return "Hybrid 0.19 (archived)";
            if (HYBRID_020.name().equals(id)) return "Hybrid 0.20–0.22 (archived)";
            if (HYBRID_020.scoreKey().equals(id)) return "Hybrid 0.23";
            for (Mode mode : values()) if (mode.scoreKey().equals(id)) return mode.label;
            return "Unknown mode";
        }

        int radius() {
            return adaptive() ? 60 : CirclePlan.DEFAULT_RADIUS;
        }

        int gain() {
            return adaptive() ? 80 : CirclePlan.DEFAULT_GAIN;
        }

        final String label;

        Mode(String label) {
            this.label = label;
        }

        static Mode parse(String s) {
            if (retired(s)) return HYBRID_020;
            for (Mode m : values()) if (m.name().equals(s)) return m;
            return SMART;
        }
    }

    static float stickRadius(GameLayout screen, boolean longPull) {
        // Leave space for system edges even on a narrow landscape viewport.
        return longPull ? Math.min(screen.h * .24f, screen.w * .18f) : screen.h * .072f;
    }

    static float cameraEnd(float drag) {
        return Math.max(.36f, Math.min(.94f, .66f + drag));
    }

    enum State {
        APPROACH,
        ENTER,
        COUNTDOWN,
        RUN,
        RETURN,
        REWARDS
    }

    enum Kind {
        WAIT,
        STOP,
        TAP,
        MOVE,
        TURN
    }

    static final class Action {
        final Kind kind;
        final float x, y, yaw;
        final long ms;
        final String reason;

        Action(Kind kind, float x, float y, long ms, String reason) {
            this(kind, x, y, ms, reason, 0);
        }

        Action(Kind kind, float x, float y, long ms, String reason, float yaw) {
            this.yaw = yaw;
            this.kind = kind;
            this.x = x;
            this.y = y;
            this.ms = ms;
            this.reason = reason;
        }
    }

    private static Action delay(long ms) {
        return new Action(Kind.WAIT, 0, 0, ms, null);
    }

    private static Action stop(String why) {
        return new Action(Kind.STOP, 0, 0, 0, why);
    }

    private static Action move(float x, float y, long ms) {
        return new Action(Kind.MOVE, x, y, ms, null);
    }

    private static Action turn(int side, long ms, float fraction) {
        return new Action(Kind.TURN, side, fraction, ms, null);
    }

    private final Template start, menu, running, lobby;
    State state = State.APPROACH;
    private long since;
    private int missing, runX = -1, runY;
    private boolean approached;
    final Mode mode;
    private final CirclePlan circle;
    private final AdaptivePlan adaptive;
    private boolean cameraMoved;
    private final RunTelemetry telemetry;
    private final HybridProgress progress;
    private RunTelemetry.Result completed;
    private long lastTap;
    private int taps;
    private boolean rewardsSeen, returned;

    boolean allowLargeLabel() {
        return progress != null && state == State.RUN && measuredSize >= 800;
    }

    boolean needsHud() {
        return (state != State.APPROACH || returned) && state != State.ENTER;
    }

    private long correctedAt;
    private int deflections;

    RunTelemetry.Result takeResult() {
        RunTelemetry.Result r = completed;
        completed = null;
        return r;
    }

    private void completeRun() {
        if (completed == null) completed = telemetry.finish(mode);
    }

    RunEngine(Template start, Template menu, Template running, Template lobby, long now) {
        this(
                start,
                menu,
                running,
                lobby,
                now,
                Mode.SMART,
                CirclePlan.DEFAULT_RADIUS,
                CirclePlan.DEFAULT_GAIN);
    }

    RunEngine(
            Template start,
            Template menu,
            Template running,
            Template lobby,
            long now,
            Mode mode,
            int radius,
            int gain) {
        this.mode = mode;
        circle = new CirclePlan(radius, gain);
        progress = mode == Mode.HYBRID_020 ? new HybridProgress() : null;
        adaptive = mode.adaptive() ? new AdaptivePlan(progress) : null;
        telemetry = new RunTelemetry(progress != null);
        this.start = start;
        this.menu = menu;
        this.running = running;
        this.lobby = lobby;
        since = now;
    }

    private void change(State next, long now) {
        state = next;
        since = now;
        missing = 0;
        if (next == State.APPROACH) approached = false;
    }

    Action step(int[] px, int size, long now) {
        return step(px, size, -1, -1, now);
    }

    // Button and heading may have different text scales even on the same panel.
    // Only build the small variants needed by this session, never during navigation.
    private final Scales headings = new Scales(16), buttons = new Scales(6);

    private static final class Scales {
        final int margin;
        final Template[] cache;

        Scales(int margin) {
            this.margin = margin;
            cache = new Template[(2 * margin + 1) * 3];
        }

        // Try widths within ~10% of the reference. At this resolution a one-pixel
        // difference in text height matters even if the width is unchanged.
        void refine(int[] px, Template ref, int cx, int cy, int minW, int maxW, Match best) {
            int from = Math.max(ref.w - margin, minW), to = Math.min(ref.w + margin, maxW);
            for (int w = from; w <= to; w++) {
                for (int h = ref.h - 1; h <= ref.h + 1; h++) {
                    if (w == ref.w && h == ref.h) continue; // Already checked at full range.
                    int index = (w - ref.w + margin) * 3 + h - ref.h + 1;
                    if (cache[index] == null) cache[index] = ref.scaled(w, h);
                    int x = cx - w / 2, y = cy - h / 2;
                    search(px, cache[index], x - 2, y - 3, x + 2, y + 3, best);
                }
            }
        }
    }

    // Estimate the bounds of the outlined text on the white panel. The bounds
    // only narrow the search. The complete phrase still has to match.
    private double scaledHeading(int[] px, int cx) {
        Match best = new Match();
        int top = (int) (.17 * HEIGHT), end = (int) (.34 * HEIGHT);
        int left = WIDTH, right = 0;
        for (int y = top; y <= end; y++) {
            int ink = 0, first = WIDTH, last = 0;
            if (y < end) {
                for (int x = cx - 93; x <= cx + 93; x++) {
                    int c = px[y * WIDTH + x];
                    if (r(c) < 165 && g(c) < 165 && b(c) < 165) {
                        first = Math.min(first, x);
                        last = x;
                        ink++;
                    }
                }
            }
            if (ink >= 15) {
                left = Math.min(left, first);
                right = Math.max(right, last);
                continue;
            }
            int width = right - left + 1;
            if (y - top >= 7 && y - top <= 18 && Math.abs(left + right - 2 * cx) <= 10) {
                headings.refine(
                        px, menu, (left + right) / 2, (top + y) / 2, width - 3, width + 3, best);
            }
            top = y + 1;
            left = WIDTH;
            right = 0;
        }
        return best.score;
    }

    private boolean greenFill(int[] px, Match button) {
        int green = 0;
        for (int y = 3; y < start.h - 3; y += 2)
            for (int x = 3; x < start.w - 3; x += 2) {
                int c = px[(button.y + y) * WIDTH + button.x + x];
                if (g(c) > 150 && g(c) > r(c) + 65 && g(c) > b(c) + 75) green++;
            }
        return green >= 75;
    }

    private static boolean confirmed(double button, double title) {
        return button >= .72 && (title >= .78 || (title >= .72 && button >= .86));
    }

    // Both calibration and gesture dispatch must verify the same pair on fresh pixels.
    private Match entrance(int[] px) {
        Match button = match(px, start, .39, .62, .62, .85);
        if (button.score < .55) return null; // Candidate only. Never authorizes a tap.
        double title = match(px, menu, .32, .17, .69, .34).score;
        if ((button.score < CONF || title < .78) && !greenFill(px, button)) return null;
        if (!confirmed(button.score, title)) {
            if (button.score < .86) {
                int cx = button.x + start.w / 2, cy = button.y + start.h / 2;
                buttons.refine(px, start, cx, cy, 0, WIDTH, button);
            }
            if (button.score < .72) return null;
            if (title < .78)
                title = Math.max(title, scaledHeading(px, button.x + button.pattern.w / 2));
            if (!confirmed(button.score, title)) return null;
        }
        button.score = Math.min(button.score, title);
        return button;
    }

    private Action startTap(int[] px, long now) {
        Match button = entrance(px);
        if (button == null) return null;
        lastTap = now;
        taps++;
        return new Action(
                Kind.TAP,
                (button.x + button.pattern.w / 2f) / WIDTH,
                (button.y + button.pattern.h / 2f) / HEIGHT,
                90,
                null);
    }

    static boolean rewardsVisible(int[] px) {
        // Port the AHK dimming check to the mobile snow band. Use only after
        // repeated HUD loss. The game dismisses rewards without a tap.
        int dim = 0;
        for (int y = 193; y < 259; y += 7)
            for (int x = 444; x < 574; x += 10) {
                int c = px[y * WIDTH + x];
                int v = (r(c) + g(c) + b(c)) / 3;
                if (v >= 74 && v <= 149) dim++;
            }
        return dim >= 93;
    }

    private static boolean counting(int[] px) {
        // Outlined white number at center, replaced by green GO.
        int dark = 0, white = 0, green = 0;
        for (int y = 92; y <= 111; y++)
            for (int x = 322; x <= 356; x++) {
                int c = px[y * WIDTH + x];
                if (Math.max(r(c), Math.max(g(c), b(c))) < 100) dark++;
                if (Math.min(r(c), Math.min(g(c), b(c))) > 218) white++;
                if (g(c) > 200 && g(c) > r(c) + 33 && g(c) > b(c) + 45) green++;
            }
        return dark >= 9 && white >= 35 && green < 30;
    }

    Action step(int[] px, int size, int seconds, long points, long now) {
        boolean inRun = arenaVisible(px);
        long age = now - since;
        switch (state) {
            case APPROACH:
                if (inRun) {
                    if (!returned || !RunTelemetry.startingClock(seconds))
                        return stop("Already in arena");
                    change(State.COUNTDOWN, now);
                    return delay(COUNTDOWN);
                }
                taps = 0;
                Action tap = startTap(px, now);
                if (tap != null) {
                    change(State.ENTER, now);
                    return tap;
                }
                if (age > APPROACH_LIMIT) return stop("No Start Run");
                // The entrance panel can be brief. Respect the service's capture
                // floor, but leave room for processing after the backward step.
                if (approached) return delay(progress != null ? 275 : 400);
                approached = true;
                return move(0, 1, 550);
            case ENTER:
                if (inRun) {
                    change(State.COUNTDOWN, now);
                    return delay(COUNTDOWN);
                }
                if (age > TELEPORT_LIMIT) return stop("No arena");
                if (taps < 3 && now - lastTap >= 1500) {
                    Action retry = startTap(px, now);
                    if (retry != null) return retry;
                }
                return delay(400);
            case COUNTDOWN:
                if (age < COUNTDOWN) return delay(COUNTDOWN - age);
                if (!inRun) return age > 6000 ? stop("Lost arena") : delay(360);
                if (age < 4300
                        && (RunTelemetry.startingClock(seconds) || seconds < 0)
                        && counting(px)) return delay(360);
                change(State.RUN, now);
                telemetry.reset(now);
                circle.reset();
                if (adaptive != null) adaptive.reset();
                cameraMoved = false;
                correctedAt = now - 5000;
                deflections = 0;
                rewardsSeen = returned = false;
                resetNavigation(now);
                // Use the first eligible screenshot instead of waiting for another.
                break;
            case RUN:
                if (!inRun) {
                    // The button slides out before the score. Read the final
                    // strip on the first two missing frames, with no gesture.
                    if (missing <= 1 && (seconds == 0 || seconds < 0 && telemetry.atZero()))
                        telemetry.update(now, seconds, points);
                    if (missing == 1 && telemetry.atZero()) completeRun();
                    previous = null;
                    if (adaptive != null) adaptive.forgetMotion();
                    sparseSince = -1;
                    moved = false;
                    stuck = 0;
                    escapeStage = 0;
                    steerValid = false;
                    lastLane = -1;
                    emptyFrames = blindTurns = 0;
                    if (++missing >= 4) {
                        change(State.RETURN, now);
                        if (telemetry.atZero()) completeRun();
                    }
                    return delay(380);
                }
                missing = 0;
                break;
            case RETURN:
            case REWARDS:
                // A temporary overlay can hide End Run. Reacquire the same run
                // without resetting its clock or replaying the entrance.
                if (inRun) {
                    // A transition can fall between screenshots. A completed
                    // run, a reward screen and a fresh starting clock distinguish a new
                    // arena from reacquiring a briefly hidden End Run button.
                    if (state == State.REWARDS
                            && rewardsSeen
                            && (telemetry.atZero() || (telemetry.playedFullRun() && size == 0))
                            && RunTelemetry.startingClock(seconds)) {
                        completeRun();
                        change(State.COUNTDOWN, now);
                        return delay(COUNTDOWN);
                    }
                    missing = 0;
                    if (telemetry.expired(now))
                        return age > RETURN_LIMIT ? stop("Run did not end") : delay(500);
                    change(State.RUN, now);
                    lastReroute = now;
                    break;
                }
                if (state == State.RETURN) {
                    if (++missing >= 4) change(State.REWARDS, now);
                    return delay(500);
                }
                if (rewardsVisible(px)) {
                    if (!rewardsSeen && match(px, lobby, .49, .76, .66, .99).score >= .76) {
                        rewardsSeen = true;
                        if (telemetry.playedFullRun()) completeRun();
                    }
                    if (age > RETURN_LIMIT) return stop("Rewards still visible");
                    return delay(360);
                }
                if ((rewardsSeen || age >= REWARD_WAIT)
                        && match(px, lobby, .49, .76, .66, .99).score >= .76) {
                    completeRun();
                    returned = true;
                    taps = 0;
                    Action ready = startTap(px, now);
                    if (ready != null) {
                        change(State.ENTER, now);
                        return ready;
                    }
                    change(State.APPROACH, now);
                    return delay(200);
                }
                return age > RETURN_LIMIT ? stop("Lobby not confirmed") : delay(600);
        }
        telemetry.update(now, seconds, points);
        if (telemetry.expired(now)) {
            change(State.RETURN, now);
            return delay(500);
        }
        if (telemetry.atZero()) return delay(telemetry.finishDelay(now));
        frameSize = size;
        if (progress != null) {
            progress.observe(now, points, size, measuredSize, sizeSeenAt);
            if (!progress.accepted) frameSize = -1;
        }
        long elapsed = telemetry.routeTime(now);
        Action a = navigate(px, now, elapsed);
        if (telemetry.finalSeconds(now) && a.kind == Kind.MOVE && a.y < 0) {
            long ms = telemetry.strokeDuration(now);
            // Preserve the arc's angular speed when fitting the last forward
            // strokes to the clock. Escape gestures have their own turn angle.
            float yaw = adaptive != null && a.y == -1 ? a.yaw * ms / a.ms : a.yaw;
            return new Action(a.kind, a.x, a.y, ms, a.reason, yaw);
        }
        return a;
    }

    static final class Template {
        final int w, h, n;
        final int[] p;
        final double mean, variance;

        Template(int w, int h, int[] p) {
            this.w = w;
            this.h = h;
            this.p = p;
            int sum = 0, squares = 0, count = 0;
            for (int j = 0; j < h; j += 2)
                for (int i = 0; i < w; i += 2) {
                    int a = p[j * w + i];
                    for (int sh = 0; sh <= 16; sh += 8) {
                        int u = (a >> sh) & 255;
                        sum += u;
                        squares += u * u;
                        count++;
                    }
                }
            n = count;
            mean = (double) sum / n;
            variance = Math.max(0, squares - sum * mean);
        }

        // Bilinear sampling shared by Android and the desktop replay checks.
        Template scaled(int width, int height) {
            int[] scaled = new int[width * height];
            for (int y = 0; y < height; y++) {
                float v = Math.max(0, (y + .5f) * h / height - .5f);
                int top = (int) v * w, bottom = Math.min((int) v + 1, h - 1) * w;
                for (int x = 0; x < width; x++) {
                    float u = Math.max(0, (x + .5f) * w / width - .5f);
                    int left = (int) u, right = Math.min(left + 1, w - 1);
                    int a = mix(p[top + left], p[top + right], u - left);
                    int b = mix(p[bottom + left], p[bottom + right], u - left);
                    scaled[y * width + x] = mix(a, b, v - (int) v);
                }
            }
            return new Template(width, height, scaled);
        }

        private static int mix(int a, int b, float weight) {
            int color = 0xff000000;
            for (int shift = 0; shift <= 16; shift += 8) {
                int l = (a >> shift) & 255, r = (b >> shift) & 255;
                color |= Math.round(l + (r - l) * weight) << shift;
            }
            return color;
        }

        // Same normalized cross-correlation and absolute-error penalty as V0.12.
        double score(int[] px, int x, int y) {
            int sum = 0, squares = 0, dot = 0, err = 0;
            for (int j = 0; j < h; j += 2)
                for (int i = 0; i < w; i += 2) {
                    int a = p[j * w + i], b = px[(y + j) * WIDTH + x + i];
                    for (int sh = 0; sh <= 16; sh += 8) {
                        int u = (a >> sh) & 255, v = (b >> sh) & 255;
                        sum += v;
                        squares += v * v;
                        dot += u * v;
                        err += Math.abs(u - v);
                    }
                }
            double denom = Math.sqrt(variance * Math.max(0, squares - (double) sum * sum / n));
            return denom < 1 ? -1 : (dot - mean * sum) / denom - err / (n * 255.0) * .35;
        }
    }

    private static class Match {
        double score = -1;
        int x, y;
        Template pattern;
    }

    private static Match match(
            int[] px, Template t, double l, double top, double r, double bottom) {
        Match best = new Match();
        search(
                px,
                t,
                (int) (l * WIDTH),
                (int) (top * HEIGHT),
                (int) (r * WIDTH) - t.w,
                (int) (bottom * HEIGHT) - t.h,
                best);
        return best;
    }

    private static void search(
            int[] px, Template t, int left, int top, int lastX, int lastY, Match best) {
        for (int y = top; y <= lastY; y++) {
            for (int x = left; x <= lastX; x++) {
                double score = t.score(px, x, y);
                if (score > best.score) {
                    best.score = score;
                    best.pattern = t;
                    best.x = x;
                    best.y = y;
                }
            }
        }
    }

    private static final int RUN_X = 409, RUN_Y = 71;

    GameLayout hudLayout(GameLayout ui, int[] px) {
        int dx = runX - RUN_X, dy = runY - RUN_Y;
        if ((dx == 0 && dy == 0)
                || Math.abs(dx) > 12
                || Math.abs(dy) > 12
                || running.score(px, runX, runY) < CONF) return ui;
        return new GameLayout(ui.x + ui.w * dx / WIDTH, ui.y + ui.h * dy / HEIGHT, ui.w, ui.h);
    }

    // Calibration never authorizes a tap. startTap still requires both title and button.
    double layoutScore(int[] px) {
        Match run = match(px, running, .55, .18, .72, .32);
        double arena = run.score;
        if (arena > .76 || state == State.RUN || state == State.COUNTDOWN) {
            // The same button can correlate under two slightly different scales.
            // Break near ties using the button position relative to the reference HUD.
            // Keep the normal search bounds for devices with their own UI offsets.
            double displacement = Math.abs(run.x - RUN_X) + Math.abs(run.y - RUN_Y);
            return arena - Math.min(.095, displacement * .016);
        }
        Match button = entrance(px);
        if (button != null) return Math.max(arena, button.score);
        return Math.max(arena, match(px, lobby, .49, .76, .66, .99).score);
    }

    boolean needsCalibration(Action a) {
        return state == State.APPROACH && a.kind == Kind.WAIT
                || (state == State.RUN && missing > 0)
                || (state == State.COUNTDOWN && a.kind == Kind.WAIT && a.ms < COUNTDOWN)
                || state == State.ENTER && a.kind == Kind.WAIT;
    }

    void invalidateLayout() {
        runX = -1;
        previous = null;
        stuck = 0;
        if (adaptive != null) adaptive.forgetMotion();
    }

    private boolean arenaVisible(int[] px) {
        // Recheck the cached position against fresh pixels every time.
        if (runX >= 0 && running.score(px, runX, runY) >= CONF) return true;
        Match run = match(px, running, .55, .18, .72, .32);
        if (run.score < CONF) return false;
        runX = run.x;
        runY = run.y;
        return true;
    }

    private int[] previous = null;
    private boolean moved = false, steerValid = false;
    private int stuck = 0,
            lastLane = -1,
            escapeStage = 0,
            escapeSide = 1,
            searchSide = 1,
            emptyFrames = 0;
    private float lastSteer = 0;
    private final int[] counts = new int[7];
    private int progressAnchor = -1, progressSamples = 0, barPending = -1;
    private long lastGrowth = 0, escapeGraceUntil = 0;
    private int escapeCount = 0;
    private long lastRouteTurn = 0;
    // Native-resolution, locally matched HUD glyphs. No OCR service or new permissions.
    private int measuredSize = -1, frameSize = -1, pendingSize = -1;
    private long sizeSeenAt = 0;
    // A verified increase in the HUD size makes an already safe route worth keeping.
    // Do not infer productivity from a changing camera or a progress-bar animation.
    private int paceAnchor = -1;
    private long paceAnchorAt = 0, productiveUntil = 0;
    private long sparseSince = -1;
    private int sparseSize;
    private static final long PACE_WINDOW_MS = 3000, PRODUCTIVE_HOLD_MS = 1800;
    private static final int PACE_MIN_GAIN = 20;

    private boolean productive(long now) {
        return sizeFresh(now) && now < productiveUntil;
    }

    private void updatePace(int size, long now) {
        if (paceAnchor < 0 || now - paceAnchorAt > PACE_WINDOW_MS) {
            paceAnchor = size;
            paceAnchorAt = now;
            return;
        }
        if (size - paceAnchor >= PACE_MIN_GAIN) {
            // Never use an apparent one-frame OCR jump as evidence of a good route.
            if (now - paceAnchorAt >= 650) {
                productiveUntil = now + PRODUCTIVE_HOLD_MS;
            }
            paceAnchor = size;
            paceAnchorAt = now;
        }
    }

    private static final long SIZE_FRESH_MS = 3200;
    static final int OCR_W = 195, OCR_H = 26;
    private static final double OPEN_RISK = .36;

    private void resetNavigation(long now) {
        previous = null;
        sparseSince = -1;
        moved = false;
        steerValid = false;
        stuck = 0;
        lastLane = -1;
        escapeStage = 0;
        escapeSide = 1;
        searchSide = 1;
        emptyFrames = 0;
        lastSteer = 0;
        progressAnchor = -1;
        progressSamples = 0;
        barPending = -1;
        lastGrowth = lastReroute = now;
        Arrays.fill(failedUntil, 0L);
        failureIndex = blindTurns = 0;
        barSeenAt = -1;
        escapeGraceUntil = 0;
        escapeCount = 0;
        lastRouteTurn = 0;
        measuredSize = frameSize = pendingSize = -1;
        sizeSeenAt = 0;
        paceAnchor = -1;
        paceAnchorAt = productiveUntil = 0;
        Arrays.fill(blockedUntil, 0L);
    }

    // Keep a bounded set of candidates per lane, so a noisy patch on one
    // side cannot evict all the alternatives on the other side.
    static final int PER_LANE = 12;

    static final class Candidate {
        int x, base, lane, type;
        double relativeSize;
        long cell;
        float direction;
        double value;
    }

    static final class Target {
        int lane, base;
        float direction;
        double score;
    }

    static final class Scene {
        final double[] risk = new double[LANES], loot = new double[LANES];
        final int[] count = new int[LANES], farCount = new int[LANES];
        final Candidate[] items = new Candidate[LANES * PER_LANE];
        final Target best = new Target();
        final ArenaGuide guide = new ArenaGuide();
        int confirmedCm;
        double growth, ahead;
        int snowman;
        int n;

        Scene() {
            for (int i = 0; i < items.length; i++) items[i] = new Candidate();
        }

        void reset(double growth) {
            this.growth = growth;
            confirmedCm = -1;
            guide.clear();
            snowman = 0;
            Arrays.fill(risk, 0);
            Arrays.fill(loot, 0);
            Arrays.fill(count, 0);
            Arrays.fill(farCount, 0);
            n = 0;
            ahead = best.score = 0;
        }

        void offer(int x, int base, double value, int type, double relativeSize) {
            float d = directionFor(x);
            int lane = laneFor(d);
            if (risk[lane] >= MAX_LANE_RISK || value < .65) return;
            Candidate item;
            if (count[lane] >= PER_LANE) {
                item = null;
                for (int i = 0; i < n; i++) {
                    Candidate candidate = items[i];
                    if (candidate.lane == lane && (item == null || candidate.value < item.value))
                        item = candidate;
                }
                if (item == null || item.value >= value) return;
                loot[lane] -= item.value;
                if (item.base < 138) farCount[lane]--;
            } else {
                item = items[n++];
                count[lane]++;
            }
            item.type = type;
            item.relativeSize = relativeSize;
            item.x = x;
            item.base = base;
            // A 12 by 5 grid in the analysis image. Adjacent fragments of
            // one ribbon should not each earn a separate route bonus.
            item.cell = 1L << (x / 57 + 12 * (base / 42));
            item.lane = lane;
            item.direction = d;
            item.value = value;
            loot[lane] += value;
            if (base < 138) farCount[lane]++;
        }
    }

    private final Scene sceneBuffer = new Scene();

    static int laneFor(float d) {
        return Math.max(0, Math.min(LANES - 1, Math.round((d + 1) * (LANES - 1) / 2f)));
    }

    private static float laneDirection(int lane) {
        return lane * 2f / (LANES - 1) - 1f;
    }

    private static float directionFor(int x) {
        return Math.max(-1f, Math.min(1f, (x - WIDTH / 2f) / (WIDTH * .37f)));
    }

    static int r(int c) {
        return (c >> 16) & 255;
    }

    static int g(int c) {
        return (c >> 8) & 255;
    }

    static int b(int c) {
        return c & 255;
    }

    private static boolean cyan(int c) {
        int r = r(c), g = g(c), b = b(c);
        return g > 140 && b > 150 && g - r > 28 && b - r > 35 && Math.abs(b - g) < 85;
    }

    // Font masks (12 x 16) learned from the supplied video, not from game memory.
    // Template order is Size:cm0123456789.
    private static final String[][] GLYPH_HEX = {
        {
            "fff0000000000000707feffef80fc03fe03f00ffffffe0e0",
            "0f03fe7feffcf04f00fc07f81fe03f00f60f7ffffeffc0e0",
            "fff0000000000000707feffef80fc03fe03f00f7ffffe0e0",
            "0f03fe7feffcf04f00fc07f81fe03f00f60f7ffffeffc1f0",
            "0f03fe7feffcf04f00fc07f83fe03f00f60f7ffffe7fc1f0",
            "0f03fe7feffcf04f00fc07f81fe07f00f60f7ffffe7fc1f0",
            "fff0000000000000f03feffcf04fc07f807f00f7ffffe1e0",
            "0f03fe7feffcf04f00fc07f81fe03f00f60f7ffffeffc0f0",
            "ffb0000000000000607feffef80fc03fe03f00f7ffffe0e0",
            "0703fe7feffef80f80fc07fc3fe03f00f60f7ffffeffc0e0",
            "0703fe7feffef80f80fc07fc1fe03f00f60f7ffffeffc0e0",
            "0703fe7feffef80f80fc07fc3fe03f00f40f7ffffeffc0e0",
            "0703fe7feffef80f80fc07fc3fe03f00f60f7ffffe7fc0e0",
            "0703fe7feffef80f80fc07fc3fe03f00f60f7ffffe7fc060",
            "7ff0000000000000707feffef80fc03fe03f01f7ffffe0e0",
            "0f03fe7feffcf04f00fc07f81fe07f00f60f7ffffeffc1f0"
        },
        {
            "3ffffffff07c0003ff3ff3ff3ff3ff3ff3ff3ff3ff3ff3ff",
            "3fcffffff3e0000fffffffffffffffffffffffffffffffff",
            "fff0000003fcffffff3e0fffffffffffffffffffffffffff",
            "ffcffffff3e0000fffffffffffffffffffffffffffffffff",
            "3fcffffff0600003ff3ff3ff3ff3ff3ff3ff3ff3ff3ff3ff",
            "3fcffffff07c0003ff3ff3ff3ff3ff3ff3ff3ff3ff3ff3ff",
            "3ffffffff0600003ff3ff3ff3ff3ff3ff3ff3ff3ff3ff3ff",
            "3ffffffff07c0003ff3ff3fffff3ff3ff3ff3ff3ff3ff3ff",
            "3ffffffff0600003fffff3fffff3ff3ff3ff3ff3ff3ff3ff"
        },
        {
            "fff000000000000000000ffffffffe1f81f83f0fe0ffffff",
            "7ff7ff7ff7ff07e07c0f81f81f81f03e07e0ffffffffffff",
            "fff000000000000000000ffffff0fe1f81f03f0fe0ffffff",
            "7ff7ff7ff7ff07e07c0f80f80f81f03e07e0ffffffffffff",
            "fff0000000000000000007ff7ff07e07c0f81f07e0ffffff",
            "fff000000000000000000ffffff0fe1f81f83f0fe0ffffff",
            "ffffffffffff3fe0fc1f81f81f83f07e0fe0ffffffffffff",
            "ffffffffffff0fe0fc1f81f01f03e07e0fe0ffffffffffff",
            "ffefffffffff1fe0fc1f81f01f03f07e0fe0ffffffffffff",
            "ffffffffffff8fe0fc0f81f01f03f07e0fe0ffeffeffcff8",
            "ffffffffffff0fe0fc0f81f81f83f07e0fe0ffffffffffff",
            "fff000000000000000000ffffff3fe1f81f83f0fe0ffffff",
            "fff0000000000000000007ff7ff67e0780f01f07e27fffff",
            "7ff7ff7ff7ff0fe07c0f80f80f81f03e07e0ffffffffffff",
            "ffffffffffff1fe0fc1f81f81f83f07e0fe0ffffffffffff"
        },
        {
            "fff0000000000000000000703fc79efffffff007f83fc070",
            "0603fc7fe7fefdff0fffffffffff80f80ffc7fe7fe1fe070",
            "fff0000000000000000000603fc79efffffff007f83fc070",
            "0603fc7fe7fef9ff0fffffffffff80f80ffc7fe7fe1fe030",
            "fff0000000000000000000603fcfdff0fffff80ffc7fe070",
            "0603fc7fe7fef9ff8fffffffffff80f80ffc7fe7fe1fe070",
            "0601f83fc3fc79e70effffffffff007007f83fc3fc1fc070",
            "0701f83fc3fc79e70effffffffff007007f83fc3fc1fc070",
            "0601f81f83fc79e70e70e7ffffff00f00700008004004004",
            "0701f83fc3fc79e70efffffffff7007007f83fc3fc1fc070"
        },
        {
            "fff0000000000000000000f0ffffff0f00000f0ffffff0f0",
            "0f03fcfffffffff3fc0f00000000f03fcfffffffff3fc0f0",
            "0f0ffcfffffffff3fc0f00000000f03fcfffffffff3fc0f0",
            "fff0000000000000000000f03fcfff3fc0000f0ffffff0f0",
            "0030000000000000000000f03fcfff3fc0000f0ffffff0f0",
            "0f0ffcfffffffff3fc0f00000000f0ffcfffffffff3fc0f0",
            "fff0000000000000000000f0ffffff0f0000030ffffff030",
            "0f00000000000000000000f0ffffff0f00000f0ffffff0f0",
            "0f03fcffffffffc3fc0f00000000f03fcfffffffff3fc0f0"
        },
        {
            "fff0000000000000000000303fe7fff80f80f807ff3fe030",
            "fff0000000000000000000301fc7fff8cf80f807ff7fe070",
            "fff0000000000000000000707ffffff00f00f00fff7ff070",
            "0301fe3ff3ff7ff7cef80f80f80f807ce7ff3ff3ff1fe030",
            "0301fc7fe7fe7fff8cf80f80f80f80f8c7ff7fe7fe1fc070",
            "fff0000000000000000000301fc7fff8cf80f807ff7fe030",
            "fff0000000000000000000603fcffff8cf00f00fff7fe060",
            "0301fe3ff3ff7ff7cef80f80f80f807c67ff3ff3ff1fe030",
            "fff0000000000000000000707ff7fff00f00f007ff3ff070",
            "0301fc3fe3fe7ff78cf80f80f80f8078c7ff3fe3fe1fc060",
            "0701fe3ff3ff7fff86f00f00f00f00f867ff7ff7ff1fe030",
            "0701fe7ff7ff7fff86f80f00f00f80f867ff3ff3ff1fe030",
            "0301fc3fe3fe7ff78cf80f80f80f8078c7ff3fe3fe1fc030",
            "0301fc3fe3fe7fff8cf80f80f80f8078c7ff3fe3fe1fc060",
            "fff0000000000000000000607fe7fff80f00f807fe7fe060",
            "fff0000000000000000000707ff7fff00f00f00fff7ff070",
            "fff0000000000000000000703fcffff8cf00f80fff7fe070",
            "0301fc3fe3fe7fff8cf80f80f80f80f8c7ff3fe3fe1fc030"
        },
        {
            "fff000000000000000000c84ffeffec67c67c67c67c67c67",
            "fff000000000000000000e84feefffef7e67e67e67e67e67",
            "fff000000000000000000cc4ffefffe63e63e63e63e63e63",
            "fff000000000000000000c84ffefffe77c63c63c63c63c63",
            "c84feeffeffeffeef7ee7e67e67e67e67e67e67e67e67e67",
            "e84feeffeffefffef7e77e67e67e67e67e67e67e67e67e67",
            "fff000000000000000000c84feeffeef7e67e67e67e67e67",
            "c84fdeffeffefffef7c67c63c63c63c63c63c63c63c63c63",
            "fff000000000000000000c84ffffffc63c63c63c63c63c63",
            "7ff000000000000000000c84ffefffe67c67c67c67c67c63",
            "c84fdeffeffeffeee7c67c67c67c67c67c67c67c67c67c67",
            "c84fdeffeffeffee67e67c67c67c67c67c67c67c67c67c67",
            "c84fdeffeffefffe77e67c67c67c67c67c63c67c67c67c63",
            "fff000000000000000000c84ffefffe63e63e63e63e63e63",
            "fff000000000000000000c84fdefffe77c63c63c63c63c63"
        },
        {
            "fff0000000000000607fe7fef9ff0ff0ff0ff9f7fe7fe060",
            "0f01f83fc7fef9ff0ff0ff0ff0ff0ff0ff9f7fe3fc1f80e0",
            "0401f87fc7fef9ff9ff0ff0ff0ff0ff1ff9f7fe3fc3f8060",
            "0603f87fe7fef9ff9ff0ff0ff0ff0ff9ff9f7fe7fe3f8060"
        },
        {
            "ffffffffffff0ff0ff0ff0ff0ff0ff0ff0ff0ff0ff0ff0ff",
            "fff000000000000fffffffff0ff0ff0ff0ff0ff0ff0ff0ff",
            "ffffffffffff07f07f07f07f07f07f07f07f07f07f07f07f"
        },
        {
            "3ff0000000000000e07fcfff61f01f03e0f81f0fffffffff",
            "0e07fcffefff61f01f01f03e07c0f81f07e0ffffffffffff",
            "fff0000000000000607feffe01e03e07c0f81e07ff7ff7ff",
            "03c0000000000000c0ffcffe01e03e0fc1f83f0fffffffff"
        },
        {
            "7ff7fe7ff7fe03c0780fc0ff0ff01f01f61f7ffffeffc0e0",
            "fff000000000000ffeffeffe0780fc0fe01f01fffeffe0c0",
            "ffe7fe7fe7fc0780f00fc0fe0fe01f01f63e7feffcff80c0",
            "ffe7fe7fe7fc0780f00fc0fe0fe01f01f63f7feffcff80c0",
            "7fe7fe7fe7fc0780f00fc0fe0fe01f01f63e7feffcff80e0",
            "fff000000000000ffeffeffe0f81fc1ff01f01ffffffe1e0"
        },
        {
            "fff0000000000000780781e01e03c07bcfffffffff03c03c",
            "fff00000000000003c0f00f03c03c079c7ffffffff01c01c",
            "bff0000000000000780f01e03c03c073cfffffffff03c03c",
            "03c0780700f01e03c03c03dc79c7fffffffffff01c01c01c",
            "0780f00f01e03c03c03c07bc73cffffffffffff03c03c03c",
            "0380780f00e01e03c03c03dc79cffffffffffff03c03c01c",
            "fff0000000000000780f01e03c03c07bcfffffffff03c03c"
        },
        {
            "fff0000000000003fe3fe3fe7e07fc7ff01f01f7feffe0e0",
            "7fe7fe7fe7fe7807e07fc7fe7ff01f01f63fffeffeff80c0",
            "fff0000000000003fe3fe3fe7f07fc7ff01f01f7feffe0e0",
            "fff00000000000073e7fe7feff07fcfff01f01fffeffe1e0",
            "7fe7fe7fe7fe7807e07fc7fe7fe03f01f43effeffcff81c0"
        },
        {
            "0381ff1fe3fe7c07987fcffefdff8ff8778f7df3fe1fc070",
            "fff0000000000000381fe7fc780ffcffef0ff0f7fe3fe070",
            "0381fe3fe7fcfc0fb0ffcffeffff9ff9ff8ffcf7fe3fc060"
        },
        {
            "fffffffffffff3ff3e03e03e03c07c0780f80f00f01e01e0",
            "fffffffffffff1ff3e03e03e03c03c0780780f00f00f01e0",
            "ffeffffffffff3ff3e03e03c03c0780780780f00f01e01e0",
            "dffffffffffff1ff3e03e03e03c03c0780780f00f00e01e0"
        },
        {
            "fff0000000000000f03fcf9ef1e7fe3fcf0ff0ff9f7fe0f0",
            "0f03fc7fe79e70f79e7fe3fc7fef0ff0ff0ff9f7fe1fc0f0",
            "0f03f87fc79e71e71e7fc3fc7fef1ef0ff0ff9e7fe3fc0e0",
            "fff0000000000000e03f8fbef1e7fc7fcf1ee0ffbeffe0e0"
        },
        {
            "fff0000000000000e03f8fbef0efff7ff00f01e7fc7f81c0",
            "fff0000000000000e07fc7bef0f7ff3ff00f00e3fc7f81c0",
            "3ef0000000000000e07fc7bef0e7ff3ff00e01e3fc7f8180"
        }
    };
    private static final int[][][] GLYPHS = decodeGlyphs();

    private static int[][][] decodeGlyphs() {
        int[][][] result = new int[GLYPH_HEX.length][][];
        for (int i = 0; i < GLYPH_HEX.length; i++) {
            result[i] = new int[GLYPH_HEX[i].length][16];
            for (int j = 0; j < GLYPH_HEX[i].length; j++)
                for (int y = 0; y < 16; y++)
                    result[i][j][y] =
                            Integer.parseInt(GLYPH_HEX[i][j].substring(3 * y, 3 * y + 3), 16);
        }
        return result;
    }

    // The full-resolution phone and a scaled display can produce very different
    // white interiors. Keep the binary reader for crisp edges. For antialiased
    // text, compare the intensity across each glyph, retaining the dark holes
    // that distinguish e.g. 5 and 9. Order is "Size:cm0123456789". Each row
    // stores 8x8 four-bit mean intensities from labeled crops in trials 1–3.
    private static final String[] SOFT_HEX = {
        "6cddded7deda8aa5eec94210aeedc983389bdfea01238dfe9998aefdadeeedc6", // S
        "bbddeddd66778777889aa999ddeefeeeddeffeeeddeffeeeddeefeeecceeeedd", // i
        "ccdddddc89beffec249dffc802aefea429efda307cffd810ceffeb76eeeeeeed", // z
        "5accccb6becaacecdfcaacfeefedddfeefda8897dfb85573beecbbb54adeeec5", // e
        "ccdeddcceeefeeee99abba996677775566787755bbbccbaaeeefeeeedddeeddd", // :
        "38cdddca9dedccdccfc94466deb50011efb50010dfc82255aeedbbcc39ceeeda", // c
        "dccc9bdafedfedeefd9ff9cffa4ee3aff81ed18ff81ed18ff81dd18fe81dc17e", // m
        "3adeeca2aeecceeadea339edee8117eede8107dedea229eeaeeccefb3adeedb3", // 0
        "deefffed99ceffee56adefee46adefee46adefee45adefee46adefee45adefee", // 1
        "7bdeeda5bcbbdefc12018cfd0003beeb0149deb616dfec61aeffec87deeeeeed", // 2
        "bdeefeeb68ceffd803befeb502beeeea0169bdfd00016bfeaa9acefdcdeeedb6", // 3
        "017bc91004cd93102bdb52107eda8982bfebbed7dffeeffdbbccefec0013adc4", // 4
        "9eeeddd9aeec9985bffecb94beeeeeea7889cefd21127cfeaa9acefdceeeeda5", // 5
        "18bdedd87efecba4cffeedb3effeefe9efeaadfdeec54aeeafeaadec2adeeec5", // 6
        "dfeeeffeeecbeffeb943cffb0002dff70015efe4004bfec0018efc7006bec610", // 7
        "6cddddc5cfeaaefbbeebbeea9eeeeee9bedaadebeda33beedec88dfd6cdeedc6", // 8
        "7dedddb4eedaadebeec9adfebeeeeefe4aabcefe03349dfd599adfe99eeedb81", // 9
    };

    private static final byte[][] SOFT = decodeSoft();

    private static byte[][] decodeSoft() {
        byte[][] data = new byte[SOFT_HEX.length][64];
        for (int i = 0; i < data.length; i++)
            for (int j = 0; j < 64; j++)
                data[i][j] = (byte) Character.digit(SOFT_HEX[i].charAt(j), 16);
        return data;
    }

    static int readSizePixels(int[] p) {
        return new SizeReader().read(p);
    }

    // Owned by the analysis worker. No per-frame temporary arrays or bitmaps
    // are needed for OCR on the target display.
    static final class SizeReader {
        private final boolean[] white = new boolean[OCR_W * OCR_H];
        private final int[] col = new int[OCR_W];
        private final int[][] masks = new int[11][16];
        private final int[] intensity = new int[OCR_W * OCR_H];
        private final int[] glyph = new int[64];
        private final int[] left = new int[12], right = new int[12];

        int read(int[] p) {
            if (p.length != intensity.length) return -1;
            for (int i = 0; i < p.length; i++)
                intensity[i] = Math.min(r(p[i]), Math.min(g(p[i]), b(p[i])));
            int nativeRead = decodeSize(intensity, 220, white, col, masks);
            int soft = softRead(190);
            if (nativeRead >= 0 && nativeRead == soft) return nativeRead;
            int alternate = softRead(202);
            if (soft >= 0 && alternate >= 0 && soft != alternate) return -1;
            soft = Math.max(soft, alternate);
            if (alternate >= 0 && nativeRead < 0) return alternate;
            int dim = softRead(175);
            if (dim >= 0 && soft >= 0 && dim != soft) return -1;
            soft = Math.max(soft, dim);
            if (nativeRead >= 0) return soft < 0 || nativeRead == soft ? nativeRead : -1;
            if (soft >= 0) return soft;
            int high = decodeSize(intensity, 190, white, col, masks);
            int low = decodeSize(intensity, 175, white, col, masks);
            return high >= 0 && low >= 0 && high != low ? -1 : Math.max(high, low);
        }

        private int softRead(int threshold) {
            return softRead(threshold, false);
        }

        // A star may cover "Size" while all four digits, the comma and "cm"
        // remain visible. Recover only the complete, right-aligned number.
        int read(int[] pixels, boolean allowLarge) {
            int normal = read(pixels);
            if (normal >= 0 || !allowLarge || pixels.length != intensity.length) return normal;
            int found = -1, votes = 0;
            for (int threshold = 170; threshold <= 220; threshold += 5) {
                int value = softRead(threshold, true);
                if (value < 1000) continue;
                if (found >= 0 && value != found) return -1;
                found = value;
                votes++;
            }
            return votes >= 2 ? found : -1;
        }

        private int softRead(int threshold, boolean large) {
            Arrays.fill(col, 0);
            for (int y = 0; y < OCR_H; y++)
                for (int x = 0; x < OCR_W; x++) if (intensity[y * OCR_W + x] > threshold) col[x]++;
            int n = 0;
            for (int x = large ? 48 : 0; x < OCR_W; ) {
                if (col[x] <= 1) {
                    x++;
                    continue;
                }
                if (n == left.length) return -1;
                left[n] = x;
                while (x < OCR_W && col[x] > 1) x++;
                right[n] = x - 1;
                if (!large || x - left[n] > 1) n++;
            }
            int start = large ? n - 7 : 0;
            if (large) {
                if (start < 0
                        || left[start] < 54
                        || left[start] > 84
                        || left[n - 2] < 139
                        || right[n - 1] < 173
                        || right[n - 1] > 193
                        || left[n - 2] - right[n - 3] < 6
                        || left[n - 2] - right[n - 3] > 17) return -1;
                for (int k = start + 1; k < n - 2; k++) {
                    if (left[k] - right[k - 1] > 9) return -1;
                }
            } else if (n < 8) return -1;
            int size = 0;
            for (int i = start; i < n; i++) {
                int lo = left[i], width = right[i] - lo;
                int top = OCR_H, bottom = -1;
                for (int y = 0; y < OCR_H; y++)
                    for (int x = lo; x <= right[i]; x++)
                        if (intensity[y * OCR_W + x] > threshold) {
                            top = Math.min(top, y);
                            bottom = y;
                            break;
                        }
                int height = bottom - top;
                if (large ? i == start + 1 : n == 12 && i == 6) {
                    if (top < 14 || height > 9 || width > 7) return -1;
                    continue;
                }
                if (width < 2 || height < 8) return -1;
                int k = 0;
                for (int y = 1; y < 16; y += 2)
                    for (int x = 1; x < 16; x += 2) {
                        int at = (top + y * height / 16) * OCR_W + lo + x * width / 16;
                        int sum =
                                intensity[at]
                                        + intensity[at + 1]
                                        + intensity[at + OCR_W]
                                        + intensity[at + OCR_W + 1];
                        glyph[k++] = Math.max(0, Math.min(15, (sum - 256) / 46));
                    }
                // Validate both fixed parts of the label. Each digit has
                // to be a close match and clearly beat its runner-up.
                if ((!large && i < 5) || i >= n - 2) {
                    if (distance(!large && i < 5 ? i : 7 + i - n) > 180) return -1;
                    continue;
                }
                int best = Integer.MAX_VALUE, second = best, digit = -1;
                for (int d = 0; d < 10; d++) {
                    int error = distance(7 + d);
                    if (error < best) {
                        second = best;
                        best = error;
                        digit = d;
                    } else second = Math.min(second, error);
                }
                if (best > 136 || second - best < 25) return -1;
                size = size * 10 + digit;
            }
            return size;
        }

        private int distance(int ch) {
            int sum = 0;
            for (int i = 0; i < glyph.length; i++) sum += Math.abs(glyph[i] - SOFT[ch][i]);
            return sum;
        }
    }

    private static int decodeSize(
            int[] p, int threshold, boolean[] white, int[] col, int[][] masks) {
        Arrays.fill(col, 0);
        for (int y = 0; y < OCR_H; y++)
            for (int x = 0; x < OCR_W; x++) {
                int c = p[y * OCR_W + x];
                boolean ink = c > threshold;
                white[y * OCR_W + x] = ink;
                if (ink) col[x]++;
            }
        int n = 0;
        for (int x = 0; x < OCR_W; ) {
            if (col[x] <= 1) {
                x++;
                continue;
            }
            int lo = x;
            while (x < OCR_W && col[x] > 1) x++;
            int hi = x;
            int top = OCR_H, bot = -1;
            for (int yy = 0; yy < OCR_H; yy++)
                for (int xx = lo; xx < hi; xx++)
                    if (white[yy * OCR_W + xx]) {
                        top = Math.min(top, yy);
                        bot = Math.max(bot, yy);
                    }
            if (bot < top) return -1;
            if (n >= masks.length) return -1;
            int[] glyph = masks[n++];
            Arrays.fill(glyph, 0);
            for (int yy = 0; yy < 16; yy++)
                for (int xx = 0; xx < 12; xx++) {
                    int sy = top + Math.min(bot - top, (int) ((yy + .5) * (bot - top + 1) / 16));
                    int sx = lo + Math.min(hi - lo - 1, (int) ((xx + .5) * (hi - lo) / 12));
                    if (white[sy * OCR_W + sx]) glyph[yy] |= 1 << (11 - xx);
                }
        }
        if (n < 8) return -1;
        int value = 0;
        for (int i = 0; i < n; i++) {
            int start = i < 5 ? i : i >= n - 2 ? 5 + i - (n - 2) : 7,
                    end = i < 5 || i >= n - 2 ? start + 1 : 17;
            int best = 193, second = 193, winner = -1;
            for (int ch = start; ch < end; ch++) {
                int distance = 193;
                for (int[] template : GLYPHS[ch]) {
                    int err = 0;
                    for (int y = 0; y < 16; y++) err += Integer.bitCount(template[y] ^ masks[i][y]);
                    distance = Math.min(distance, err);
                }
                if (distance < best) {
                    second = best;
                    best = distance;
                    winner = ch;
                } else second = Math.min(second, distance);
            }
            if (best > 46 || winner < 0 || (end - start > 1 && second - best < 5)) return -1;
            if (i >= 5 && i < n - 2) value = value * 10 + winner - 7;
        }
        return value;
    }

    private boolean sizeFresh(long now) {
        return measuredSize >= 0 && now - sizeSeenAt <= SIZE_FRESH_MS;
    }

    private void updateSize(long now) {
        if (progress != null) {
            if (frameSize >= 0) {
                if (frameSize < measuredSize) {
                    paceAnchor = -1;
                    productiveUntil = 0;
                }
                acceptSize(now);
            }
            return;
        }
        if (frameSize < 0) {
            pendingSize = -1;
            return;
        }
        // Require two compatible readings to establish (or repair) the anchor.
        // A single inflated initial value used to lock out the rest of the run.
        if (measuredSize < 0 || (!sizeFresh(now) && frameSize < measuredSize)) {
            if (pendingSize < 0 || Math.abs(frameSize - pendingSize) > 35) {
                pendingSize = frameSize;
                return;
            }
            paceAnchor = -1;
            productiveUntil = 0;
        }
        // Ignore small backwards OCR errors; require confirmation for unusually large jumps.
        if (sizeFresh(now) && frameSize < measuredSize) {
            pendingSize = -1;
            return;
        }
        if (measuredSize >= 0
                && frameSize > measuredSize + 35 + Math.min(10, (now - sizeSeenAt) / 1000) * 28) {
            if (pendingSize < 0 || Math.abs(frameSize - pendingSize) > 25) {
                pendingSize = frameSize;
                return;
            }
        }
        pendingSize = -1;
        acceptSize(now);
    }

    private void acceptSize(long now) {
        if (measuredSize < 0 || frameSize > measuredSize) {
            lastGrowth = now;
            escapeCount = 0;
        }
        measuredSize = frameSize;
        sizeSeenAt = now;
        updatePace(frameSize, now);
    }

    private double growthStage(long elapsed, long now) {
        // Keep adapting above 650 cm. A short OCR outage should not suddenly
        // shrink the self mask and turn attached objects into apparent targets.
        double size = measuredSize;
        if (!sizeFresh(now)) {
            double estimate = Math.min(700, elapsed / 135.0);
            // In a slow run the time model can be hundreds of cm ahead of
            // the label. Bound extrapolation from the last trusted reading.
            if (measuredSize >= 0)
                estimate = Math.min(estimate, measuredSize + (now - sizeSeenAt) * .008);
            size = Math.max(size, estimate);
        }
        return size <= 650 ? .82 * size / 650 : Math.min(1, .82 + .18 * (size - 650) / 350);
    }

    /**
     * HUD fill is a progress proxy, not a centimeter reading. Level-up resets count as progress.
     */
    private int progressFill(int[] p) {
        int row = 0;
        for (int y = 74; y <= 80; y++) {
            int n = 0;
            for (int x = 276; x <= 400; x++) if (cyan(p[y * WIDTH + x])) n++;
            counts[row++] = n;
        }
        Arrays.sort(counts);
        // If a combo overlay hides the bar or colors are inconsistent, ignore that sample.
        if (counts[5] - counts[1] > 45) return -1;
        return counts[3];
    }

    private void updateProgress(int[] p, long now) {
        updateSize(now);
        // Bar changes are secondary evidence when the size is unavailable.
        // Require two consistent samples to reduce false progress from combo overlays.
        int q = progressFill(p);
        if (q <= 0) {
            barPending = -1;
            return;
        }
        progressSamples++;
        barSeenAt = now;
        if (progressAnchor < 0) {
            progressAnchor = q;
            barPending = -1;
            return;
        }
        boolean advance = q - progressAnchor >= 3 || (progressAnchor >= 75 && q <= 35);
        if (advance) {
            if (barPending >= 0 && Math.abs(q - barPending) <= 18) {
                progressAnchor = q;
                barPending = -1;
                // A changing bar can be an animation or combo overlay. Do not
                // mask a stall if the current centimeter label is readable.
                if (!sizeFresh(now) || frameSize < 0) {
                    lastGrowth = now;
                    escapeCount = 0;
                }
            } else barPending = q;
        } else barPending = -1;
    }

    /**
     * Low-contrast, cool snow mound candidate. The contrast against nearby bright ground is
     * essential: plain snow, UI white and flat cliffs are not targets. This is a visual
     * approximation, not an actual object or size classification.
     */
    private boolean paleSnow(int[] p, int x, int y) {
        int c = p[y * WIDTH + x], rr = r(c), gg = g(c), bb = b(c);
        if (rr < 208
                || rr > 238
                || gg < 222
                || gg > 248
                || bb < 230
                || bb > 252
                || gg < rr
                || bb < gg
                || bb - rr > 26) return false;
        int bright = 0, total = 0;
        for (int dy = -10; dy <= 10; dy += 10)
            for (int dx = -10; dx <= 10; dx += 10) {
                if (dx == 0 && dy == 0) continue;
                int q = p[(y + dy) * WIDTH + x + dx];
                total++;
                if (r(q) >= 239 && g(q) >= 246 && b(q) >= 250 && r(q) - rr >= 5) bright++;
            }
        return total == 8 && bright >= 3;
    }

    private int objectColor(int c) {
        int r = r(c),
                g = g(c),
                b = b(c),
                hi = Math.max(r, Math.max(g, b)),
                lo = Math.min(r, Math.min(g, b));
        if (hi < 105) return 0;
        if (cyan(c)) return 2;
        if (hi - lo < 74) return 0;
        if (r > g + 28 && r > b + 28) return 1;
        if (g > r + 22 && g > b + 18) return 3;
        if (b > g + 25 && r > g + 15) return 4;
        if (r > 150 && g > 120 && b < Math.min(r, g) - 50) return 5;
        if (hi - lo > 95 && b > r + 35) return 2;
        return 0;
    }

    private static boolean wallColor(int c) {
        int r = r(c), g = g(c), b = b(c);
        return !cyan(c)
                && r < 184
                && g < 209
                && b > r + 9
                && b - g < 75
                && Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) < 100;
    }

    private static boolean trunkColor(int c) {
        int r = r(c), g = g(c), b = b(c);
        return r >= 65 && r <= 205 && r - g >= 28 && g < r * .73 && b < g * .85 && g >= 20;
    }

    // A pickup can be too large to collect yet still traversable. Remember its
    // own pixels only, so cropping at the ball or HUD cannot turn its lower half
    // into an apparent pickup. Never close a lane because of its color or size.
    private final boolean[] oversize = new boolean[GRID_W * GRID_H];

    // Width at each image row, for both the scenery and the pickup scans.
    // The top of a gift or ice block can be well above the ball's white core.
    private final int[] halfSpan = new int[HEIGHT];

    private void projectBall(double growth) {
        double radiusX = 50 + 59 * Math.min(.75, growth) + 10 * Math.max(0, growth - .75);
        double radiusY =
                43 + Math.min(44, 90 * Math.max(0, growth - .17)) + 11 * Math.max(0, growth - .66);
        for (int y = 0; y < GRID_H * 2; y++) {
            double dy = (y - 172) / radiusY;
            halfSpan[y] =
                    Math.abs(dy) >= 1 ? -1 : (int) Math.ceil(radiusX * Math.sqrt(1 - dy * dy));
        }
    }

    private boolean onBall(int x, int y) {
        return Math.abs(x - WIDTH / 2) <= halfSpan[y];
    }

    private static boolean onHud(int x, int y) {
        return (y < 50 && x >= 36 && x <= 208)
                || (y < 100 && x >= 582)
                || (y >= 54 && y <= 88 && x >= 247 && x <= 462);
    }

    // A wide, outlined blue BONUS or COMBO can extend well below the timer.
    // Check the actual component for dark blue lettering. Pale cyan ice lacks
    // this outline. Only inspect the small set of plausible text components.
    private boolean blueBanner(int[] p, int n, int left, int top, int right, int bottom) {
        if (left < 140
                || right > WIDTH - 140
                || top > 92
                || bottom > 134
                || right - left < 38
                || bottom - top < 14
                || n < 65) return false;
        int ink = 0;
        for (int j = 0; j < n; j++) {
            int i = queue[j];
            int c = p[(i / GRID_W) * 2 * WIDTH + (i % GRID_W) * 2];
            if (r(c) < 70 && b(c) > 70 && b(c) > g(c) + 30) ink++;
        }
        return ink * 3 >= n;
    }

    private Scene analyze(int[] p, long elapsed, long now) {
        Scene s = sceneBuffer;
        double growth = growthStage(elapsed, now);
        // Continue widening eligibility above 1000 cm. Never enlarge the self mask
        // on the basis of unconfirmed OCR, or mark excluded items as terrain.
        double capacity = growth;
        if (adaptive != null && measuredSize > 1000)
            capacity += .65 * (1 - Math.exp(-(measuredSize - 1000) / 1000.0));
        s.reset(growth);
        if (progress != null) {
            s.snowman = RewardCues.snowman(p);
            s.confirmedCm = measuredSize;
            s.guide.read(p);
        }
        projectBall(growth);
        Arrays.fill(mask, (byte) 0);
        Arrays.fill(oversize, false);
        // Measure the extent before cropping the target area. A ribbon and
        // its box form one proposal, even when they have different colors.
        for (int gy = 0; gy < GRID_H; gy++)
            for (int gx = 0; gx < GRID_W; gx++) {
                int x = gx * 2, y = gy * 2;
                if (onHud(x, y) || onBall(x, y)) continue;
                if (objectColor(p[y * WIDTH + x]) != 0) mask[gy * GRID_W + gx] = 1;
            }

        for (int idx = 0; idx < mask.length; idx++) {
            if (mask[idx] == 0) continue;
            int head = 0, tail = 0;
            queue[tail++] = idx;
            mask[idx] = 0;
            int minX = GRID_W, maxX = 0, minY = GRID_H, maxY = 0;
            while (head < tail) {
                int j = queue[head++], x = j % GRID_W, y = j / GRID_W;
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
                if (x > 0 && mask[j - 1] != 0) {
                    mask[j - 1] = 0;
                    queue[tail++] = j - 1;
                }
                if (x + 1 < GRID_W && mask[j + 1] != 0) {
                    mask[j + 1] = 0;
                    queue[tail++] = j + 1;
                }
                if (y > 0 && mask[j - GRID_W] != 0) {
                    mask[j - GRID_W] = 0;
                    queue[tail++] = j - GRID_W;
                }
                if (y + 1 < GRID_H && mask[j + GRID_W] != 0) {
                    mask[j + GRID_W] = 0;
                    queue[tail++] = j + GRID_W;
                }
            }
            int w = (maxX - minX + 1) * 2, h = (maxY - minY + 1) * 2;
            double depth = Math.min(1, Math.max(0, (maxY * 2 - 92) / 92.0));
            double limit = (24 + 50 * capacity) * (.78 + .46 * depth);
            if (Math.max(w, h) > 1.42 * limit || tail > 480 + 470 * capacity) {
                for (int j = 0; j < tail; j++) oversize[queue[j]] = true;
            }
        }
        // Only terrain contributes to avoidance. Exclude pixels of the
        // traversable connected components even when they are blue-gray.
        for (int l = 0; l < LANES; l++) {
            int x = Math.round(WIDTH * .5f + laneDirection(l) * WIDTH * .37f);
            int n = 0, walls = 0;
            for (int yy = 100; yy < 159; yy += 3)
                for (int xx = Math.max(0, x - 34); xx < Math.min(WIDTH, x + 35); xx += 3) {
                    if (yy > 137 && Math.abs(xx - WIDTH * .5) < 45 + 54 * growth) continue;
                    n++;
                    if (!oversize[(yy / 2) * GRID_W + xx / 2] && wallColor(p[yy * WIDTH + xx]))
                        walls++;
                }
            double ratio = n == 0 ? 0 : (double) walls / n;
            // Weight wall-like pixels near the ground more heavily than distant cliffs.
            int close = 0, closeN = 0;
            for (int yy = 145; yy <= 190; yy += 3)
                for (int xx = Math.max(0, x - 23); xx < Math.min(WIDTH, x + 24); xx += 3) {
                    if (Math.abs(xx - WIDTH * .5) < 45 + 47 * growth) continue;
                    if (yy > 174 && (xx < 185 || xx > 530)) continue;
                    closeN++;
                    if (!oversize[(yy / 2) * GRID_W + xx / 2] && wallColor(p[yy * WIDTH + xx]))
                        close++;
                }
            double closeRatio = closeN == 0 ? 0 : (double) close / closeN;
            double hazard = Math.max(ratio * 1.12, closeRatio * 1.50);
            // Only ground-facing cliff evidence affects route clearance.
            // A colored tree or present by itself says nothing about collision.
            s.risk[l] = Math.max(s.risk[l], Math.min(.95, hazard));
        }
        // Grow clearance around nearby obstacles without propagating their
        // risk across the entire screen. Compact low-contrast snow stays
        // eligible throughout the run, including as a late fallback.
        for (int i = 0; i < LANES; i++) {
            if (s.risk[i] < .78) continue;
            double margin = (.10 + .26 * growth) * s.risk[i];
            if (i > 0) s.risk[i - 1] = Math.max(s.risk[i - 1], margin);
            if (i + 1 < LANES) s.risk[i + 1] = Math.max(s.risk[i + 1], margin);
        }
        // Include the distant flanks alongside the timer during Hybrid's
        // opening. At larger sizes look above the HUD in every mode.
        // Leave an empty border for the flood fill and exclude the pet row.
        int topRow = growth >= .32 ? 13 : adaptive != null ? 34 : 44;
        for (int gy = topRow; gy <= 94; gy++)
            for (int gx = 19; gx < GRID_W - 19; gx++) {
                int x = gx * 2, y = gy * 2;
                if (onBall(x, y) || onHud(x, y) || oversize[gy * GRID_W + gx]) continue;
                if (y >= 174 && (x < 185 || x > 530)) continue;
                // Color patches touching on a gift or ribbon form one proposal.
                if (objectColor(p[y * WIDTH + x]) != 0) mask[gy * GRID_W + gx] = 1;
                else if (y >= 94 && y <= 180 && paleSnow(p, x, y)) mask[gy * GRID_W + gx] = 6;
            }
        for (int idx = topRow * GRID_W; idx < 95 * GRID_W; idx++) {
            int color = mask[idx];
            if (color == 0) continue;
            int head = 0, tail = 0;
            queue[tail++] = idx;
            mask[idx] = 0;
            int minX = GRID_W,
                    maxX = 0,
                    minY = GRID_H,
                    maxY = 0,
                    sumX = 0,
                    ice = 0,
                    gold = 0,
                    red = 0,
                    lime = 0,
                    brown = 0;
            while (head < tail) {
                int j = queue[head++], x = j % GRID_W, y = j / GRID_W;
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
                sumX += x;
                if (color == 1) {
                    int c = p[y * 2 * WIDTH + x * 2];
                    if (objectColor(c) == 2) ice++;
                    if (trunkColor(c)) brown++;
                    if (adaptive != null) {
                        if (r(c) > 163 && r(c) > g(c) + 72 && b(c) < 135) red++;
                        if (g(c) > 156 && g(c) > r(c) + 42 && b(c) < 137) lime++;
                    }
                    if (r(c) > 195 && g(c) > 145 && b(c) < 140) gold++;
                }
                // The scan leaves an empty one-cell border on every side.
                if (mask[j - 1] == color) {
                    mask[j - 1] = 0;
                    queue[tail++] = j - 1;
                }
                if (mask[j + 1] == color) {
                    mask[j + 1] = 0;
                    queue[tail++] = j + 1;
                }
                if (mask[j - GRID_W] == color) {
                    mask[j - GRID_W] = 0;
                    queue[tail++] = j - GRID_W;
                }
                if (mask[j + GRID_W] == color) {
                    mask[j + GRID_W] = 0;
                    queue[tail++] = j + GRID_W;
                }
            }
            if (tail < 3) continue;
            int w = (maxX - minX + 1) * 2, h = (maxY - minY + 1) * 2;
            int x = sumX * 2 / tail, base = maxY * 2, extent = Math.max(w, h);
            // Thin trunks can be much smaller than the obstacle detector's
            // field of view. Avoid chasing them, leaving nearby pickups eligible.
            if (h >= 12 && h >= w && tail >= 14 && brown * 4 >= tail * 3) continue;
            if (s.snowman != 0 && ice * 2 >= tail && RewardCues.textAt(s.snowman, x, base))
                continue;
            if (color == 1 && blueBanner(p, tail, minX * 2, minY * 2, maxX * 2, base)) continue;
            // Reject gold pickup stars near the score and blue combo text
            // clipped by the HUD. Don't let a ribbon at the mask edge become
            // an apparently independent high-value ice block.
            boolean central = Math.abs(x - WIDTH / 2) < 110;
            if (central && gold * 2 > tail && base < 145) continue;
            if (central && minY * 2 <= 92 && base >= 88 && base <= 109 && ice * 2 >= tail) continue;
            double density = 4.0 * tail / (w * h);
            if (density < .13 || w > h * 5 || h > w * 5) continue;
            if (color == 6
                    && (tail < 4
                            || tail > 115
                            || extent > 29
                            || w > h * 3
                            || h > w * 3
                            || density < .25)) continue;

            // Ground contact is a perspective cue. A large distant blob is
            // less likely to fit than a nearby object of the same pixel size.
            // These are estimates, not game-specific eligibility thresholds.
            double depth = Math.min(1, Math.max(0, (base - 92) / 92.0));
            double limit = (24 + 50 * capacity) * (.78 + .46 * depth);
            double relativeSize = extent / limit;
            if (relativeSize > 1.42 || tail > 480 + 470 * capacity) continue;
            double quality = Math.min(5, Math.sqrt(tail)) * (.82 + .78 * depth);
            quality /= 1 + Math.max(0, relativeSize - .58) * 1.8;
            if (h > w * 2.7 || w > h * 3) quality *= .65;
            if (ice * 2 >= tail) quality *= growth < .20 ? .72 : growth > .48 ? 1.50 : 1.24;
            if (growth < .29 && extent <= 14) quality *= 1.35;
            if (color == 6) quality *= growth < .18 ? 1.30 : growth < .40 ? .82 : .43;
            if (base < 90) {
                if (tail < 4 || extent > 34 || density < .21) continue;
                // Far objects guide route choice, especially as a group.
                quality *= .66;
            } else if (color != 6
                    && halfSpan[base] >= 0
                    && Math.abs(x - WIDTH / 2) < halfSpan[base] + 14) {
                quality *= .65;
            }
            int type = AdaptivePlan.PLAIN;
            if (adaptive != null && color == 1 && tail >= 10) {
                if (red * 8 >= tail && (lime + gold) * 8 >= tail) type = AdaptivePlan.GIFT;
                else if (ice * 2 >= tail) type = AdaptivePlan.ICE;
                else if (gold * 2 >= tail) type = AdaptivePlan.GOLD;
            }
            s.offer(x, base, quality, type, relativeSize);
        }
        return s;
    }

    private boolean available(Scene s, int lane, long now) {
        return blockedUntil[lane] <= now && s.risk[lane] < MAX_LANE_RISK;
    }

    // Score a first pickup, close neighbors swept up with it, and the best
    // distinct follow-up farther up the screen. Never steer to a group mean
    // that falls between two widely separated groups.
    private Target chooseTarget(Scene s, long now, long elapsed) {
        double reach = 22 + 24 * s.growth;
        double future = elapsed >= 86_000 ? .15 : elapsed >= 82_000 ? .38 : .66;
        boolean gaining = productive(now);
        for (int i = 0; i < s.n; i++) {
            Candidate first = s.items[i];
            int lane = first.lane;
            if (!available(s, lane, now)) continue;
            double group = 0, next = 0;
            long followUps = 0;
            for (int j = 0; j < s.n; j++) {
                if (i == j) continue;
                Candidate other = s.items[j];
                if (!available(s, other.lane, now)) continue;
                int dx = Math.abs(first.x - other.x), dy = first.base - other.base;
                if (dx > reach + 58 || Math.abs(lane - other.lane) > 1) continue;
                double value = other.value * (1 - s.risk[other.lane]);
                if (Math.abs(dy) <= 16 && dx <= reach) {
                    group += value * (1 - .45 * dx / reach);
                } else if (dy > 16 && dx < reach + .80 * dy) {
                    double alignment = 1 - .6 * dx / (reach + .80 * dy);
                    next = Math.max(next, value * alignment / (1 + .005 * dy));
                    if (value >= 1.5 && alignment >= .55) followUps |= other.cell;
                }
            }
            // Discount a tempting patch beyond an obstructed intermediate
            // lane. Boundary objects can be harmless, so this is a time cost.
            double crossing = 0;
            int low = Math.min(lane, LANES / 2), high = Math.max(lane, LANES / 2);
            for (int step = low + 1; step < high; step++) {
                crossing = Math.max(crossing, s.risk[step]);
            }
            double d = first.direction;
            // Prefer a line that continues through several independently
            // occupied areas. Leave the immediate pickup in control near time-out.
            int depth = Long.bitCount(followUps & ~first.cell);
            double continuation = future * next * (1 + .20 * Math.min(3, Math.max(0, depth - 1)));
            double score =
                    (first.value + .52 * Math.min(group, 13) + continuation)
                            * Math.pow(1 - s.risk[lane], 1.55)
                            * (1 - .32 * Math.abs(d))
                            * (1 - .57 * crossing);
            // A close pickup at the far edge needs a much sharper course
            // change than a group farther ahead on the same side.
            double urgency = Math.max(0, (first.base - 110) / 78.0);
            score *= 1 - .50 * urgency * Math.abs(d);
            if (elapsed >= 82_000) score *= .74 + .50 * Math.max(0, (first.base - 95) / 93.0);
            if (steerValid) {
                double delta = Math.abs(d - lastSteer);
                score *= 1 - .14 * Math.min(1, delta);
                if (delta < .25 && s.risk[lane] < OPEN_RISK) score *= gaining ? 1.32 : 1.12;
                if (gaining && d * lastSteer < -.18 && lastLane >= 0 && available(s, lastLane, now))
                    score *= .80;
            }
            if (Math.abs(d) < .48) s.ahead = Math.max(s.ahead, score);
            if (score > s.best.score) {
                s.best.lane = lane;
                s.best.base = first.base;
                s.best.direction = first.direction;
                s.best.score = score;
            }
        }
        return s.best.score > 0 ? s.best : null;
    }

    // A one-frame peripheral detection is insufficient reason to turn the
    // camera. Require that a joystick move in this direction came first.
    private boolean shouldTurn(Scene s, Target t, long now) {
        if (!steerValid || Math.abs(t.direction) < .65f || now - lastRouteTurn < 3500) return false;
        if (Math.abs(t.direction - lastSteer) > .29f || t.base >= 150) return false;
        double gain = productive(now) ? 2.45 : TURN_ROUTE_GAIN;
        return s.risk[t.lane] < .48
                && s.farCount[t.lane] >= 3
                && t.score > Math.max(7, s.ahead * gain);
    }

    private double sideValue(Scene s, int side) {
        double score = 0;
        for (int i = 0; i < LANES; i++) {
            if ((side < 0 && i >= LANES / 2) || (side > 0 && i <= LANES / 2)) continue;
            score += (1 - s.risk[i]) * (.75 + Math.min(s.loot[i], 18) / 5.0);
        }
        return score;
    }

    private int openSide(Scene s) {
        double left = sideValue(s, -1), right = sideValue(s, 1);
        if (Math.abs(left - right) < .20) return -escapeSide;
        return left > right ? -1 : 1;
    }

    private long barSeenAt = -1, lastReroute;
    // Screen lanes change when the camera rotates. Keep a few short-lived
    // scene signatures so a turn back into a failed view does not erase it.
    private final int[][] failedViews = new int[4][48];
    private final int[] view = new int[48], failedLane = new int[4];
    private final long[] failedUntil = new long[4];
    private int failureIndex, blindTurns;

    private void recallFailures(int[] p, long now) {
        int n = 0;
        for (int y = 94; y <= 130; y += 12)
            for (int x = 64; x <= 614; x += 50) {
                int red = 0, green = 0, blue = 0;
                for (int dy = -4; dy <= 4; dy += 4)
                    for (int dx = -8; dx <= 8; dx += 8) {
                        int c = p[(y + dy) * WIDTH + x + dx];
                        red += r(c);
                        green += g(c);
                        blue += b(c);
                    }
                view[n++] = ((red / 9) << 16) | ((green / 9) << 8) | (blue / 9);
            }
        for (int i = 0; i < failedUntil.length; i++) {
            if (failedUntil[i] <= now) continue;
            int delta = 0, features = 0;
            for (int j = 0; j < n; j++) {
                int a = view[j], b = failedViews[i][j];
                delta += Math.abs(r(a) - r(b)) + Math.abs(g(a) - g(b)) + Math.abs(b(a) - b(b));
                if (Math.min(r(b), Math.min(g(b), b(b))) < 195) features++;
            }
            if (features >= 5 && delta < 3 * n * 9) {
                int lane = failedLane[i];
                blockedUntil[lane] = Math.max(blockedUntil[lane], failedUntil[i]);
            }
        }
    }

    private void rememberFailure(long now) {
        if (lastLane < 0) return;
        int i = failureIndex++ % failedViews.length;
        failedLane[i] = lastLane;
        failedUntil[i] = now + TARGET_BLOCK_MS;
        System.arraycopy(view, 0, failedViews[i], 0, view.length);
        blockedUntil[lastLane] = failedUntil[i];
    }

    private Action rotate(int side, long now, long duration, float fraction) {
        lastRouteTurn = now;
        sparseSince = -1;
        lastLane = -1;
        moved = false;
        steerValid = false;
        stuck = 0;
        Arrays.fill(blockedUntil, 0L);
        return turn(side, duration, fraction);
    }

    private Action drive(float d, float forward, long duration) {
        blindTurns = 0;
        lastSteer = d;
        lastLane = laneFor(d);
        steerValid = true;
        moved = true;
        return move(d, forward, duration);
    }

    private int openLane(Scene scene, long now) {
        int best = -1;
        double bestCost = Double.MAX_VALUE;
        for (int lane = 0; lane < LANES; lane++) {
            if (blockedUntil[lane] > now || scene.risk[lane] >= .58) continue;
            double cost = scene.risk[lane] + .22 * Math.abs(laneDirection(lane));
            if (laneDirection(lane) * searchSide < 0) cost += .05;
            if (cost < bestCost) {
                bestCost = cost;
                best = lane;
            }
        }
        return best;
    }

    // At a pale boundary the ball may still gain a centimeter at a time.
    // A trickle of growth resets the physical stall watchdog, correctly,
    // but does not make an empty route worth keeping. Only compare actual
    // readings from a sustained sparse view, never elapsed-time estimates.
    private boolean weakRoute(Scene s, long now) {
        if (!moved || s.n > 12 || !sizeFresh(now) || now < escapeGraceUntil) {
            sparseSince = -1;
            return false;
        }
        long occupied = 0;
        for (int i = 0; i < s.n; i++) occupied |= s.items[i].cell;
        if (Long.bitCount(occupied) > 6) {
            sparseSince = -1;
            return false;
        }
        if (sizeSeenAt != now) return false;
        long span = now - sparseSince;
        int gain = measuredSize - sparseSize;
        if (sparseSince < 0 || span > 3800 || gain < 0 || 1000L * gain > 2 * span) {
            sparseSince = now;
            sparseSize = measuredSize;
            return false;
        }
        return span >= 1400
                && (gain > 0 || s.n == 0)
                && now - lastRouteTurn >= 3200
                && !productive(now);
    }

    private Action arc(CirclePlan.Leg leg, float forward) {
        cameraMoved = leg.yaw != 0;
        lastSteer = leg.steer;
        lastLane = laneFor(leg.steer);
        steerValid = moved = true;
        return new Action(Kind.MOVE, leg.steer, forward, leg.ms, null, leg.yaw);
    }

    private Action orbit(Scene s, long now, long elapsed) {
        int center = LANES / 2;
        boolean nearEnd = elapsed >= 86_000;
        boolean earning = telemetry.earning(now);
        boolean lowScore = telemetry.slow(now);
        boolean productive = earning || !lowScore && productive(now);
        boolean jam =
                stuck >= 2 && !earning && (s.n > 0 || s.risk[center] >= OPEN_RISK || stuck >= 3);
        boolean dry =
                adaptive == null
                        && moved
                        && !productive
                        && (lowScore
                                || weakRoute(s, now)
                                || (sizeFresh(now) && now - lastGrowth >= 2500));
        boolean blocked =
                s.risk[center] >= MAX_LANE_RISK || lastLane >= 0 && s.risk[lastLane] >= .84;
        long limit = telemetry.finalSeconds(now) ? 315 : 1000;
        if (progress != null && progress.resample) limit = Math.min(limit, 610);
        if ((jam || blocked || dry) && now - correctedAt >= (jam ? 950 : blocked ? 720 : 2100)) {
            if (adaptive != null) adaptive.forgetMotion();
            rememberFailure(now);
            int side = openSide(s);
            if (now - correctedAt < 3200 && deflections > 0 && !productive) side = -escapeSide;
            searchSide = side;
            int lane = -1;
            double best = -1;
            for (int l = 0; l < LANES; l++) {
                if (l == center || !available(s, l, now)) continue;
                double value =
                        (1 - s.risk[l])
                                * (1 + Math.min(s.loot[l], 22) / 5)
                                * (laneDirection(l) * side > 0 ? 1.3 : 1)
                                * (1 - .18 * Math.abs(laneDirection(l)));
                if (value > best) {
                    best = value;
                    lane = l;
                }
            }
            if (lane >= 0) side = lane < center ? -1 : 1;
            // The camera is turning. Restore a failed lane on the next frame
            // only if the background signature still matches that failed view.
            Arrays.fill(blockedUntil, 0L);
            boolean reverse = jam || lane < 0;
            escapeSide = side;
            correctedAt = lastRouteTurn = now;
            deflections++;
            sparseSince = -1;
            stuck = 0;
            escapeGraceUntil = now + 1000;
            float steer = reverse ? side * .55f : laneDirection(lane);
            // Maintain steering through a camera swipe, even during recovery.
            return arc(
                    circle.avoid(side, steer, reverse, limit),
                    reverse ? .80f : blocked ? -.20f : -.63f);
        }
        if (productive) deflections = 0;
        CirclePlan.Leg leg;
        if (adaptive != null) {
            Target route =
                    adaptive.choose(s, blockedUntil, now, elapsed, steerValid ? lastSteer : 0);
            leg = adaptive.next(circle, s, route, openSide(s), now, elapsed, limit);
        } else leg = circle.next(s.growth, nearEnd, limit);
        if (!available(s, laneFor(leg.steer), now)) {
            int lane = openLane(s, now);
            if (lane < 0) return arc(circle.avoid(escapeSide, escapeSide * .5f, true, limit), .85f);
            return arc(
                    new CirclePlan.Leg(laneDirection(lane), 0, Math.min(450, limit)),
                    blocked ? -.18f : -.75f);
        }
        if (adaptive != null) adaptive.dispatched(s, leg.steer, now);
        return arc(leg, -1);
    }

    private Action navigate(int[] px, long now, long elapsed) {
        long before = lastGrowth;
        updateProgress(px, now);
        boolean grew = lastGrowth > before;
        double motion = moved && previous != null ? motion(px, previous) : -1;
        boolean quiet =
                motion >= 0
                        && (motion < LOW_MOTION_THRESHOLD || (!grew && fixedScenery(px, previous)));
        stuck = quiet && !grew ? stuck + 1 : 0;
        previous = px;
        Scene scene = analyze(px, elapsed, now);
        recallFailures(px, now);
        if (adaptive != null) {
            boolean sparse = weakRoute(scene, now) || sizeFresh(now) && now - lastGrowth >= 2500;
            adaptive.observe(
                    px,
                    telemetry,
                    now,
                    productive(now),
                    sparse,
                    motion,
                    cameraMoved,
                    scene.snowman);
            adaptive.recall(scene, view, now, grew || telemetry.gain(now));
        }
        if (mode != Mode.SMART) return orbit(scene, now, elapsed);
        int center = LANES / 2;
        if (escapeStage == 1) {
            escapeStage = 0;
            escapeGraceUntil = now + 1200;
            return rotate(escapeSide, now, TURN_MS, escapeCount >= 2 ? .29f : .22f);
        }

        boolean blocked = lastLane >= 0 && scene.risk[lastLane] >= .90;
        boolean progressVisible =
                sizeFresh(now)
                        || (progressSamples >= 3 && barSeenAt >= 0 && now - barSeenAt <= 1800);
        double growth = scene.growth;
        long limit = growth < .20 ? EARLY_STALL_MS : growth < .62 ? MID_STALL_MS : 2600;
        boolean dry = moved && progressVisible && now - Math.max(lastGrowth, lastReroute) >= limit;
        // Untextured snow can look stationary in every motion tile. In a
        // clear, empty view prefer the short forward search and rescan.
        boolean obstruction = scene.n > 0 || blocked || scene.risk[center] >= OPEN_RISK;
        // A newly blocked lane is already excluded by chooseTarget. Steering
        // away is enough while the field is moving, even during an OCR gap.
        boolean jam = stuck >= 2 && obstruction;
        boolean reroute = now >= escapeGraceUntil && (dry || jam);
        boolean sparse = weakRoute(scene, now);
        if (reroute) {
            rememberFailure(now);
            escapeCount++;
            productiveUntil = 0;
            paceAnchor = -1;
            lastReroute = now;
            searchSide = escapeCount >= 2 ? -escapeSide : openSide(scene);
            escapeSide = searchSide;
            steerValid = false;
            stuck = 0;
            emptyFrames = 0;
            if (jam) {
                // Back up only after two quiet advances with no growth.
                moved = false;
                escapeStage = 1;
                return move(escapeSide * .65f, .85f, RETREAT_MS);
            }
        }
        Target target = chooseTarget(scene, now, elapsed);
        if (sparse && !reroute && elapsed < 86000) {
            // One short look toward the better flank. Keep a strong pickup
            // directly ahead while the scenery still moves.
            if (target == null || target.score < 5 || quiet || Math.abs(target.direction) > .65) {
                rememberFailure(now);
                lastReroute = now;
                emptyFrames = 0;
                searchSide = openSide(scene);
                return rotate(searchSide, now, 260, .18f);
            }
        }
        if (target == null) {
            emptyFrames++;
            if (!reroute && emptyFrames == 1) searchSide = openSide(scene);
            int open = openLane(scene, now);
            boolean scan =
                    elapsed < 86000
                            && emptyFrames >= 3
                            && now - lastRouteTurn >= 2400
                            && !grew
                            && !productive(now);
            if (open >= 0 && !scan) {
                float d = laneDirection(open);
                if (scene.risk[center] >= .78) return drive(d, -.15f, 500);
                return drive(d, -1, 620);
            }
            // Re-evaluate the view after each bounded sweep. Prefer movement
            // again as soon as any open corridor is visible.
            emptyFrames = 0;
            if (open < 0 && ++blindTurns >= 2) {
                // Even a completely blocked view must not loop on camera swipes.
                blindTurns = 0;
                escapeSide = -searchSide;
                escapeStage = 1;
                lastReroute = now;
                moved = false;
                return move(escapeSide * .65f, .85f, RETREAT_MS);
            }
            return rotate(searchSide, now, TURN_MS, .19f);
        }
        emptyFrames = 0;
        if (elapsed < 85000
                && now >= escapeGraceUntil
                && now - lastRouteTurn >= 2300
                && scene.risk[center] >= .78
                && Math.abs(target.direction) >= .30f
                && scene.risk[target.lane] < .48) {
            escapeSide = target.direction < 0 ? -1 : 1;
            escapeGraceUntil = now + 1100;
            return rotate(escapeSide, now, TURN_MS, .22f);
        }
        if (!reroute && elapsed < 83000 && shouldTurn(scene, target, now)) {
            return rotate(target.direction < 0 ? -1 : 1, now, 260, .14f);
        }
        float d = target.direction;
        // A newly visible edge pickup can swap sides from one sample to the
        // next as the ball rotates. Check once from a neutral heading while
        // the route is paying off. Never coast into a blocked center.
        if (steerValid
                && growth >= .32
                && d * lastSteer < -.18f
                && !reroute
                && (grew || productive(now))
                && scene.risk[center] < OPEN_RISK
                && blockedUntil[center] <= now
                && elapsed < 86000) {
            return drive(0, -1, 520);
        }
        if (steerValid && Math.abs(d - lastSteer) < .32f) {
            float blend = productive(now) ? .34f : .22f;
            float smooth = d + blend * (lastSteer - d);
            if (available(scene, laneFor(smooth), now)) d = smooth;
        }
        if (Math.abs(d) < .045f) d = 0;
        if (scene.risk[center] >= .78 && Math.abs(d) > .15f) return drive(d, -.15f, 520);

        double risk = scene.risk[laneFor(d)];
        double offset = Math.abs(d);
        boolean close = target.base >= 156;
        // A continuous joystick angle avoids a step at the old 0.70 cut-off.
        float forward = (float) (-1 + (.30 + (close ? .10 : 0)) * offset * offset);
        long duration;
        if (risk >= .48 || offset > .84 || (quiet && !grew)) duration = 490;
        else if ((close && offset > .30) || risk >= OPEN_RISK) duration = 630;
        else if (offset > .56 || target.score < 3) duration = 750;
        else if (productive(now) && offset < .38) duration = MOVE_MS;
        else duration = growth > .72 ? 800 : 920;
        return drive(d, forward, duration);
    }

    private static final int[] MOTION_X = {65, 165, 435, 535}, MOTION_Y = {99, 140};
    private static final int[] SCENERY_X = {26, 126, 456, 556};
    private final double[] changes = new double[8];

    private static int difference(int a, int b) {
        return Math.abs(r(a) - r(b)) + Math.abs(g(a) - g(b)) + Math.abs(b(a) - b(b));
    }

    // The fountain can stay put while stars, the pet row and the ball animate.
    // Match three pixels around each strong edge outside the ball and controls.
    // Require support in multiple bands so a single fixed HUD item is insufficient.
    static boolean fixedScenery(int[] current, int[] prior) {
        int edges = 0, matches = 0, bands = 0;
        for (int x0 : SCENERY_X) {
            int n = 0, fixed = 0;
            for (int y = 91; y <= 168; y += 5) {
                for (int x = x0; x < x0 + 96; x += 5) {
                    if (x >= 582 && y < 105) continue;
                    int i = y * WIDTH + x, j = i + 3, k = i + 3 * WIDTH;
                    if (difference(prior[i], prior[j]) < 115
                            && difference(prior[i], prior[k]) < 115) continue;
                    n++;
                    if (difference(current[i], prior[i]) <= 60
                            && difference(current[j], prior[j]) <= 60
                            && difference(current[k], prior[k]) <= 60) fixed++;
                }
            }
            if (fixed >= 8 && fixed * 3 >= n) bands++;
            edges += n;
            matches += fixed;
        }
        return bands >= 2 && matches >= 24 && matches * 10 >= 3 * edges;
    }

    private double motion(int[] a, int[] b) {
        int index = 0;
        for (int y0 : MOTION_Y)
            for (int x0 : MOTION_X) {
                long sum = 0;
                int n = 0;
                for (int y = y0; y < y0 + 35; y += 4)
                    for (int x = x0; x < x0 + 70; x += 4) {
                        int c = a[y * WIDTH + x], d = b[y * WIDTH + x];
                        for (int sh = 0; sh <= 16; sh += 8) {
                            sum += Math.abs(((c >> sh) & 255) - ((d >> sh) & 255));
                            n++;
                        }
                    }
                changes[index++] = (double) sum / n;
            }
        Arrays.sort(changes);
        return (changes[3] + changes[4] + changes[5]) / 3;
    }
}
