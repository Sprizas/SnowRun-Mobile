package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** All coordinates except taps are in the shared downsampled viewport. */
final class RocketVision {
    interface Loader {
        Template load(String name) throws IOException;
    }

    static final class Mark {
        final float x, y, r, quality;

        Mark(float x, float y, float r, float quality) {
            this.x = x;
            this.y = y;
            this.r = r;
            this.quality = quality;
        }
    }

    static final class View {
        boolean menu, loading, countdown, finished, rewards, lobby;
        float reconnectX, reconnectY;
        float yesX, yesY, startX, startY, endX, endY, barX, barTop, barHeight, confidence, fill;
        float buttonScore, aspect = 1, joyX = .203f, joyY = .742f, joyScale = 1;
        int health = -1, multiplier;
        Mark player;
        final List<Mark> rings = new ArrayList<>(8), dangers = new ArrayList<>(12);

        boolean flight() {
            return endX > 0 && confidence >= .70f;
        }

        boolean maximum() {
            return flight() && multiplier == 12 && confidence >= .82f && fill >= .77f;
        }
    }

    private static final String[] NAMES = {
        "end", "start", "title", "zero", "launch", "paused", "rewards", "pack", "confirm", "yes",
        "score"
    };
    private static final int END = 0,
            START = 1,
            TITLE = 2,
            ZERO = 3,
            LAUNCH = 4,
            PAUSE = 5,
            REWARD = 6,
            PACK = 7,
            CONFIRM = 8,
            YES = 9,
            SCORE = 10;
    private static final float[] SCALES = {
        1, .95f, 1.05f, .90f, 1.10f, .85f, 1.15f, .8f, 1.2f, .75f, 1.25f, .7f, 1.30f
    };
    private final Template[] raw = new Template[NAMES.length];
    private final Template[][] patterns = new Template[NAMES.length][SCALES.length];
    private float aspect;
    private final RocketObjects objects;

    RocketVision(Loader load, int sensitivity) throws IOException {
        for (int i = 0; i < raw.length; i++) raw[i] = load.load("rocket/" + NAMES[i]);
        objects = new RocketObjects(sensitivity);
    }

    private static final class Hit {
        double score = -1;
        int x, y, scale;
    }

    // Use the physical aspect ratio for circular objects and height-scaled HUD artwork.
    private void configure(float ratio) {
        if (Math.abs(ratio - aspect) < .005) return;
        aspect = ratio;
        for (int n = 0; n < raw.length; n++)
            for (int s = 0; s < SCALES.length; s++) {
                float z = SCALES[s] * HEIGHT / 576f;
                patterns[n][s] =
                        raw[n].scaled(Math.round(raw[n].w * z / aspect), Math.round(raw[n].h * z));
            }
    }

    private static boolean button(int c, int id) {
        return id == END
                ? r(c) > 170 && g(c) < 105 && b(c) > 36 && b(c) < 170
                : g(c) > 165 && b(c) < 100 && g(c) > r(c) + 22;
    }

    private Hit find(int[] p, int id, int cx, int cy, int dx, int dy, int near) {
        Hit best = new Hit();
        for (int s = 0; s < SCALES.length; s++) {
            if (near >= 0 && Math.abs(SCALES[s] - SCALES[near]) > .061) continue;
            Template t = patterns[id][s];
            int x0 = Math.max(0, cx - t.w / 2 - dx), x1 = Math.min(WIDTH - t.w, cx - t.w / 2 + dx);
            int y0 = Math.max(0, cy - t.h / 2 - dy), y1 = Math.min(HEIGHT - t.h, cy - t.h / 2 + dy);
            for (int y = y0; y <= y1; y++)
                for (int x = x0; x <= x1; x++) {
                    if (id == END || id == START || id == YES) {
                        int i = (y + t.h / 6) * WIDTH + x;
                        if (!button(p[i + t.w / 4], id)
                                || !button(p[i + t.w * 3 / 4], id)
                                || !button(p[(y + t.h * 4 / 5) * WIDTH + x + t.w / 2], id))
                            continue;
                        // A field of grass or a full-screen flash cannot have outlined lettering.
                        int row = (y + t.h / 2) * WIDTH + x;
                        int contrast = 0;
                        for (int j = t.w / 5; j < t.w * 4 / 5; j += 3) {
                            int c = p[row + j];
                            if (r(c) > 160 && g(c) > 165 && b(c) > 155) contrast++;
                        }
                        if (contrast < 2) continue;
                    }
                    double value = t.score(p, x, y);
                    if (value > best.score) {
                        best.score = value;
                        best.x = x + t.w / 2;
                        best.y = y + t.h / 2;
                        best.scale = s;
                    }
                }
            if (best.score > .83) break;
        }
        return best;
    }

    View read(int[] p, float ratio) {
        configure(ratio);
        View v = new View();
        v.aspect = aspect;
        // A bonus tooltip can hide End Race behind an open prompt.
        if (confirm(p, v)) return v;
        Hit end = find(p, END, 603, 282, 58, 18, -1);
        v.buttonScore = (float) end.score;
        if (end.score > .60) {
            v.endX = end.x / (float) WIDTH;
            v.endY = end.y / (float) HEIGHT;
            bar(p, v, end.x, end.y, SCALES[end.scale]);
            if (v.flight()) {

                float scale = v.barHeight / 130;
                hearts(p, v, scale);
                v.countdown = v.fill < .025 && find(p, ZERO, 339, 78, 5, 12, end.scale).score > .58;
                if (v.countdown || v.fill < .04) joystick(p, v, scale);
                if (!v.countdown) objects.scan(p, v);
                return v;
            }
        }
        Hit start = find(p, START, 339, 225, 22, 44, -1);
        if (start.score > .62) {
            float scale = SCALES[start.scale];
            Hit title =
                    find(
                            p,
                            TITLE,
                            start.x - Math.round(89 * scale / aspect),
                            start.y - Math.round(173 * scale),
                            12,
                            13,
                            start.scale);
            if (title.score > .56) {
                v.menu = true;
                v.startX = start.x / (float) WIDTH;
                v.startY = start.y / (float) HEIGHT;
                return v;
            }
        }
        v.finished = finish(p);
        if (v.finished) return v;
        // The rewards title has a cluster of gold stars immediately above it.
        int gold = 0, orange = 0, black = 0, pack = 0;
        for (int y = 30; y < 78; y += 2)
            for (int x = 314; x < 365; x += 2) {
                int c = p[y * WIDTH + x];
                if (gold(c)) gold++;
                if (r(c) > 200 && g(c) > 95 && g(c) < 212 && b(c) < 65) orange++;
            }
        for (int y = 100; y <= 200; y += 8)
            for (int x = 254; x <= 424; x += 8) {
                int c = p[y * WIDTH + x];
                if (r(c) < 34 && g(c) < 34 && b(c) < 34) black++;
            }
        if (gold > 10) v.rewards = find(p, REWARD, 339, 82, 4, 13, -1).score > .56;
        if (v.rewards) return v;
        v.loading =
                black > 190 && find(p, PAUSE, 339, 146, 4, 8, -1).score > .59
                        || orange > 18 && find(p, LAUNCH, 339, 64, 5, 10, -1).score > .57;
        if (!v.loading) {
            for (int y = 245; y < 293; y += 3)
                for (int x = 312; x < 367; x += 3) {
                    int c = p[y * WIDTH + x];
                    if (r(c) > 125 && r(c) > g(c) + 56 && b(c) < 88) pack++;
                }
            v.lobby = pack > 20 && find(p, PACK, 339, 268, 6, 12, -1).score > .65 && entrance(p);
        }
        return v;
    }

    private boolean confirm(int[] p, View v) {
        int green = 0, pink = 0;
        for (int y = 181; y <= 221; y += 3) {
            for (int x = 250; x <= 327; x += 4) if (button(p[y * WIDTH + x], YES)) green++;
            for (int x = 352; x <= 428; x += 4) if (button(p[y * WIDTH + x], END)) pink++;
        }
        if (green < 38 || pink < 38) return false;
        Hit yes = find(p, YES, 291, 200, 26, 22, -1);
        if (yes.score < .64) return false;
        Hit title =
                find(p, CONFIRM, 339, yes.y - Math.round(99 * SCALES[yes.scale]), 6, 9, yes.scale);
        if (title.score < .60) return false;
        v.yesX = yes.x / (float) WIDTH;
        v.yesY = yes.y / (float) HEIGHT;
        return true;
    }

    private static boolean entrance(int[] p) {
        // Yellow firework to the right of the spawn, red sales pad on the left.
        int yellow = 0, red = 0;
        for (int y = 110; y < 254; y += 3)
            for (int x = 115; x < 500; x += 3) {
                int c = p[y * WIDTH + x];
                if (x > 363 && r(c) > 210 && g(c) > 162 && b(c) < 64) yellow++;
                if (x < 284 && r(c) > 162 && g(c) < 69 && b(c) < 70) red++;
            }
        return yellow >= 50 && red >= 40;
    }

    private boolean finish(int[] p) {
        // The final SCORE banner is a wide pale yellow or mint line. No numeric score is used.
        int columns = 0;
        for (int x = 112; x < 566; x += 2) {
            int line = 0;
            for (int y = 55; y < 98; y += 2) {
                int c = p[y * WIDTH + x];
                if (r(c) > 157 && g(c) > 204 && b(c) > 136 && Math.abs(g(c) - r(c)) < 98) line++;
            }
            if (line >= 3 && line < 16) columns++;
        }
        if (columns < 65) return false;
        int dark = 0;
        for (int y = 102; y < 205; y += 7)
            for (int x = 150; x < 530; x += 8) {
                int c = p[y * WIDTH + x];
                if (r(c) < 25 && g(c) < 25 && b(c) < 25) dark++;
            }
        return dark > 485 || find(p, SCORE, 402, 76, 18, 8, -1).score > .61;
    }

    private static boolean gold(int c) {
        return r(c) > 199 && g(c) > 126 && r(c) > g(c) + 7 && b(c) < 147;
    }

    private static boolean green(int c) {
        return g(c) > 165 && g(c) > r(c) + 12 && b(c) < 115;
    }

    private static boolean track(int c) {
        return green(c) || gold(c) || r(c) > 20 && r(c) < 68 && g(c) > 18 && g(c) < 64 && b(c) < 84;
    }

    // Locate the actual shaft. Its dark empty portion and lime fill have the
    // same width. The black borders stay put across all three environments.
    static void bar(int[] p, View v, int ex, int ey, float scale) {
        int bx = 0, bt = 0, bh = 0, bw = 0;
        float high = 0;
        for (int delta = -3; delta <= 3; delta++) {
            float k = scale + delta * .035f;
            int w = Math.max(3, Math.round(7 * k / v.aspect));
            int h = Math.round(130 * k);
            for (int x = ex - 8; x <= ex + 14; x++) {
                if (x - w - 4 < 0 || x + w + 4 >= WIDTH) continue;
                for (int offset = -7; offset <= 7; offset += 2) {
                    int top = ey - Math.round(175 * k) + offset;
                    if (top < 0 || top + h >= HEIGHT) continue;
                    int good = 0;
                    for (int i = 0; i < 32; i++) {
                        int at = (top + (2 * i + 1) * h / 64) * WIDTH + x;
                        if (track(p[at]) && track(p[at - w / 2]) && track(p[at + w / 2])) good += 3;
                        if (!track(p[at - w - 2])) good++;
                        if (!track(p[at + w + 2])) good++;
                    }
                    float rating =
                            good / 160f
                                    - .06f * Math.abs(delta)
                                    - .005f * Math.abs(offset)
                                    - .004f * Math.abs(x - ex - 2);
                    if (rating > high) {
                        high = rating;
                        bx = x;
                        bt = top;
                        bh = h;
                        bw = w;
                    }
                }
            }
        }
        if (high < .66) return;
        // Independently refine both ends, including the round caps.
        int top = bt + bh / 2, bottom = top;
        for (int dir : new int[] {-1, 1}) {
            int gap = 0, last = top;
            for (int y = bt + bh / 2;
                    y >= 0 && y < HEIGHT && Math.abs(y - bt - bh / 2) <= bh * .62;
                    y += dir) {
                int at = y * WIDTH + bx;
                if (track(p[at]) || track(p[at - bw / 3]) || track(p[at + bw / 3])) {
                    gap = 0;
                    last = y;
                } else if (++gap >= 3) break;
            }
            if (dir < 0) top = last;
            else bottom = last;
        }
        if (Math.abs(bottom - top - bh) > bh * .13) return;
        bh = bottom - top + 1;
        v.barX = bx;
        v.barHeight = bh;
        v.barTop = top;
        int bands = 0, filled = 0;
        // Skip the star glyphs so yellow pixels can never contribute to fill.
        for (int y = bottom - 2; y >= top; y--) {
            float pos = (bottom - y) / (float) bh;
            if (Math.abs(pos - .31) < .069
                    || Math.abs(pos - .56) < .069
                    || Math.abs(pos - .875) < .074) continue;
            int count = 0;
            for (int dx = -bw / 2; dx <= bw / 2; dx++) if (green(p[y * WIDTH + bx + dx])) count++;
            if (count > bw * .55f) {
                if (bands - filled > 3) break;
                filled++;
                v.fill = pos;
            }
            bands++;
        }
        v.confidence = Math.min(1, high + .035f);
        if (v.fill >= .21 && active(p, bx, bottom - Math.round(.31f * bh), bw, bh))
            v.multiplier = 5;
        if (v.multiplier == 5
                && v.fill >= .46
                && active(p, bx, bottom - Math.round(.56f * bh), bw, bh)) v.multiplier = 8;
        if (v.multiplier == 8
                && v.fill >= .77
                && active(p, bx, bottom - Math.round(.875f * bh), bw, bh)) v.multiplier = 12;
    }

    private static boolean active(int[] p, int x, int y, int w, int h) {
        int count = 0, total = 0;
        for (int dy = -h / 20; dy <= h / 20; dy++)
            for (int dx = -w + 1; dx < w; dx++) {
                if (gold(p[(y + dy) * WIDTH + x + dx])) count++;
                total++;
            }
        return count > .25 * total;
    }

    private static void hearts(int[] p, View v, float scale) {
        int n = 0, seen = 0;
        for (int i = -1; i <= 1; i++) {
            int cx = 339 + Math.round(i * 29.5f * scale / v.aspect),
                    cy = HEIGHT - Math.round(18 * scale);
            int lit = 0, dim = 0, total = 0;
            for (int y = cy - 6; y <= cy + 5; y++)
                for (int x = cx - 7; x <= cx + 7; x++) {
                    int c = p[y * WIDTH + x];
                    total++;
                    if (r(c) > 154 && g(c) < 105 && b(c) < 122) lit++;
                    if (r(c) > 26 && r(c) > 2 * g(c) && r(c) > 2 * b(c)) dim++;
                }
            if (lit > total * .25) n++;
            if (dim > total * .22) seen++;
        }
        if (seen == 3) v.health = n;
    }

    private static void joystick(int[] p, View v, float scale) {
        // Match all four white direction arrows on the "Drag to fly" hint.
        int best = 0;
        for (int y = 202; y <= 249; y++)
            for (int x = 95; x <= 180; x++) {
                int count = 0;
                for (int d = 0; d < 4; d++) {
                    int cx = x + (d == 0 ? 1 : d == 1 ? -1 : 0) * Math.round(26 * scale / v.aspect);
                    int cy = y + (d == 2 ? 1 : d == 3 ? -1 : 0) * Math.round(26 * scale);
                    int bright = 0;
                    for (int dy = -2; dy <= 2; dy++)
                        for (int dx = -2; dx <= 2; dx++) {
                            int c = p[(cy + dy) * WIDTH + cx + dx];
                            if (r(c) > 212 && g(c) > 212 && b(c) > 212) bright++;
                        }
                    if (bright < 8) break;
                    count += bright;
                    if (d == 3 && count > best && (p[y * WIDTH + x] & 255) < 145) {
                        best = count;
                        v.joyX = x / (float) WIDTH;
                        v.joyY = y / (float) HEIGHT;
                        v.joyScale = scale;
                    }
                }
            }
    }
}
