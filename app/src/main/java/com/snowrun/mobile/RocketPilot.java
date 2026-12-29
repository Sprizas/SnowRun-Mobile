package com.snowrun.mobile;

import static com.snowrun.mobile.RocketVision.*;
import static com.snowrun.mobile.RunEngine.*;

import java.util.Collections;
import java.util.List;

/** Screen-space controller. Time deltas are measured, never inferred from an assumed FPS. */
final class RocketPilot {
    private final float gain;
    private float response = 46, x = 339, y = 184, vx, vy, ringVX, ringVY;
    float originX = .203f, originY = .742f, scale = 1;
    private long last = -1, seenPlayer = -1, seenRing = -1;
    private List<Mark> oldDangers = Collections.emptyList();
    Mark target;
    float dx, dy;

    RocketPilot(int sensitivity) {
        gain = sensitivity / 100f;
    }

    void calibrate(View f) {
        if (f.joyX >= .13 && f.joyX <= .28 && f.joyY > .63 && f.joyY < .84) {
            originX = f.joyX;
            originY = f.joyY;
            scale = f.joyScale;
        }
    }

    private static float clamp(float a, float limit) {
        return Math.max(-limit, Math.min(limit, a));
    }

    private static float length(float x, float y) {
        return (float) Math.hypot(x, y);
    }

    private void updatePlayer(View f, long now, float dt) {
        if (f.player != null) {
            float ux = (f.player.x - x) * f.aspect, uy = f.player.y - y;
            if (seenPlayer >= 0 && now - seenPlayer < 750 && length(ux, uy) < 78) {
                vx = .42f * vx + .58f * ux / dt;
                vy = .42f * vy + .58f * uy / dt;
                // Adapt the effective full pull to observed movement along our last input.
                float power = dx * dx + dy * dy;
                float pixels = (ux * dx + uy * dy) / Math.max(.01f, power);
                if (power > .20f && pixels > 6 && pixels < 88 && f.player.quality > .55)
                    response = .85f * response + .15f * Math.max(25, Math.min(70, pixels));
            } else vx = vy = 0;
            seenPlayer = now;
            x = f.player.x;
            y = f.player.y;
        } else if (now - seenPlayer < 550 && seenPlayer >= 0) {
            x += clamp(vx * dt, 12) / f.aspect;
            y += clamp(vy * dt, 12);
        } else {
            x = 339;
            y = 184;
            vx = vy = 0;
        }
    }

    private void select(View f, long now, float dt, boolean protect) {
        Mark next = null;
        float best = 0;
        boolean matched = false;
        for (Mark ring : f.rings) {
            if (ring.r > 53 || ring.r < 4.5f || ring.y < 82) continue;
            float d = length((ring.x - x) * f.aspect, ring.y - y);
            if (d > 136 || (d < 14 && ring.r < 9) || (ring.r > 32 && d > ring.r + 48)) continue;
            boolean same =
                    target != null
                            && now - seenRing <= 720
                            && ring.r > target.r * .70
                            && length(
                                            (ring.x - target.x - ringVX * dt) * f.aspect,
                                            ring.y - target.y - ringVY * dt)
                                    < 18 + target.r;
            float score =
                    ring.quality * 35 + Math.min(28, ring.r) * 1.7f - .35f * d + (same ? 26 : 0);
            for (Mark o : f.dangers) {
                if (length((o.x - ring.x) * f.aspect, o.y - ring.y) < o.r + 19)
                    score -= f.health == 1 ? 98 : 57;
            }
            if (score > best) {
                best = score;
                next = ring;
                matched = same;
            }
        }
        if (protect
                || (next == null && (target == null || now - seenRing > 425 || target.r > 22))) {
            target = null;
            ringVX = ringVY = 0;
            return;
        }
        if (next == null) return;
        if (matched) {
            ringVX = clamp(.3f * ringVX + .7f * (next.x - target.x) / dt, 85);
            ringVY = clamp(.3f * ringVY + .7f * (next.y - target.y) / dt, 85);
        } else ringVX = ringVY = 0;
        target = next;
        seenRing = now;
    }

    Action steer(View f, long now, long latency, boolean protect, long budget) {
        float dt = last < 0 ? .36f : Math.max(.12f, (now - last) / 1000f);
        if (dt > .90) {
            oldDangers = Collections.emptyList();
            target = null;
            dx = dy = 0;
        }
        last = now;
        updatePlayer(f, now, dt);
        select(f, now, dt, protect);
        float lead = Math.min(.35f, .13f + Math.max(0, latency) * .001f);
        float desiredX = 0, desiredY = 0;
        if (target != null) {
            float near = Math.min(1, target.r / 29);
            float aimX = x * near + 339 * (1 - near), aimY = y * near + 153 * (1 - near);
            float ex = (target.x + ringVX * lead - aimX) * f.aspect - clamp(vx * lead, 13);
            float ey = target.y + ringVY * lead - aimY - clamp(vy * lead, 13);
            float allowance = Math.max(4, target.r * .45f);
            float speed = gain * (.72f + .47f * near) / response;
            if (length(ex, ey) > allowance) {
                desiredX = ex * speed;
                desiredY = ey * speed;
            }
        }
        // Predict incoming obstructions. Give a low-health player a wider corridor.
        float pressure = 0, avoidX = 0, avoidY = 0;
        for (Mark o : f.dangers) {
            float nearest = 35, ox = o.x, oy = o.y;
            for (Mark prior : oldDangers) {
                float gap =
                        length((o.x - prior.x) * f.aspect, o.y - prior.y) + Math.abs(o.r - prior.r);
                if (gap < nearest) {
                    nearest = gap;
                    ox = o.x + (o.x - prior.x) * lead / dt;
                    oy = o.y + (o.y - prior.y) * lead / dt;
                }
            }
            float ux = (x - ox) * f.aspect, uy = y - oy;
            float distance = length(ux, uy);
            float projected = length(ux + clamp(desiredX, 1) * 18, uy + clamp(desiredY, 1) * 18);
            float clearance = o.r + (protect || f.health <= 1 ? 44 : 31);
            float risk = 1 - Math.min(distance, projected) / clearance;
            if (risk <= 0) continue;
            if (distance < 5) {
                ux = x < 339 ? 1 : -1;
                uy = 0;
                distance = 1;
            }
            pressure = Math.max(pressure, risk);
            avoidX += ux * risk / distance;
            avoidY += uy * risk / distance;
        }
        oldDangers = f.dangers;
        if (pressure > 0) {
            float keep = Math.max(0, 1 - 2.6f * pressure);
            desiredX = desiredX * keep + 2.7f * avoidX;
            desiredY = desiredY * keep + 2.7f * avoidY;
        }
        float blend = pressure > .22f ? 1 : target == null ? .88f : .76f;
        dx = blend * desiredX + (1 - blend) * dx;
        dy = blend * desiredY + (1 - blend) * dy;
        float power = length(dx, dy);
        if (power < .135f || budget < 90 || f.health == 0) {
            dx = dy = 0;
            return new Action(Kind.WAIT, 0, 0, 15, null);
        }
        dx /= Math.max(1, power);
        dy /= Math.max(1, power);
        return new Action(
                Kind.MOVE,
                dx,
                dy,
                Math.min(budget, 145 + Math.round(Math.min(1, power) * 124)),
                null);
    }
}
