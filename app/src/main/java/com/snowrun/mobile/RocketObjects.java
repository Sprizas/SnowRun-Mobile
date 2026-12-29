package com.snowrun.mobile;

import static com.snowrun.mobile.RocketVision.*;
import static com.snowrun.mobile.RunEngine.*;

/** Bounded work buffers. Ignore the score, bonus text, hearts, thumbstick and reward labels. */
final class RocketObjects {
    private static final int LEFT = 175, RIGHT = 510, TOP = 56, BOTTOM = 251;
    private static final int N = 24;
    private static final float[] COS = new float[N], SIN = new float[N];

    static {
        for (int i = 0; i < N; i++) {
            COS[i] = (float) Math.cos(i * Math.PI * 2 / N);
            SIN[i] = (float) Math.sin(i * Math.PI * 2 / N);
        }
    }

    private final byte[] edge = new byte[WIDTH * HEIGHT], mask = new byte[WIDTH * HEIGHT];
    private final int[] queue = new int[(RIGHT - LEFT) * (BOTTOM - TOP)];
    private final float threshold;

    RocketObjects(int sensitivity) {
        threshold = .60f - (sensitivity - 100) * .0025f;
    }

    void scan(int[] p, View v) {
        int dark = 0, night = 0;
        for (int y = TOP; y < BOTTOM; y++)
            for (int x = LEFT; x < RIGHT; x++) {
                int i = y * WIDTH + x, c = p[i], rr = r(c), gg = g(c), bb = b(c);
                if (rr + gg + bb < 60) dark++;
                if (rr < 128 && gg < 151 && bb > 80) night++;
                boolean label = y < 98 && x > 258 && x < 420;
                edge[i] =
                        (byte)
                                (label
                                        ? 0
                                        : rr >= 144 && gg > 178 && bb > 204 && bb >= rr - 14
                                                ? 1
                                                : rr < 127 && gg > 171 && bb > 193 ? 2 : 0);
                mask[i] =
                        (byte)
                                (label
                                        ? 0
                                        : rr >= 47
                                                        && rr < 140
                                                        && Math.abs(rr - gg) < 14
                                                        && Math.abs(bb - gg) < 16
                                                ? 1
                                                : rr > 145 && rr > gg * 2 && rr > bb * 2 ? 2 : 0);
            }
        player(p, v);
        rings(v);
        boolean space = dark > 15000;
        boolean dusk = night > 26000;
        for (int y = TOP; y < BOTTOM; y++)
            for (int x = LEFT; x < RIGHT; x++) {
                int i = y * WIDTH + x, c = p[i];
                if (space) continue;
                if (y < 100 && x > 251 && x < 428) {
                    mask[i] = 0;
                    continue;
                }
                // Day clouds are solid. At night the approaching fireworks have
                // horizontal bodies, alternating white stripes and colored fins.
                if (dusk) {
                    boolean light = r(c) > 154 && g(c) > 147 && b(c) > 142;
                    boolean color =
                            g(c) > 169 && (r(c) > 170 || b(c) > 185 || r(c) < 112)
                                    || r(c) > 184 && g(c) < 105 && b(c) < 100;
                    mask[i] = (byte) (light || color ? 3 : 0);
                } else {
                    mask[i] = (byte) (r(c) > 213 && g(c) > 222 && b(c) > 225 ? 4 : 0);
                }
            }
        obstacles(p, v, space);
    }

    // The rocket is viewed from behind. Its striped hull, dark rider, light
    // exhaust rim and brown fuse move together, even against black space.
    private void player(int[] p, View v) {
        float best = 0;
        int px = 0, py = 0;
        for (int y = 114; y <= 221; y += 3)
            for (int x = 248; x <= 430; x += 3) {
                int purple = 0, white = 0, brown = 0, dark = 0;
                for (int dy = -14; dy <= 14; dy += 2)
                    for (int dx = -10; dx <= 10; dx += 2) {
                        int c = p[(y + dy) * WIDTH + x + dx], rr = r(c), gg = g(c), bb = b(c);
                        if (rr > 51 && rr > gg + 25 && bb > rr + 38 && bb > 115) purple++;
                        if (rr > 175 && gg > 170 && bb > 176) white++;
                        if (rr > 76 && rr < 210 && rr > gg + 24 && gg > bb + 18 && bb < 82) brown++;
                        if (rr + gg + bb > 12 && rr < 50 && bb < 53 && gg < 68) dark++;
                    }
                if (dark < 5 || (purple < 2 && brown < 2) || white < 1) continue;
                float quality =
                        Math.min(22, dark) * 1.25f
                                + Math.min(11, purple) * 2.1f
                                + Math.min(11, white)
                                + Math.min(6, brown) * 3.1f;
                quality -= .06f * (Math.abs(x - 339) + Math.abs(y - 184));
                if (quality > best) {
                    best = quality;
                    px = x;
                    py = y;
                }
            }
        if (best > 25) v.player = new Mark(px, py, 12, Math.min(1, best / 65));
    }

    // Horizontal pairs propose a diameter. Validate the entire circumference
    // and reject solid white objects. An elliptical search corrects for scaling.
    private void rings(View v) {
        int probes = 0;
        for (int y = TOP + 3; y < BOTTOM - 3; y += 2) {
            int last = -1;
            for (int x = LEFT; x < RIGHT; ) {
                if (edge[y * WIDTH + x] != 1) {
                    x++;
                    continue;
                }
                int left = x;
                while (x < RIGHT && edge[y * WIDTH + x] == 1) x++;
                if (x - left > 13) continue;
                int mid = (x + left - 1) / 2;
                if (last >= 0) {
                    float rx = (mid - last) / 2f, ry = rx * v.aspect;
                    int cx = (last + mid) / 2;
                    if (ry >= 4 && ry <= 68 && Math.abs(cx - 339) < 134) {
                        if (++probes > 520) return;
                        scoreRing(v, cx, y, rx, ry);
                    }
                }
                last = mid;
            }
        }
    }

    private void scoreRing(View v, int x, int y, float rx, float ry) {
        int lit = 0, contrast = 0, cyan = 0;
        float inc = Math.max(1f, ry * .09f);
        for (int i = 0; i < N; i++) {
            float u = COS[i] / v.aspect, t = SIN[i];
            boolean white = false, blue = false;
            for (int j = -2; j <= 1; j++) {
                int a = Math.round(x + (ry + j * inc) * u), b = Math.round(y + (ry + j * inc) * t);
                if (a < LEFT || a >= RIGHT || b < TOP || b >= BOTTOM) continue;
                byte k = edge[b * WIDTH + a];
                white |= k == 1;
                blue |= k == 2;
            }
            if (white) lit++;
            if (blue) cyan++;
            int ix = Math.round(x + .59f * rx * COS[i]), iy = Math.round(y + .59f * ry * t);
            if (white
                    && ix >= LEFT
                    && ix < RIGHT
                    && iy >= TOP
                    && iy < BOTTOM
                    && edge[iy * WIDTH + ix] != 1) contrast++;
            if (i == 11 && lit < 4) return;
        }
        float quality = (lit * .5f + contrast * .34f + Math.min(12, cyan) * .32f) / N;
        if (lit < 11 || contrast < 8 || quality < threshold || (cyan < 2 && lit < 18)) return;
        if (ry < 11
                && (quality < threshold + .07f
                        || v.player != null && Math.hypot(x - v.player.x, y - v.player.y) < 19))
            return;
        Mark m = new Mark(x, y, ry, quality);
        for (int j = 0; j < v.rings.size(); j++) {
            Mark other = v.rings.get(j);
            if (Math.abs(ry - other.r) < .45f * ry
                    && Math.hypot((x - other.x) * v.aspect, y - other.y) < .62 * ry) {
                if (quality > other.quality) v.rings.set(j, m);
                return;
            }
        }
        if (v.rings.size() < 12) v.rings.add(m);
    }

    private void obstacles(int[] p, View v, boolean space) {
        for (int y = TOP; y < BOTTOM; y++)
            for (int x = LEFT; x < RIGHT; x++) {
                int i = y * WIDTH + x;
                byte type = mask[i];
                if (type == 0) continue;
                int l = x, r = x, t = y, b = y, head = 0, tail = 1;
                mask[i] = 0;
                queue[0] = i;
                while (head < tail) {
                    int index = queue[head++], xx = index % WIDTH, yy = index / WIDTH;
                    l = Math.min(l, xx);
                    r = Math.max(r, xx);
                    t = Math.min(t, yy);
                    b = Math.max(b, yy);
                    for (int d : NEIGHBORS) {
                        int j = index + d;
                        if (mask[j] == type) {
                            mask[j] = 0;
                            queue[tail++] = j;
                        }
                    }
                }
                int w = r - l + 1, h = b - t + 1;
                if (w < 3 || h < 3 || w > 100 || h > 90 || tail < 10 || tail < .31 * w * h)
                    continue;
                float cx = (l + r) * .5f,
                        cy = (t + b) * .5f,
                        radius = .5f * Math.max(w * v.aspect, h);
                if (type == 1) {
                    if (!space || tail < 28 || w > h * 3 || h > w * 3) continue;
                } else if (type == 4) {
                    if (tail < 43
                            || tail < .58 * w * h
                            || w * v.aspect < h
                            || w > h * 4
                            || w > 89
                            || h > 62) continue;
                    if (v.player != null && Math.hypot(cx - v.player.x, cy - v.player.y) < 18)
                        continue;
                    radius *= .86f;
                } else if (type == 3) {
                    if (w * v.aspect < 1.6f * h
                            || w * v.aspect > 5 * h
                            || tail < .48 * w * h
                            || w < 7) continue;
                    int stripes = 0;
                    for (int yy = t; yy <= b; yy++)
                        for (int xx = l; xx <= r; xx++) if (edge[yy * WIDTH + xx] == 1) stripes++;
                    if (stripes < tail * .11 || stripes > tail * .82) continue;
                    radius *= .85f;
                } else {
                    if (!space) continue;
                    // A red gem lacks the white fuselage adjoining a missile nose.
                    int white = 0;
                    for (int yy = t; yy <= b; yy++)
                        for (int xx = Math.max(LEFT, l - w);
                                xx <= Math.min(RIGHT - 1, r + w);
                                xx++) {
                            int c = p[yy * WIDTH + xx];
                            if (RunEngine.r(c) > 175 && g(c) > 174 && RunEngine.b(c) > 168) white++;
                        }
                    if (white < tail * .46) continue;
                    radius *= 1.6f;
                }
                if (v.player != null
                        && Math.hypot(cx - v.player.x, cy - v.player.y) < 10
                        && radius < 8) continue;
                if (v.dangers.size() < 32)
                    v.dangers.add(new Mark(cx, cy, radius, type == 1 ? .95f : .87f));
            }
    }

    private static final int[] NEIGHBORS = {-1, 1, -WIDTH, WIDTH};
}
