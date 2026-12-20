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
        ring = radius;
        orbitSide = cueSide = cueFrames = 0;
        lastAim = 0;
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
        if (orbitSide != 0) orbitSide = direction;
        cueFrames = 0;
        lastAim = 0;
        untilNudge = 850;
        steer = lane;
        return new Leg(
                lane, drag(direction * (reverse ? 46 : 32)), Math.min(limit, reverse ? 420 : 520));
    }

    // Only Circle uses the timed inward walk and quarter turn.
    private Leg approach(long limit) {
        if (inward > 0) {
            long parts = (inward + 999) / 1000;
            long ms = Math.min(limit, (inward + parts - 1) / parts);
            inward -= ms;
            return new Leg(0, 0, ms);
        }
        long ms = Math.min(limit, Math.min(675, entry));
        entry -= ms;
        return new Leg(0, drag(90.0 * ms / 1350), ms);
    }

    Leg next(double growth, boolean nearEnd, long limit) {
        if (inward > 0 || entry > 0) return approach(limit);
        double lap = 2 * Math.PI * 4500 * radius * (1 + .115 * growth);
        long period = Math.round(lap / 12);
        long ms = Math.min(limit, Math.round(period / 2.0));
        float yaw = 0;
        if (untilNudge <= 0) {
            yaw = drag(side * (nearEnd ? 12 : 30));
            untilNudge += period;
        }
        untilNudge -= ms;
        return new Leg(0, yaw, ms);
    }

    private double ring;
    private float lastAim;
    private int orbitSide, cueSide, cueFrames;

    // A visible fountain belongs inside the arc and an ice face outside.
    // Keep a consistent direction through occlusion. Require more evidence
    // to reverse than to establish the first orbit.
    private void orient(ArenaGuide guide, int openSide, boolean protect) {
        int cue = guide.fountain != 0 ? guide.fountain : -guide.edge;
        if (cue != cueSide || cue == 0) cueFrames = 0;
        cueSide = cue;
        if (cue != 0) cueFrames++;
        if (orbitSide == 0) {
            orbitSide = cue != 0 ? cue : openSide;
        } else if (cueFrames >= (guide.fountain != 0 ? 2 : 3) && (!protect || cueFrames >= 4)) {
            orbitSide = cue;
        }
    }

    Leg adaptive(
            RunEngine.Scene s,
            long walked,
            int openSide,
            boolean boundary,
            float target,
            double confidence,
            boolean chain,
            boolean change,
            boolean finish,
            long limit,
            double density,
            double motionScale,
            boolean protect) {
        // Use the last confirmed label even when a banner, or MAX, hides it.
        // Never start circling merely because the clock has advanced.
        double sweep = Math.max(0, Math.min(1, (s.confirmedCm - 475) / 425.0));
        boolean launch = walked < 2600 && !finish && sweep == 0;
        if (boundary) {
            orbitSide = -s.guide.edge;
            cueFrames = 0;
            steer = .55f * orbitSide;
            lastAim = 0;
            long ms = Math.min(610, limit);
            return new Leg(steer, drag(orbitSide * 31 * ms / 610.0), ms);
        }

        // Follow a real pickup bearing from the first stroke. Let the stick
        // lead an isolated correction before rotating the view behind it.
        float aim = (float) (target * confidence);
        if (protect && confidence < .5) aim = .80f * steer;
        float inertia = walked == 0 ? 0 : change ? .14f : protect ? .68f : chain ? .49f : .26f;
        float intercept = steer * inertia + aim * (1 - inertia);
        if (launch && lastAim * aim < -.12 && !change) intercept = steer * .4f;

        // Once the ball covers a wide path, handle individual pickups with
        // small lateral offsets. Keep the camera turning even through a combo.
        double steerWeight = 1 - sweep * (change ? .59 : protect ? .92 : .80);
        steer = (float) (intercept * steerWeight);
        if (Math.abs(steer) < .055) steer = 0;
        long ms =
                Math.min(
                        limit,
                        finish
                                ? 480
                                : change
                                        ? 640
                                        : launch
                                                ? 680
                                                : Math.abs(steer) > .57
                                                        ? 690
                                                        : chain || sweep >= .75 ? 1000 : 870);
        double degrees = 0;
        untilNudge -= ms;
        if (!finish && sweep < .75 && untilNudge <= 0) {
            boolean persistent = confidence > .50 && aim * lastAim > .14 && Math.abs(steer) > .32;
            if (launch && !change && walked == 0 && Math.abs(aim) > .40) {
                degrees = aim * 28;
            } else if (persistent) {
                degrees = steer * (protect ? 15 : 26) * motionScale;
            } else if (!change && !chain && confidence < .30 && walked > 1400) {
                degrees = openSide * 20;
            }
            if (degrees != 0) untilNudge = 1250;
        }
        if (sweep > 0) {
            orient(s.guide, openSide, protect);
            // The ring slider is the baseline. Open the arc in sparse fields
            // and tighten it when a wall dominates the outside of the view.
            double desired = radius + .10 * sweep + .07 * (.5 - density);
            if (s.guide.edge == -orbitSide) desired -= .12 * s.guide.nearWall;
            if (change) desired += target * orbitSide > 0 ? -.10 : .10;
            ring += .38 * (Math.max(.43, Math.min(.94, desired)) - ring);
            double lap = 2 * Math.PI * 4500 * ring;
            // Command angular distance per walking millisecond. Shorter
            // observation strokes should not tighten the path.
            double arc = orbitSide * 360 * ms / lap;
            degrees = degrees * (1 - sweep) + arc * sweep;
        }
        lastAim = aim;
        return new Leg(steer, drag(degrees), ms);
    }
}
