package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Insets;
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
    private Button roblox;
    private boolean refreshing;
    private RunHistory history;
    private LinearLayout results;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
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
        TextView version = text("V0.20 • Experimental", 15, MUTED);
        version.setGravity(Gravity.CENTER);
        layout.addView(version);

        heading(layout, "Macro controls");
        status = text("Checking Accessibility…", 16, MUTED);
        layout.addView(status);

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
                    // A normal OFF is a pause/hide preference, not permission revocation.
                    // MacroService observes this change immediately while connected.
                    prefs.edit().putBoolean(MacroService.OVERLAY_ENABLED, checked).apply();
                    refreshControls();
                });

        addModeControls(layout);
        roblox = button(layout, "Open Roblox");
        roblox.setOnClickListener(v -> openRoblox());

        settings = button(layout, "Manage Accessibility permissions");
        settings.setOnClickListener(v -> openAccessibility());

        history = new RunHistory(this);
        heading(layout, "Local scores");
        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        layout.addView(results);
        heading(layout, "Accessibility disclosure");
        TextView disclosure =
                text(
                        "This app uses Android Accessibility to inspect the active app, capture"
                            + " screen images and perform touchscreen gestures. Screen images may"
                            + " contain sensitive information.\n\n"
                            + "Screenshots are processed locally. The app requests no internet"
                            + " permission and does not upload screenshots. Automation is intended"
                            + " only for Roblox; use it only where permitted.\n\n"
                            + "Turning the floating macro off stops automation without revoking"
                            + " Accessibility access. Leaving Roblox also stops the run. Returning"
                            + " to Roblox restores the button when enabled, but a new run requires"
                            + " you to press START. You can revoke consent or disable the service"
                            + " in Android Settings at any time.",
                        15,
                        Color.WHITE);
        layout.addView(disclosure);

        consent = new CheckBox(this);
        consent.setText("I understand and agree.");
        consent.setTextColor(Color.WHITE);
        consent.setTextSize(16);
        layout.addView(consent);
        consent.setOnCheckedChangeListener(
                (button, checked) -> {
                    if (refreshing) return;
                    SharedPreferences.Editor editor = prefs.edit().putBoolean(CONSENT, checked);
                    if (!checked) editor.putBoolean(MacroService.OVERLAY_ENABLED, false);
                    editor.apply();
                    refreshControls();
                });

        Button revoke = button(layout, "Revoke consent");
        revoke.setOnClickListener(
                v -> {
                    // Deliberate revocation is distinct from the ordinary macro OFF switch.
                    prefs.edit()
                            .putBoolean(CONSENT, false)
                            .putBoolean(MacroService.OVERLAY_ENABLED, false)
                            .apply();
                    refreshControls();
                    openAccessibility();
                });

        scroll.addView(layout);
        setContentView(scroll);
        scroll.requestApplyInsets();
        refreshControls();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Reflect permission changes when returning from Android Settings.
        if (prefs != null && status != null) refreshControls();
        if (history != null) refreshResults();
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
        Mode current = Mode.parse(prefs.getString(MODE_KEY, Mode.SMART.name()));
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
                                case HYBRID ->
                                        "Follow the circle and steer through promising pickup"
                                                + " groups.";
                                case ADAPTIVE ->
                                        "Plan pickup chains, adjust turns to scoring and change"
                                            + " course when points slow down. These settings are"
                                            + " saved separately.";
                                case HYBRID_020 ->
                                        "Stay on routes that earn points quickly. Change direction"
                                            + " when scoring slows, even if the ball keeps growing."
                                            + " Settings and scores are separate.";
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
                        "Watch the first turn. Lower strength if it passes a quarter turn, or raise"
                                + " it if it falls short. Reverse drag if it turns left.",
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

    private void refreshResults() {
        history.read(
                stats -> {
                    if (isDestroyed() || isFinishing()) return;
                    results.removeAllViews();
                    for (Mode mode : Mode.values()) {
                        int i = mode.ordinal();
                        String summary =
                                stats.valid[i] == 0
                                        ? "No final readings"
                                        : String.format(
                                                Locale.getDefault(),
                                                "Median %,.1f  •  Average %,.0f\n"
                                                        + "Lowest %,d  •  Best %,d",
                                                stats.median[i],
                                                stats.mean[i],
                                                stats.lowest[i],
                                                stats.best[i]);
                        results.addView(
                                text(
                                        mode.label
                                                + "    "
                                                + stats.valid[i]
                                                + " / "
                                                + stats.runs[i]
                                                + " scored",
                                        16,
                                        GREEN));
                        results.addView(text(summary, 15, Color.WHITE));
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
                                        row.mode.label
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
                .setTitle("Correct " + row.mode.label + " score")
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
        boolean agreed = prefs.getBoolean(CONSENT, false);
        boolean enabled = isAccessibilityEnabled();
        boolean showOverlay = agreed && prefs.getBoolean(MacroService.OVERLAY_ENABLED, true);

        refreshing = true;
        try {
            consent.setChecked(agreed);
            overlaySwitch.setEnabled(agreed);
            overlaySwitch.setChecked(showOverlay);
            roblox.setEnabled(agreed);
            settings.setEnabled(true);
            status.setText(
                    enabled ? "Accessibility: enabled in Android" : "Accessibility: not enabled");
            status.setTextColor(enabled ? GREEN : AMBER);
            if (!agreed) {
                overlayStatus.setText("Accept the disclosure below before enabling the macro.");
            } else if (!showOverlay) {
                overlayStatus.setText(
                        "OFF — automation stopped; permission is kept if already granted.");
            } else if (!enabled) {
                overlayStatus.setText("ON — enable Accessibility in Android Settings first.");
            } else {
                overlayStatus.setText("ON — open Roblox to show the floating START button.");
            }
        } finally {
            refreshing = false;
        }
    }

    // Reports Android's enabled-service setting, not a guarantee of live connection.
    private boolean isAccessibilityEnabled() {
        try {
            AccessibilityManager manager =
                    (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
            if (manager == null || !manager.isEnabled()) return false;
            ComponentName expected = new ComponentName(this, MacroService.class);
            for (AccessibilityServiceInfo info :
                    manager.getEnabledAccessibilityServiceList(
                            AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
                ComponentName actual = ComponentName.unflattenFromString(info.getId());
                if (expected.equals(actual)) return true;
            }
        } catch (RuntimeException ignored) {
            // Fail closed rather than reporting an unverified permission as enabled.
        }
        return false;
    }

    private void openAccessibility() {
        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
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
