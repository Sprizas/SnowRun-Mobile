package com.snowrun.mobile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Small, offline readers for the "Score" label and yellow clock. Coordinates are relative to the
 * 1280 x 576 game surface, excluding the recording's black bars.
 */
final class GameHud {
    static final int X = 410, Y = 100, W = 280, H = 44;
    private static final int SW = 176, SH = 32;
    private static final int[] BRIGHT_LEVELS = {158, 170, 182, 188, 194, 200, 212, 224};
    private static final int[] LEVELS = {140, 118, 154, 168, 104, 181};
    private static final int[] NEIGHBORS = {-1, 1, -SW, SW};

    static final class Patterns {
        // Mean contrast-normalized 8x10 interiors for digits 0..9 and capital S.
        final float[][] glyph = new float[11][80];
        // 48 x 18 yellow-pixel masks for displayed times 0:00 through 1:40.
        final long[][] clock = new long[RunTelemetry.START_SECONDS + 1][14];
        final float[][] font = new float[11][];
        final int[] ink = new int[clock.length];

        Patterns(InputStream stream) throws IOException {
            try (BufferedReader in =
                    new BufferedReader(new InputStreamReader(stream, StandardCharsets.US_ASCII))) {
                for (float[] g : glyph) {
                    String row = read(in, 160);
                    double sum = 0;
                    for (int i = 0; i < 80; i++) {
                        g[i] = Integer.parseInt(row.substring(2 * i, 2 * i + 2), 16) - 128;
                        sum += g[i] * g[i];
                    }
                    if (sum == 0) throw new IOException("Empty glyph");
                    for (int i = 0; i < 80; i++) g[i] /= Math.sqrt(sum);
                }
                for (int s = 0; s < clock.length; s++) {
                    String row = read(in, 216);
                    for (int i = 0; i < 864; i++) {
                        int bit = (Character.digit(row.charAt(i / 4), 16) >> (3 - i % 4)) & 1;
                        clock[s][i / 64] |= (long) bit << (i % 64);
                        ink[s] += bit;
                    }
                }
                for (int d = 0; d < font.length; d++) {
                    float[] cell = font[d] = new float[(d == 10 ? 36 : 10) * 12];
                    String row = read(in, cell.length * 2);
                    double sum = 0;
                    for (int i = 0; i < cell.length; i++) {
                        cell[i] = Integer.parseInt(row.substring(2 * i, 2 * i + 2), 16) - 128;
                        sum += cell[i] * cell[i];
                    }
                    if (sum == 0) throw new IOException("Empty score template");
                    for (int i = 0; i < cell.length; i++) cell[i] /= Math.sqrt(sum);
                }
            }
        }

        private String read(BufferedReader in, int length) throws IOException {
            String row = in.readLine();
            if (row == null || row.length() != length) throw new IOException("Bad HUD patterns");
            return row;
        }
    }

    private final Patterns patterns;
    private final ColorScore color = new ColorScore();
    private final long[] bits = new long[14];
    private final int[] gray = new int[SW * SH], queue = new int[SW * SH];
    private final boolean[] mask = new boolean[SW * SH];
    private final float[] sample = new float[80];
    private final int[] left = new int[64],
            top = new int[64],
            width = new int[64],
            height = new int[64];
    private int count;

    GameHud(Patterns patterns) {
        this.patterns = patterns;
    }

    int seconds(int[] p) {
        if (p.length != W * H) return -1;
        int time = secondsAt(p, 14);
        if (time >= 0) return time;
        // The entire display rises as it leaves the arena. Only use this
        // alternate alignment to confirm zero, never to award bonus time.
        for (int dy = 1; dy <= 12; dy++) if (secondsAt(p, 14 - dy) == 0) return 0;
        return -1;
    }

    private int secondsAt(int[] p, int row) {
        Arrays.fill(bits, 0);
        int n = 0;
        for (int i = 0; i < 864; i++) {
            int c = p[(row + i / 48) * W + 206 + i % 48],
                    r = (c >> 16) & 255,
                    g = (c >> 8) & 255,
                    b = c & 255;
            if (r > 178 && g > 125 && r - b > 93 && g - b > 52) {
                bits[i / 64] |= 1L << (i % 64);
                n++;
            }
        }
        if (n < 100 || n > 600) return -1;
        int best = -1;
        double high = 0, next = 0;
        for (int s = 0; s < patterns.clock.length; s++) {
            int shared = 0;
            for (int j = 0; j < bits.length; j++)
                shared += Long.bitCount(bits[j] & patterns.clock[s][j]);
            double fit = 2.0 * shared / (n + patterns.ink[s]);
            if (fit > high) {
                next = high;
                high = fit;
                best = s;
            } else if (fit > next) next = fit;
        }
        return high > .79 && high - next > .009 ? best : -1;
    }

    // Outline contrast varies by score color. Work from connected light interiors
    // instead of splitting at blank columns, which vanish on light snow.
    long score(int[] pixels) {
        return score(pixels, false);
    }

    long score(int[] pixels, boolean atZero) {
        if (pixels.length != W * H) return -1;
        long value = scoreAt(pixels, 0);
        if (value >= 0) return value;
        // Blue gradients can merge with the outline in luminance. At the end
        // only, retry with blue-green contrast and require two agreeing parses.
        if (atZero) {
            value = scoreAt(pixels, 0, Contrast.BLUE_GREEN);
            if (value >= 0) return value;
        }
        // The last score can still be visible as the entire HUD slides up.
        // Shift the crop only if the corresponding clock also reads 0:00.
        for (int rise = 4; rise <= 12; rise++)
            if (secondsAt(pixels, 14 - rise) == 0) return scoreAt(pixels, rise);
        return -1;
    }

    // A rainbow gradient can be too dark in luminance even while one
    // channel is bright. Only retry missing reads. Keep prefix, spacing,
    // full digit confidence and two matching thresholds mandatory.
    long hybridScore(int[] pixels, int seconds) {
        long value = score(pixels, seconds == 0);
        if (value >= 0 || pixels.length != W * H) return value;
        return scoreAt(pixels, 0, Contrast.BRIGHTEST);
    }

    private enum Contrast {
        LUMA,
        BLUE_GREEN,
        BRIGHTEST
    }

    private long scoreAt(int[] pixels, int rise) {
        return scoreAt(pixels, rise, Contrast.LUMA);
    }

    private long scoreAt(int[] pixels, int rise, Contrast contrast) {
        for (int y = 0; y < SH; y++)
            for (int x = 0; x < SW; x++) {
                int c = pixels[Math.max(0, y + 6 - rise) * W + x];
                int red = (c >> 16) & 255, green = (c >> 8) & 255, blue = c & 255;
                gray[y * SW + x] =
                        switch (contrast) {
                            case BLUE_GREEN -> (green + blue) >> 1;
                            case BRIGHTEST -> Math.max(red, Math.max(green, blue));
                            case LUMA -> (red + 2 * green + blue) >> 2;
                        };
            }
        long found = -1;
        int votes = 0;
        for (int threshold : contrast == Contrast.BRIGHTEST ? BRIGHT_LEVELS : LEVELS) {
            components(threshold);
            long value = parse(contrast == Contrast.BRIGHTEST);
            if (value < 0) continue;
            if (found >= 0 && found != value) return -1;
            found = value;
            if (++votes == 2) return value;
        }
        if (contrast != Contrast.LUMA) return -1;
        return found >= 0 ? found : color.read(pixels, rise, patterns.font);
    }

    private void components(int threshold) {
        count = 0;
        // A permanent one-pixel clear border keeps flood fill inside this crop.
        for (int y = 1; y < SH - 1; y++)
            for (int j = y * SW + 1; j < (y + 1) * SW - 1; j++) mask[j] = gray[j] > threshold;
        for (int i = SW; i < mask.length - SW; i++) {
            if (!mask[i]) continue;
            int lo = SW, hi = 0, t = i / SW, b = t, k = 1;
            queue[0] = i;
            mask[i] = false;
            for (int j = 0; j < k; j++) {
                int q = queue[j], x = q % SW;
                lo = Math.min(lo, x);
                hi = Math.max(hi, x);
                b = Math.max(b, q / SW);
                for (int off : NEIGHBORS) {
                    int f = q + off;
                    if (mask[f]) {
                        queue[k++] = f;
                        mask[f] = false;
                    }
                }
            }
            int w = hi - lo + 1, h = b - t + 1;
            if (w < 3
                    || w > 14
                    || h < 7
                    || h > 16
                    || t < 5
                    || t > 16
                    || b < 17
                    || b > 25
                    || hi > 163
                    || k < 19
                    || count >= left.length) continue;
            int j = count++;
            while (j > 0 && left[j - 1] > lo) {
                left[j] = left[j - 1];
                top[j] = top[j - 1];
                width[j] = width[j - 1];
                height[j] = height[j - 1];
                j--;
            }
            left[j] = lo;
            top[j] = t;
            width[j] = w;
            height[j] = h;
        }
    }

    private long parse(boolean checkPrefix) {
        // Anchor both ends. The prefix scales with the font. A star splitting
        // a number must not turn its suffix into a new score.
        for (int i = 0; i < count; i++) {
            int h = height[i];
            if (h < 9
                    || left[i] > 122
                    || width[i] < 6
                    || width[i] > 11
                    || !normalize(i)
                    || similarity(10) < .59f) continue;
            for (int j = i + 1; j < count; j++) {
                int span = left[j] - left[i];
                if (span > 5.45 * h) break;
                if (span < 3.96 * h || Math.abs(height[j] - h) > 2 || Math.abs(top[j] - top[i]) > 1)
                    continue;
                int prefix = 0;
                for (int k = i + 1; k < j; k++)
                    if (Math.abs(top[k] + height[k] - top[i] - h) <= 2 && width[k] >= 4) prefix++;
                if (prefix < 3 || prefix > 4) continue;
                // With a bright gradient, two prefix letters can disappear.
                // A leading digit can then masquerade as the last letter. A
                // full-height glyph already in the number area is ambiguous.
                if (checkPrefix && left[j - 1] - left[i] >= 3.96 * h && height[j - 1] >= h - 1)
                    continue;
                // Validate the gap from the e to the first number.
                int gap = left[j] - left[j - 1] - width[j - 1];
                if (gap < 5 || gap > 10) continue;
                long value = number(j, h, top[i]);
                if (value >= 0) return value;
            }
        }
        return -1;
    }

    private long number(int start, int h, int y) {
        long value = 0;
        for (int i = start; i < count; i++) {
            if (Math.abs(top[i] - y) > 2 || height[i] < 8 || Math.abs(height[i] - h) > 2) return -1;
            if (i > start) {
                int gap = left[i] - left[i - 1] - width[i - 1];
                if (gap < 0 || gap > 7) return -1;
            }
            if (!normalize(i)) return -1;
            float best = -1, second = -1;
            int digit = -1;
            for (int d = 0; d < 10; d++) {
                float fit = similarity(d);
                if (d == 1 && width[i] > .64 * height[i]) fit -= .22f;
                if (d != 1 && width[i] < .56 * height[i]) fit -= .18f;
                if (fit > best) {
                    second = best;
                    best = fit;
                    digit = d;
                } else if (fit > second) second = fit;
            }
            if (best < .52f || best - second < .105f || value > (Long.MAX_VALUE - digit) / 10)
                return -1;
            value = value * 10 + digit;
            if (Math.abs(left[i] + width[i] - 161) <= 2) {
                for (int k = i; k > start; k--) {
                    int gap = left[k] - left[k - 1] - width[k - 1];
                    boolean comma = (i - k + 1) % 3 == 0;
                    if (comma ? gap < 3 : gap > 3) return -1;
                }
                return value;
            }
            if (value == 0) return -1;
        }
        return -1;
    }

    private boolean normalize(int i) {
        float mean = 0, energy = 0;
        for (int k = 0; k < 80; k++) {
            float x = Math.max(0, Math.min(width[i] - 1, (k % 8 + .5f) * width[i] / 8 - .5f));
            float y = Math.max(0, Math.min(height[i] - 1, (k / 8 + .5f) * height[i] / 10 - .5f));
            int at = (top[i] + (int) y) * SW + left[i] + (int) x;
            float dx = x - (int) x, dy = y - (int) y;
            float v =
                    (1 - dy) * ((1 - dx) * gray[at] + dx * gray[at + 1])
                            + dy * ((1 - dx) * gray[at + SW] + dx * gray[at + SW + 1]);
            sample[k] = v;
            mean += v;
            energy += v * v;
        }
        mean /= 80;
        energy -= 80 * mean * mean;
        if (energy < 80 * 12 * 12) return false;
        float scale = (float) (1 / Math.sqrt(energy));
        for (int k = 0; k < 80; k++) sample[k] = (sample[k] - mean) * scale;
        return true;
    }

    private float similarity(int d) {
        float sum = 0;
        float[] p = patterns.glyph[d];
        for (int k = 0; k < 80; k++) sum += sample[k] * p[k];
        return sum;
    }
}
