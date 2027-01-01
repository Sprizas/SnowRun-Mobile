package com.snowrun.mobile;

import static com.snowrun.mobile.RocketVision.*;
import static com.snowrun.mobile.RunEngine.*;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

import javax.imageio.ImageIO;

/** Host-JVM tests. Time is virtual. No Android process or game is running. */
public final class RecoveryChecks {
    private static int checks;

    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
        checks++;
    }

    private static View scene(String name) {
        View f = new View();
        switch (name) {
            case "menu" -> {
                f.menu = true;
                f.startX = .5f;
                f.startY = .75f;
            }
            case "loading" -> f.loading = true;
            case "lobby" -> f.lobby = true;
            case "rewards" -> f.rewards = true;
            case "finished" -> f.finished = true;
            case "yes" -> {
                f.yesX = .42f;
                f.yesY = .65f;
            }
            case "network" -> {
                f.reconnectX = .63f;
                f.reconnectY = .68f;
            }
            case "countdown", "flight", "max" -> {
                f.health = 3;
                f.endX = .90f;
                f.endY = .92f;
                f.confidence = .95f;
                f.countdown = name.equals("countdown");
                f.fill = f.countdown ? 0 : name.equals("flight") ? .35f : .99f;
                f.multiplier = f.fill > .8f ? 12 : 5;
                f.player = new Mark(320, 180, 13, 1);
                f.rings.add(new Mark(376, 155, 20, 1));
            }
        }
        return f;
    }

    private static Action tick(RocketEngine e, View v, long t) {
        return e.step(v, t, t);
    }

    private static void frozen() {
        for (String screen :
                new String[] {
                    "unknown",
                    "lobby",
                    "menu",
                    "loading",
                    "countdown",
                    "flight",
                    "max",
                    "yes",
                    "rewards",
                    "finished",
                    "network",
                    "stale"
                }) {
            RocketEngine e = new RocketEngine(true, 100, new RocketStats());
            e.begin(0);
            View v = scene(screen);
            long start = 0;
            if (screen.equals("yes")) {
                e.setLeaveDelay(0);
                tick(e, scene("max"), 0);
                tick(e, scene("max"), 360);
                start = 720;
            }
            int taps = 0, moves = 0;
            boolean stopped = false;
            for (long t = start; t < 320000; t += 360) {
                Action a =
                        screen.equals("stale") ? e.step(scene("menu"), t - 600, t) : tick(e, v, t);
                if (a.kind == Kind.TAP) taps++;
                if (a.kind == Kind.MOVE) moves++;
                if (a.kind == Kind.STOP) {
                    stopped = true;
                    break;
                }
            }
            check(
                    stopped && e.deadline < 0 && e.state == RocketEngine.Phase.STOPPED,
                    "bounded " + screen);
            check(taps <= 7, screen + " tap bound");
            if (screen.equals("lobby"))
                check(moves > 2 && moves <= 6, "retry blocked lobby with finite inputs");
            if (screen.equals("stale") || screen.equals("unknown") || screen.equals("countdown"))
                check(taps + moves == 0, "no speculative gestures");
            if (screen.equals("network")) check(taps == 3, "bounded network attempts");
        }
        RocketEngine e = new RocketEngine(true, 100, new RocketStats());
        e.begin(0);
        for (long t = 0; t < 310000; t += 360) {
            Action a = tick(e, scene(t % 720 == 0 ? "loading" : "menu"), t);
            if (a.kind == Kind.STOP) break;
        }
        check(e.state == RocketEngine.Phase.STOPPED, "flickering phases cannot reset progress");
    }

    private static void recovery() {
        RocketStats stats = new RocketStats();
        RocketEngine e = new RocketEngine(true, 100, stats);
        e.begin(0);
        for (long t = 0; t < 24000; t += 360) tick(e, scene("lobby"), t);
        check(e.watch.rescans == 1, "verified lobby reset");
        check(tick(e, scene("menu"), 24500).kind == Kind.TAP, "late menu");
        check(e.watch.successes == 1, "confirmed forward progress after recovery");
        tick(e, scene("loading"), 25000);
        for (long t = 25500; t < 63000; t += 360) tick(e, scene("loading"), t);
        tick(e, scene("flight"), 63500);
        check(e.watch.successes == 2, "long loading");
        tick(e, scene("max"), 64000);
        tick(e, scene("max"), 64360);
        check(e.deadline == 69360, "armed exit");
        tick(e, scene("network"), 64720);
        check(!e.reconnectTap, "single frame cannot authorize reconnect");
        Action reconnect = tick(e, scene("network"), 65080);
        check(
                e.reconnectTap && reconnect.kind == Kind.TAP && e.deadline < 0,
                "reconnect discards pending exit");
        check(
                tick(e, scene("yes"), 65800).kind != Kind.TAP && e.due(69360) == null,
                "no stale confirmation");
        tick(e, scene("menu"), 70200);
        check(
                stats.success == 0 && stats.interruptions == 1,
                "interruption does not fabricate rewards");
        tick(e, scene("flight"), 73000);
        tick(e, scene("rewards"), 76000);
        tick(e, scene("flight"), 78000);
        tick(e, scene("flight"), 78360);
        check(
                e.state == RocketEngine.Phase.FLYING && stats.completed == 1,
                "reacquire flight if return menu missed");
        e.stop();
        check(
                tick(e, scene("menu"), 160000).kind == Kind.WAIT && e.due(160000) == null,
                "manual stop is terminal");
    }

    private static void gaugeDropout() {
        RocketStats stats = new RocketStats();
        RocketEngine engine = new RocketEngine(true, 100, stats);
        engine.setLeaveDelay(0);
        engine.begin(0);
        tick(engine, scene("max"), 100);
        tick(engine, scene("max"), 460);
        View lost = scene("flight");
        lost.fill = 0;
        lost.multiplier = 0;
        for (int i = 1; i <= 16; i++) {
            Action a = tick(engine, lost, 460 + 42L * i);
            check(
                    a.kind != Kind.TAP && engine.deadline == 460 && stats.completed == 0,
                    "live frame with missing fill must never create a new cycle");
        }
        tick(engine, scene("max"), 1520);
        tick(engine, scene("rewards"), 2000);
        check(
                stats.success == 1 && stats.completed == 1 && stats.rewards == 1,
                "one result after fill recovers");
    }

    private static void barFailure() {
        RocketEngine e = new RocketEngine(true, 100, new RocketStats());
        e.begin(0);
        View v = scene("max");
        v.multiplier = 8;
        boolean tap = false;
        for (int t = 0; t < 10000; t += 360) tap |= tick(e, v, t).kind == Kind.TAP;
        check(
                !tap && e.deadline < 0 && e.watch.rescans == 1,
                "full bar without active star triggers rescan only");
        tick(e, scene("max"), 10500);
        tick(e, scene("max"), 10860);
        check(e.deadline == 15860, "two new confirmations after rescan");
        e.stop();
        check(e.due(15860) == null, "no alarm after STOP");
    }

    private static void service() {
        check(
                RebindWindow.recentSystemLoss(1200000, 1185000, 0, true, true),
                "confirmed recent low memory");
        check(
                !RebindWindow.recentSystemLoss(1200000, 1185000, 0, true, false),
                "unknown termination is never authorization");
        check(!RebindWindow.recentSystemLoss(1200000, 1185000, 0, false, true), "no boot restart");
        check(
                !RebindWindow.recentSystemLoss(1200000, 1110000, 0, true, true),
                "expired process checkpoint");
        check(
                !RebindWindow.recentSystemLoss(1200000, 1185000, 1100000, true, true),
                "no rapid process restart loop");
        RebindWindow bind = new RebindWindow();
        check(!bind.open(0, false), "permission required");
        check(bind.open(0, true) && !bind.ready(100, true, true), "no immediate restart");
        check(!bind.ready(650, true, false), "foreign app cannot resume");
        check(
                !bind.ready(1100, true, true) && bind.ready(1600, true, true),
                "stable Roblox and service rebound");
        check(!bind.ready(2200, true, true), "no duplicate resume");
        bind.open(3000, true);
        bind.cancel();
        check(!bind.ready(4000, true, true) && !bind.ready(5000, true, true), "STOP during rebind");
        bind.open(6000, true);
        check(!bind.ready(67500, true, true) && !bind.waiting(), "expired handoff");
        check(!bind.open(68000, true), "avoid reconnect loop");
        check(
                bind.open(700000, true) && !bind.ready(701000, false, true) && !bind.waiting(),
                "revocation cancels restart");
        RocketHealth h = new RocketHealth();
        check(h.missing(500) && h.missing(19000) && !h.missing(20500), "brief null root tolerated");
        for (RocketHealth.Retry retry : new RocketHealth.Retry[] {h.capture, h.gesture, h.loop}) {
            long last = 0;
            int attempts = 0;
            while (attempts < 16) {
                long delay = retry.fail();
                if (delay < 0) break;
                check(delay > 0 && delay >= last && delay <= 20000, "bounded backoff");
                attempts++;
                last = delay;
            }
            check(attempts < 16 && retry.ok() && !retry.ok(), "recovery consumed only once");
        }
        h.nextWork = 25000;
        check(
                !h.overdue(25500, false, false, false) && h.overdue(29000, false, false, false),
                "lost schedule");
        check(
                !h.overdue(30000, false, false, true) && !h.overdue(30000, false, true, false),
                "no duplicate capture");
        h.analysisSince = 30000;
        check(h.overdue(36500, true, false, false), "vision stall");
        h.suspended = true;
        check(!h.overdue(75000, true, false, false), "no work behind notification shade");
        for (ControlState.Mode mode : ControlState.Mode.values()) {
            check(
                    ControlState.needsRepair(mode, true, false, 1500)
                            == (mode != ControlState.Mode.HIDDEN),
                    "repair detached control " + mode);
            check(
                    !ControlState.needsRepair(mode, true, false, 300)
                            && !ControlState.needsRepair(mode, true, true, 2500),
                    "allow delayed attach " + mode);
            RebindWindow window = new RebindWindow();
            window.open(0, true);
            ControlState.dispatch(
                    ControlState.Command.STOP,
                    true,
                    mode,
                    new ControlState.Actions() {
                        public void stopFromNotice() {
                            window.cancel();
                        }

                        public void startFromNotice() {
                            throw new AssertionError();
                        }

                        public void visibility(ControlState.Mode choice) {
                            throw new AssertionError();
                        }
                    });
            check(!window.waiting(), "STOP clears rebind in " + mode);
        }
    }

    private static int[] text(String word, int size) {
        BufferedImage im = new BufferedImage(260, 42, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setColor(Color.WHITE);
        g.setFont(new Font("Dialog", Font.BOLD, size));
        g.drawString(word, 2, 32);
        g.dispose();
        return im.getRGB(0, 0, 260, 42, null, 0, 260);
    }

    private static void dialog() throws Exception {
        ReconnectPrompt prompt = new ReconnectPrompt();
        for (int i = 0; i < 3; i++)
            prompt.reference(i, text(ReconnectPrompt.WORDS[i], 13), 260, 42);
        for (String title : new String[] {"Disconnected", "Settings"})
            for (String button : new String[] {"Reconnect", "Purchase"}) {
                BufferedImage im = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = im.createGraphics();
                g.setFont(new Font("Dialog", Font.BOLD, 13));
                g.setColor(Color.WHITE);
                g.fillRect(350, 185, 119, 30);
                g.drawString(title, 287, 100);
                g.drawString("Leave", 245, 204);
                g.setColor(Color.BLACK);
                g.drawString(button, 370, 204);
                g.dispose();
                View v = new View();
                prompt.detect(im.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH), v);
                check(
                        (v.reconnectX > 0)
                                == (title.equals("Disconnected") && button.equals("Reconnect")),
                        "word and modal match");
            }
        try (var files = Files.list(Path.of("checks/fixtures/rocket"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".png")).toList()) {
                BufferedImage im = ImageIO.read(file.toFile());
                View v = new View();
                prompt.detect(im.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH), v);
                check(v.reconnectX == 0, "no reconnect on " + file);
            }
        }
    }

    private static void rotate() throws Exception {
        Path dir = Files.createTempDirectory("rr-log");
        try {
            RollingLog log = new RollingLog(dir.toFile());
            for (int i = 0; i < 1400; i++)
                log.append(i * 15000L, "sample-" + i + " " + "x".repeat(1400));
            String read =
                    new String(new RollingLog(dir.toFile()).snapshot(), StandardCharsets.UTF_8);
            check(
                    !read.contains("sample-0 ") && read.contains("sample-1399 "),
                    "rotate and reopen");
            try (var files = Files.list(dir)) {
                var paths = files.toList();
                check(paths.size() == RollingLog.PARTS, "fixed log files");
                for (Path p : paths) check(Files.size(p) <= RollingLog.LIMIT, "log size bound");
            }
        } finally {
            try (var files = Files.list(dir)) {
                for (Path p : files.toList()) Files.delete(p);
            }
            Files.delete(dir);
        }
    }

    private static void simulatedDay() {
        RocketStats stats = new RocketStats();
        RocketEngine engine = new RocketEngine(true, 100, stats);
        engine.begin(0);
        View[] cycle = new View[200];
        for (int i = 0; i < cycle.length; i++)
            cycle[i] =
                    scene(
                            i == 0
                                    ? "menu"
                                    : i < 10
                                            ? "loading"
                                            : i < 18
                                                    ? "countdown"
                                                    : i < 155
                                                            ? "flight"
                                                            : i < 174
                                                                    ? "max"
                                                                    : i < 178
                                                                            ? "yes"
                                                                            : i < 182
                                                                                    ? "finished"
                                                                                    : i < 193
                                                                                            ? "rewards"
                                                                                            : "lobby");
        long now = 0;
        int starts = 0, exits = 0, yes = 0;
        for (int race = 0; race < 1200; race++) {
            engine.setLeaveDelay(new int[] {0, 1, 5, 27, 50}[race % 5]);
            boolean exited = false, confirmed = false;
            for (View view : cycle) {
                Action a = tick(engine, view, now);
                if (a.kind == Kind.STOP) throw new AssertionError(a.reason);
                if (a.kind == Kind.TAP) {
                    if (view.menu) starts++;
                    else if (view.yesX > 0 && !confirmed) {
                        yes++;
                        confirmed = true;
                    } else if (view.maximum() && !exited) {
                        exits++;
                        exited = true;
                    }
                }
                now += 360;
            }
        }
        check(
                now == 86400000L && starts == 1200 && exits == 1200 && yes == 1200,
                "simulated day of state decisions");
        check(
                stats.completed == 1200
                        && stats.success == 1200
                        && stats.rewards == 1200
                        && engine.deadline < 0,
                "one count per synthetic cycle");
        System.out.println(
                "Simulated 24 hours, 240000 observations and 1200 scripted cycles. JVM heap limit "
                        + Runtime.getRuntime().maxMemory()
                        + " bytes.");
    }

    public static void main(String[] args) throws Exception {
        frozen();
        recovery();
        gaugeDropout();
        barFailure();
        service();
        dialog();
        rotate();
        simulatedDay();
        System.out.println("Passed " + checks + " recovery assertions.");
    }
}
