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
    static final int ID = 2512;
    private static WeakReference<MacroService> owner = new WeakReference<>(null);

    static void bind(MacroService service) {
        MacroService prior = owner.get();
        if (prior != null && prior != service) prior.disconnect();
        owner = new WeakReference<>(service);
    }

    static void unbind(MacroService service) {
        if (owner.get() == service) {
            owner.clear();
            if (!RocketGuard.waiting()) cancel(service);
        }
    }

    @Override
    public void onReceive(Context c, Intent i) {
        MacroService service = owner.get();
        if (STOP.name().equals(i.getAction()) && !running()) {
            RocketLog.init(c);
            RocketLog.cancelRestore();
        }
        if ((STOP.name().equals(i.getAction()) || DISMISS.name().equals(i.getAction()))
                && RocketGuard.waiting()) {
            RocketGuard.abandon(c, "Stopped");
            if (service != null) service.noticeRemoved();
            return;
        }
        if (service == null) {
            if (RocketGuard.waiting()) return;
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

    static void checkBinding(Context c) {
        MacroService service = owner.get();
        if (service != null && service.rocketActive()) service.checkBinding();
        else if (!RocketGuard.hold(c)) {
            RocketGuard.finish();
            attention(c, "Accessibility disconnected. Check Android settings and press START.");
        }
    }

    static boolean running() {
        MacroService service = owner.get();
        return service != null && service.rocketActive();
    }

    static void clearAttention(Context c) {
        try {
            c.getSystemService(NotificationManager.class).cancel(ID + 1);
        } catch (RuntimeException e) {
            RocketLog.failure("Cannot clear alert", e);
        }
    }

    static boolean present(Context c) {
        try {
            for (android.service.notification.StatusBarNotification n :
                    c.getSystemService(NotificationManager.class).getActiveNotifications())
                if (n.getId() == ID) return true;
        } catch (RuntimeException ignored) {
        }
        return false;
    }

    static void attention(Context c, String why) {
        RocketLog.event("Attention • " + why);
        try {
            NotificationManager m = c.getSystemService(NotificationManager.class);
            String alerts = "rocket_attention";
            m.createNotificationChannel(
                    new NotificationChannel(
                            alerts,
                            "Rocket Race needs attention",
                            NotificationManager.IMPORTANCE_DEFAULT));
            if (!m.areNotificationsEnabled()
                    || m.getNotificationChannel(alerts).getImportance()
                            == NotificationManager.IMPORTANCE_NONE) {
                android.widget.Toast.makeText(c, why, android.widget.Toast.LENGTH_LONG).show();
                return;
            }
            PendingIntent open =
                    PendingIntent.getActivity(
                            c,
                            1,
                            new Intent(c, MainActivity.class),
                            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            m.notify(
                    ID + 1,
                    new Notification.Builder(c, alerts)
                            .setContentTitle("Rocket Race needs attention")
                            .setContentText(why)
                            .setSmallIcon(android.R.drawable.stat_notify_error)
                            .setOnlyAlertOnce(true)
                            .setStyle(new Notification.BigTextStyle().bigText(why))
                            .setContentIntent(open)
                            .setAutoCancel(true)
                            .build());
        } catch (RuntimeException e) {
            RocketLog.failure("Unable to post alert", e);
        }
    }

    static boolean allowed(Context c) {
        try {
            return canPost(c);
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    private static boolean canPost(Context c) {
        if (Build.VERSION.SDK_INT >= 33
                && c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager m = c.getSystemService(NotificationManager.class);
        if (m == null || !m.areNotificationsEnabled()) return false;
        NotificationChannel channel = m.getNotificationChannel(CHANNEL);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static void cancel(Context c) {
        try {
            NotificationManager m = c.getSystemService(NotificationManager.class);
            if (m != null) m.cancel(ID);
        } catch (RuntimeException failure) {
            RocketLog.failure("Unable to remove notification", failure);
        }
    }

    private static PendingIntent action(Context c, Command command) {
        return PendingIntent.getBroadcast(
                c,
                0,
                new Intent(c, RocketNotice.class).setAction(command.name()),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    static boolean publish(Context c, boolean active, boolean hidden) {
        try {
            if (!allowed(c)) return false;
            c.getSystemService(NotificationManager.class).notify(ID, build(c, active, hidden));
            return true;
        } catch (RuntimeException unavailable) {
            RocketLog.failure("Control notification unavailable", unavailable);
            return false;
        }
    }

    static Notification build(Context c, boolean active, boolean hidden) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        m.createNotificationChannel(
                new NotificationChannel(
                        CHANNEL, "Rocket Race controls", NotificationManager.IMPORTANCE_LOW));
        Notification.Builder b =
                new Notification.Builder(c, CHANNEL)
                        .setSmallIcon(android.R.drawable.ic_media_play)
                        .setContentTitle(
                                "Rocket Race • "
                                        + (RocketGuard.waiting()
                                                ? "Reconnecting Accessibility"
                                                : active ? "Running" : "Stopped"))
                        .setContentText(
                                hidden ? "Floating controls hidden" : "Macro controls for Roblox")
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
        return b.build();
    }
}
