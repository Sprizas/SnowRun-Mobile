package com.snowrun.mobile;

import static com.snowrun.mobile.RocketEngine.Phase.*;
import static com.snowrun.mobile.RocketVision.*;
import static com.snowrun.mobile.RunEngine.*;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Arrays;

import javax.imageio.ImageIO;

public final class RocketChecks {
    private static RocketVision vision;
    private static int assertions;

    private static void check(boolean ok, String msg) {
        assertions++;
        if (!ok) throw new AssertionError(msg);
    }

    private static int[] image(String name) throws Exception {
        BufferedImage im = ImageIO.read(new File("checks/fixtures/rocket/" + name + ".png"));
        return im.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH);
    }

    private static View frame(String file) throws Exception {
        return vision.read(image(file), 1);
    }

    private static Action tick(RocketEngine e, View v, long t) {
        return e.step(v, t, t);
    }

    private static void pixels() throws Exception {
        check(frame("menu").menu, "real menu");
        int[] decoy = image("menu");
        Arrays.fill(decoy, 0, WIDTH * 90, 0);
        check(!vision.read(decoy, 1).menu, "green button alone");
        check(frame("loading").loading, "Gameplay Paused");
        check(frame("countdown").countdown, "countdown");
        check(frame("five").multiplier == 5, "first star");
        View day = frame("day");
        check(day.flight() && day.health == 3 && !day.maximum(), "day, three hearts");
        check(day.player != null && Math.abs(day.player.x - 320) < 14, "rocket");
        check(
                day.rings.stream().anyMatch(m -> Math.hypot(m.x - 332, m.y - 164) < 9 && m.r > 28),
                "day ring");
        View almost = frame("eight");
        check(
                almost.multiplier == 8 && almost.fill > .76 && !almost.maximum(),
                "×12 label + high fill without an active star");
        View max = frame("twelve");
        check(max.maximum() && max.endX > .86 && max.endY > .91, "verified ×12 and exit");
        int[] broken = image("twelve");
        for (int y = 208; y < 235; y++)
            Arrays.fill(broken, y * WIDTH + 604, y * WIDTH + 616, 0xff262437);
        check(!vision.read(broken, 1).maximum(), "stars do not replace actual fill");
        View night = frame("night");
        check(
                night.maximum() && night.health == 2 && night.player != null,
                "night with two hearts");
        check(frame("confirm").yesX > .39 && frame("confirm").yesX < .46, "dialog title + yes");
        check(frame("tooltip").yesX > 0, "tooltip covers End and leaves Yes");
        int[] yes = image("confirm");
        Arrays.fill(yes, 0, WIDTH * 130, 0);
        check(vision.read(yes, 1).yesX == 0, "unrelated yes dialog");
        check(frame("finish").finished, "score banner");
        check(frame("reward").rewards, "reward reveal");
        View cloud = frame("cloud"), rocket = frame("firework");
        check(
                cloud.dangers.stream().anyMatch(m -> Math.hypot(m.x - 340, m.y - 145) < 12),
                "isolated cloud");
        check(
                rocket.dangers.stream().anyMatch(m -> Math.hypot(m.x - 340, m.y - 156) < 12),
                "striped firework");
        int[] space = new int[WIDTH * HEIGHT];
        for (int y = 133; y < 162; y++)
            for (int x = 300; x < 329; x++)
                if (Math.hypot(x - 315, y - 148) < 14) space[y * WIDTH + x] = 0xff575458;
        for (int y = 162; y < 172; y++)
            Arrays.fill(space, y * WIDTH + 373, y * WIDTH + 383, 0xffe62827);
        View sky = new View();
        new RocketObjects(100).scan(space, sky);
        check(
                sky.dangers.size() == 1 && Math.abs(sky.dangers.get(0).x - 315) < 2,
                "asteroid, ignore gem");
        // Physical 16:9 screen with a right-anchored and height-scaled HUD.
        int[] stretched = new int[WIDTH * HEIGHT], original = image("twelve");
        for (int y = 0; y < HEIGHT; y++)
            for (int x = 500; x < WIDTH; x++)
                stretched[y * WIDTH + x] =
                        original[
                                y * WIDTH
                                        + Math.min(
                                                WIDTH - 1, Math.round(WIDTH - (WIDTH - x) * .8f))];
        check(vision.read(stretched, .8f).maximum(), "right-anchored 16:9 HUD");
    }

    private static void loop() throws Exception {
        RocketStats s = new RocketStats();
        RocketEngine e = new RocketEngine(true, 100, s);
        View menu = frame("menu"),
                almost = frame("eight"),
                max = frame("twelve"),
                yes = frame("confirm"),
                finish = frame("finish"),
                rewards = frame("reward"),
                unknown = new View();
        check(tick(e, menu, 1).kind == Kind.WAIT && e.state == IDLE, "idle");
        e.begin(0);
        check(tick(e, yes, 2).kind == Kind.WAIT, "no unsolicited confirmation");
        check(tick(e, menu, 370).kind == Kind.TAP && e.state == START_RACE, "start");
        check(tick(e, menu, 750).kind == Kind.WAIT, "no double start");
        check(
                tick(e, frame("loading"), 1200).kind == Kind.WAIT && e.state == LOADING,
                "no taps during loading");
        check(
                tick(e, frame("countdown"), 7500).kind == Kind.WAIT && e.state == COUNTDOWN,
                "no premature steering");
        tick(e, almost, 11500);
        tick(e, max, 12000);
        tick(e, almost, 12360);
        check(e.deadline < 0 && e.state == FLYING, "transient maximum");
        tick(e, max, 12800);
        tick(e, max, 12800);
        check(e.deadline < 0, "duplicate timestamp");
        tick(e, max, 13300);
        tick(e, max, 14300);
        check(e.deadline < 0, "long gap");
        tick(e, max, 14660);
        check(e.deadline == 19660 && e.state == MAX_MULTIPLIER_REACHED, "one monotonic deadline");
        for (long t = 15020; t < 19660; t += 360) {
            Action a = tick(e, max, t);
            check(e.state == EXIT_WAIT && a.kind != Kind.TAP && e.deadline == 19660, "safe flight");
            check(a.kind != Kind.MOVE || a.ms + t < 19660, "release before exit");
        }
        check(e.due(19659) == null, "never early");
        Action exit = e.due(19660);
        check(exit != null && exit.x == max.endX && e.state == END_RACE, "exact deadline");
        check(e.due(19661) == null, "alarm cannot fire twice");
        check(tick(e, yes, 20000).x == yes.yesX, "positive confirmation");
        check(tick(e, yes, 20360).kind == Kind.WAIT, "single confirmation");
        tick(e, finish, 21000);
        tick(e, finish, 21400);
        check(s.success == 1 && s.completed == 1 && e.deadline < 0, "confirmed completion");
        for (int t = 22000; t < 24000; t += 380)
            check(tick(e, rewards, t).kind == Kind.WAIT, "leave rewards alone");
        check(s.rewards == 1 && e.state == CLAIM_REWARDS, "deduplicate reward screen");
        tick(e, unknown, 24500);
        check(e.state == RESTART, "restart");
        View spawn = new View();
        spawn.lobby = true;
        tick(e, spawn, 25000);
        Action back = tick(e, spawn, 25400);
        check(back.kind == Kind.MOVE && back.y > 0 && back.ms < 400, "backward re-entry");
        check(
                tick(e, menu, 25800).kind == Kind.TAP && s.cycleCount == 1 && s.cycleTime == 25430,
                "measure start to menu");
        tick(e, almost, 32100);
        tick(e, rewards, 36000);
        check(
                s.completed == 2 && s.success == 1 && s.rewards == 2 && e.deadline < 0,
                "premature end");
        tick(e, menu, 38000);
        tick(e, max, 40000);
        tick(e, max, 40360);
        check(e.deadline == 45360, "new race arms a new alarm");
        check(e.due(45360) == null, "stale button");
        check(tick(e, unknown, 45400).kind == Kind.WAIT, "missing button");
        check(tick(e, max, 45800).kind == Kind.TAP, "rescan late exit");
        e.stop();
        check(
                e.state == STOPPED && tick(e, yes, 46200).kind == Kind.WAIT && e.due(46400) == null,
                "stop in dialog");
        s.elapsed = 1800000;
        check(s.hourly(s.success) == 2 && s.reachCount == 1, "hourly includes failures");
        RocketEngine once = new RocketEngine(false, 100, new RocketStats());
        once.begin(0);
        tick(once, almost, 500);
        tick(once, rewards, 880);
        check(tick(once, menu, 1300).kind == Kind.STOP, "restart disabled");
    }

    private static void steering() {
        View v = new View();
        v.health = 3;
        v.player = new Mark(339, 181, 13, 1);
        v.rings.add(new Mark(376, 155, 20, 1));
        RocketPilot p = new RocketPilot(100);
        Action a = p.steer(v, 0, 40, false, 300);
        check(a.kind == Kind.MOVE && a.x > 0 && a.y < 0 && a.ms < 300, "dynamic vector");
        v.rings.clear();
        p.steer(v, 600, 40, false, 300);
        check(p.target == null, "lost target");
        v.dangers.add(new Mark(351, 181, 15, 1));
        v.health = 1;
        a = p.steer(v, 980, 60, true, 200);
        check(a.kind == Kind.MOVE && a.x < 0 && a.ms <= 200, "protect low health during delay");
        check(p.steer(v, 1380, 50, true, 60).kind == Kind.WAIT, "no collision with exit stroke");
        v.joyX = .16f;
        v.joyY = .7f;
        p.calibrate(v);
        check(p.originX == .16f && p.originY == .7f, "joystick calibration");
    }

    private static void leaveDelay() throws Exception {
        View max = frame("twelve"),
                yes = frame("confirm"),
                menu = frame("menu"),
                rewards = frame("reward");
        check(
                RocketEngine.DEFAULT_TENTHS == 50
                        && RocketEngine.delay(-2) == 0
                        && RocketEngine.delay(52) == 5000,
                "safe defaults and bounds");
        for (int n = 0; n <= 50; n++) {
            RocketEngine e = new RocketEngine(true, 100, new RocketStats());
            e.setLeaveDelay(n);
            e.begin(0);
            check(
                    tick(e, max, 100).kind != Kind.TAP && e.deadline < 0,
                    "need second ×12 observation");
            Action confirmed = e.step(max, 460, 487);
            long due = 487 + n * 100L;
            check(e.deadline == due, "wait starts at confirmation");
            check(
                    e.hasExitFrameAt(due) == (due - 460 <= 520),
                    "rescan if deadline would outlive the button");
            check((confirmed.kind == Kind.TAP) == (n == 0), "only zero taps on the same frame");
            if (n > 0) {
                for (long t = 487 + 360; t < due; t += 360) {
                    Action a = tick(e, max, t);
                    check(e.deadline == due && a.kind != Kind.TAP, "repeat must not rearm");
                    check(a.kind != Kind.MOVE || t + a.ms < due, "no overrun");
                }
                check(e.due(due - 1) == null, "not one millisecond early");
                confirmed = e.due(due);
            }
            check(
                    confirmed != null
                            && confirmed.kind == Kind.TAP
                            && confirmed.x == max.endX
                            && confirmed.y == max.endY,
                    "correct end button");
            e.setLeaveDelay(50);
            check(
                    e.deadline == due && e.due(due + 1) == null,
                    "no duplicate exit or late reschedule");
            check(tick(e, yes, due + 360).kind == Kind.TAP, "continue to Yes");
            e.stop();
        }

        RocketStats stats = new RocketStats();
        RocketEngine e = new RocketEngine(true, 100, stats);
        e.begin(0);
        tick(e, menu, 1);
        for (int i = 0; i < 4; i++) {
            int t = i * 12000;
            e.setLeaveDelay(27);
            tick(e, max, t + 500);
            tick(e, max, t + 860);
            check(e.deadline == t + 3560, "independent countdown for each race");
            tick(e, max, t + 1220);
            e.setLeaveDelay(5);
            check(
                    e.deadline == t + 1360 && e.due(t + 1359) == null,
                    "live edit relative to first confirmation");
            if (i % 2 == 1) {
                e.setLeaveDelay(0);
                check(
                        e.deadline == t + 860 && e.due(t + 1221) != null,
                        "elapsed shortened delay exits immediately");
            } else check(e.due(t + 1360) != null, "live 0.5s");
            tick(e, yes, t + 1750);
            tick(e, rewards, t + 2400);
            check(e.deadline < 0 && stats.success == i + 1, "completion disarms timer");
            check(tick(e, menu, t + 12000).kind == Kind.TAP, "restart after reward");
        }
        e.setLeaveDelay(27);
        tick(e, max, 48500);
        tick(e, max, 48860);
        e.stop();
        e.setLeaveDelay(0);
        check(e.due(48861) == null && e.deadline < 0, "stop disarms even after a setting change");
    }

    private static void controls() {
        check(
                !ControlState.dragged(3, 4, 5) && ControlState.dragged(-4, 4, 5),
                "touch slop distinguishes tap and drag");
        for (ControlState.Mode mode : ControlState.Mode.values()) {
            check(ControlState.Mode.read(mode.name(), true) == mode, "visibility round trip");
        }
        check(
                ControlState.Mode.read("HIDDEN", false) == ControlState.Mode.EXPANDED,
                "permission revoked must leave a stop control");
        check(ControlState.Mode.read("other", true) == ControlState.Mode.EXPANDED, "unknown mode");
        ControlState initial = new ControlState(56, 24, 2690, 1200, 630, 120);
        ControlState.Position drag = initial.place(730, 810, false);
        float fx = initial.fractionX(drag.x), fy = initial.fractionY(drag.y);
        ControlState.Position restored = initial.restore(fx, fy, false);
        check(restored.x == 730 && restored.y == 810, "restore expanded after minimizing");
        for (int[] size :
                new int[][] {
                    {2712, 1220}, {1280, 720}, {2400, 1080}, {1920, 1200}, {1024, 768}, {800, 360}
                }) {
            ControlState panel = new ControlState(56, 26, size[0] - 40, size[1] - 24, 600, 118);
            ControlState bubble = new ControlState(56, 26, size[0] - 40, size[1] - 24, 118, 118);
            ControlState.Position adjusted = panel.restore(fx, fy, false);
            check(
                    Math.abs(panel.fractionX(adjusted.x) - fx) < .01f
                            && Math.abs(panel.fractionY(adjusted.y) - fy) < .01f,
                    "proportional restoration");
            check(
                    panel.restore(-1, 5, false).x == 56
                            && panel.restore(-1, 5, false).y == panel.maxY,
                    "clamp saved positions");
            int midX = (bubble.left + bubble.maxX) / 2, midY = (bubble.top + bubble.maxY) / 2;
            check(
                    bubble.place(57, midY, true).x == bubble.left
                            && bubble.place(size[0], midY, true).x == bubble.maxX,
                    "snap sides");
            check(
                    bubble.place(midX, 32, true).y == bubble.top
                            && bubble.place(midX, size[1] - 145, true).y == bubble.maxY,
                    "snap top and bottom");
            ControlState.Position edge =
                    bubble.restore(bubble.fractionX(bubble.maxX), bubble.fractionY(midY), true);
            check(
                    edge.x == bubble.maxX && edge.y == midY,
                    "bubble round trip independent of expanded coordinates");
        }
        check(ControlState.coversHud(1120, 300, 120, 120, 1280, 720), "protect reward bar");
        check(
                ControlState.coversHud(580, 450, 160, 130, 1280, 720),
                "protect Start and Yes buttons");
    }

    private static void noticeDuringFlight() throws Exception {
        RocketEngine e = new RocketEngine(true, 100, new RocketStats());
        class Host implements ControlState.Actions {
            ControlState.Mode display = ControlState.Mode.EXPANDED;
            int starts, stops;

            public void startFromNotice() {
                starts++;
                e.begin(0);
            }

            public void stopFromNotice() {
                stops++;
                e.stop();
            }

            public void visibility(ControlState.Mode mode) {
                display = mode;
            }

            void press(ControlState.Command command) {
                ControlState.dispatch(
                        command, e.state != IDLE && e.state != STOPPED, display, this);
            }
        }
        Host host = new Host();
        host.press(ControlState.Command.HIDE);
        host.press(ControlState.Command.START);
        host.press(ControlState.Command.START);
        check(
                host.display == ControlState.Mode.HIDDEN && host.starts == 1,
                "start once while hidden");
        View max = frame("twelve");
        tick(e, max, 100);
        tick(e, max, 460);
        long due = e.deadline;
        host.press(ControlState.Command.SHOW);
        check(host.display == ControlState.Mode.EXPANDED, "notification restores expanded");
        host.visibility(ControlState.Mode.MINIMIZED);
        tick(e, max, 820);
        host.visibility(ControlState.Mode.EXPANDED);
        host.press(ControlState.Command.HIDE);
        tick(e, max, 1180);
        host.press(ControlState.Command.DISMISS);
        check(
                host.display == ControlState.Mode.EXPANDED,
                "lost notification recovers hidden controls");
        host.press(ControlState.Command.HIDE);
        check(
                e.state == EXIT_WAIT && e.deadline == due && host.starts == 1 && host.stops == 0,
                "mode changes leave running session and alarm intact");
        tick(e, max, due - 200);
        host.press(ControlState.Command.STOP);
        check(
                host.stops == 1
                        && e.state == STOPPED
                        && e.due(due) == null
                        && e.deadline < 0
                        && host.display == ControlState.Mode.HIDDEN,
                "hidden STOP cancels pending deadline");
    }

    private static void overlayFixtures() throws Exception {
        // Simulate the legacy screenshot mask in normalized 678 x 305 frames.
        // No real WindowManager or Android input is exercised by these checks.
        for (int[] wh : new int[][] {{192, 40}, {192, 104}, {40, 40}}) {
            ControlState bounds = new ControlState(10, 12, WIDTH - 10, HEIGHT - 10, wh[0], wh[1]);
            for (int[] xy : new int[][] {{575, 130}, {281, 205}, {20, 200}}) {
                ControlState.Position desired = bounds.place(xy[0], xy[1], wh[0] == 40);
                check(
                        bounds.forCapture(desired, WIDTH, HEIGHT, false) == desired,
                        "window capture allows arbitrary position");
                ControlState.Position actual = bounds.forCapture(desired, WIDTH, HEIGHT, true);
                for (String scene : new String[] {"menu", "twelve", "eight", "confirm", "reward"}) {
                    int[] p = image(scene);
                    for (int i = actual.y; i < actual.y + wh[1]; i++) {
                        Arrays.fill(
                                p, i * WIDTH + actual.x, i * WIDTH + actual.x + wh[0], 0xff161e25);
                    }
                    View v = vision.read(p, 1);
                    boolean readable =
                            switch (scene) {
                                case "menu" -> v.menu;
                                case "twelve" -> v.maximum();
                                case "eight" -> v.multiplier == 8 && !v.maximum();
                                case "confirm" -> v.yesX > 0;
                                case "reward" -> v.rewards;
                                default -> false;
                            };
                    check(
                            readable,
                            "masked " + scene + " at " + actual.x + "," + actual.y + " width "
                                    + wh[0]);
                }
            }
        }
    }

    private static void switchOrStop() throws Exception {
        RocketEngine e = new RocketEngine(true, 100, new RocketStats());
        e.begin(0);
        View max = frame("twelve");
        tick(e, max, 100);
        tick(e, max, 500);
        tick(e, max, 5300);
        check(e.deadline == 5500, "pending timer");
        CallbackWatch w = new CallbackWatch();
        long old = w.begin(true);
        e.stop();
        w.reset();
        long fresh = w.begin(false);
        check(
                e.due(5500) == null && !w.complete(old) && w.complete(fresh),
                "switch cancels armed exit and ignores stale callbacks");
        check(tick(e, max, 5700).kind == Kind.WAIT, "stale captures cannot revive stopped engine");
    }

    public static void main(String[] args) throws Exception {
        vision = new RocketVision(RunEngineChecks::asset, 100);
        pixels();
        loop();
        steering();
        leaveDelay();
        controls();
        noticeDuringFlight();
        overlayFixtures();
        switchOrStop();
        System.out.println("Passed " + assertions + " Rocket Race assertions.");
    }
}
