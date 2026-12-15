package com.snowrun.mobile;

/**
 * Express the AHK route in commanded walking time. Do not spend the entry or turn budget while a
 * menu hides the arena or the player is backing up. Positive yaw turns the view right. Camera drag
 * direction is set at dispatch.
 */
final class CirclePlan {
    static final int DEFAULT_RADIUS = 70, DEFAULT_GAIN = 100;
    private final double radius;
    private final float gain;
    private long inward, entry, untilNudge;
    private int side;
    private float steer;

    CirclePlan(int radiusPercent, int gainPercent) {
        radius = Math.max(50, Math.min(85, radiusPercent)) * .01;
        gain = Math.max(60, Math.min(160, gainPercent)) * .01f;
    }

    void reset() {
        inward = Math.round((1 - radius) * 4500) + 500;
        entry = 1350; // 5 x 150 ms right pulses with four 150 ms gaps
        untilNudge = 0;
        side = -1;
        steer = 0;
    }

    static final class Leg {
        final float steer, yaw;
        final long ms;

        Leg(float steer, float yaw, long ms) {
            this.steer = steer;
            this.yaw = yaw;
            this.ms = ms;
        }
    }

    private float drag(double degrees) {
        // Device sensitivity varies. The initial hypothesis is a 30%-width
        // drag for a quarter turn, split into two overlapping walking strokes.
        return (float) Math.max(-.25, Math.min(.25, gain * degrees / 300));
    }

    Leg avoid(int direction, float lane, boolean reverse, long limit) {
        // A deflection invalidates the original spawn-relative approach.
        inward = entry = 0;
        side = direction;
        untilNudge = 850;
        steer = lane;
        return new Leg(
                lane, drag(direction * (reverse ? 46 : 32)), Math.min(limit, reverse ? 420 : 520));
    }

    Leg next(
            double growth,
            boolean hybrid,
            float target,
            double confidence,
            boolean earning,
            boolean nearEnd,
            long limit) {
        // During the entry, let Hybrid make a small joystick correction but
        // preserve the tangent. Neither mode stops walking for the turn.
        float aim = hybrid ? target * (float) confidence : 0;
        if (inward > 0) {
            long parts = (inward + 999) / 1000;
            long ms = Math.min(limit, (inward + parts - 1) / parts);
            inward -= ms;
            return new Leg(aim * .32f, 0, ms);
        }
        if (entry > 0) {
            long ms = Math.min(limit, Math.min(675, entry));
            entry -= ms;
            return new Leg(aim * .28f, drag(90.0 * ms / 1350), ms);
        }
        // A wider late arc gives a larger ball clearance around the fountain.
        double lap = 2 * Math.PI * 4500 * radius * (1 + .115 * growth);
        long period = Math.round(lap / 12);
        // Follow a dense chain instead of accumulating missed turns that
        // would snap the camera back when the detour ends.
        boolean detour = hybrid && confidence >= .63;
        float desired = aim * (nearEnd ? .98f : .84f);
        float blend = earning ? .52f : .28f;
        steer = detour ? steer * blend + desired * (1 - blend) : desired * .45f;
        long ms =
                Math.min(
                        limit,
                        detour ? Math.abs(steer) > .48 ? 580 : 870 : Math.round(period / 2.0));
        float yaw = 0;
        if (detour) {
            untilNudge = Math.max(0, untilNudge - ms);
            if (!nearEnd && Math.abs(steer) > .37 && Math.abs(target) > .55)
                yaw = drag(steer * (earning ? 12 : 22));
        } else {
            if (untilNudge <= 0) {
                yaw = drag(side * (nearEnd ? 12 : 30));
                untilNudge += period;
            }
            untilNudge -= ms;
        }
        return new Leg(steer, yaw, ms);
    }
}
