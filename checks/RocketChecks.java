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
            check(
                    e.state == FIVE_SECOND_WAIT && a.kind != Kind.TAP && e.deadline == 19660,
                    "safe flight");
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
        switchOrStop();
        System.out.println("Passed " + assertions + " Rocket Race assertions.");
    }
}
