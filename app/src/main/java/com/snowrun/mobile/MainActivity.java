package com.snowrun.mobile;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.*;

public class MainActivity extends Activity {

    public static final String PREFS = "snowrun_settings";
    public static final String CONSENT = "accessibility_consent";

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);

        SharedPreferences prefs =
            getSharedPreferences(PREFS, MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 50, 40, 40);
        layout.setBackgroundColor(Color.parseColor("#101827"));

        TextView title = new TextView(this);
        title.setText("❄ Snow Run Mobile");
        title.setTextSize(28);
        title.setTextColor(Color.WHITE);
        title.setGravity(Gravity.CENTER);
        layout.addView(title);

        TextView version = new TextView(this);
        version.setText("\nVersion 0.3 — Experimental\n");
        version.setTextColor(Color.LTGRAY);
        version.setGravity(Gravity.CENTER);
        layout.addView(version);

        TextView disclosure = new TextView(this);
        disclosure.setText(
            "ACCESSIBILITY DISCLOSURE\n\n" +
            "This app uses Android Accessibility to capture " +
            "screen images and perform touchscreen gestures.\n\n" +
            "Screen capture may include sensitive information " +
            "visible on your display.\n\n" +
            "Screenshots are processed locally. No internet " +
            "permission is requested and screenshots are not uploaded.\n\n" +
            "Automation is intended only for Roblox. " +
            "Use it only where permitted.\n\n" +
            "You can stop automation using the floating STOP " +
            "button or disable the service in Android Settings.\n"
        );
        disclosure.setTextSize(16);
        disclosure.setTextColor(Color.WHITE);
        layout.addView(disclosure);

        CheckBox consent = new CheckBox(this);
        consent.setText("I understand and agree.");
        consent.setTextColor(Color.WHITE);
        consent.setChecked(prefs.getBoolean(CONSENT, false));
        layout.addView(consent);

        Button settings = new Button(this);
        settings.setText("Enable Accessibility");
        settings.setEnabled(consent.isChecked());

        settings.setOnClickListener(v ->
            startActivity(
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            )
        );
        layout.addView(settings);

        Button roblox = new Button(this);
        roblox.setText("Open Roblox");
        roblox.setEnabled(consent.isChecked());

        roblox.setOnClickListener(v -> {
            try {
                Intent intent = getPackageManager()
                    .getLaunchIntentForPackage("com.roblox.client");

                if (intent != null) {
                    startActivity(intent);
                } else {
                    Toast.makeText(
                        this,
                        "Roblox not installed",
                        Toast.LENGTH_SHORT
                    ).show();
                }
            } catch (Exception e) {
                Toast.makeText(
                    this,
                    "Unable to open Roblox",
                    Toast.LENGTH_SHORT
                ).show();
            }
        });
        layout.addView(roblox);

        consent.setOnCheckedChangeListener((button, checked) -> {
            prefs.edit()
                .putBoolean(CONSENT, checked)
                .apply();

            settings.setEnabled(checked);
            roblox.setEnabled(checked);
        });

        Button manage = new Button(this);
        manage.setText("Manage Accessibility permissions");

        manage.setOnClickListener(v ->
            startActivity(
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            )
        );
        layout.addView(manage);

        Button revoke = new Button(this);
        revoke.setText("Revoke consent");
        revoke.setOnClickListener(v -> {
            consent.setChecked(false);
            prefs.edit().putBoolean(CONSENT, false).apply();

            startActivity(
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            );
        });
        layout.addView(revoke);

        scroll.addView(layout);
        setContentView(scroll);
    }
}