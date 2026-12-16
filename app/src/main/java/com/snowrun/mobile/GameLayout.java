package com.snowrun.mobile;

/**
 * Reference UI coordinates are fractions of a 1280 by 576 viewport. Touch coordinates are always in
 * physical display pixels. A centered HUD can extend beyond the screen.
 */
final class GameLayout {
    final float x, y, w, h;

    GameLayout(float x, float y, float w, float h) {
        this.x = x;
        this.y = y;
        this.w = w;
        this.h = h;
    }

    static boolean landscape(int width, int height) {
        return height > 0 && width > height && width <= 3L * height;
    }

    float px(float u) {
        return x + w * u;
    }

    float py(float v) {
        return y + h * v;
    }

    boolean contains(float a, float b) {
        return a >= x && b >= y && a < x + w && b < y + h;
    }

    // Probe black letterboxing on each side independently. Ignore sparse status icons.
    interface Sample {
        int color(int x, int y);
    }

    static GameLayout viewport(int w, int h, Sample sample) {
        int l = edge(w, h, false, false, sample), r = edge(w, h, false, true, sample);
        int t = edge(h, w, true, false, sample), b = edge(h, w, true, true, sample);
        if (!landscape(w - l - r, h - t - b)) return new GameLayout(0, 0, w, h);
        return new GameLayout(l, t, w - l - r, h - t - b);
    }

    private static int edge(int length, int other, boolean vertical, boolean end, Sample s) {
        int cap = length / 5;
        for (int i = 0; i < cap; i += 2) {
            int d = end ? length - 1 - i : i, light = 0;
            for (int j = 1; j <= 16; j++) {
                int k = other * j / 17;
                int c = vertical ? s.color(k, d) : s.color(d, k);
                if ((c & 0xf0f0f0) != 0 && ++light >= 3) return i < 4 ? 0 : i;
            }
        }
        // A dark loading screen isn't evidence of an inset.
        return 0;
    }

    interface Probe {
        double score(GameLayout candidate);
    }

    static GameLayout select(GameLayout[] variants, Probe probe) {
        double high = .70;
        GameLayout selected = null;
        for (GameLayout candidate : variants) {
            double confidence = probe.score(candidate);
            if (confidence > high) {
                selected = candidate;
                high = confidence;
            }
        }
        return selected;
    }

    GameLayout[] variants() {
        float byHeight = h * 1280 / 576, byWidth = w * 576 / 1280;
        if (Math.abs(byHeight - w) < .012f * w) return new GameLayout[] {this};
        return new GameLayout[] {
            this,
            new GameLayout(x + (w - byHeight) / 2, y, byHeight, h),
            new GameLayout(x, y + (h - byWidth) / 2, w, byWidth),
            new GameLayout(x, y, w, byWidth)
        };
    }
}
