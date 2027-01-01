package com.snowrun.mobile;

import java.util.Locale;

/** Cumulative time includes loading, rewards, failed attempts and active recovery time. */
final class RocketStats {
    long interruptions, automatic, lastSuccessful;
    long completed,
            success,
            rewards,
            recoveries,
            elapsed,
            reachTime,
            reachCount,
            cycleTime,
            cycleCount;

    void complete(boolean max, long ms) {
        completed++;
        if (max) success++;
        if (ms >= 0) {
            reachTime += ms;
            reachCount++;
        }
    }

    void cycle(long ms) {
        if (ms > 0) {
            cycleCount++;
            cycleTime += ms;
        }
    }

    double hourly(long count) {
        return elapsed <= 0 ? 0 : count * 3600000d / elapsed;
    }

    private String average(long sum, long count) {
        return count == 0
                ? "—"
                : String.format(Locale.getDefault(), "%.1f s", sum / (1000d * count));
    }

    String summary() {
        return String.format(
                Locale.getDefault(),
                "All sessions  •  %.1f runs/hour  •  %d interrupted\n"
                    + "%d completed  •  %d reached ×12  •  %d early endings\n"
                    + "%.1f ×12 cycles/hour  •  %.1f%% success\n"
                    + "Average flight to ×12  %s\n"
                    + "Average full cycle  %s\n"
                    + "%d reward screens  •  %.1f/hour\n"
                    + "%d recovery attempts  •  %.1f min active",
                hourly(completed),
                interruptions,
                completed,
                success,
                completed - success,
                hourly(success),
                completed == 0 ? 0 : 100d * success / completed,
                average(reachTime, reachCount),
                average(cycleTime, cycleCount),
                rewards,
                hourly(rewards),
                recoveries,
                elapsed / 60000d);
    }
}
