package com.snowrun.mobile;
import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.provider.Settings;
import android.widget.*;
import android.view.View;
public class MainActivity extends Activity {
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout l = new LinearLayout(this); l.setOrientation(1); l.setPadding(35,45,35,35);
        TextView t = new TextView(this); t.setText("Snow Run Mobile — experimental\n\nEnable the accessibility service, then open Roblox in landscape. Use the floating START / STOP button.\n\nScreenshots are processed locally. No network permissions. Start from the usual return position. Use only if permitted by the game."); t.setTextSize(18); l.addView(t);
        Button settings = new Button(this); settings.setText("Open accessibility settings"); settings.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))); l.addView(settings);
        Button roblox = new Button(this); roblox.setText("Open Roblox"); roblox.setOnClickListener(v -> { try { Intent i=getPackageManager().getLaunchIntentForPackage("com.roblox.client"); if(i!=null) startActivity(i); else Toast.makeText(this,"Open Roblox manually",Toast.LENGTH_SHORT).show(); } catch(Exception e){Toast.makeText(this,"Open Roblox manually",Toast.LENGTH_SHORT).show();}}); l.addView(roblox);
        setContentView(l);
    }
}
