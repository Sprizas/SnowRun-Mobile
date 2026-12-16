package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;

/** Recognize outlined award text in the upper center. Cyan ice alone is insufficient. */
final class RewardCues {
    static final int TIME = 1, MULTIPLIER = 2, COMBO = 4;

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
