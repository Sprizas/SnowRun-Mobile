package com.snowrun.mobile;

import static com.snowrun.mobile.RunEngine.*;

import java.io.*;
import java.util.Locale;

/** Offline only. Input: timestamp (ms), physical aspect factor, then 678x305 BGR. */
public final class RocketReplay {
    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.US);
        RocketVision vision = new RocketVision(RunEngineChecks::asset, 100);
        RocketStats stats = new RocketStats();
        RocketEngine engine = new RocketEngine(true, 100, stats);
        engine.begin(0);
        DataInputStream in = new DataInputStream(new BufferedInputStream(System.in));
        int[] p = new int[WIDTH * HEIGHT];
        byte[] frame = new byte[p.length * 3];
        long fired = -1;
        System.out.println(
                "time_ms,state,signal,bar_confidence,fill,multiplier,hearts,rocket,rings,hazards,action,x,y,deadline_ms,alarm_tap_ms,completed,success,rewards,target_x,target_y");
        while (true) {
            long time;
            try {
                time = in.readLong();
            } catch (EOFException end) {
                break;
            }
            float aspect = in.readFloat();
            in.readFully(frame);
            for (int i = 0, j = 0; i < p.length; i++, j += 3)
                p[i] =
                        0xff000000
                                | (frame[j] & 255)
                                | ((frame[j + 1] & 255) << 8)
                                | ((frame[j + 2] & 255) << 16);
            RocketVision.View v = vision.read(p, aspect);
            long alarm = -1;
            if (engine.deadline >= 0 && time >= engine.deadline && fired != engine.deadline) {
                fired = engine.deadline;
                if (engine.due(fired) != null) alarm = fired;
            }
            Action a = engine.step(v, time, time);
            String signal =
                    v.yesX > 0
                            ? "yes"
                            : v.finished
                                    ? "finish"
                                    : v.rewards
                                            ? "rewards"
                                            : v.menu
                                                    ? "menu"
                                                    : v.countdown
                                                            ? "countdown"
                                                            : v.flight()
                                                                    ? "flight"
                                                                    : v.lobby
                                                                            ? "spawn"
                                                                            : v.loading
                                                                                    ? "loading"
                                                                                    : "unknown";
            RocketVision.Mark target = engine.pilot.target;
            System.out.printf(
                    "%d,%s,%s,%.3f,%.3f,%d,%d,%b,%d,%d,%s,%.4f,%.4f,%d,%d,%d,%d,%d,%.0f,%.0f%n",
                    time,
                    engine.state,
                    signal,
                    v.confidence,
                    v.fill,
                    v.multiplier,
                    v.health,
                    v.player != null,
                    v.rings.size(),
                    v.dangers.size(),
                    a.kind,
                    a.x,
                    a.y,
                    engine.deadline,
                    alarm,
                    stats.completed,
                    stats.success,
                    stats.rewards,
                    target == null ? -1 : target.x,
                    target == null ? -1 : target.y);
        }
    }
}
