package com.snowrun.mobile;

/** Landscape geometry and control policy, deliberately independent of the race engine. */
final class ControlState {
    static final String MODE = "rocket_controls",
            PANEL_X = "rocket_panel_x",
            PANEL_Y = "rocket_panel_y",
            BUBBLE_X = "rocket_bubble_x",
            BUBBLE_Y = "rocket_bubble_y";

    enum Mode {
        EXPANDED,
        MINIMIZED,
        HIDDEN;

        static Mode read(String stored, boolean canNotify) {
            if (MINIMIZED.name().equals(stored)) return MINIMIZED;
            return canNotify && HIDDEN.name().equals(stored) ? HIDDEN : EXPANDED;
        }
    }

    // Immutable notification intents explicitly set the desired state. Delivering
    // an old STOP or SHOW again must never toggle the macro back on or hide it.
    enum Command {
        START,
        STOP,
        SHOW,
        HIDE,
        DISMISS
    }

    interface Actions {
        void startFromNotice();

        void stopFromNotice();

        void visibility(Mode mode);
    }

    static void dispatch(Command command, boolean active, Mode current, Actions actions) {
        switch (command) {
            case STOP -> actions.stopFromNotice();
            case START -> {
                if (!active) actions.startFromNotice();
            }
            case HIDE -> actions.visibility(Mode.HIDDEN);
            case SHOW -> actions.visibility(Mode.EXPANDED);
            case DISMISS -> {
                if (current == Mode.HIDDEN) actions.visibility(Mode.EXPANDED);
            }
        }
    }

    static final class Position {
        final int x, y;

        Position(int x, int y) {
            this.x = x;
            this.y = y;
        }
    }

    // Fractions refer to the available travel of the top-left corner, excluding
    // system insets and the control's measured width and height.
    final int left, top, maxX, maxY, width, height;

    ControlState(int left, int top, int right, int bottom, int width, int height) {
        this.width = width;
        this.height = height;
        this.left = left;
        this.top = top;
        maxX = Math.max(left, right - width);
        maxY = Math.max(top, bottom - height);
    }

    Position restore(float fx, float fy, boolean bubble) {
        return place(
                left + Math.round((maxX - left) * fx), top + Math.round((maxY - top) * fy), bubble);
    }

    Position place(int x, int y, boolean snap) {
        x = Math.max(left, Math.min(maxX, x));
        y = Math.max(top, Math.min(maxY, y));
        if (snap) {
            int d = Math.min(Math.min(x - left, maxX - x), Math.min(y - top, maxY - y));
            if (x - left == d) x = left;
            else if (maxX - x == d) x = maxX;
            else if (y - top == d) y = top;
            else y = maxY;
        }
        return new Position(x, y);
    }

    float fractionX(int x) {
        return (x - left) / (float) Math.max(1, maxX - left);
    }

    float fractionY(int y) {
        return (y - top) / (float) Math.max(1, maxY - top);
    }

    static boolean needsRepair(Mode mode, boolean exists, boolean attached, long age) {
        // addView attaches asynchronously. An intentional Hide must never
        // trigger a rebuild, even if a stale window reference still exists.
        return mode != Mode.HIDDEN && exists && !attached && age > 1200;
    }

    static boolean dragged(float dx, float dy, int slop) {
        return dx * dx + dy * dy > (float) slop * slop;
    }

    // Window screenshots need no placement adjustments. A display screenshot
    // cannot reconstruct covered pixels. Prefer the closest clear corner and
    // leave the user's saved fractions alone when temporarily protecting the HUD.
    Position forCapture(Position wanted, int screenW, int screenH, boolean displayOnly) {
        if (!displayOnly || !coversHud(wanted.x, wanted.y, width, height, screenW, screenH))
            return wanted;
        Position best = new Position(left, top);
        long distance = Long.MAX_VALUE;
        for (int x : new int[] {left, wanted.x, maxX}) {
            for (int y : new int[] {top, wanted.y, maxY}) {
                if (coversHud(x, y, width, height, screenW, screenH)) continue;
                long dx = x - wanted.x, dy = y - wanted.y;
                if (dx * dx + dy * dy < distance) {
                    best = new Position(x, y);
                    distance = dx * dx + dy * dy;
                }
            }
        }
        return best;
    }

    // Full-display capture (Android 11–13 and window-capture fallback).
    // Only park during automation. Keep the saved location unchanged.
    static boolean coversHud(int x, int y, int w, int h, int screenW, int screenH) {
        float l = x / (float) screenW,
                t = y / (float) screenH,
                r = (x + w) / (float) screenW,
                b = (y + h) / (float) screenH;
        return (r > .79f && b > .26f) // reward bar and End Race
                || (l < .59f && r > .30f && t < .43f) // menu title, countdown and rewards
                || (l < .68f && r > .32f && b > .36f && t < .90f) // rocket, start and exit prompts
                || (l < .61f && r > .39f && b > .86f) // hearts and backpack
                || (l < .34f && r > .05f && b > .54f); // stick
    }
}
