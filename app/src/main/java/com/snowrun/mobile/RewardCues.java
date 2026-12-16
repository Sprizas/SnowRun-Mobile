package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;

/** Recognize outlined award text in the upper center. Cyan ice alone is insufficient. */
final class RewardCues {
    static final int TIME = 1, MULTIPLIER = 2, COMBO = 4;

    // GIANT SNOWMAN animates from the top center to either side. Require
    // both lines and their dark blue outlines. Ice or BONUS alone won't do.
    static final int CENTER = 1, RIGHT = 2, LEFT = 4;

    static int snowman(int[] pixels) {
        return (twoLines(pixels, 339, 54) ? CENTER : 0)
                | (twoLines(pixels, 520, 151) ? RIGHT : 0)
                | (twoLines(pixels, 157, 151) ? LEFT : 0);
    }

    private static boolean twoLines(int[] p, int cx, int cy) {
        for (int line = 0; line < 2; line++) {
            int half = line == 0 ? 58 : 94, y = cy + 41 * line;
            int edge = 0, fill = 0, columns = 0;
            for (int row = y - 18; row < y + 18; row += 2)
                for (int x = cx - half; x < cx + half; x += 2) {
                    int c = p[row * WIDTH + x];
                    if (r(c) < 58 && g(c) < 95 && b(c) > 50 && b(c) - g(c) > 27) edge++;
                    if (line == 0
                            ? r(c) > 110
                                    && r(c) < 209
                                    && g(c) > 194
                                    && b(c) > 229
                                    && b(c) - g(c) > 16
                                    && g(c) - r(c) > 25
                            : r(c) < 100 && g(c) > 95 && b(c) > 205 && b(c) - g(c) > 35) {
                        fill++;
                        columns |= 1 << ((x - cx + half) / 12);
                    }
                }
            // A single large BONUS or COMBO can straddle these bands.
            // Side banners have a larger visible upper word. The center
            // header can be clipped by the score bar above the second line.
            int minFill = line == 0 ? (cx == WIDTH / 2 ? 65 : 125) : 245;
            if (edge < (line == 0 ? 60 : 110)
                    || fill < minFill
                    || Integer.bitCount(columns) < (line == 0 ? 5 : 8)) return false;
        }
        return true;
    }

    static boolean textAt(int flags, int x, int base) {
        return (flags & CENTER) != 0 && Math.abs(x - 339) < 114 && base >= 33 && base <= 130
                || (flags & RIGHT) != 0 && Math.abs(x - 520) < 114 && base >= 132
                || (flags & LEFT) != 0 && Math.abs(x - 157) < 114 && base >= 132;
    }

    private static boolean cyan(int c) {
        return r(c) < 125 && g(c) > 130 && b(c) > 210 && b(c) - g(c) > 12;
    }

    private static boolean ink(int c) {
        return r(c) < 53 && g(c) < 78 && b(c) < 128;
    }

    private static boolean cross(int[] p, int i, int d, boolean diagonal) {
        int u = d * WIDTH, v = d;
        if (!cyan(p[i])) return false;
        int straight = 0, angle = 0;
        for (int sign = -1; sign <= 1; sign += 2) {
            if (cyan(p[i + sign * u])) straight++;
            if (cyan(p[i + sign * v])) straight++;
            if (cyan(p[i + sign * (u + v)])) angle++;
            if (cyan(p[i + sign * (u - v)])) angle++;
        }
        return diagonal ? angle >= 3 && straight <= 1 : straight == 4 && angle <= 1;
    }

    int read(int[] p) {
        int blue = 0, outline = 0, warmLeft = 0, pinkRight = 0, columns = 0;
        for (int y = 59; y < 122; y += 2)
            for (int x = 190; x < 488; x += 2) {
                int i = y * WIDTH + x, c = p[i];
                if (ink(c)) outline++;
                if (cyan(c)) {
                    blue++;
                    columns |= 1 << ((x - 190) / 12);
                }
                if (x < 267 && r(c) > 185 && r(c) > b(c) + 45 && g(c) < 155) warmLeft++;
                if (x > 412 && r(c) > 185 && b(c) > 145 && g(c) < 150) pinkRight++;
            }
        int flags = warmLeft > 55 && pinkRight > 45 && outline > 175 ? COMBO : 0;
        if (blue < 150 || outline < 130 || Integer.bitCount(columns) < 9) return flags;
        // The large + leads the TIME banner. The smaller x trails BONUS.
        for (int y = 65; y <= 115; y++)
            for (int x = 215; x <= 276; x++) {
                int i = y * WIDTH + x;
                if (cross(p, i, 7, false) && cross(p, i, 6, false)) return flags | TIME;
            }
        for (int y = 65; y <= 115; y++)
            for (int x = 353; x <= 424; x++) {
                int i = y * WIDTH + x;
                if (cross(p, i, 5, true) && cross(p, i, 6, true)) return flags | MULTIPLIER;
            }
        return flags;
    }
}
