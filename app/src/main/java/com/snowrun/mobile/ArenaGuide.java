package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;

/** Soft orientation cues from the snow arena. No screen-to-world coordinates are assumed. */
final class ArenaGuide {
    int fountain, edge;
    double nearWall;

    void clear() {
        fountain = edge = 0;
        nearWall = 0;
    }

    // The fountain's paved border is warmer than the blue snow. Sample only
    // the flanks, outside the ball, score, pets, joystick and floating control.
    // Wide ice faces can be much lighter than the dark cliffs in the lane scan.
    void read(int[] pixels) {
        int left = 0, right = 0, leftFace = 0, rightFace = 0;
        int leftRows = 0, rightRows = 0;
        for (int y = 52; y <= 220; y += 4) {
            int l = 0, r = 0;
            for (int x = y > 172 ? 196 : 48; x <= 232; x += 4) {
                int a = pixels[y * WIDTH + x];
                int b = pixels[y * WIDTH + WIDTH - 1 - x];
                if (paving(a)) l++;
                if ((y >= 104 || x >= 110) && paving(b)) r++;
                if (y >= 76 && y < 172 && x < 196) {
                    if (face(a)) leftFace++;
                    if (face(b)) rightFace++;
                }
            }
            if (l >= 2) {
                left += l;
                leftRows++;
            }
            if (r >= 2) {
                right += r;
                rightRows++;
            }
        }
        // A small present, a star or gray text should not decide orbit handedness.
        fountain =
                leftRows >= 8 && left >= 24 && left > 3 * right
                        ? -1
                        : rightRows >= 8 && right >= 24 && right > 3 * left ? 1 : 0;
        final double area = 24 * 37;
        nearWall = Math.max(leftFace, rightFace) / area;
        edge =
                nearWall >= .42 && Math.abs(leftFace - rightFace) > .27 * area
                        ? (leftFace > rightFace ? -1 : 1)
                        : 0;
    }

    private static boolean paving(int c) {
        int red = r(c), green = g(c), blue = b(c);
        return red > 161
                && red < 215
                && red - green >= 3
                && red - green < 24
                && blue - green >= -3
                && blue - green < 13;
    }

    private static boolean face(int c) {
        int red = r(c), green = g(c), blue = b(c);
        return (red < 185 && blue - red > 13 && green > red && blue - green < 60 && blue - red < 80)
                || (Math.abs(red - 226) <= 5
                        && Math.abs(green - 241) <= 5
                        && Math.abs(blue - 248) <= 5
                        && green - red >= 11
                        && green - red <= 19);
    }
}
