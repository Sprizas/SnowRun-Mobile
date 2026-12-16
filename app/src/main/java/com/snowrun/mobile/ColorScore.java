package com.snowrun.mobile;

/**
 * Contrast-normalized font matching for dark score gradients where connected interiors merge.
 * Measure glyphs from the fixed right edge, including the space occupied by each comma. Verify the
 * full prefix before allowing a result.
 */
final class ColorScore {
    private static final float[] ADVANCE = {
        9.4f, 6.35f, 9.45f, 9.4f, 9.2f, 8.35f, 8.75f, 8.8f, 9.1f, 8.75f
    };
    private static final int W = 170;
    private final float[] gray = new float[W * 24];

    private double fit(float[] template, float start, float width, float scale) {
        int columns = template.length / 12;
        float sum = 0, squares = 0, dot = 0;
        for (int y = 0; y < 12; y++) {
            float v = 12.5f + (y - 5.5f) * scale;
            int k = (int) v * W;
            float dy = v - (int) v;
            for (int x = 0; x < columns; x++) {
                float u = start + (x + .5f) * width / columns - .5f;
                int j = k + (int) u;
                float dx = u - (int) u;
                float a = gray[j] + dx * (gray[j + 1] - gray[j]);
                float b = gray[j + W] + dx * (gray[j + W + 1] - gray[j + W]);
                float value = a + dy * (b - a);
                sum += value;
                squares += value * value;
                dot += value * template[y * columns + x];
            }
        }
        double energy = squares - sum * sum / template.length;
        return energy < template.length * 9 ? 0 : dot / Math.sqrt(energy);
    }

    long read(int[] pixels, int rise, float[][] font) {
        int red = 0;
        for (int y = 17; y <= 27; y++)
            for (int x = 105; x <= 160; x++) {
                int c = pixels[(y - rise) * GameHud.W + x],
                        r = (c >> 16) & 255,
                        g = (c >> 8) & 255,
                        b = c & 255;
                if (r > g + 55 && r > b + 35) red++;
            }
        if (red < 85) return -1;
        for (int y = 0; y < 24; y++)
            for (int x = 0; x < W; x++) {
                int c = pixels[Math.max(0, y + 10 - rise) * GameHud.W + x],
                        r = (c >> 16) & 255,
                        g = (c >> 8) & 255,
                        b = c & 255;
                // Snow shining through the counters of a digit must not wash out the outline.
                int v = (77 * r + 150 * g + 29 * b) >> 8;
                gray[y * W + x] = Math.min(60, v);
            }
        long answer = -1;
        double high = 0;
        boolean clear = false;
        for (int percent = 97; percent <= 112; percent++) {
            float scale = percent * .01f;
            float right = 161.61f;
            long value = 0, place = 1;
            double sum = 0, min = 1, margin = 1;
            for (int n = 1; n <= 12 && right >= 61 * scale; n++) {
                if (n > 1 && n % 3 == 1) right -= 3.9f * scale;
                double best = -1, next = -1;
                int digit = 0;
                for (int d = 0; d <= 9; d++) {
                    float w = ADVANCE[d] * scale;
                    double score = -1;
                    float shift = .8f;
                    for (int t = -1; t <= 1; t++) {
                        double f = fit(font[d], right - w + t * shift, w, scale);
                        score = Math.max(score, f - (t == 0 ? 0 : .025));
                    }
                    if (score > best) {
                        next = best;
                        best = score;
                        digit = d;
                    } else if (score > next) next = score;
                }
                if (best < .35) break;
                margin = Math.min(margin, best - next);
                sum += best;
                min = Math.min(min, best);
                right -= ADVANCE[digit] * scale;
                value += place * digit;
                place *= 10;
                if (digit == 0 || n < 3 || right < 51 * scale) continue;
                double prefix = 0;
                for (int offset = -1; offset <= 1; offset++)
                    prefix =
                            Math.max(
                                    prefix,
                                    fit(font[10], right - 50 * scale + offset, 45 * scale, scale));
                if (prefix < .60) continue;
                double fit = sum / n + .65 * prefix + .4 * min + .15 * margin;
                if (fit > high) {
                    high = fit;
                    answer = value;
                    clear = margin >= .05;
                }
            }
        }
        return clear && high >= 1.20 ? answer : -1;
    }
}
