package com.snowrun.mobile;

import static com.snowrun.mobile.ControlState.Command.*;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.os.Build;

import com.snowrun.mobile.ControlState.Command;

import java.lang.ref.WeakReference;

/** Explicit immutable intents to an unexported receiver. Never starts an accessibility service. */
public final class RocketNotice extends BroadcastReceiver {
    static final String CHANNEL = "rocket_controls_v1";
    private static final int ID = 2512;
    private static WeakReference<MacroService> owner = new WeakReference<>(null);

    static void bind(MacroService service) {
        owner = new WeakReference<>(service);
    }

    static void unbind(MacroService service) {
        if (owner.get() == service) {
            owner.clear();
            cancel(service);
        }
    }

    @Override
    public void onReceive(Context c, Intent i) {
        MacroService service = owner.get();
        if (service == null) {
            cancel(c);
            return;
        }
        for (Command cmd : Command.values()) {
            if (cmd.name().equals(i.getAction())) {
                service.notificationAction(cmd);
                return;
            }
        }
    }

    static boolean allowed(Context c) {
        if (Build.VERSION.SDK_INT >= 33
                && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager m = c.getSystemService(NotificationManager.class);
        if (m == null || !m.areNotificationsEnabled()) return false;
        NotificationChannel channel = m.getNotificationChannel(CHANNEL);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static void cancel(Context c) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        if (m != null) m.cancel(ID);
    }

    private static PendingIntent action(Context c, Command command) {
        return PendingIntent.getBroadcast(
                c,
                0,
                new Intent(c, RocketNotice.class).setAction(command.name()),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static boolean publish(Context c, boolean active, boolean hidden) {
        if (!allowed(c)) return false;
        try {
            NotificationManager m = c.getSystemService(NotificationManager.class);
            m.createNotificationChannel(
                    new NotificationChannel(
                            CHANNEL, "Rocket Race controls", NotificationManager.IMPORTANCE_LOW));
            Notification.Builder b =
                    new Notification.Builder(c, CHANNEL)
                            .setSmallIcon(android.R.drawable.ic_media_play)
                            .setContentTitle("Rocket Race • " + (active ? "Running" : "Stopped"))
                            .setContentText(
                                    hidden
                                            ? "Floating controls hidden"
                                            : "Macro controls for Roblox")
                            .setVisibility(Notification.VISIBILITY_SECRET)
                            .setOnlyAlertOnce(true)
                            .setOngoing(true)
                            .setShowWhen(false)
                            .setDeleteIntent(action(c, DISMISS))
                            .addAction(
                                    new Notification.Action.Builder(
                                                    (android.graphics.drawable.Icon) null,
                                                    active ? "STOP" : "START",
                                                    action(c, active ? STOP : START))
                                            .build())
                            .addAction(
                                    new Notification.Action.Builder(
                                                    (android.graphics.drawable.Icon) null,
                                                    hidden
                                                            ? "Show floating controls"
                                                            : "Hide floating controls",
                                                    action(c, hidden ? SHOW : HIDE))
                                            .build());
            m.notify(ID, b.build());
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
}
