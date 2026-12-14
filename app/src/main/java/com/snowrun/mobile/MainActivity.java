package com.snowrun.mobile;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Insets;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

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

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BACKGROUND);
        // Keep the content clear of Android 15/16 edge-to-edge system bars.
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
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
        TextView version = text("V0.4 — Experimental", 15, MUTED);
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

        overlaySwitch.setOnCheckedChangeListener((button, checked) -> {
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

        roblox = button(layout, "Open Roblox");
        roblox.setOnClickListener(v -> openRoblox());

        settings = button(layout, "Manage Accessibility permissions");
        settings.setOnClickListener(v -> openAccessibility());

        heading(layout, "Accessibility disclosure");
        TextView disclosure = text(
                "This app uses Android Accessibility to inspect the active app, "
                + "capture screen images and perform touchscreen gestures. "
                + "Screen images may contain sensitive information.\n\n"
                + "Screenshots are processed locally. The app requests no internet "
                + "permission and does not upload screenshots. Automation is intended "
                + "only for Roblox; use it only where permitted.\n\n"
                + "Turning the floating macro off stops automation without revoking "
                + "Accessibility access. Leaving Roblox also stops the run. Returning "
                + "to Roblox restores the button when enabled, but a new run requires "
                + "you to press START. You can revoke consent or disable the service "
                + "in Android Settings at any time.", 15, Color.WHITE);
        layout.addView(disclosure);

        consent = new CheckBox(this);
        consent.setText("I understand and agree.");
        consent.setTextColor(Color.WHITE);
        consent.setTextSize(16);
        layout.addView(consent);
        consent.setOnCheckedChangeListener((button, checked) -> {
            if (refreshing) return;
            SharedPreferences.Editor editor = prefs.edit().putBoolean(CONSENT, checked);
            if (!checked) editor.putBoolean(MacroService.OVERLAY_ENABLED, false);
            editor.apply();
            refreshControls();
        });

        Button revoke = button(layout, "Revoke consent");
        revoke.setOnClickListener(v -> {
            // Deliberate revocation is distinct from the ordinary macro OFF switch.
            prefs.edit().putBoolean(CONSENT, false)
                    .putBoolean(MacroService.OVERLAY_ENABLED, false).apply();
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
            status.setText(enabled ? "Accessibility: enabled in Android"
                    : "Accessibility: not enabled");
            status.setTextColor(enabled ? GREEN : AMBER);
            if (!agreed) {
                overlayStatus.setText("Accept the disclosure below before enabling the macro.");
            } else if (!showOverlay) {
                overlayStatus.setText("OFF — automation stopped; permission is kept if already granted.");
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
            AccessibilityManager manager = (AccessibilityManager)
                    getSystemService(ACCESSIBILITY_SERVICE);
            if (manager == null || !manager.isEnabled()) return false;
            ComponentName expected = new ComponentName(this, MacroService.class);
            for (AccessibilityServiceInfo info : manager.getEnabledAccessibilityServiceList(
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
