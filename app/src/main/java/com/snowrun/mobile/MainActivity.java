package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.Date;
import java.util.Locale;

/** User-facing controls. The service never starts gameplay from this activity. */
public class MainActivity extends Activity {
    // These keys must match the installed MacroService implementation.
    public static final String PREFS = "snowrun_settings";
    public static final String CONSENT = "accessibility_consent";

    private static final int BACKGROUND = Color.rgb(16, 24, 39);
    private static final int MUTED = Color.rgb(190, 201, 218);
    private static final int GREEN = Color.rgb(134, 239, 172);
    private static final int AMBER = Color.rgb(253, 224, 138);

    private SharedPreferences prefs;
    private TextView status;
    private TextView overlayStatus;
    private CheckBox consent;
    private Switch overlaySwitch;
    private Button settings;
    private LinearLayout disclosure;
    private Button review;
    private final Runnable recheck = this::refreshControls;
    private static final String DISCLOSURE =
            "Snow Run uses Android Accessibility to check the active app, capture the screen and"
                + " perform touch gestures in Roblox. Screen images can contain sensitive"
                + " information. They are processed on this phone. The app has no internet"
                + " permission.\n\n"
                + "Use only where permitted. Leaving Roblox stops the run. Turning off the floating"
                + " macro keeps Accessibility enabled. You can revoke consent in Snow Run or turn"
                + " the service off in Android Settings at any time.";
    private Button roblox;
    private boolean refreshing;
    private RunHistory history;
    private LinearLayout results;
    private static final int EXPORT_LOG = 260;
    private TextView raceStats;
    private LinearLayout snowPane, rocketPane, snowStats, rocketStats;
    private Button snowTab, rocketTab, noticeSetup;
    private Switch visibleControls;
    private boolean syncingVisibility, hideOnGrant;
    private static final int NOTICE_PERMISSION = 25;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        RocketLog.init(this);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BACKGROUND);
        // Keep the content clear of Android 15/16 edge-to-edge system bars.
        scroll.setOnApplyWindowInsetsListener(
                (view, insets) -> {
                    Insets bars =
                            insets.getInsets(
                                    WindowInsets.Type.systemBars()
                                            | WindowInsets.Type.displayCutout());
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                    return insets;
                });

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(18), dp(20), dp(24));
        layout.setBackgroundColor(BACKGROUND);

        TextView title = text("Snow Run Mobile", 28, Color.WHITE);
        title.setGravity(Gravity.CENTER);
        layout.addView(title);
        TextView version = text("V0.26 • Experimental", 15, MUTED);
        version.setGravity(Gravity.CENTER);
        layout.addView(version);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setPadding(0, dp(14), 0, 0);
        layout.addView(tabs);
        snowTab = tab(tabs, "Snow Run", false);
        rocketTab = tab(tabs, "Rocket Race", true);
        heading(layout, "Macro controls");
        status = text("Checking Accessibility…", 16, MUTED);
        layout.addView(status);

        addAccessSetup(layout, scroll);
        overlaySwitch = new Switch(this);
        overlaySwitch.setText("Enable floating macro");
        overlaySwitch.setTextColor(Color.WHITE);
        overlaySwitch.setTextSize(17);
        overlaySwitch.setPadding(0, dp(12), 0, dp(8));
        layout.addView(overlaySwitch);

        overlayStatus = text("", 14, MUTED);
        layout.addView(overlayStatus);

        overlaySwitch.setOnCheckedChangeListener(
                (button, checked) -> {
                    if (refreshing) return;
                    if (!prefs.getBoolean(CONSENT, false)) {
                        refreshControls();
                        return;
                    }
                    if (!checked) RocketGuard.abandon(this, "Master switch off");
                    // A normal OFF is a pause/hide preference, not permission revocation.
                    // MacroService observes this change immediately while connected.
                    prefs.edit().putBoolean(MacroService.OVERLAY_ENABLED, checked).apply();
                    refreshControls();
                });

        snowPane = panel(layout);
        addModeControls(snowPane);
        rocketPane = panel(layout);
        addRocketControls(rocketPane);
        roblox = button(layout, "Open Roblox");
        roblox.setOnClickListener(v -> openRoblox());

        history = new RunHistory(this);
        snowStats = panel(layout);
        heading(snowStats, "Local scores");
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        snowStats.addView(results);
        rocketStats = panel(layout);
        heading(rocketStats, "Rocket Race statistics");
        raceStats = text("", 16, Color.WHITE);
        rocketStats.addView(raceStats);
        rocketStats.addView(
                text(
                        "Rates include active time spent loading and restarting. Reward screens are"
                                + " counted once. Individual item quantities vary.",
                        14,
                        MUTED));
        button(rocketStats, "Export Diagnostic Logs").setOnClickListener(v -> exportLogs());
        rocketStats.addView(
                text(
                        "Save a text file with timings, service events and errors. It contains no"
                            + " screenshots. Review it before sharing.",
                        14,
                        MUTED));
        button(rocketStats, "View flight diagnostics").setOnClickListener(v -> diagnostics());
        showTab(prefs.getBoolean(RocketSession.SELECTED, false));
        review = button(layout, "Review or revoke consent");
        review.setOnClickListener(
                v ->
                        new AlertDialog.Builder(this)
                                .setTitle("Accessibility disclosure")
                                .setMessage(DISCLOSURE)
                                .setNegativeButton("Close", null)
                                .setPositiveButton(
                                        "Revoke consent",
                                        (dialog, which) -> {
                                            prefs.edit()
                                                    .putBoolean(CONSENT, false)
                                                    .putBoolean(MacroService.OVERLAY_ENABLED, false)
                                                    .apply();
                                            RocketGuard.abandon(this, "Consent revoked");
                                            RocketSession.clearDebug();
                                            refreshControls();
                                            scroll.fullScroll(View.FOCUS_UP);
                                            // Allow verification of revocation even when the
                                            // service was not bound.
                                            openAccessibility();
                                        })
                                .show());

        scroll.addView(layout);
        setContentView(scroll);
        scroll.requestApplyInsets();
        refreshControls();
    }

    private LinearLayout panel(android.view.ViewGroup layout) {
        LinearLayout pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        layout.addView(pane);
        return pane;
    }

    private Button tab(LinearLayout parent, String name, boolean rocket) {
        Button b = new Button(this);
        b.setText(name);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setOnClickListener(
                v -> {
                    if (!rocket) RocketGuard.abandon(this, "Macro changed");
                    prefs.edit().putBoolean(RocketSession.SELECTED, rocket).apply();
                    showTab(rocket);
                    refreshControls();
                });
        parent.addView(b, new LinearLayout.LayoutParams(0, dp(50), 1));
        return b;
    }

    private void showTab(boolean rocket) {
        snowPane.setVisibility(rocket ? View.GONE : View.VISIBLE);
        snowStats.setVisibility(snowPane.getVisibility());
        rocketPane.setVisibility(rocket ? View.VISIBLE : View.GONE);
        rocketStats.setVisibility(rocketPane.getVisibility());
        for (Button tab : new Button[] {snowTab, rocketTab}) {
            boolean chosen = (tab == rocketTab) == rocket;
            tab.setSelected(chosen);
            tab.setBackgroundColor(chosen ? GREEN : Color.rgb(37, 49, 68));
            tab.setTextColor(chosen ? BACKGROUND : Color.WHITE);
        }
        raceStats.setText(
                RocketSession.sessionSummary(this) + "\n\n" + RocketSession.read(this).summary());
    }

    private void toggle(LinearLayout pane, String label, String key, boolean fallback) {
        Switch sw = new Switch(this);
        sw.setText(label);
        sw.setTextColor(Color.WHITE);
        sw.setTextSize(16);
        sw.setMinHeight(dp(48));
        sw.setChecked(prefs.getBoolean(key, fallback));
        sw.setOnCheckedChangeListener(
                (b, on) -> {
                    prefs.edit().putBoolean(key, on).apply();
                    if (!on && key.equals(RocketSession.DEBUG)) RocketSession.clearDebug();
                });
        pane.addView(sw);
    }

    private void addRocketControls(LinearLayout pane) {
        heading(pane, "Rocket Race");
        pane.addView(text("Target ×12", 17, GREEN));
        pane.addView(
                text(
                        "Open the Rocket Race menu and tap START. The macro steers through rings,"
                                + " confirms ×12 and uses your leave delay.",
                        15,
                        MUTED));
        addLeaveDelay(pane);
        visibleControls = new Switch(this);
        visibleControls.setText("Show floating controls");
        visibleControls.setTextColor(Color.WHITE);
        visibleControls.setTextSize(16);
        visibleControls.setMinHeight(dp(48));
        visibleControls.setOnCheckedChangeListener(
                (b, on) -> {
                    if (syncingVisibility) return;
                    if (!on && !RocketNotice.allowed(this)) {
                        syncVisibility();
                        setupNotifications(true);
                    } else {
                        setVisibilityMode(on);
                    }
                });
        pane.addView(visibleControls);
        noticeSetup = button(pane, "Enable notification controls");
        noticeSetup.setOnClickListener(v -> setupNotifications(false));
        pane.addView(
                text(
                        "Drag to move. Tap − for a bubble. Hide keeps the macro running. Use the"
                                + " Rocket Race notification to show controls or stop.",
                        14,
                        MUTED));
        pane.addView(
                text(
                        "During a race Android shows an ongoing control notification. For long"
                            + " sessions keep Roblox visible, the screen awake and notifications"
                            + " enabled. Check battery restrictions if Accessibility disconnects.",
                        14,
                        MUTED));
        toggle(pane, "Automatic restart", RocketSession.REPEAT, true);
        slider(pane, "Steering sensitivity", RocketSession.STEERING, 60, 140, 100);
        slider(pane, "Ring detection sensitivity", RocketSession.DETECTION, 60, 140, 100);
        toggle(pane, "Debug overlay", RocketSession.DEBUG, false);
        pane.addView(
                text(
                        "Debug keeps one annotated flight image and a short event log in memory."
                                + " Turning it off clears them.",
                        14,
                        MUTED));
    }

    private void addLeaveDelay(LinearLayout pane) {
        String title = "×12 Leave Delay";
        pane.addView(text(title, 16, Color.WHITE));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        pane.addView(row);
        int value =
                (int)
                        (RocketEngine.delay(
                                        prefs.getInt(
                                                RocketSession.DELAY, RocketEngine.DEFAULT_TENTHS))
                                / 100);
        SeekBar bar = new SeekBar(this);
        bar.setMax(50);
        bar.setProgress(value);
        bar.setContentDescription(title);
        TextView amount = text("", 16, GREEN);
        amount.setGravity(Gravity.END);
        row.addView(bar, new LinearLayout.LayoutParams(0, dp(46), 1));
        row.addView(amount, new LinearLayout.LayoutParams(dp(72), -2));
        SeekBar.OnSeekBarChangeListener change =
                new SeekBar.OnSeekBarChangeListener() {
                    public void onStartTrackingTouch(SeekBar s) {}

                    public void onStopTrackingTouch(SeekBar s) {}

                    public void onProgressChanged(SeekBar s, int n, boolean user) {
                        String label = String.format(Locale.getDefault(), "%.1f s", n / 10f);
                        amount.setText(label);
                        s.setStateDescription(label);
                        if (user) prefs.edit().putInt(RocketSession.DELAY, n).apply();
                    }
                };
        change.onProgressChanged(bar, value, false);
        bar.setOnSeekBarChangeListener(change);
    }

    private void setVisibilityMode(boolean visible) {
        prefs.edit()
                .putString(
                        ControlState.MODE,
                        (visible ? ControlState.Mode.EXPANDED : ControlState.Mode.HIDDEN).name())
                .apply();
        refreshControls();
    }

    private void syncVisibility() {
        boolean allowed = RocketNotice.allowed(this);
        syncingVisibility = true;
        visibleControls.setChecked(
                ControlState.Mode.read(prefs.getString(ControlState.MODE, ""), allowed)
                        != ControlState.Mode.HIDDEN);
        syncingVisibility = false;
        noticeSetup.setVisibility(allowed ? View.GONE : View.VISIBLE);
    }

    private void setupNotifications(boolean hide) {
        hideOnGrant = hide;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED
                && (!prefs.getBoolean("asked_for_notice", false)
                        || shouldShowRequestPermissionRationale(
                                Manifest.permission.POST_NOTIFICATIONS))) {
            prefs.edit().putBoolean("asked_for_notice", true).apply();
            requestPermissions(
                    new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTICE_PERMISSION);
            return;
        }
        try {
            startActivity(
                    new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        } catch (RuntimeException unavailable) {
            hideOnGrant = false;
            Toast.makeText(
                            this,
                            "Enable notifications for Snow Run Mobile in Android Settings.",
                            Toast.LENGTH_LONG)
                    .show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == NOTICE_PERMISSION) finishNoticeSetup();
    }

    private void finishNoticeSetup() {
        if (hideOnGrant && RocketNotice.allowed(this)) setVisibilityMode(false);
        hideOnGrant = false;
        syncVisibility();
    }

    private void exportLogs() {
        Intent save =
                new Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("text/plain")
                        .putExtra(
                                Intent.EXTRA_TITLE,
                                "RocketRace-" + System.currentTimeMillis() + ".txt");
        try {
            startActivityForResult(save, EXPORT_LOG);
        } catch (RuntimeException unavailable) {
            Toast.makeText(this, "No document picker is available.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == EXPORT_LOG
                && resultCode == RESULT_OK
                && data != null
                && data.getData() != null) RocketLog.export(this, data.getData());
    }

    private void diagnostics() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = panel(scroll);
        body.setPadding(dp(12), dp(8), dp(12), dp(10));
        body.setBackgroundColor(BACKGROUND);
        if (RocketSession.preview != null) {
            ImageView image = new ImageView(this);
            image.setAdjustViewBounds(true);
            image.setImageBitmap(RocketSession.preview);
            body.addView(image, new LinearLayout.LayoutParams(-1, -2));
            body.addView(
                    text(
                            "Green rings • Red hazards • Yellow target and steering • Cyan bar",
                            13,
                            MUTED));
        }
        String log = RocketSession.log();
        body.addView(
                text(
                        log.isEmpty()
                                ? "Turn on Debug overlay and fly a race to see diagnostics."
                                : log,
                        13,
                        Color.WHITE));
        new AlertDialog.Builder(this)
                .setTitle("Flight diagnostics")
                .setView(scroll)
                .setPositiveButton("Close", null)
                .show();
    }

    private void addAccessSetup(LinearLayout layout, ScrollView scroll) {
        disclosure = new LinearLayout(this);
        disclosure.setOrientation(LinearLayout.VERTICAL);
        layout.addView(disclosure);
        heading(disclosure, "Accessibility disclosure");
        disclosure.addView(text(DISCLOSURE, 15, Color.WHITE));
        consent = new CheckBox(this);
        consent.setText("I understand and agree");
        consent.setTextColor(Color.WHITE);
        consent.setTextSize(16);
        consent.setMinHeight(dp(48));
        disclosure.addView(consent);
        consent.setOnCheckedChangeListener(
                (button, checked) -> {
                    if (refreshing || !checked) return;
                    prefs.edit().putBoolean(CONSENT, true).apply();
                    refreshControls();
                    scroll.fullScroll(View.FOCUS_UP);
                });
        settings = button(layout, "Open Accessibility settings");
        settings.setOnClickListener(
                v -> {
                    if (prefs.getBoolean(CONSENT, false)) openAccessibility();
                });
        Button help = button(layout, "Accessibility help");
        help.setOnClickListener(
                v ->
                        new AlertDialog.Builder(this)
                                .setTitle("Enable Snow Run controls")
                                .setMessage(
                                        "1. Read the disclosure in Snow Run and agree only if you"
                                            + " trust the app. Without consent the service switches"
                                            + " itself off.\n\n"
                                            + "2. Open Android Accessibility settings. On Samsung,"
                                            + " choose Installed apps, then Snow Run Mobile"
                                            + " controls. Use the top switch and review the full"
                                            + " control prompt. The shortcut is optional.\n\n"
                                            + "3. Return here and turn on the floating macro. START"
                                            + " appears in Roblox.\n\n"
                                            + "An empty App permissions list is normal. If Android"
                                            + " shows a restriction, follow the system guidance. A"
                                            + " managed phone may require its administrator.")
                                .setPositiveButton("Close", null)
                                .show());
    }

    @Override
    protected void onResume() {
        super.onResume();
        finishNoticeSetup();
        // Reflect permission changes when returning from Android Settings.
        refreshControls();
        // Samsung may finish binding the service after returning to the app.
        status.postDelayed(recheck, 1000);
        if (history != null) refreshResults();
        showTab(prefs.getBoolean(RocketSession.SELECTED, false));
    }

    @Override
    protected void onPause() {
        status.removeCallbacks(recheck);
        super.onPause();
    }

    private void addModeControls(LinearLayout layout) {
        heading(layout, "Navigation");
        RadioGroup group = new RadioGroup(this);
        group.setOrientation(RadioGroup.VERTICAL);
        layout.addView(group);
        TextView detail = text("", 15, MUTED);
        layout.addView(detail);
        LinearLayout tuning = new LinearLayout(this);
        tuning.setOrientation(LinearLayout.VERTICAL);
        layout.addView(tuning);
        Mode current = MacroService.selectedMode(prefs);
        for (Mode mode : Mode.values()) {
            RadioButton radio = new RadioButton(this);
            radio.setId(View.generateViewId());
            radio.setText(mode.label);
            radio.setTextColor(Color.WHITE);
            radio.setTextSize(17);
            radio.setMinHeight(dp(46));
            radio.setTag(mode);
            group.addView(radio);
        }
        group.setOnCheckedChangeListener(
                (g, id) -> {
                    View checked = g.findViewById(id);
                    if (checked == null) return;
                    Mode mode = (Mode) checked.getTag();
                    prefs.edit().putString(MODE_KEY, mode.name()).apply();
                    tuning.removeAllViews();
                    if (mode != Mode.SMART) addTuning(tuning, mode);
                    tuning.setVisibility(mode == Mode.SMART ? View.GONE : View.VISIBLE);
                    detail.setText(
                            switch (mode) {
                                case SMART -> "Visual pickup routes and obstacle recovery.";
                                case CIRCLE ->
                                        "Walk inward and orbit the fountain with moving camera"
                                                + " turns.";
                                case HYBRID_020 ->
                                        "Start toward dense pickup groups. As the ball grows, "
                                                + "circle the arena and adjust when scoring slows.";
                            });
                });
        group.check(group.getChildAt(current.ordinal()).getId());
    }

    private void addTuning(LinearLayout tuning, Mode mode) {
        slider(tuning, "Ring radius", mode.key(RADIUS_KEY), 50, 85, mode.radius());
        slider(tuning, "Camera turn strength", mode.key(GAIN_KEY), 60, 160, mode.gain());
        CheckBox reverse = new CheckBox(this);
        reverse.setText("Reverse camera drag");
        reverse.setTextColor(Color.WHITE);
        reverse.setChecked(prefs.getBoolean(mode.key(REVERSE_KEY), mode.adaptive()));
        reverse.setOnCheckedChangeListener(
                (b, on) -> prefs.edit().putBoolean(mode.key(REVERSE_KEY), on).apply());
        tuning.addView(reverse);
        tuning.addView(
                text(
                        mode.adaptive()
                                ? "Watch the larger ball. If it keeps reaching the outside wall,"
                                      + " increase turn strength slightly. Lower it if circles are"
                                      + " too tight."
                                : "Watch the first turn. Lower strength if it passes a quarter"
                                        + " turn, or raise it if it falls short. Reverse drag if it"
                                        + " turns left.",
                        14,
                        MUTED));
    }

    private void slider(
            LinearLayout parent, String name, String key, int min, int max, int fallback) {
        int saved = prefs.getInt(key, fallback);
        TextView label = text(name + "  " + saved + "%", 15, Color.WHITE);
        parent.addView(label);
        SeekBar bar = new SeekBar(this);
        bar.setMin(min);
        bar.setMax(max);
        bar.setProgress(saved);
        bar.setContentDescription(name);
        bar.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    public void onStartTrackingTouch(SeekBar s) {}

                    public void onStopTrackingTouch(SeekBar s) {}

                    public void onProgressChanged(SeekBar s, int value, boolean user) {
                        label.setText(name + "  " + value + "%");
                        if (user) prefs.edit().putInt(key, value).apply();
                    }
                });
        parent.addView(bar, new LinearLayout.LayoutParams(-1, dp(42)));
    }

    private void addScoreSummary(LinearLayout parent, String label, RunHistory.Summary entry) {
        String summary =
                entry.valid == 0
                        ? "No final readings"
                        : String.format(
                                Locale.getDefault(),
                                "Median %,.1f  •  Average %,.0f\nLowest %,d  •  Best %,d",
                                entry.median,
                                entry.mean,
                                entry.lowest,
                                entry.best);
        parent.addView(
                text(label + "    " + entry.valid + " / " + entry.runs + " scored", 16, GREEN));
        parent.addView(text(summary, 15, Color.WHITE));
    }

    private void refreshResults() {
        history.read(
                stats -> {
                    if (isDestroyed() || isFinishing()) return;
                    results.removeAllViews();
                    for (Mode mode : Mode.values()) {
                        RunHistory.Summary entry = stats.byMode.get(mode.scoreKey());
                        addScoreSummary(
                                results,
                                Mode.scoreLabel(mode.scoreKey()),
                                entry == null ? new RunHistory.Summary() : entry);
                    }
                    results.addView(
                            text(
                                    "The last score seen at 0:00 can still be changing. Earlier"
                                            + " readings are estimates and are excluded from these"
                                            + " statistics. Tap a recent result to correct it.",
                                    14,
                                    MUTED));
                    if (stats.latest.isEmpty()) return;
                    LinearLayout rows = new LinearLayout(this);
                    rows.setOrientation(LinearLayout.VERTICAL);
                    Button toggle = button(results, "Show recent scores");
                    toggle.setOnClickListener(
                            v -> {
                                boolean open = rows.getVisibility() == View.VISIBLE;
                                rows.setVisibility(open ? View.GONE : View.VISIBLE);
                                toggle.setText(open ? "Show recent scores" : "Hide recent scores");
                            });
                    rows.setVisibility(View.GONE);
                    results.addView(rows);
                    for (var entry : stats.byMode.entrySet()) {
                        if (Mode.archivedScore(entry.getKey()))
                            addScoreSummary(
                                    rows, Mode.scoreLabel(entry.getKey()), entry.getValue());
                    }
                    DateFormat time =
                            DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
                    for (RunHistory.Row row : stats.latest) {
                        String value =
                                row.points < 0
                                        ? "Unreadable"
                                        : String.format(Locale.getDefault(), "%,d", row.points);
                        String source =
                                row.source.equals("clock")
                                        ? "0:00"
                                        : row.source.equals("manual") ? "Edited" : "Estimate";
                        TextView view =
                                text(
                                        row.modeLabel
                                                + "   "
                                                + value
                                                + "   •   "
                                                + source
                                                + "\n"
                                                + time.format(new Date(row.ended)),
                                        15,
                                        row.source.equals("estimate") ? AMBER : Color.WHITE);
                        view.setOnClickListener(v -> correct(row));
                        rows.addView(view);
                    }
                });
    }

    private void correct(RunHistory.Row row) {
        EditText value = new EditText(this);
        value.setInputType(InputType.TYPE_CLASS_NUMBER);
        if (row.points >= 0) value.setText(Long.toString(row.points));
        value.selectAll();
        new AlertDialog.Builder(this)
                .setTitle("Correct " + row.modeLabel + " score")
                .setView(value)
                .setNegativeButton("Cancel", null)
                .setPositiveButton(
                        "Save",
                        (dialog, which) -> {
                            try {
                                long score = Long.parseLong(value.getText().toString().trim());
                                if (score < 0) throw new NumberFormatException();
                                history.correct(row.id, score);
                                refreshResults();
                            } catch (NumberFormatException e) {
                                Toast.makeText(
                                                this,
                                                "Enter the score using digits only",
                                                Toast.LENGTH_SHORT)
                                        .show();
                            }
                        })
                .show();
    }

    private void refreshControls() {
        syncVisibility();
        boolean agreed = prefs.getBoolean(CONSENT, false);
        boolean enabled = isAccessibilityEnabled();
        boolean showOverlay = agreed && prefs.getBoolean(MacroService.OVERLAY_ENABLED, true);

        refreshing = true;
        try {
            consent.setChecked(agreed);
            overlaySwitch.setEnabled(agreed);
            overlaySwitch.setChecked(showOverlay);
            roblox.setEnabled(agreed);
            disclosure.setVisibility(agreed ? View.GONE : View.VISIBLE);
            review.setVisibility(agreed ? View.VISIBLE : View.GONE);
            AccessSetup step = AccessSetup.evaluate(agreed, enabled, MacroService.connection);
            settings.setEnabled(step.canOpenSettings());
            status.setText(step.message);
            status.setTextColor(step == AccessSetup.READY ? GREEN : AMBER);
            overlayStatus.setVisibility(agreed ? View.VISIBLE : View.GONE);
            if (!showOverlay) {
                overlayStatus.setText("OFF — automation stopped. Android access is unchanged.");
            } else if (step != AccessSetup.READY) {
                overlayStatus.setText("ON — waiting for the Accessibility service.");
            } else if (prefs.getBoolean(RocketSession.SELECTED, false)
                    && !visibleControls.isChecked()) {
                overlayStatus.setText(
                        "ON — use the Rocket Race notification to start, stop or show controls.");
            } else {
                overlayStatus.setText("ON — open Roblox to use the floating controls.");
            }
        } finally {
            refreshing = false;
        }
    }

    // Reports Android's enabled-service setting, not a guarantee of live connection.
    private boolean isAccessibilityEnabled() {
        if (RocketGuard.listed(this)) return true;
        try {
            AccessibilityManager manager =
                    (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
            if (manager == null) return false;
            ComponentName expected = new ComponentName(this, MacroService.class);
            for (AccessibilityServiceInfo info :
                    manager.getEnabledAccessibilityServiceList(
                            AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
                if (info == null || info.getId() == null) continue;
                ComponentName actual = ComponentName.unflattenFromString(info.getId());
                if (expected.equals(actual)) return true;
            }
        } catch (RuntimeException ignored) {
            // Fail closed rather than reporting an unverified permission as enabled.
        }
        return false;
    }

    private void openAccessibility() {
        try {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            Toast.makeText(
                            this,
                            "Open Settings → Accessibility → Installed apps manually.",
                            Toast.LENGTH_LONG)
                    .show();
        }
    }

    private void openRoblox() {
        if (!prefs.getBoolean(CONSENT, false)) return;
        try {
            Intent intent = getPackageManager().getLaunchIntentForPackage("com.roblox.client");
            if (intent != null) startActivity(intent);
            else Toast.makeText(this, "Roblox not installed", Toast.LENGTH_SHORT).show();
        } catch (RuntimeException e) {
            Toast.makeText(this, "Unable to open Roblox", Toast.LENGTH_SHORT).show();
        }
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private TextView text(String value, int size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setPadding(0, dp(4), 0, dp(6));
        return view;
    }

    private void heading(LinearLayout layout, String value) {
        TextView view = text(value, 20, Color.WHITE);
        view.setPadding(0, dp(20), 0, dp(8));
        layout.addView(view);
    }

    private Button button(LinearLayout layout, String label) {
        Button button = new Button(this);
        button.setText(label);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(8);
        layout.addView(button, params);
        return button;
    }
}
