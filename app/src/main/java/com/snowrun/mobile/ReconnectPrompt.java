package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;

/**
 * Conservative English two-button disconnect prompt. The rectangle by itself is never enough. Read
 * three independent labels and check their layout.
 */
final class ReconnectPrompt {
    static boolean accept(
            RocketVision.View v, float tx, float ty, float lx, float ly, float rx, float ry) {
        if (Math.abs(tx - .5f) > .065
                || ty < .12
                || ty > .49
                || lx < .19
                || lx > .47
                || rx < .53
                || rx > .81
                || Math.abs(rx + lx - 1) > .075
                || ry < .53
                || ry > .85
                || Math.abs(ly - ry) > .038
                || ry - ty < .17) return false;
        v.reconnectX = rx;
        v.reconnectY = ry;
        return true;
    }

    private static final int W = 56, H = 13;
    private static final int TITLE = 0, LEAVE = 1, RETRY = 2;
    static final String[] WORDS = {"Disconnected", "Leave", "Reconnect"};
    private final int[][] refs = new int[6][];
    private final int[] sample = new int[W * H];
    private final int[] rows = new int[HEIGHT];

    // Reference renders come from local Android typefaces. Pixel-only tests
    // use a host font and the identical crop and comparison code.
    void reference(int index, int[] rgb, int width, int height) {
        if (ink(rgb, width, 0, 0, width, height, false)) refs[index] = sample.clone();
    }

    private static boolean lit(int c) {
        return ((c >> 16) & 255) > 140 && ((c >> 8) & 255) > 140 && (c & 255) > 140;
    }

    private static int surface(int c) {
        int r = (c >> 16) & 255, g = (c >> 8) & 255, b = c & 255;
        if (r > 185
                && g > 185
                && b > 185
                && Math.max(r, g) - Math.min(r, g) < 27
                && Math.abs(g - b) < 32) return 1;
        if (b > 170 && r < 95 && b - g > 45 && g > 45) return 2;
        return 0;
    }

    private boolean ink(int[] rgb, int stride, int x0, int y0, int x1, int y1, boolean inverted) {
        int l = x1, r = -1, t = y1, b = -1;
        for (int y = y0; y < y1; y++)
            for (int x = x0; x < x1; x++) {
                if (lit(rgb[y * stride + x]) == inverted) continue;
                l = Math.min(l, x);
                r = Math.max(r, x);
                t = Math.min(t, y);
                b = Math.max(b, y);
            }
        if (r - l < 9 || b - t < 4) return false;
        for (int j = 0; j < H; j++)
            for (int i = 0; i < W; i++) {
                int y = t + (2 * j + 1) * (b - t + 1) / (2 * H),
                        x = l + (2 * i + 1) * (r - l + 1) / (2 * W);
                sample[j * W + i] = lit(rgb[y * stride + x]) == inverted ? 0 : 1;
            }
        return true;
    }

    private boolean matches(int word) {
        for (int k = word; k < refs.length; k += 3) {
            int[] ref = refs[k];
            if (ref == null) continue;
            int both = 0, count = 0;
            for (int i = 0; i < ref.length; i++) {
                both += sample[i] & ref[i];
                count += sample[i] + ref[i];
            }
            if (count > 0 && 2f * both / count >= .665f && count < ref.length * 1.35f) return true;
        }
        return false;
    }

    private int title(int[] p, int width, int bottom) {
        int x0 = WIDTH / 2 - width, x1 = WIDTH / 2 + width;
        int y1 = Math.min(148, bottom - 45);
        for (int y = 38; y <= y1; y++) {
            rows[y] = 0;
            for (int x = x0; x < x1; x++) if (lit(p[y * WIDTH + x])) rows[y]++;
        }
        for (int y = 38; y < y1; ) {
            if (rows[y] < 2) {
                y++;
                continue;
            }
            int top = y;
            while (y <= y1 && rows[y] >= 2) y++;
            if (y - top >= 5
                    && y - top <= 27
                    && ink(p, WIDTH, x0, top, x1, y, false)
                    && matches(TITLE)) return (top + y) / 2;
        }
        return 0;
    }

    void detect(int[] p, RocketVision.View result) {
        if (refs[TITLE] == null) return;
        // A run along a button's top border anchors its bounds. Verify both
        // sides, a dark margin, and the text. No inferred tap on unknown UI.
        for (int y = 155; y < 246; y += 2) {
            for (int x = WIDTH / 2 - 6; x < 540; ) {
                int kind = surface(p[y * WIDTH + x]);
                if (kind == 0) {
                    x++;
                    continue;
                }
                int left = x;
                while (x < 555 && surface(p[y * WIDTH + x]) == kind) x++;
                int w = x - left;
                if (left < WIDTH / 2 || left > WIDTH / 2 + 42 || w < 45 || w > 180) continue;
                int top = y, bottom = y;
                while (top > 145 && surface(p[(top - 1) * WIDTH + left + 5]) == kind) top--;
                while (bottom < 275 && surface(p[bottom * WIDTH + left + 5]) == kind) bottom++;
                int h = bottom - top;
                if (h < 12
                        || h > 48
                        || w < h * 2
                        || y - top > 5
                        || surface(p[(top - 3) * WIDTH + left + w / 2]) != 0) continue;
                int margin = Math.max(2, h / 6);
                if (!ink(
                                p,
                                WIDTH,
                                left + w / 10,
                                top + margin,
                                x - w / 10,
                                bottom - margin,
                                kind == 1)
                        || !matches(RETRY)) continue;
                int lx = WIDTH - (left + w / 2);
                if (!ink(p, WIDTH, lx - w / 3, top + margin, lx + w / 3, bottom - margin, false)
                        || !matches(LEAVE)) continue;
                int ty = title(p, w, top);
                float cy = (top + bottom) * .5f / HEIGHT;
                if (ty > 0
                        && accept(
                                result,
                                .5f,
                                (float) ty / HEIGHT,
                                (float) lx / WIDTH,
                                cy,
                                (left + w * .5f) / WIDTH,
                                cy)) return;
            }
        }
    }
}
