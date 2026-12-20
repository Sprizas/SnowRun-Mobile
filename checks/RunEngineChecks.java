package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;
import static com.snowrun.mobile.RunEngine.Kind.*;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;

import javax.imageio.ImageIO;

/** Exercises production decisions using real button assets and synthetic playfields. */
public final class RunEngineChecks {
    private static Template start, menu, running, lobby;
    private static final long T = 10_000;
    private static final int RED = 0xffe62831;
    private static int assertions;

    static Template asset(String name) throws IOException {
        BufferedImage im = ImageIO.read(new File("app/src/main/assets/" + name + ".png"));
        int w = im.getWidth(), h = im.getHeight();
        return new Template(w, h, im.getRGB(0, 0, w, h, null, 0, w));
    }

    static int[] frame(int color) {
        int[] p = new int[WIDTH * HEIGHT];
        Arrays.fill(p, color);
        return p;
    }

    static void paste(int[] p, Template template, int x, int y) {
        for (int j = 0; j < template.h; j++)
            System.arraycopy(template.p, j * template.w, p, (y + j) * WIDTH + x, template.w);
    }

    static void rect(int[] p, int x, int y, int w, int h, int color) {
        for (int j = y; j < y + h; j++) Arrays.fill(p, j * WIDTH + x, j * WIDTH + x + w, color);
    }

    static int[] arena(int bg) {
        int[] p = frame(bg);
        paste(p, running, 408, 65);
        return p;
    }

    static int[] entrance() {
        int[] p = frame(0xfffafafa);
        paste(p, start, 305, 212);
        paste(p, menu, 261, 66);
        return p;
    }

    static RunEngine fresh() {
        return new RunEngine(start, menu, running, lobby, T - 5000);
    }

    static void check(boolean ok, String message) {
        assertions++;
        if (!ok) throw new AssertionError(message);
    }

    static Action expect(Action a, Kind k) {
        check(a.kind == k, "Expected " + k + ", got " + a.kind + " " + a.reason);
        return a;
    }

    static RunEngine ready() {
        RunEngine e = fresh();
        Action tap = expect(e.step(entrance(), -1, T - 4000), TAP);
        check(
                Math.abs(tap.x * WIDTH - 337.5) < .01 && Math.abs(tap.y * HEIGHT - 224) < .01,
                "Start center");
        Action wait = expect(e.step(arena(-1), -1, T - 3000), WAIT);
        check(wait.ms == 3000 && e.state == State.COUNTDOWN, "Countdown after detection");
        expect(e.step(arena(-1), -1, T - 1), WAIT);
        return e;
    }

    static void lifecycle() {
        int[] blank = frame(-1), partial = frame(-1);
        paste(partial, start, 305, 212);
        RunEngine e = fresh();
        check(expect(e.step(blank, -1, T), MOVE).y == 1, "Walk backward");
        expect(e.step(partial, -1, T + 700), WAIT);
        expect(e.step(blank, -1, T + 1200), WAIT);
        expect(e.step(entrance(), -1, T + 1600), TAP);
        expect(e.step(blank, -1, T + 2000), WAIT);
        expect(e.step(blank, -1, T + 22000), STOP);
        expect(fresh().step(arena(-1), -1, T), STOP);
        expect(fresh().step(blank, -1, T + 8000), STOP);

        e = ready();
        int[] run = arena(-1);
        expect(e.step(run, -1, T), MOVE);
        check(e.state == State.RUN, "Entered run");
        long offset = 0;
        for (int misses : new int[] {4, 8}) {
            for (int i = 1; i <= misses; i++) expect(e.step(blank, -1, T + offset + i * 500), WAIT);
            check(e.state == (misses == 4 ? State.RETURN : State.REWARDS), "HUD loss");
            offset += misses * 500 + 400;
            expect(e.step(run, -1, T + offset), MOVE);
            check(e.state == State.RUN, "Reacquired same run");
        }
        int[] shifted = frame(-1);
        paste(shifted, running, 425, 66);
        expect(e.step(shifted, -1, T + 89_500), MOVE);
        expect(e.step(shifted, -1, T + 100_100), WAIT);
        check(e.state == State.RETURN, "Reacquisition preserved original guard time");

        e = ready();
        expect(e.step(run, -1, T), MOVE);
        int[] back = frame(-1);
        paste(back, lobby, 370, 242);
        for (int j = 0; j < 8; j++) expect(e.step(blank, -1, T + 90000 + j * 500), WAIT);
        check(e.state == State.REWARDS, "Wait for reward dismissal");
        expect(e.step(back, -1, T + 97000), WAIT);
        expect(e.step(blank, -1, T + 101000), WAIT);
        check(e.state == State.REWARDS, "No unconfirmed lobby entry");
        expect(e.step(back, -1, T + 102000), WAIT);
        check(e.state == State.APPROACH, "Confirmed lobby");
        expect(e.step(back, -1, T + 102500), MOVE);
        expect(e.step(back, -1, T + 103200), WAIT);
        expect(e.step(entrance(), -1, T + 104000), TAP);
        expect(e.step(run, -1, T + 105000), WAIT);
        expect(e.step(run, -1, T + 108000), MOVE);
        check(e.state == State.RUN, "Second run");
    }

    static void recovery() {
        RunEngine e = ready();
        int[] still = arena(0xffbfbfbf);
        rect(still, 334, 115, 10, 10, RED);
        expect(e.step(still, -1, T), MOVE);
        expect(e.step(still, -1, T + 1200), MOVE);
        Action retreat = expect(e.step(still, -1, T + 1900), MOVE);
        check(retreat.y > 0 && retreat.ms <= 500, "Recover after two motionless advances");
        expect(e.step(still, -1, T + 2400), TURN);
        Action avoid = expect(e.step(still, -1, T + 2900), MOVE);
        check(Math.abs(avoid.x) > .2, "Do not retry failed center in the same view");

        e = ready();
        for (int j = 0; j < 8; j++) {
            Action a = expect(e.step(still, 100 + j * 12, T + j * 900), MOVE);
            check(a.y < 0, "Rising size prevents false retreat");
        }
        e = ready();
        Action last = null;
        for (int j = 0; j <= 5; j++) {
            int[] p = arena(j % 2 == 0 ? -1 : 0xffdedede);
            rect(p, 334, 115, 10, 10, RED);
            rect(p, 414, 115, 8, 8, RED);
            last = expect(e.step(p, 150, T + j * 900), MOVE);
            check(last.y < 0, "Dry moving route should not back up");
        }
        check(last.x > .2, "Skip dry center while still moving");
        check(readSizePixels(new int[OCR_W * OCR_H]) == -1, "Ignore unreadable HUD");
    }

    static void routes() {
        int[] p = arena(-1);
        // One pickup on the right, two close pickups on opposite sides of a
        // lane boundary on the left. The two left candidates are reachable together.
        rect(p, 414, 135, 10, 10, RED);
        rect(p, 200, 135, 10, 10, RED);
        rect(p, 216, 135, 10, 10, RED);
        check(expect(ready().step(p, -1, T), MOVE).x < -.3, "Cluster across lanes");

        p = arena(-1);
        rect(p, 245, 139, 10, 10, RED);
        rect(p, 420, 139, 10, 10, RED);
        rect(p, 426, 102, 10, 10, RED);
        check(expect(ready().step(p, -1, T), MOVE).x > .2, "Prefer aligned second pickup");

        p = arena(-1);
        rect(p, 236, 130, 18, 12, RED);
        rect(p, 242, 130, 6, 12, 0xff20dc23);
        rect(p, 412, 130, 10, 10, RED);
        rect(p, 426, 130, 10, 10, RED);
        check(expect(ready().step(p, -1, T), MOVE).x > .2, "Merge touching ribbons");

        p = arena(-1);
        rect(p, 236, 120, 10, 10, RED);
        rect(p, 400, 98, 36, 36, 0xff10bbfe);
        check(expect(ready().step(p, -1, T), MOVE).x < -.2, "Oversized at spawn");
        RunEngine e = ready();
        expect(e.step(arena(0xffdddddd), 800, T), MOVE);
        check(expect(e.step(p, 815, T + 900), MOVE).x > .2, "Eligible estimate changes with size");

        e = ready();
        expect(e.step(arena(-1), 890, T), MOVE);
        expect(e.step(arena(0xffdddddd), 900, T + 900), MOVE);
        p = arena(-1);
        rect(p, 340, 140, 16, 16, 0xff10bbfe);
        rect(p, 240, 136, 10, 10, 0xffdee9f3);
        check(
                expect(e.step(p, -1, T + 5000), MOVE).x < -.2,
                "Preserve large mask after OCR loss and allow pale snow");

        p = arena(-1);
        rect(p, 546, 110, 10, 10, RED);
        rect(p, 560, 110, 10, 10, RED);
        rect(p, 574, 110, 10, 10, RED);
        rect(p, 588, 110, 10, 10, RED);
        e = ready();
        check(expect(e.step(p, -1, T), MOVE).x > .65, "No single-frame peripheral sweep");
        expect(e.step(p, -1, T + 800), TURN);
        e = ready();
        expect(e.step(p, -1, T), MOVE);
        expect(e.step(p, -1, T + 87000), MOVE);

        p = arena(-1);
        rect(p, 10, 88, 658, 104, 0xff8292ad);
        e = ready();
        expect(e.step(p, -1, T), TURN);
        check(expect(e.step(p, -1, T + 400), MOVE).y > 0, "Avoid endless turns when hemmed in");

        p = arena(-1);
        rect(p, 42, 52, 134, 98, 0xffad25de);
        rect(p, 110, 155, 12, 12, RED);
        rect(p, 426, 110, 8, 8, RED);
        check(
                expect(ready().step(p, -1, T), MOVE).x > .2,
                "Prefer the higher-quality right pickup beside a large present");
    }

    static void continuousRun() {
        RunEngine e = ready();
        int[] a = arena(0xffdddddd), b = arena(-1);
        rect(a, 332, 104, 12, 12, RED);
        rect(b, 342, 108, 12, 12, RED);
        for (int j = 0; j <= 100; j++) {
            Action action = expect(e.step(j % 2 == 0 ? a : b, j * 9, T + j * 900L), MOVE);
            check(action.y < 0 && action.ms <= 1100, "Bounded movement through 90 seconds");
        }
        check(e.state == State.RUN, "Stop on HUD loss, not an early timeout");
        expect(e.step(frame(-1), -1, T + 91_000), WAIT);
    }

    // Round-trip a few clean labels through the production glyph segmenter.
    // These glyphs come from the app. This tests parsing, not real OCR accuracy.
    static void hud() throws Exception {
        var field = RunEngine.class.getDeclaredField("GLYPHS");
        field.setAccessible(true);
        int[][][] templates = (int[][][]) field.get(null);
        for (int size : new int[] {0, 42, 591, 608, 811, 850, 937, 1000}) {
            String label = "Size:" + size + "cm";
            int[] p = new int[OCR_W * OCR_H];
            for (int i = 0; i < label.length(); i++) {
                int[] glyph = templates["Size:cm0123456789".indexOf(label.charAt(i))][0];
                for (int y = 0; y < 16; y++)
                    for (int x = 0; x < 12; x++)
                        if ((glyph[y] & (1 << (11 - x))) != 0)
                            p[(y + 4) * OCR_W + 8 + i * 16 + x] = -1;
            }
            check(readSizePixels(p) == size, "Parse HUD " + label);
            for (int j = 0; j < p.length; j++) if (p[j] == -1) p[j] = 0xffb7b7b7;
            check(readSizePixels(p) == size, "Parse dim glyphs " + label);
            Arrays.fill(p, 0xffb7b7b7);
            check(readSizePixels(p) == -1, "Reject uniform background");
        }
    }

    static void clutter() {
        RunEngine e = ready();
        int[] blank = arena(-1);
        expect(e.step(blank, -1, T), MOVE);
        expect(e.step(blank, -1, T + 700), MOVE);
        expect(e.step(blank, -1, T + 1400), TURN);

        int[] p = arena(-1);
        rect(p, 144, 95, 55, 74, 0xff8292ad);
        rect(p, 84, 134, 10, 10, RED);
        rect(p, 96, 134, 10, 10, RED);
        rect(p, 96, 106, 10, 10, RED);
        rect(p, 420, 134, 10, 10, RED);
        check(expect(ready().step(p, -1, T), MOVE).x > 0, "Avoid crossing a cliff for a group");

        // Saturate all seven candidate buckets, including both scan edges.
        e = ready();
        for (int j = 0; j < 20; j++) {
            int[] noisy = arena(j % 2 == 0 ? -1 : 0xffdedede);
            for (int y = 88; y < 190; y += 10)
                for (int x = 38; x < WIDTH - 38; x += 10) rect(noisy, x, y, 4 + j % 4, 6, RED);
            Action a = e.step(noisy, j * 10, T + 800L * j);
            check(
                    (a.kind == MOVE || a.kind == TURN)
                            && Math.abs(a.x) <= 1
                            && Math.abs(a.y) <= 1
                            && a.ms > 0
                            && a.ms <= 1100,
                    "Bounded decision under clutter");
        }
    }

    static RunEngine largeBall() {
        RunEngine e = ready();
        expect(e.step(arena(-1), 510, T), MOVE);
        expect(e.step(arena(0xffdddddd), 520, T + 900), MOVE);
        return e;
    }

    static void lateRun() {
        // Approximate the attached cyan block seen at 1:07. Its upper face
        // extends above the old row 142 cutoff. A free gift is on the right.
        int[] p = arena(-1);
        rect(p, 320, 104, 78, 64, 0xff28cdef);
        rect(p, 466, 115, 10, 10, RED);
        Action a = expect(largeBall().step(p, 526, T + 1800), MOVE);
        check(a.y < -.65 && a.x > .25, "Attached ice must not force a turn or sidestep");

        // A group above the timer remains visible when the ball covers the foreground.
        // Gold particles, chat art and the pet row must not win the route.
        p = arena(-1);
        rect(p, 180, 34, 24, 14, RED);
        rect(p, 274, 96, 14, 14, 0xffffce30);
        rect(p, 211, 199, 26, 22, RED);
        rect(p, 411, 32, 10, 10, RED);
        rect(p, 426, 34, 10, 10, RED);
        check(expect(largeBall().step(p, 524, T + 1800), MOVE).x > .2, "Look above the HUD");

        // A cliff still redirects motion. An oversized gift can be crossed.
        for (int color : new int[] {0xff8292ad, 0xffad25de}) {
            p = arena(-1);
            rect(p, 290, 4, 100, 160, color);
            paste(p, running, 408, 65);
            rect(p, 566, 114, 12, 12, RED);
            Action result = largeBall().step(p, 526, T + 1800);
            if (color == 0xff8292ad)
                check(expect(result, TURN).x > 0, "A real wall still redirects the route");
            else
                check(
                        expect(result, MOVE).y < 0,
                        "Pass through a large present without a wall turn");
        }

        // A brief flash on the opposite edge should not reverse a productive route.
        RunEngine e = largeBall();
        p = arena(-1);
        rect(p, 520, 138, 12, 12, RED);
        check(expect(e.step(p, 530, T + 1800), MOVE).x > .5, "First side target");
        p = arena(0xffdddddd);
        rect(p, 144, 138, 12, 12, RED);
        check(expect(e.step(p, 540, T + 2700), MOVE).x == 0, "Check a large reversal once");
        check(expect(e.step(p, 550, T + 3600), MOVE).x < -.5, "Follow persistent opposite target");
    }

    static void callbackWatch() {
        CallbackWatch w = new CallbackWatch();
        long old = w.begin(false);
        check(w.expire() == CallbackWatch.Result.CAPTURE_FAILED, "Missing screenshot");
        long fresh = w.begin(false);
        check(!w.complete(old) && w.complete(fresh), "Reject a stale screenshot");
        check(!w.complete(fresh), "One completion per callback");
        check(w.expire() == CallbackWatch.Result.NONE, "Disarmed after delivery");
        old = w.begin(true);
        check(w.expire() == CallbackWatch.Result.RESCAN, "Rescan after a missed completion");
        fresh = w.begin(false);
        check(!w.complete(old) && w.complete(fresh), "Stale gesture cannot finish a screenshot");
        w.begin(true);
        check(w.expire() == CallbackWatch.Result.RESCAN, "Second lost gesture");
        w.begin(true);
        check(w.expire() == CallbackWatch.Result.STOP, "Stop after three lost gestures");
        w.reset();
        old = w.begin(true);
        w.reset();
        check(w.expire() == CallbackWatch.Result.NONE, "STOP invalidates the timer");
        fresh = w.begin(true);
        check(!w.complete(old) && w.complete(fresh), "Rapid STOP and START");
        for (int i = 0; i < 4; i++) {
            w.begin(true);
            check(w.expire() == CallbackWatch.Result.RESCAN, "Isolated gesture timeout");
            check(w.complete(w.begin(true)), "Successful gesture clears failure count");
        }
    }

    static int[] scenery(int shade, int offset, int bands) {
        int[] p = arena(shade);
        for (int x0 : new int[] {26, 126, 456, 556}) {
            if (bands-- <= 0) break;
            for (int x = x0; x < x0 + 80; x += 15) {
                rect(p, x + offset, 103, 3, 60, 0xff222222);
                rect(p, x + offset + 3, 103, 3, 60, -1);
            }
        }
        rect(p, 448, 106, 8, 8, RED);
        return p;
    }

    static void fountain() {
        int[] a = scenery(-1, 0, 4), b = scenery(0xffdedede, 0, 4);
        check(fixedScenery(a, b) && fixedScenery(b, a), "Scenery stays fixed during animation");
        check(!fixedScenery(a, scenery(-1, 6, 4)), "Moving edges");
        check(!fixedScenery(a, scenery(-1, 0, 1)), "One edge band is insufficient");
        check(!fixedScenery(arena(-1), arena(-1)), "Featureless snow has no edges");
        RunEngine e = ready();
        expect(e.step(a, 801, T), MOVE);
        expect(e.step(b, 811, T + 900), MOVE);
        check(expect(e.step(a, 811, T + 1800), MOVE).y < 0, "One stationary view");
        Action retreat = expect(e.step(b, 811, T + 2700), MOVE);
        check(retreat.y > 0 && retreat.ms == 420, "Recover while effects animate");
        expect(e.step(a, 811, T + 3300), TURN);
        e = ready();
        for (int i = 0; i < 7; i++) {
            check(
                    expect(e.step(i % 2 == 0 ? a : b, 780 + 8 * i, T + 900L * i), MOVE).y < 0,
                    "Growth suppresses false recovery");
        }

        // A cyan word with a dark blue outline overlaps the left of the timer.
        // A real pickup remains visible on the right.
        int[] p = arena(-1);
        rect(p, 200, 66, 100, 60, 0xff0854c8);
        rect(p, 206, 84, 80, 26, 0xff17c8fc);
        rect(p, 458, 112, 14, 14, RED);
        Action head = expect(largeBall().step(p, 526, T + 1800), MOVE);
        check(head.y < -.65 && head.x > .2, "A blue banner should not force a sideways move");
        p = arena(-1);
        rect(p, 208, 130, 12, 44, 0xff8c3511);
        check(expect(largeBall().step(p, 527, T + 1800), MOVE).x == 0, "Skip thin dark trunk");
        rect(p, 208, 130, 12, 44, 0xffec8b26);
        check(expect(largeBall().step(p, 527, T + 1800), MOVE).x < 0, "Keep bright orange pickups");

        // A new obstruction in a moving view can force steering, but one
        // obscured size reading is insufficient reason to back up.
        e = ready();
        p = arena(-1);
        rect(p, 332, 105, 12, 12, RED);
        expect(e.step(p, -1, T), MOVE);
        p = arena(0xffdedede);
        rect(p, 290, 92, 100, 90, 0xff8292ad);
        rect(p, 496, 130, 12, 12, RED);
        Action avoid = e.step(p, -1, T + 1600);
        check(avoid.kind == TURN || (avoid.kind == MOVE && avoid.y < 0), "No premature retreat");
    }

    static void sparseRoutes() throws Exception {
        int[] edge = arena(-1);
        rect(edge, 208, 112, 8, 8, RED);
        RunEngine e = ready();
        for (int i = 0; i < 3; i++)
            check(
                    expect(e.step(edge, 248 + i, T + 900L * i), MOVE).y < 0,
                    "Do not retreat while a thin route is growing");
        Action look = expect(e.step(edge, 251, T + 2700), TURN);
        check(look.x < 0 && look.ms <= 300 && look.y <= .20, "Short look toward the richer flank");
        for (int i = 0; i < 4; i++) expect(e.step(edge, 252 + i, T + 3100 + 800L * i), MOVE);

        e = ready();
        for (int i = 0; i < 6; i++) expect(e.step(edge, 100 + 5 * i, T + 900L * i), MOVE);

        int[] busy = arena(-1);
        for (int x = 70; x < 640; x += 38) rect(busy, x, 114, 10, 10, RED);
        e = ready();
        for (int i = 0; i < 6; i++) expect(e.step(busy, 312 + i, T + 900L * i), MOVE);

        // An obscured label, a busy view or a break in the run must not
        // turn one weak observation into evidence of sustained slow growth.
        e = ready();
        expect(e.step(edge, 190, T), MOVE);
        expect(e.step(edge, 191, T + 900), MOVE);
        expect(e.step(busy, 192, T + 1800), MOVE);
        expect(e.step(edge, 193, T + 2700), MOVE);
        expect(e.step(edge, 194, T + 3600), MOVE);
        expect(e.step(edge, -1, T + 4500), MOVE);
        expect(e.step(frame(-1), -1, T + 5200), WAIT);
        expect(e.step(edge, 195, T + 5800), MOVE);

        e = ready();
        expect(e.step(busy, 20, T), MOVE);
        for (int i = 0; i < 4; i++) expect(e.step(edge, 710 + i, T + 86000 + 900L * i), MOVE);

        e = ready();
        expect(e.step(edge, 98, T), MOVE);
        expect(e.step(edge, 100, T + 900), MOVE);
        var stage = RunEngine.class.getDeclaredMethod("growthStage", long.class, long.class);
        stage.setAccessible(true);
        double estimate = (double) stage.invoke(e, 60000L, T + 5000L);
        check(
                estimate >= .82 * 100 / 650 && estimate < .82 * 140 / 650,
                "A short OCR gap must not promote a slow run to the clock estimate");

        // Identical first and second pickups. A third distinct pickup on
        // the right gives this direction a longer collection line.
        int[] route = arena(-1);
        for (int x : new int[] {200, 470}) {
            rect(route, x, 166, 10, 10, RED);
            rect(route, x, 130, 10, 10, RED);
        }
        rect(route, 470, 94, 10, 10, RED);
        check(expect(ready().step(route, -1, T), MOVE).x > .3, "Prefer an extended route");
    }

    static void readerReuse() throws Exception {
        SizeReader reader = new SizeReader();
        var field = RunEngine.class.getDeclaredField("SOFT");
        field.setAccessible(true);
        byte[][] patterns = (byte[][]) field.get(null);
        int[] pixels = new int[OCR_W * OCR_H];
        for (int value : new int[] {9, 59, 195, 509, 811, 1000}) {
            Arrays.fill(pixels, 0xff303030);
            String label = "Size:" + value + "cm";
            for (int i = 0; i < label.length(); i++) {
                byte[] pattern = patterns["Size:cm0123456789".indexOf(label.charAt(i))];
                for (int j = 0; j < pattern.length; j++) {
                    int level = 64 + pattern[j] * 12;
                    int at = (4 + 2 * (j / 8)) * OCR_W + 4 + 17 * i + 2 * (j % 8);
                    int shade = 0xff000000 | level * 0x010101;
                    pixels[at] =
                            pixels[at + 1] = pixels[at + OCR_W] = pixels[at + OCR_W + 1] = shade;
                }
            }
            check(reader.read(pixels) == value, "Read shaded glyphs " + value);
            for (int y = 0; y < OCR_H; y++)
                Arrays.fill(pixels, y * OCR_W, y * OCR_W + 20, 0xff222222);
            check(reader.read(pixels) == -1, "Missing Size prefix");
            Arrays.fill(pixels, -1);
            check(reader.read(pixels) == -1, "No stale data after a blank crop");
        }
        check(reader.read(new int[1]) == -1, "Reject wrong OCR dimensions");
    }

    static RunEngine ready(Mode mode) {
        RunEngine e = new RunEngine(start, menu, running, lobby, T - 5000, mode, 70, 100);
        expect(e.step(entrance(), -1, T - 4000), TAP);
        expect(e.step(arena(-1), -1, T - 3000), WAIT);
        return e;
    }

    static int[] fixture(String name) throws IOException {
        BufferedImage im = ImageIO.read(new File("checks/fixtures/" + name + ".png"));
        return im.getRGB(0, 0, im.getWidth(), im.getHeight(), null, 0, im.getWidth());
    }

    static void scoreReading() throws Exception {
        GameHud reader =
                new GameHud(
                        new GameHud.Patterns(
                                new java.io.FileInputStream("app/src/main/assets/hud.txt")));
        for (int seconds : new int[] {91, 96, 100})
            check(
                    reader.seconds(fixture("clock" + seconds)) == seconds,
                    "Extended clock " + seconds);
        int[] finalHud = fixture("final1906835");
        long million = reader.score(finalHud, true);
        check(
                reader.seconds(finalHud) == 0 && million == 1906835,
                "Seven digit final score got " + million);
        for (int score : new int[] {29447, 24512, 23205, 21112, 13132, 16584, 216584}) {
            int[] p = fixture((score > 200000 ? "synthetic" : "") + score);
            long read = reader.score(p);
            check(read == score, "Read points " + score + " got " + read);
            int seconds = reader.seconds(p);
            check(
                    seconds == (score == 16584 || score == 216584 ? 20 : 0),
                    "Clock on score " + score + " got " + seconds);
            Arrays.fill(p, -1);
            check(reader.score(p) == -1 && reader.seconds(p) == -1, "No stale readings");
        }
        check(reader.score(new int[0]) < 0 && reader.seconds(new int[0]) < 0, "Bad HUD dimensions");
        for (int size : new int[] {1000, 1001})
            check(readSizePixels(fixture("size" + size)) == size, "Comma in size " + size);
    }

    static void accessSetup() {
        for (boolean listed : new boolean[] {true, false}) {
            for (AccessSetup.Connection state : AccessSetup.Connection.values()) {
                AccessSetup first = AccessSetup.evaluate(false, listed, state);
                check(
                        first == AccessSetup.CONSENT && !first.canOpenSettings(),
                        "Consent is always first");
                check(
                        AccessSetup.evaluate(true, listed, state).canOpenSettings(),
                        "Allow access to Android settings after consent");
            }
            check(
                    AccessSetup.evaluate(true, listed, AccessSetup.Connection.CONNECTED)
                            == AccessSetup.READY,
                    "A live service handles a delayed list update");
            check(
                    AccessSetup.evaluate(true, listed, AccessSetup.Connection.FAILED)
                            == AccessSetup.FAILED,
                    "Distinguish a setup error from a missing grant");
        }
        check(
                AccessSetup.evaluate(true, false, AccessSetup.Connection.IDLE) == AccessSetup.OFF,
                "The grant must be enabled in Android");
        check(
                AccessSetup.evaluate(true, true, AccessSetup.Connection.IDLE)
                        == AccessSetup.WAITING,
                "A listed service can still be starting");
    }

    static void circle() {
        check(Mode.parse(null) == Mode.SMART && Mode.parse("bad") == Mode.SMART, "Safe default");
        CirclePlan plan = new CirclePlan(70, 100);
        plan.reset();
        long inward = 0;
        float quarter = 0;
        for (int n = 0; n < 4; n++) {
            CirclePlan.Leg leg = plan.next(0, false, 1000);
            if (n < 2) {
                inward += leg.ms;
                check(leg.yaw == 0, "Inward walk");
            } else {
                quarter += leg.yaw;
                check(leg.ms == 675, "Gradual turn");
            }
        }
        check(inward == 1850 && Math.abs(quarter - .30) < .001, "AHK entry geometry");
        int pulses = 0;
        long lap = 0;
        for (int i = 0; i < 24; i++) {
            CirclePlan.Leg leg = plan.next(0, false, 1000);
            if (leg.yaw < 0) pulses++;
            lap += leg.ms;
        }
        check(pulses == 12 && Math.abs(lap - 19792) < 30, "Twelve counterturns in one nominal lap");
        check(plan.next(1, false, 1000).ms > 850, "More clearance at larger sizes");
        for (Mode mode : new Mode[] {Mode.CIRCLE, Mode.HYBRID_020}) {
            RunEngine e = ready(mode);
            for (int i = 0; i < 7; i++) {
                int[] p = arena(i % 2 == 0 ? -1 : 0xffe8e8e8);
                Action a = expect(e.step(p, i * 12, 90 - i, i * 113, T + i * 960L), MOVE);
                check(
                        a.ms > 0 && a.ms <= 1000 && a.y < 0 && Math.abs(a.yaw) <= .25,
                        "Bounded running gestures");
                if (mode == Mode.CIRCLE) {
                    if (i == 2 || i == 3) check(a.yaw > 0, "Turn right while moving");
                    if (i == 4) check(a.yaw < 0, "Curve back left");
                } else if (i == 2 || i == 3) {
                    check(a.yaw <= 0, "No automatic right turn across an empty field");
                }
                check(
                        cameraEnd(a.yaw) >= .36f && cameraEnd(-a.yaw) <= .94f,
                        "Bounded camera endpoints");
            }
            int[] wall = arena(-1);
            rect(wall, 292, 91, 92, 90, 0xff8292ad);
            Action turn = expect(ready(mode).step(wall, 15, T), MOVE);
            check(turn.x != 0 && turn.yaw != 0, "Steer and rotate together at a real cliff");
            int[] cluster = arena(-1);
            for (int x : new int[] {453, 472, 490})
                for (int y : new int[] {104, 136}) rect(cluster, x, y, 10, 10, RED);
            Action guided = ready(mode).step(cluster, 0, T);
            check(
                    mode == Mode.CIRCLE ? guided.x == 0 : guided.x > 0,
                    "Hybrid can intercept a cluster");
            e = ready(mode);
            int[] still = scenery(-1, 0, 4);
            for (int i = 0; i < 2; i++) expect(e.step(still, -1, T + i * 900), MOVE);
            Action retreat = expect(e.step(still, -1, T + 1800), MOVE);
            check(retreat.y > 0 && retreat.yaw != 0, "Two quiet advances cause a moving recovery");
        }
        // Traversable objects must neither become targets nor block a pickup
        // farther down the same line. Test all navigation policies.
        for (Mode mode : Mode.values())
            for (int c : new int[] {0xffad25de, RED, 0xff2bcef4, 0xff8c3511}) {
                int[] p = arena(-1);
                rect(p, 276, 121, 126, 60, c);
                rect(p, 332, 96, 10, 10, RED);
                Action a = expect(ready(mode).step(p, -1, T), MOVE);
                check(
                        a.y < -.8 && Math.abs(a.x) < .10 && a.yaw == 0,
                        "Through oversized item " + mode);
            }
    }

    static void telemetry() {
        RunTelemetry t = new RunTelemetry();
        t.reset(T);
        t.update(T, 90, 0);
        t.update(T + 900, 90, 300);
        t.update(T + 1800, 89, 500);
        check(t.earning(T + 1800), "Score growth");
        t.update(T + 2700, 88, 500);
        t.update(T + 3600, 87, 500);
        check(t.slow(T + 3600), "Score plateau");
        t.update(T + 7000, 83, -1);
        check(!t.slow(T + 7000), "Unknown score cannot prove a dry route");
        t.update(T + 75_000, 15, 230010);
        t.update(T + 76_000, 19, 230020);
        check(t.routeTime(T + 76_000) == 71000, "Time bonus restores planning horizon");
        t.update(T + 77_000, 23, 230030);
        t.update(T + 78_000, 27, 230040);
        t.update(T + 101_000, 4, 930050);
        check(!t.expired(T + 101_000), "Active clock extends a run beyond 100 seconds");
        t.update(T + 105000, 0, 930055);
        t.update(T + 105540, 0, 930061);
        t.update(T + 105675, 0, 3055);
        RunTelemetry.Result rr = t.finish(Mode.CIRCLE);
        check(
                rr.atZero
                        && rr.score == 930061
                        && rr.mode == Mode.CIRCLE
                        && rr.durationMs == 105675,
                "Last score after zero");
        check(t.finish(Mode.CIRCLE) == null, "No duplicated result");
        t.reset(T);
        t.update(T, 90, 0);
        t.update(T + 101_000, 90, -1);
        check(t.expired(T + 101_000), "Frozen clock cannot extend navigation");
        t.reset(T);
        t.update(T + 89000, 1, 71000);
        rr = t.finish(Mode.SMART);
        check(!rr.atZero && rr.score == 71000, "Early reads are estimates");
        t.reset(T);
        rr = t.finish(Mode.HYBRID_020);
        check(!rr.atZero && rr.score < 0, "An unreadable score is not a zero-point run");
        t.reset(T);
        t.update(T + 45_000, 0, 100);
        check(!t.atZero(), "Reject an implausible early zero");
    }

    static void transitions() {
        RunEngine e = fresh();
        expect(e.step(entrance(), -1, T), TAP);
        expect(e.step(entrance(), -1, T + 1300), WAIT);
        expect(e.step(entrance(), -1, T + 1500), TAP);
        expect(e.step(entrance(), -1, T + 3100), TAP);
        expect(e.step(entrance(), -1, T + 4700), WAIT);
        int[] p = arena(-1);
        rect(p, 337, 93, 3, 14, 0xff111111);
        e = ready(Mode.HYBRID_020);
        expect(e.step(p, 0, 90, 0, T), WAIT);
        rect(p, 331, 93, 14, 14, 0xff8af860);
        expect(e.step(p, 0, 90, 0, T + 400), MOVE);
        int[] run = arena(-1);
        for (int j = 0; j < 4; j++) expect(e.step(frame(-1), -1, T + 5000 + 400 * j), WAIT);
        check(e.takeResult() == null, "HUD loss alone never logs a run");
        expect(e.step(run, 23, 84, 41, T + 6800), MOVE);
        expect(e.step(run, 710, 0, 301005, T + 90600), WAIT);
        expect(e.step(run, 710, 0, 301117, T + 91000), WAIT);
        int[] back = frame(-1);
        paste(back, lobby, 370, 242);
        for (int j = 0; j < 8; j++) expect(e.step(back, -1, T + 91500 + j * 500L), WAIT);
        RunTelemetry.Result rr = e.takeResult();
        check(
                rr != null && rr.score == 301117 && rr.atZero && rr.mode == Mode.HYBRID_020,
                "One result at finish");
        int[] dim = frame(0xff707070);
        paste(dim, lobby, 370, 242);
        expect(e.step(dim, -1, T + 103000), WAIT);
        check(e.state == State.REWARDS, "Dim rewards hold the loop");
        expect(e.step(back, -1, T + 104000), WAIT);
        check(
                e.state == State.APPROACH && e.takeResult() == null,
                "Fresh run after rewards, no duplicate");
        expect(e.step(back, -1, T + 104500), MOVE);
        expect(e.step(entrance(), -1, T + 105000), TAP);
        expect(e.step(run, -1, T + 105500), WAIT);
        Action a = expect(e.step(run, 0, 90, 0, T + 108500), MOVE);
        check(a.yaw == 0 && a.ms == 680, "New Hybrid run resets the opening");

        // A star may cover 0:00. A dimmed lobby followed by a fresh empty
        // ball at 1:30 still starts a new countdown and saves an estimate.
        e = ready(Mode.CIRCLE);
        expect(e.step(run, 0, 90, 0, T), MOVE);
        expect(e.step(run, 800, 1, 125000, T + 89500), MOVE);
        for (int i = 0; i < 8; i++) expect(e.step(frame(-1), -1, T + 90500 + 500 * i), WAIT);
        expect(e.step(dim, -1, T + 98000), WAIT);
        rr = e.takeResult();
        check(rr != null && !rr.atZero && rr.score == 125000, "Missed zero is only an estimate");
        expect(e.step(run, 0, 90, 0, T + 110000), WAIT);
        check(
                e.state == State.COUNTDOWN && e.takeResult() == null,
                "Reacquire a new arena after confirmed rewards");
        expect(e.step(run, 0, 90, 0, T + 113000), MOVE);
    }

    static void adaptiveRoutes() throws Exception {
        check(
                Mode.values().length == 3
                        && Mode.values()[0] == Mode.SMART
                        && Mode.values()[1] == Mode.CIRCLE
                        && Mode.values()[2] == Mode.HYBRID_020,
                "Only Smart, Circle and the current Hybrid can run");
        for (Mode m : Mode.values()) {
            check(Mode.parse(m.name()) == m, "Retain the selected mode");
            check(
                    Mode.scoreLabel(m.scoreKey()).startsWith(m.label)
                            && !Mode.archivedScore(m.scoreKey()),
                    "Current score labels");
        }
        for (String old : new String[] {"HYBRID", "ADAPTIVE"}) {
            check(Mode.parse(old) == Mode.HYBRID_020, "Upgrade a retired selection");
            check(
                    Mode.scoreLabel(old).contains(old.equals("HYBRID") ? "0.18" : "0.19"),
                    "Keep retired scores separate");
            String prefix = old.equals("HYBRID") ? "" : "adaptive_";
            Mode m = Mode.HYBRID_020;
            var stored =
                    java.util.Map.of(
                            prefix + RADIUS_KEY,
                            77,
                            prefix + GAIN_KEY,
                            130,
                            prefix + REVERSE_KEY,
                            false,
                            m.key(GAIN_KEY),
                            81);
            var changes = Mode.migrateTuning(old, stored);
            check(
                    changes.size() == 2
                            && changes.get(m.key(RADIUS_KEY)).equals(77)
                            && changes.get(m.key(REVERSE_KEY)).equals(false),
                    "Only migrate missing tuning");
            check(!changes.containsKey(m.key(GAIN_KEY)), "Never overwrite current preferences");
            check(Mode.migrateTuning(m.name(), stored).isEmpty(), "Migration runs once");
        }
        check(Mode.migrateTuning("HYBRID", java.util.Map.of()).isEmpty(), "Keep Hybrid defaults");
        check(
                Mode.migrateTuning("ADAPTIVE", java.util.Map.of(RADIUS_KEY, 55)).isEmpty(),
                "Do not import Circle tuning for 0.19");
        check(Mode.scoreLabel("other").equals("Unknown mode"), "Unknown history is not Smart");

        Scene s = new Scene();
        s.reset(.5);
        // Prefer a chain over an isolated close object until there is too little time left.
        s.offer(236, 165, 8, 0, .4);
        for (int i = 0; i < 5; i++) s.offer(435 + i * 2, 180 - 37 * i, 5, 0, .4);
        AdaptivePlan planner = new AdaptivePlan(new HybridProgress());
        planner.reset();
        long[] block = new long[LANES];
        int[] view = new int[48];
        planner.recall(s, view, T, false);
        Target route = planner.choose(s, block, T, 1000, 0);
        check(
                route.direction > 0 && route.base == 180,
                "Prefer forward chain "
                        + route.direction
                        + " base "
                        + route.base
                        + " score "
                        + route.score);
        block[route.lane] = T + 3000;
        check(planner.choose(s, block, T, 1000, 0).direction < 0, "A blocked chain cannot win");
        Arrays.fill(block, 0);
        check(
                planner.choose(s, block, T, 89000, 0).direction < 0,
                "Collect the nearer pickup before zero");
        check(
                AdaptivePlan.horizon(89000) == 1
                        && AdaptivePlan.horizon(83900) == 3
                        && AdaptivePlan.horizon(1000) == 5,
                "Time-based planning depth");
        // Adjacent fragments sharing the same cell cannot inflate the chain.
        s.reset(.8);
        s.offer(230, 160, 6, 0, .4);
        s.offer(445, 160, 5, 0, .4);
        s.offer(448, 142, 5, 0, .4);
        check(planner.choose(s, block, T, 1000, 0).direction < 0, "One reward per cell");
        s.reset(1);
        s.offer(239, 160, 5, 0, .16);
        s.offer(439, 160, 5, 0, .70);
        check(planner.choose(s, block, T, 60000, 0).direction > 0, "Large eligible items late");
        // We saw a particular gift on the approach and then the timer rose.
        s.reset(.5);
        s.offer(239, 160, 5, AdaptivePlan.GIFT, .4);
        planner.dispatched(s, -.4f, T);
        RunTelemetry run = new RunTelemetry();
        run.reset(T - 89000);
        run.update(T, 1, 1000);
        run.update(T + 650, 6, 1050);
        check(
                run.bonus(T + 650) && AdaptivePlan.horizon(run.routeTime(T + 650)) > 1,
                "Bonus extends horizon");
        planner.observe(frame(-1), run, T + 650, false, false, 18, false, 0);
        s.offer(439, 160, 6, 0, .4);
        check(planner.choose(s, block, T + 650, 4000, 0).direction < 0, "Brief award association");
        check(
                planner.choose(s, block, T + 18000, 4000, 0).direction > 0,
                "Transient preference decays");
        planner.reset();
        s.reset(.4);
        s.offer(239, 160, 12, 0, .4);
        planner.recall(s, view, T, false);
        planner.dispatched(s, -.4f, T);
        s.reset(.4);
        s.offer(239, 160, 5, 0, .4);
        s.offer(439, 160, 4, 0, .4);
        planner.recall(s, view, T + 1000, true);
        check(planner.choose(s, block, T + 1000, 3000, 0).direction > 0, "Depleted lane discount");
        Arrays.fill(view, -1);
        planner.recall(s, view, T + 1500, false);
        check(
                planner.choose(s, block, T + 1500, 3000, 0).direction < 0,
                "Do not penalize new scenery");
        Arrays.fill(view, 0);
        planner.recall(s, view, T + 6000, false);
        check(planner.choose(s, block, T + 6000, 3000, 0).direction < 0, "Expired memory");
        planner.reset();
        run.reset(T);
        int[] clear = frame(-1);
        for (int i = 0; i < 3; i++) run.update(T + i * 800, 90 - i, 100 + i * 100);
        planner.observe(clear, run, T + 1600, false, false, 28, false, 0);
        check(planner.chain && !planner.poor, "Protect continuous gains");
        for (int i = 3; i < 7; i++) {
            run.update(T + i * 800, 90 - i, 300);
            planner.observe(clear, run, T + i * 800, false, false, 28, false, 0);
        }
        check(planner.poor && !planner.chain, "Points have plateaued");
        CirclePlan orbit = new CirclePlan(60, 80);
        orbit.reset();
        for (int i = 0; i < 5; i++) orbit.next(.4, false, 1000);
        CirclePlan.Leg leg = planner.next(orbit, s, null, 1, T + 4800, 4800, 1000);
        check(
                leg.steer > 0 && leg.yaw == 0 && leg.ms <= 1000,
                "Moving correction during poor scoring");
        planner.forgetMotion();
        check(!planner.poor && !planner.chain, "Reacquire after menu");
        RewardCues cues = new RewardCues();
        check(cues.read(clear) == 0, "Snow alone is not a bonus");
        for (String name : new String[] {"time", "combo", "bonus"}) {
            int[] p = frame(-1), patch = fixture(name);
            for (int y = 0; y < 68; y++)
                System.arraycopy(patch, y * 298, p, (y + 56) * WIDTH + 190, 298);
            int kind =
                    name.equals("time")
                            ? RewardCues.TIME
                            : name.equals("combo") ? RewardCues.COMBO : RewardCues.MULTIPLIER;
            check(cues.read(p) == kind, "Award banner " + name);
            check(RewardCues.snowman(p) == 0, "Other banners are not snowman awards");
        }
        GameHud reader =
                new GameHud(
                        new GameHud.Patterns(
                                new java.io.FileInputStream("app/src/main/assets/hud.txt")));
        for (int score : new int[] {60484, 62784, 54896}) {
            int[] p = fixture("score" + score);
            check(reader.score(p) == score && reader.seconds(p) == 0, "Gradient score " + score);
            for (int y = 15; y < 29; y++) Arrays.fill(p, y * 280 + 112, y * 280 + 132, 0xffffbf12);
            check(reader.score(p) < 0, "Reject covered leading digits");
        }
        check(reader.score(fixture("scoreoccluded")) < 0, "Reject star crossing digits");
    }

    private static BufferedImage draw(
            BufferedImage src, int w, int h, float x, float y, float sw, float sh) {
        BufferedImage im = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = im.createGraphics();
        g.setRenderingHint(
                java.awt.RenderingHints.KEY_INTERPOLATION,
                java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(
                src,
                Math.round(x),
                Math.round(y),
                Math.round(x + sw),
                Math.round(y + sh),
                0,
                0,
                src.getWidth(),
                src.getHeight(),
                null);
        g.dispose();
        return im;
    }

    static int[] normalize(BufferedImage physical, GameLayout layout) {
        return draw(
                        physical,
                        WIDTH,
                        HEIGHT,
                        -layout.x * WIDTH / layout.w,
                        -layout.y * HEIGHT / layout.h,
                        physical.getWidth() * WIDTH / layout.w,
                        physical.getHeight() * HEIGHT / layout.h)
                .getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH);
    }

    static void pointsFirst() throws Exception {
        HybridProgress p = new HybridProgress();
        AdaptivePlan planner = new AdaptivePlan(p);
        RunTelemetry t = new RunTelemetry(true);
        planner.reset();
        t.reset(T);
        int[] clear = frame(-1);
        for (int i = 0; i <= 4; i++) {
            long now = T + i * 800;
            p.observe(now, 6400, 330 + 30 * i, 300 + 30 * i, now - 800);
            t.update(now, 90 - i, 6400);
            planner.observe(clear, t, now, true, false, 28, false, 0);
        }
        check(
                p.burst(T + 3200) && p.weak(T + 3200) && planner.poor && !planner.chain,
                "Growing 37.5 cm per second cannot hide a flat score");
        for (int i = 5; i <= 8; i++) {
            long now = T + i * 800;
            long score = 6400 + (i - 4) * 900;
            p.observe(now, score, -1, 450, T + 3200);
            t.update(now, 90 - i, score);
            planner.observe(clear, t, now, false, true, 14, false, 0);
        }
        check(
                p.earning(T + 6400) && planner.chain && !planner.poor,
                "High points per second protect a route when the size is hidden");
        planner.reset();
        for (int i = 0; i <= 9; i++) {
            long now = T + i * 800;
            long points = 8000 + Math.min(i, 4) * 400 + Math.max(0, i - 4) * 10;
            p.observe(now, points, 600 + i * 20, 580 + i * 20, now - 800);
        }
        check(p.weak(T + 7200), "Sustained low returns trigger a diversion even with growing size");
        p.observe(T + 9200, -1, -1, 780, T + 7200);
        check(!p.weak(T + 9200), "A hidden score does not extend an old slowdown");
        planner.reset();
        t.reset(T);
        Scene s = new Scene();
        s.reset(.65);
        s.offer(239, 150, 5, AdaptivePlan.ICE, .45);
        s.offer(439, 150, 5.25, AdaptivePlan.ICE, .45);
        long[] block = new long[LANES];
        planner.recall(s, new int[48], T, false);
        check(
                planner.choose(s, block, T, 30000, 0).direction > 0,
                "Higher-value pickup at the same distance");
        s.items[0].type = AdaptivePlan.GOLD;
        for (int i = 0; i <= 6; i++) {
            long now = T + i * 800;
            long score = 100 + Math.min(i, 3) * 10 + Math.max(0, i - 3) * 60;
            p.observe(now, score, -1, 900, T);
            t.update(now, 90 - i, score);
            planner.observe(clear, t, now, false, false, 24, false, 0);
            planner.dispatched(s, -.4f, now);
        }
        check(
                p.feedback > 0 && planner.choose(s, block, T + 4800, 34800, 0).direction < 0,
                "Prefer a nearby type after faster scoring");
        check(
                planner.choose(s, block, T + 20000, 50000, 0).direction > 0,
                "Score preference expires");
        planner.reset();
        check(
                planner.choose(s, block, T + 6000, 36000, 0).direction > 0,
                "Reset point associations");
        SizeReader reader = new SizeReader();
        check(
                reader.read(fixture("coveredLabel"), false) < 0,
                "A covered prefix cannot initialize a run");
        check(
                reader.read(fixture("coveredLabel"), true) == 1381,
                "Read a complete number behind an award");
        check(reader.read(fixture("coveredDigits"), true) < 0, "Never invent a covered digit");
    }

    // Same observation times as the 55 and 25 ms replays of the second recorded run.
    // Keep every occluded frame in the test. Only the acceptance rule changes.
    static void recordedGrowth() {
        int[][] times = {
            {
                192392, 193177, 193967, 194757, 195543, 196335, 197324, 198317, 199310, 200299,
                201294, 202079, 203156, 204236, 205023, 205810, 206598
            },
            {
                191773, 192722, 193801, 194881, 195834, 196788, 197738, 198689, 199640, 200590,
                201336, 202079, 202826, 203905, 204651, 205396
            }
        };
        int[][] sizes = {
            {1178, -1, -1, 1292, -1, 1386, -1, 1570, 1624, 1747, -1, -1, -1, 1931, 2028, -1, 2053},
            {1155, -1, 1254, 1297, 1369, 1402, -1, -1, 1641, 1760, -1, -1, -1, 1927, 2006, 2037}
        };
        for (int i = 0; i < times.length; i++) {
            HybridProgress p = new HybridProgress();
            int cm = sizes[i][0];
            long at = times[i][0];
            for (int n = 1; n < times[i].length; n++) {
                int next = sizes[i][n];
                p.observe(times[i][n], -1, next, cm, at);
                if (next < 0) check(!p.accepted, "Do not replace a covered size");
                if (next > cm + 35 && !p.accepted) check(p.resample, "Verify a jump sooner");
                if (p.accepted) {
                    cm = next;
                    at = times[i][n];
                }
            }
            check(cm == (i == 0 ? 2053 : 2037), "Keep up with the recorded growth sequence");
        }
    }

    static void growthTracking() {
        HybridProgress p = new HybridProgress();
        p.reset();
        p.observe(T, 46451, 1175, -1, 0);
        check(!p.accepted, "Wait for a second label to start tracking");
        p.observe(T + 750, 46800, 1178, -1, 0);
        check(p.accepted, "Start with a confirmed size");
        p.observe(T + 1500, 49000, 9178, 1178, T + 750);
        check(!p.accepted && !p.burst(T + 1500), "Reject a one-frame inflated label");
        p.observe(T + 2200, -1, 1292, 1178, T + 750);
        check(!p.accepted, "An unrelated spike cannot confirm a jump");
        p.observe(T + 3000, -1, -1, 1178, T + 750);
        check(!p.accepted, "No invented sizes during a star animation");
        p.observe(T + 3800, -1, 1386, 1178, T + 750);
        check(p.accepted, "Two rising labels separated by an occlusion agree");
        p.observe(T + 4600, 129715, 1570, 1386, T + 3800);
        check(!p.accepted, "Score jumps alone cannot increase capacity");
        p.observe(T + 5600, -1, 1624, 1386, T + 3800);
        check(p.accepted && p.burst(T + 5600), "Recognize rapid growth despite missing points");
        p.observe(T + 6600, 130000, 9000, 1624, T + 5600);
        p.observe(T + 7600, 140000, 9001, 1624, T + 5600);
        check(!p.accepted, "An impossible growth rate cannot pass even with similar digits");
        p.observe(T + 10800, 145000, 1747, 1624, T + 5600);
        check(!p.accepted, "Pending readings expire");
        p.reset();
        p.observe(T, 6414, 638, 638, T - 800);
        p.observe(T + 780, 6414, 639, 638, T);
        p.observe(T + 1550, 6300, 633, 639, T + 780);
        check(!p.accepted && !p.weak(T + 1550), "One decline never triggers recovery");
        p.observe(T + 2380, 6064, 620, 639, T + 780);
        check(p.accepted && p.weak(T + 2380), "Sustained score and size loss");
        p.observe(T + 3200, 7100, 651, 620, T + 2380);
        check(!p.weak(T + 3200) && p.burst(T + 3200), "End a diversion on renewed progress");
        p.reset();
        for (int i = 0; i < 6; i++) p.observe(T + i * 780, -1, 620, 620, T + i * 780 - 780);
        check(!p.weak(T + 3900) && !p.burst(T + 3900), "Missing scores do not prove a loss");
        p.observe(T + 4700, 100, 62, 620, T + 3900);
        p.observe(T + 5500, 100, 63, 620, T + 3900);
        check(!p.accepted, "Reject missing leading digits while the anchor is fresh");
        p.observe(T + 6400, 100, 63, 620, T + 3900);
        p.observe(T + 7350, 110, 67, 620, T + 3900);
        check(p.accepted, "Two recent consistent readings repair a stale anchor");
    }

    static void hybrid023() throws Exception {
        Mode hybrid = Mode.HYBRID_020;
        check(
                Mode.archivedScore(hybrid.name())
                        && Mode.scoreLabel(hybrid.name()).contains("0.20–0.22")
                        && Mode.scoreLabel(hybrid.scoreKey()).equals("Hybrid 0.23")
                        && Mode.parse(hybrid.name()) == hybrid,
                "Preserve the tuning key and keep prior Hybrid statistics separate");
        for (Mode other : new Mode[] {Mode.SMART, Mode.CIRCLE})
            check(other.name().equals(other.scoreKey()), "Stable history key " + other);

        RunTelemetry clock = new RunTelemetry(true);
        clock.reset(T);
        clock.update(T, 100, 0);
        check(!clock.bonus(T), "A 100 s start is not a time award");
        clock.update(T + 5000, 95, 250);
        clock.update(T + 6000, 97, 500);
        check(clock.bonus(T + 6000), "Read a +3 second pickup above 90");
        clock.update(T + 101000, 2, 650000);
        check(!clock.expired(T + 101000) && clock.finalSeconds(T + 101000), "Extended finish");
        clock.update(T + 102000, 6, 710000);
        check(
                clock.bonus(T + 102000) && !clock.finalSeconds(T + 102000),
                "Resume after +5 seconds");
        clock.update(T + 108100, 0, 1100000);
        check(clock.atZero(), "Final zero after extensions");
        clock.reset(T);
        clock.update(T, 100, 0);
        clock.update(T + 111000, 100, 0);
        check(clock.expired(T + 111000), "Frozen 1:40 has a deadline");

        int[] countdown = arena(-1);
        rect(countdown, 337, 93, 3, 14, 0xff111111);
        RunEngine e = ready(hybrid);
        expect(e.step(countdown, 0, 100, 0, T), WAIT);
        rect(countdown, 331, 93, 14, 14, 0xff8af860);
        expect(e.step(countdown, 0, 100, 0, T + 400), MOVE);

        for (int w : new int[] {1281, 1536, 2048, 2712}) {
            GameLayout screen = new GameLayout(0, 0, w, 1220);
            float reach = stickRadius(screen, true);
            check(
                    reach > stickRadius(screen, false) * 2
                            && reach < .214 * w
                            && reach < .28 * 1220,
                    "Full Hybrid pull within the viewport " + w);
            check(
                    Math.abs(stickRadius(screen, false) - 1220 * .072) < .001,
                    "Original stick range");
            check((1000 - 70) / 70.0 / .04 < 512, "One second hold fits the path budget");
        }

        for (int side : new int[] {-1, 1}) {
            AdaptivePlan plan = new AdaptivePlan(new HybridProgress());
            CirclePlan orbit = new CirclePlan(60, 80);
            plan.reset();
            orbit.reset();
            Scene s = new Scene();
            s.reset(0);
            int center = WIDTH / 2;
            s.offer(center - side * 104, 173, 9, AdaptivePlan.GIFT, .5);
            // Several small objects in a different area, including two depth layers.
            for (int offset : new int[] {122, 182, 208})
                for (int y : new int[] {116, 147}) s.offer(center + side * offset, y, 4, 0, .32);
            long[] blocked = new long[LANES];
            Target route = plan.choose(s, blocked, T, 0, 0);
            check(route.direction * side > .4, "Go toward denser opening " + side);
            CirclePlan.Leg first = plan.next(orbit, s, route, -side, T, 0, 1000);
            check(
                    first.steer * side > .4 && first.yaw * side > 0 && first.ms <= 700,
                    "Aim and walk together instead of forcing an entry direction");
            for (int lane = 0; lane < LANES; lane++)
                if ((lane - LANES / 2) * side > 0) blocked[lane] = T + 3000;
            check(plan.choose(s, blocked, T, 0, 0).direction * side < 0, "Closed group cannot win");
            Arrays.fill(blocked, 0L);
            s.reset(0);
            for (int i = 0; i < 9; i++) s.offer(center + side * 130, 144, 3, 0, .23);
            s.offer(center - side * 130, 144, 5, 0, .3);
            check(
                    plan.choose(s, blocked, T, 0, 0).direction * side < 0,
                    "Fragments cannot create density");

            // Side landmarks outside the central ball and overlays.
            int[] view = frame(-1);
            rect(view, side < 0 ? 114 : 492, 110, 66, 50, 0xffcec8ca);
            s.guide.read(view);
            check(s.guide.fountain == side && s.guide.edge == 0, "Warm ring on correct flank");
            s.guide.read(frame(-1));
            check(s.guide.fountain == 0 && s.guide.edge == 0, "Clear stale cues");
            rect(view, side < 0 ? 480 : 40, 70, 152, 102, 0xffe2f1f8);
            s.guide.read(view);
            check(s.guide.edge == -side && s.guide.nearWall > .7, "Pale cliff orientation");
            plan.reset();
            orbit.reset();
            s.reset(1);
            s.confirmedCm = 1200;
            s.guide.fountain = side;
            for (int k = 0; k < 12; k++) {
                // Alternating side targets, brief occlusion and one wrong cue.
                Target t = new Target();
                t.direction = (k % 2 == 0 ? 1 : -1) * .86f;
                t.score = 20;
                if (k >= 2) s.guide.fountain = k == 4 ? -side : 0;
                CirclePlan.Leg leg =
                        orbit.adaptive(
                                s,
                                10000,
                                -side,
                                false,
                                t.direction,
                                1,
                                true,
                                false,
                                k == 11,
                                k % 2 == 0 ? 610 : 1000,
                                .5,
                                1,
                                true);
                check(
                        leg.yaw * side > .01 && Math.abs(leg.steer) < .16,
                        "Keep broad orbit through scoring and visual gaps");
                check(leg.ms <= 1000 && Math.abs(leg.yaw) < .09, "Bounded, shallow camera turn");
            }
            s.guide.edge = -side;
            s.guide.nearWall = .83;
            plan.poor = true;
            CirclePlan.Leg one = plan.next(orbit, s, null, side, T, 50000, 1000);
            CirclePlan.Leg two = plan.next(orbit, s, null, side, T + 700, 50700, 1000);
            check(
                    Math.abs(one.steer) < .55 && two.steer * side >= .54 && two.yaw * side > .07,
                    "Use repeated ice and stalled scoring together");
            orbit.reset();
            plan.reset();
            s.reset(.85);
            CirclePlan.Leg blank = plan.next(orbit, s, null, -side, T, 60000, 1000);
            check(blank.yaw == 0, "No orbit solely from elapsed time or past runs");
        }

        GameHud hud =
                new GameHud(
                        new GameHud.Patterns(
                                new java.io.FileInputStream("app/src/main/assets/hud.txt")));
        for (int points : new int[] {209206, 1233105}) {
            int[] strip = fixture("rainbow" + points);
            check(
                    hud.seconds(strip) == 0 && hud.hybridScore(strip, 0) == points,
                    "Recover color score " + points);
        }
        check(
                hud.hybridScore(fixture("scoreoccluded"), 0) < 0,
                "Reject obscured digits on color retry");
        long obscured = hud.hybridScore(fixture("prefix1674"), 75);
        check(obscured < 0 || obscured == 1674, "Never log 1,674 as 674 on a broken prefix");
        check(hud.hybridScore(new int[0], 0) < 0, "Bad color retry bounds");
    }

    static void hybrid020() throws Exception {
        Mode v = Mode.HYBRID_020;
        check(
                Mode.parse(v.name()) == v && v.radius() == 60 && v.gain() == 80 && v.adaptive(),
                "Hybrid 0.20 has its own persistent mode");
        check(
                !v.key(RADIUS_KEY).equals("adaptive_" + RADIUS_KEY)
                        && !v.key(REVERSE_KEY).equals(Mode.CIRCLE.key(REVERSE_KEY)),
                "Preserve settings for both prior Hybrid versions");
        int[] clear = frame(-1);
        for (int side : new int[] {RewardCues.CENTER, RewardCues.RIGHT, RewardCues.LEFT}) {
            int[] img = clear.clone();
            boolean center = side == RewardCues.CENTER, right = side == RewardCues.RIGHT;
            int[] patch =
                    fixture(center ? "snowmanCenter" : right ? "snowmanRight" : "snowmanLeft");
            int x = center ? 245 : right ? 426 : 63, y = center ? 36 : 133;
            for (int row = 0; row < 77; row++)
                System.arraycopy(patch, row * 188, img, (y + row) * WIDTH + x, 188);
            check(RewardCues.snowman(img) == side, "Recognize the two-line award in motion");
            check(
                    RewardCues.textAt(side, x + 80, y + 52) && !RewardCues.textAt(side, 132, 95),
                    "Localize the award");
        }
        for (String name : new String[] {"comboCenter", "bonusRight"}) {
            int[] img = clear.clone(), patch = fixture(name);
            boolean right = name.equals("bonusRight");
            int x = right ? 426 : 245, y = right ? 133 : 36;
            for (int row = 0; row < 77; row++)
                System.arraycopy(patch, row * 188, img, (y + row) * WIDTH + x, 188);
            check(RewardCues.snowman(img) == 0, "One line cannot count as two " + name);
        }
        check(RewardCues.snowman(frame(0xff03baff)) == 0, "Cyan ice alone is not a banner");
        GameHud hud =
                new GameHud(
                        new GameHud.Patterns(
                                new java.io.FileInputStream("app/src/main/assets/hud.txt")));
        for (int points : new int[] {77086, 323550, 19714}) {
            int[] strip = fixture("final" + points);
            check(
                    hud.seconds(strip) == 0 && hud.score(strip, true) == points,
                    "Recorded final " + points);
        }
        check(hud.score(fixture("scoreoccluded"), true) < 0, "Do not guess obscured scores");
        check(hud.score(fixture("final77086"), false) < 0, "Leave the comparison reader unchanged");

        HybridProgress progress = new HybridProgress();
        AdaptivePlan planner = new AdaptivePlan(progress);
        planner.reset();
        Scene s = new Scene();
        s.reset(.18);
        s.offer(226, 150, 6, 0, .35);
        s.offer(438, 150, 5.3, 0, .35);
        s.offer(463, 149, 5, 0, .35);
        long[] block = new long[LANES];
        planner.recall(s, new int[48], T, false);
        check(planner.choose(s, block, T, 10000, 0).direction > 0, "Sweep nearby distinct cells");
        s.items[2].cell = s.items[1].cell;
        check(
                planner.choose(s, block, T, 10000, 0).direction < 0,
                "Do not reward a fragment twice");
        s.reset(.1);
        s.offer(220, 150, 6, 0, .35);
        s.offer(458, 150, 9, 0, .95);
        check(planner.choose(s, block, T, 9000, 0).direction < 0, "Early eligibility margin");
        s.reset(.9);
        s.offer(220, 150, 6, 0, .35);
        s.offer(458, 150, 9, 0, .78);
        check(planner.choose(s, block, T, 67000, 0).direction > 0, "Expand eligibility later");
        RunTelemetry clock = new RunTelemetry(true);
        clock.reset(T);
        CirclePlan circle = new CirclePlan(60, 80);
        circle.reset();
        for (int i = 0; i < 5; i++) circle.next(.4, false, 1000);
        for (int i = 0; i <= 3; i++) {
            long now = T + i * 800;
            progress.observe(now, 62, 60 + i, 60 + i, now - 800);
            clock.update(now, 90 - i, 62);
            planner.observe(clear, clock, now, false, false, 18, false, 0);
        }
        check(planner.poor && !planner.chain, "Moving while scoring stalls");
        CirclePlan.Leg leg = planner.next(circle, s, null, 1, T + 2400, 2400, 1000);
        check(leg.steer > .15 && leg.yaw == 0, "A diversion starts with the joystick");
        progress.observe(T + 3150, 421, 96, 63, T + 2400);
        clock.update(T + 3150, 87, 421);
        planner.observe(clear, clock, T + 3150, true, false, 18, false, RewardCues.RIGHT);
        check(planner.chain && !planner.poor, "Protect a fast chain even after a plateau");
        leg = planner.next(circle, s, null, -1, T + 3150, 3150, 1000);
        check(leg.yaw == 0 && leg.steer > 0, "Hold course through the animation");
        planner.reset();
        check(!progress.burst(T + 3200) && !planner.chain, "Do not carry chains between runs");
        // A single bad clock read in the fourth 0.19 run looked like a five-second award.
        clock.reset(T);
        clock.update(T + 37182, 53, -1);
        clock.update(T + 38258, 57, -1);
        check(clock.bonus(T + 38258), "Respond immediately to a possible time award");
        clock.update(T + 39332, 51, -1);
        clock.update(T + 40033, 51, -1);
        check(clock.routeTime(T + 40033) < 37000, "Repeated low digits cannot cancel bonus time");
        clock.update(T + 41143, 49, -1);
        check(clock.routeTime(T + 41143) == 41000, "Resume after two consistent descending ticks");
        clock.update(T + 89153, 1, -1);
        check(clock.finalSeconds(T + 89153), "An earlier bad clock cannot hide the finish");
        clock.reset(T);
        clock.update(T + 37000, 53, -1);
        clock.update(T + 38000, 57, -1);
        clock.update(T + 39000, 51, -1);
        clock.update(T + 40000, 55, -1);
        clock.update(T + 41000, 49, -1);
        check(clock.routeTime(T + 41000) == 36000, "A genuine bonus survives isolated bad digits");
        clock.update(T + 42000, 27, -1);
        clock.update(T + 43000, 26, -1);
        check(clock.routeTime(T + 43000) == 38000, "Do not shorten the base run");
        clock.reset(T);
        clock.update(T + 88000, 2, 18500);
        clock.update(T + 88920, 1, 19000);
        clock.update(T + 89980, 1, 19640);
        long stroke = clock.strokeDuration(T + 89980);
        check(stroke >= 500 && stroke <= 600, "A late 0:01 aims for settled digits");
        clock.update(T + 90530, 0, 19714);
        check(clock.finish(v).atZero, "A small clock shift preserves the finish interval");
        clock.reset(T);
        clock.update(T + 89900, 1, 100000);
        clock.update(T + 90040, 0, 101000);
        check(!clock.finish(v).atZero, "A single early changing score remains an estimate");
        clock.reset(T);
        // Timestamps relative to the final timer tick in the third 0.18 Hybrid clip.
        clock.update(T + 89558, 1, 220715);
        clock.update(T + 90015, 0, 222028);
        check(clock.finishDelay(T + 90015) + 70 >= 520, "Leave time for a still-changing score");
        clock.update(T + 90592, 0, 222353);
        RunTelemetry.Result finalTick = clock.finish(v);
        check(
                finalTick.atZero && finalTick.score == 222353,
                "Keep the last points in the count-up");
        RunEngine e = ready(v);
        expect(e.step(arena(-1), 0, 90, 0, T), MOVE);
        expect(e.step(arena(-1), 1700, 1, 76000, T + 89200), MOVE);
        expect(e.step(arena(-1), 1700, 6, 76500, T + 89800), MOVE);
        expect(e.step(arena(-1), 1760, 1, 77000, T + 94400), MOVE);
        expect(e.step(arena(-1), 1769, 0, 77075, T + 95050), WAIT);
        expect(e.step(arena(-1), 1769, 0, 77086, T + 95560), WAIT);
        for (int i = 0; i < 5; i++) expect(e.step(clear, -1, T + 96000 + i * 400), WAIT);
        RunTelemetry.Result result = e.takeResult();
        check(
                result != null
                        && result.atZero
                        && result.mode == v
                        && result.score == 77086
                        && e.takeResult() == null,
                "Save the settled bonus run once in the new mode");
    }

    // The A57 video has a wider subtitle even when the green button is close to
    // the original size. Reconstruct only the two strips used by the detector.
    static void recordedEntrance() throws IOException {
        int[] strips = fixture("entranceA57");
        BufferedImage scene = new BufferedImage(1046, 480, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = scene.createGraphics();
        g.setColor(java.awt.Color.WHITE);
        g.fillRect(0, 0, 1046, 480);
        g.dispose();
        scene.setRGB(372, 98, 300, 48, strips, 0, 300);
        scene.setRGB(372, 332, 300, 48, strips, 300 * 48, 300);
        int[] panel = normalize(scene, new GameLayout(0, 0, 1046, 480));
        int[] blank = frame(-1);
        for (Mode mode : Mode.values()) {
            RunEngine e =
                    new RunEngine(start, menu, running, lobby, T, mode, mode.radius(), mode.gain());
            expect(e.step(blank, -1, T), MOVE);
            Action tap = expect(e.step(panel, -1, T + 800), TAP);
            check(
                    Math.abs(tap.x * 1046 - 522) < 3 && Math.abs(tap.y * 480 - 356) < 3,
                    "A57 button center");
            check(e.state == State.ENTER, "A57 changes state after the first tap");
            expect(e.step(panel, -1, T + 2200), WAIT);
            expect(e.step(blank, -1, T + 2400), WAIT);
            expect(e.step(panel, -1, T + 2800), TAP);
            expect(e.step(panel, -1, T + 4500), TAP);
            expect(e.step(panel, -1, T + 6200), WAIT);
            check(
                    expect(e.step(arena(-1), -1, T + 6600), WAIT).ms == 3000,
                    "Countdown after retries");
        }
        for (int[] phone : new int[][] {{1046, 480}, {2048, 945}, {2340, 1080}}) {
            int w = phone[0], h = phone[1];
            GameLayout screen = new GameLayout(0, 0, w, h);
            BufferedImage display = draw(scene, w, h, 0, 0, w, h);
            RunEngine e = fresh();
            GameLayout selected =
                    GameLayout.select(screen.variants(), v -> e.layoutScore(normalize(display, v)));
            check(selected != null, "Menu calibration with A57 strips at width " + w);
            Action tap = expect(e.step(normalize(display, selected), -1, T), TAP);
            check(
                    Math.abs(selected.px(tap.x) / w - 522f / 1046) < .004
                            && Math.abs(selected.py(tap.y) / h - 356f / 480) < .009,
                    "A57 tap mapped to the display");
        }
        int[] noTitle = panel.clone(), noButton = panel.clone();
        rect(noTitle, 230, 60, 220, 35, -1);
        rect(noButton, 280, 206, 125, 40, -1);
        int[] genericGreen = noButton.clone();
        rect(genericGreen, 305, 214, 67, 24, 0xff38eb10);
        int[] stripes = noTitle.clone();
        for (int x = 258; x < 418; x += 4) rect(stripes, x, 71, 2, 12, 0xff111111);
        int[] grayButton = panel.clone();
        for (int i = 206 * WIDTH; i < 246 * WIDTH; i++) {
            int c = grayButton[i], gray = (r(c) + g(c) + b(c)) / 3;
            grayButton[i] = 0xff000000 | gray * 0x010101;
        }
        int[] icon = frame(-1);
        paste(icon, lobby, 380, 249);
        RunEngine e = fresh();
        expect(e.step(icon, -1, T), MOVE);
        long time = T;
        for (int[] missing :
                new int[][] {icon, noTitle, noButton, genericGreen, stripes, grayButton}) {
            time += 400;
            expect(e.step(missing, -1, time), WAIT);
            check(e.state == State.APPROACH, "A partial menu never authorizes a tap");
        }
        expect(e.step(panel, -1, time + 400), TAP);
        expect(e.step(noTitle, -1, time + 2100), WAIT);
        expect(e.step(genericGreen, -1, time + 2500), WAIT);
        expect(e.step(panel, -1, time + 2900), TAP);

        // A visible panel after rewards still needs lobby confirmation.
        e = fresh();
        e.state = State.REWARDS;
        expect(e.step(panel, -1, T + 3500), WAIT);
        check(e.state == State.REWARDS, "Missing lobby landmark");
        int[] returned = panel.clone();
        paste(returned, lobby, 380, 249);
        expect(e.step(returned, -1, T + 3900), TAP);
        check(e.state == State.ENTER, "Confirmed lobby and panel after rewards");
    }

    static void layouts() {
        check(!GameLayout.landscape(1080, 2400) && !GameLayout.landscape(0, 0), "Reject portrait");
        GameLayout bars =
                GameLayout.viewport(
                        2400, 1080, (x, y) -> x < 70 || x >= 2320 || y < 32 || y >= 1040 ? 0 : -1);
        check(
                bars.x == 70 && bars.y == 32 && bars.w == 2250 && bars.h == 1008,
                "Asymmetric safe area");
        check(GameLayout.viewport(1920, 1080, (x, y) -> 0).w == 1920, "Ignore loading screen");
        int[][] phones = {
            {1280, 720},
            {1920, 1080},
            {2160, 1080},
            {2340, 1080},
            {2400, 1080},
            {2520, 1080},
            {2712, 1220},
            {3200, 1440}
        };
        BufferedImage ref = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        ref.setRGB(0, 0, WIDTH, HEIGHT, entrance(), 0, WIDTH);
        BufferedImage play = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        // End Run anchor from the supplied V0.18 frames. Other tests deliberately use
        // a shifted button to exercise the broader arena search region.
        int[] fieldPixels = frame(-1);
        paste(fieldPixels, running, 409, 71);
        play.setRGB(0, 0, WIDTH, HEIGHT, fieldPixels, 0, WIDTH);
        BufferedImage offsetPlay = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        offsetPlay.setRGB(0, 0, WIDTH, HEIGHT, arena(-1), 0, WIDTH);
        for (int[] phone : phones) {
            int w = phone[0], h = phone[1];
            GameLayout screen = new GameLayout(0, 0, w, h);
            check(GameLayout.landscape(w, h), "Landscape " + w);
            for (float dx : new float[] {-1, 0, 1})
                for (float dy : new float[] {-1, 0, 1})
                    check(
                            screen.contains(
                                    screen.px(.214f) + dx * .072f * h,
                                    screen.py(.72f) + dy * .072f * h),
                            "Joystick stays on screen");
            for (float drag : new float[] {-.25f, .25f})
                check(screen.contains(screen.px(cameraEnd(drag)), screen.py(.59f)), "Camera safe");
            for (GameLayout layout : screen.variants()) {
                BufferedImage physical = draw(ref, w, h, layout.x, layout.y, layout.w, layout.h);
                RunEngine e = fresh();
                GameLayout selected =
                        GameLayout.select(
                                screen.variants(),
                                candidate -> e.layoutScore(normalize(physical, candidate)));
                check(selected != null, "Layout anchor " + w + " x " + h);
                int[] p = normalize(physical, selected);
                Action a = expect(e.step(p, -1, T), TAP);
                check(
                        Math.abs(selected.px(a.x) - layout.px(337.5f / WIDTH)) < w * .006
                                && Math.abs(selected.py(a.y) - layout.py(224f / HEIGHT)) < h * .009,
                        "Matched button maps back to display");
                for (boolean shifted : new boolean[] {false, true}) {
                    RunEngine detector = fresh();
                    expect(detector.step(p, -1, T), TAP);
                    BufferedImage field =
                            draw(
                                    shifted ? offsetPlay : play,
                                    w,
                                    h,
                                    layout.x,
                                    layout.y,
                                    layout.w,
                                    layout.h);
                    GameLayout arenaLayout =
                            GameLayout.select(
                                    screen.variants(),
                                    candidate -> detector.layoutScore(normalize(field, candidate)));
                    check(arenaLayout != null, "Locate the arena at " + w + " by " + h);
                    int[] normalized = normalize(field, arenaLayout);
                    Action countdown = expect(detector.step(normalized, -1, T + 2000), WAIT);
                    check(
                            detector.state == State.COUNTDOWN && countdown.ms == 3000,
                            "Recognize arena after calibration");
                    GameLayout corrected = detector.hudLayout(arenaLayout, normalized);
                    check(
                            Math.abs(
                                                    corrected.px(.5f)
                                                            - layout.px(
                                                                    .5f
                                                                            - (shifted
                                                                                    ? 1f / WIDTH
                                                                                    : 0)))
                                            < .01 * w
                                    && Math.abs(
                                                    corrected.py(.21f)
                                                            - layout.py(
                                                                    .21f
                                                                            - (shifted
                                                                                    ? 6f / HEIGHT
                                                                                    : 0)))
                                            < .008 * h,
                            "HUD stays aligned at " + w + " by " + h + " shifted " + shifted);
                    check(
                            detector.hudLayout(arenaLayout, frame(-1)) == arenaLayout,
                            "No shift on missing button");
                }
            }
        }
        check(fresh().layoutScore(frame(-1)) < .70, "No calibration on blank screen");
    }

    public static void main(String[] args) throws Exception {
        start = asset("start");
        menu = asset("menu");
        running = asset("running");
        lobby = asset("lobby");
        lifecycle();
        recovery();
        routes();
        continuousRun();
        hud();
        clutter();
        lateRun();
        callbackWatch();
        fountain();
        sparseRoutes();
        readerReuse();
        accessSetup();
        circle();
        telemetry();
        transitions();
        scoreReading();
        adaptiveRoutes();
        pointsFirst();
        recordedGrowth();
        growthTracking();
        hybrid020();
        hybrid023();
        layouts();
        recordedEntrance();
        System.out.println(
                "Passed "
                        + assertions
                        + " assertions on synthetic fields, UI templates and cropped HUD"
                        + " fixtures.");
    }
}
