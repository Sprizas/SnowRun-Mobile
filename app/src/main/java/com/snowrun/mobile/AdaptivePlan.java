package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;

import java.util.Arrays;

/** Short-horizon controller in screen space. Scratch storage is bounded by the scene capacity. */
final class AdaptivePlan {
    static final int PLAIN = 0, GIFT = 1, ICE = 2, GOLD = 3;
    private static final int CAPACITY = LANES * PER_LANE;
    private final double[] reward = new double[CAPACITY], penalties = new double[LANES];
    private final double[][] future = new double[5][CAPACITY];
    private final long[][] cells = new long[5][CAPACITY];
    private final int[][] views = new int[5][48];
    private final int[] lanes = new int[5], priorView = new int[48];
    private final long[] until = new long[5];
    private final long[] favoredUntil = new long[4];
    private int index, pendingType, previousLane;
    private long seenAt, lastBanner, comboUntil, poorSince, redirectUntil, lastRedirect;
    private double previousLoot;
    private float redirect;
    boolean chain, poor;
    private double motionScale;
    private long walked;
    private int wallSide, wallFrames;
    private final RewardCues cues = new RewardCues();

    private final HybridProgress progress;
    private long protectedUntil;
    private boolean protect;
    private final double[] preference = new double[4];
    private final long[] learnedAt = new long[4];

    AdaptivePlan(HybridProgress progress) {
        this.progress = progress;
    }

    void reset() {
        Arrays.fill(until, 0);
        Arrays.fill(favoredUntil, 0);
        Arrays.fill(preference, 0);
        Arrays.fill(penalties, 1);
        index = 0;
        comboUntil = redirectUntil = 0;
        lastBanner = lastRedirect = -5000;
        motionScale = 1;
        walked = 0;
        forgetMotion();
    }

    void forgetMotion() {
        progress.reset();
        wallSide = wallFrames = 0;
        protect = false;
        protectedUntil = 0;
        pendingType = PLAIN;
        comboUntil = 0;
        previousLane = -1;
        poorSince = -1;
        chain = poor = false;
        redirectUntil = 0;
    }

    // One score window may be noisy. Keep a little hysteresis before abandoning a chain.
    void observe(
            int[] pixels,
            RunTelemetry telemetry,
            long now,
            boolean growing,
            boolean sparse,
            double motion,
            boolean cameraMoved,
            int snowman) {
        int cue = cues.read(pixels);
        if ((cue & RewardCues.COMBO) != 0 || telemetry.chain(now)) comboUntil = now + 1450;
        boolean bonus = telemetry.bonus(now);
        if (bonus || (cue & (RewardCues.TIME | RewardCues.MULTIPLIER)) != 0) {
            // A nearby pickup followed by an award is weak evidence only. Keep the
            // preference local to this run and never assign a screen banner a target.
            if (now - lastBanner > 2200 && pendingType != PLAIN && now - seenAt <= 1550)
                favoredUntil[pendingType] = now + 16000;
            lastBanner = now;
        }
        if (bonus) {
            redirectUntil = 0;
            poorSince = -1;
        }
        boolean lag = telemetry.weakPace(now);
        boolean earning = telemetry.earning(now) && !lag;
        chain = !lag && (earning || growing || now < comboUntil);
        boolean weak = progress.weak(now);

        // Animated awards can obscure both readouts for several frames.
        // Hold the heading briefly only with independent progress evidence.
        boolean award = snowman != 0 || (cue & RewardCues.MULTIPLIER) != 0;
        boolean scoring = progress.earning(now);
        if (scoring && progress.feedback > 0
                || award && (scoring || telemetry.chain(now))
                || progress.burst(now) && !lag && !weak) protectedUntil = now + 1150;
        if (weak || lag && !scoring) protectedUntil = 0;
        protect = now < protectedUntil;
        if (scoring || protect || bonus) chain = true;
        else if (weak) chain = false;

        // Credit a nearby visual class only weakly. Ignore award windows
        // where the increase may come from a multiplier or time bonus.
        if (progress.feedback != 0
                && pendingType != PLAIN
                && now - seenAt <= 1400
                && !award
                && !bonus
                && now - lastBanner > 2500) {
            double old = preference(pendingType, now);
            preference[pendingType] = Math.max(-.24, Math.min(.24, old + .12 * progress.feedback));
            learnedAt[pendingType] = now;
        }

        if ((lag || sparse || weak) && !chain && !bonus) {
            if (poorSince < 0) poorSince = now;
        } else poorSince = -1;
        poor = poorSince >= 0 && (weak || now - poorSince >= 650 || telemetry.slow(now));
        if (chain) redirectUntil = 0;
        // Don't confuse a fast camera drag with forward progress.
        if (motion >= 0 && !cameraMoved)
            motionScale = .68 * motionScale + .32 * Math.min(1.2, Math.max(.78, motion / 23));
    }

    private double preference(int type, long now) {
        return preference[type] * Math.max(0, 1 - (now - learnedAt[type]) / 14000.0);
    }

    private static boolean similar(int[] a, int[] b) {
        int diff = 0, features = 0;
        for (int i = 0; i < a.length; i++) {
            int u = a[i], v = b[i];
            if (Math.min(r(v), Math.min(g(v), b(v))) < 195) features++;
            diff += Math.abs(r(u) - r(v)) + Math.abs(g(u) - g(v)) + Math.abs(b(u) - b(v));
        }
        return features >= 5 && diff < 3 * a.length * 15;
    }

    // A view is depleted only if a productive pass lost loot. New spawns cancel the discount.
    void recall(Scene s, int[] view, long now, boolean gained) {
        Arrays.fill(penalties, 1);
        if (gained
                && previousLane >= 0
                && now - seenAt < 1750
                && previousLoot >= 4
                && s.loot[previousLane] < previousLoot * .45) {
            int k = index++ % until.length;
            lanes[k] = previousLane;
            until[k] = now + 4800;
            System.arraycopy(priorView, 0, views[k], 0, view.length);
        }
        System.arraycopy(view, 0, priorView, 0, view.length);
        for (int i = 0; i < until.length; i++) {
            int l = lanes[i];
            if (until[i] <= now || !similar(view, views[i])) continue;
            if (s.loot[l] >= 9) until[i] = 0;
            else penalties[l] = .48;
        }
    }

    void dispatched(Scene s, float steer, long now) {
        previousLane = laneFor(steer);
        previousLoot = s.loot[previousLane];
        seenAt = now;
        pendingType = PLAIN;
        double best = 0;
        for (int i = 0; i < s.n; i++) {
            Candidate c = s.items[i];
            if (c.type == PLAIN || c.base < 113 || Math.abs(c.direction - steer) > .22) continue;
            double near = c.base - 100 * Math.abs(c.direction - steer);
            if (near > best) {
                best = near;
                pendingType = c.type;
            }
        }
    }

    static int horizon(long elapsed) {
        return elapsed >= 87800
                ? 1
                : elapsed >= 85400 ? 2 : elapsed >= 81800 ? 3 : elapsed >= 77000 ? 4 : 5;
    }

    // Work from far to near in successive depth layers. A route must advance
    // in perspective and cannot earn credit twice for a fragmented pickup.
    Target choose(Scene s, long[] blocked, long now, long elapsed, float heading) {
        int steps = horizon(elapsed);
        // Walking time never rewinds on a bonus. A hidden label alone cannot
        // prolong the launch policy indefinitely.
        boolean launching = walked < 2600 && s.growth < .24 && steps >= 4;
        double areaWeight = steps < 4 ? 0 : Math.min(1, Math.max(0, (.58 - s.growth) / .32));
        for (int i = 0; i < s.n; i++) {
            Candidate a = s.items[i];
            int l = a.lane;
            double gain = a.value * (1 - .82 * s.risk[l]) * penalties[l];
            if (blocked[l] > now || s.risk[l] >= MAX_LANE_RISK) gain = 0;
            if (a.type != PLAIN)
                gain *= now < favoredUntil[a.type] ? 1.45 : a.type == GIFT ? 1.13 : 1.04;
            if (a.type != PLAIN) gain *= 1 + preference(a.type, now);
            if (a.relativeSize > .92) gain *= .72;
            else if (a.relativeSize > .27 && s.growth > .62)
                gain *= 1 + Math.min(.52, (s.growth - .62) * 1.25) * a.relativeSize;
            if (s.growth < .50) {
                // Bias a small ball toward objects with clearance. Large objects stay passable.
                double fit = Math.min(1, (.50 - s.growth) * 3);
                if (a.relativeSize > .78) gain *= 1 - .48 * fit;
                else if (a.base >= 110 && a.relativeSize < .56) gain *= 1 + .26 * fit;
            }
            if (chain && a.base >= 123) gain *= 1.24;
            // "GO!" and the pets message sit in front of the player at spawn.
            if (launching && Math.abs(a.x - WIDTH / 2) < 110 && a.base <= 134) gain *= .38;
            reward[i] = future[0][i] = gain;
            cells[0][i] = a.cell;
        }
        for (int d = 1; d < steps; d++)
            for (int i = 0; i < s.n; i++) {
                Candidate a = s.items[i];
                double best = 0;
                long path = 0;
                if (reward[i] > 0)
                    for (int j = 0; j < s.n; j++) {
                        Candidate b = s.items[j];
                        int dy = a.base - b.base, dx = Math.abs(a.x - b.x);
                        if (dy < 11
                                || dy > 63
                                || dx > 25 + dy * 1.6 + 25 * s.growth
                                || (a.cell & cells[d - 1][j]) != 0
                                || reward[j] == 0) continue;
                        if (Math.abs(a.lane - b.lane) > 1) {
                            int cross = (a.lane + b.lane) / 2;
                            if (s.risk[cross] >= MAX_LANE_RISK || blocked[cross] > now) continue;
                        }
                        double distance = dx * .006 + Math.max(0, dy - 24) * (chain ? .017 : .011);
                        double next = future[d - 1][j] * .82 / (1 + distance);
                        if (next > best) {
                            best = next;
                            path = cells[d - 1][j];
                        }
                    }
                future[d][i] = reward[i] + best;
                cells[d][i] = a.cell | path;
            }
        Target t = s.best;
        t.score = 0;
        for (int i = 0; i < s.n; i++) {
            Candidate a = s.items[i];
            if (reward[i] <= 0) continue;
            float steer = a.direction;
            double near = Math.max(.12, Math.min(1, (a.base - 65) / 85.0));
            double cost = Math.abs(steer) * .34 + Math.abs(steer - heading) * (chain ? .85 : .30);
            if (steer * heading < -.09) cost += chain ? 1.15 : .24;
            for (int l = Math.min(a.lane, LANES / 2) + 1; l < Math.max(a.lane, LANES / 2); l++)
                cost += s.risk[l];
            double value = future[steps - 1][i] * (.54 + .46 * near) / (1 + cost);
            if (steps <= 2) value *= near / (1 + .85 * Math.abs(steer));
            if (areaWeight > 0) {
                double area = corridor(s, a);
                // One bright, close pickup should not outweigh the entire
                // opening. Keep the winning bearing on a real pickup.
                value =
                        value * (1 - .52 * areaWeight)
                                + areaWeight * area * (launching ? 3.2 : 1.9) / (1 + cost * .65);
            }

            if (steps > 1 && !launching && (poor || s.growth < .55 || !chain))
                value *= cluster(s, a, cells[steps - 1][i]);
            if (protect && Math.abs(steer - heading) > .52) value *= .55;
            if (poor && a.base >= 125) value *= 1.28;

            if (poor && a.lane == previousLane) value *= .53;
            if (value > t.score) {
                t.direction = steer;
                t.lane = a.lane;
                t.base = a.base;
                t.score = value;
            }
        }
        return t.score > 0 ? t : null;
    }

    // Look past the first short chain to a corridor of separate small
    // pickups. Count a grid cell once, even when a ribbon splits into many
    // color components. Do not count a cluster across a closed lane.
    private double corridor(Scene s, Candidate first) {
        long seen = 0;
        double area = 0;
        for (int j = 0; j < s.n; j++) {
            Candidate c = s.items[j];
            if (reward[j] < 1
                    || c.relativeSize > .85
                    || (seen & c.cell) != 0
                    || Math.abs(c.lane - first.lane) > 1) continue;
            int dx = Math.abs(c.x - first.x);
            if (dx > 92) continue;
            seen |= c.cell;
            double near = Math.max(.45, Math.min(1, (c.base - 47) / 85.0));
            area += near * (1 - dx / 172.0) * Math.min(1, reward[j] / 3.0);
        }
        return area;
    }

    // The depth search skips side-by-side pickups. Reward up to three
    // distinct, reachable neighbors that fit in the same forward sweep.
    private double cluster(Scene s, Candidate first, long used) {
        int count = 0;
        for (int j = 0; j < s.n && count < 3; j++) {
            Candidate b = s.items[j];
            if (reward[j] < 1
                    || (used & b.cell) != 0
                    || b.relativeSize > .80
                    || Math.abs(b.base - first.base) > 16
                    || Math.abs(b.x - first.x) > 42 + 32 * s.growth) continue;
            used |= b.cell;
            count++;
        }
        return 1 + .29 * count;
    }

    CirclePlan.Leg next(
            CirclePlan circle,
            Scene s,
            Target t,
            int openSide,
            long now,
            long elapsed,
            long limit) {
        // A flank full of pale ice is useful for orientation. Only steer
        // away aggressively after repeated evidence and a weak scoring window.
        if (s.guide.edge == 0 || s.guide.edge != wallSide) wallFrames = 0;
        wallSide = s.guide.edge;
        if (wallSide != 0) wallFrames++;
        boolean boundary = wallFrames >= 2 && s.guide.nearWall >= .60 && poor;
        if (elapsed >= 85400 || boundary) redirectUntil = 0;
        if (poor && !boundary && elapsed < 85400 && now - lastRedirect >= 2650) {
            lastRedirect = now;
            redirectUntil = now + 1150;
            redirect = t != null && Math.abs(t.direction) > .21 ? t.direction : .59f * openSide;

            // Keep moving toward a real nearby alternative, including a central one.
            if (t != null && t.lane != previousLane) redirect = t.direction;
            redirect = Math.max(-.62f, Math.min(.62f, redirect));
        }
        boolean change = now < redirectUntil;
        float aim = change ? redirect : t == null ? 0 : t.direction;
        double confidence = change ? 1 : t == null ? 0 : Math.min(1, t.score / (chain ? 8.2 : 5.7));
        long distinct = 0;
        for (int i = 0; i < s.n; i++) distinct |= s.items[i].cell;
        double density = Math.min(1, Long.bitCount(distinct) / 12.0);
        CirclePlan.Leg leg =
                circle.adaptive(
                        s,
                        walked,
                        openSide,
                        boundary,
                        aim,
                        confidence,
                        chain,
                        change,
                        elapsed >= 85400,
                        limit,
                        density,
                        motionScale,
                        protect);
        walked += leg.ms;
        return leg;
    }
}
