package com.snowrun.mobile;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.provider.Settings;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.*;

public class MainActivity extends Activity {

    @Override
    public void onCreate(Bundle b) {
        super.onCreate(b);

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
        version.setText("\nVersion 0.2 — Experimental\n");
        version.setTextColor(Color.LTGRAY);
        version.setGravity(Gravity.CENTER);
        layout.addView(version);

        TextView disclosure = new TextView(this);
        disclosure.setText(
            "ACCESSIBILITY DISCLOSURE\n\n" +
            "This application uses Android Accessibility " +
            "to capture screen images, identify Roblox " +
            "and perform automated touchscreen gestures.\n\n" +
            "Screen capture may include sensitive information " +
            "visible on your display.\n\n" +
            "Screenshots are processed locally. The app " +
            "does not request internet access or transmit " +
            "your screenshots.\n\n" +
            "Automation is intended only for Roblox. " +
            "Use it only where permitted.\n\n" +
            "You can stop automation using the floating " +
            "STOP button or disable Accessibility access " +
            "in Android Settings.\n"
        );
        disclosure.setTextSize(16);
        disclosure.setTextColor(Color.WHITE);
        layout.addView(disclosure);

        CheckBox consent = new CheckBox(this);
        consent.setText(
            "I understand and agree to these permissions."
        );
        consent.setTextColor(Color.WHITE);
        layout.addView(consent);

        Button settings = new Button(this);
        settings.setText("Enable Accessibility");
        settings.setEnabled(false);
        settings.setOnClickListener(v ->
            startActivity(
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            )
        );
        layout.addView(settings);

        Button roblox = new Button(this);
        roblox.setText("Open Roblox");
        roblox.setEnabled(false);
        roblox.setOnClickListener(v -> {
            try {
                Intent intent = getPackageManager()
                    .getLaunchIntentForPackage("com.roblox.client");

                if (intent != null) {
                    startActivity(intent);
                } else {
                    Toast.makeText(
                        this,
                        "Open Roblox manually",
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
            settings.setEnabled(checked);
            roblox.setEnabled(checked);
        });

        Button manage = new Button(this);
        manage.setText("Manage or revoke permissions");
        manage.setOnClickListener(v ->
            startActivity(
                new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            )
        );
        layout.addView(manage);

        scroll.addView(layout);
        setContentView(scroll);
    }
}