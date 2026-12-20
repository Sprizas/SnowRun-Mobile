package com.snowrun.mobile;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * App-private history. Store numbers and mode only, never screen content. Serialize service writes,
 * manual corrections and activity queries in order.
 */
final class RunHistory {
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Context app;

    private static final class Database extends SQLiteOpenHelper {
        Database(Context context) {
            super(context, "runs.db", null, 1);
        }

        public void onCreate(SQLiteDatabase db) {
            db.execSQL(
                    "CREATE TABLE runs (id INTEGER PRIMARY KEY, mode TEXT NOT NULL, ended INTEGER"
                            + " NOT NULL, elapsed INTEGER NOT NULL, points INTEGER, source TEXT NOT"
                            + " NULL)");
        }

        public void onUpgrade(SQLiteDatabase db, int before, int after) {
            throw new IllegalStateException("Unsupported history schema");
        }
    }

    RunHistory(Context context) {
        app = context.getApplicationContext();
    }

    static final class Row {
        final long id, ended, points;
        final String modeLabel;
        final String source;

        Row(Cursor c) {
            id = c.getLong(0);
            ended = c.getLong(1);
            points = c.isNull(2) ? -1 : c.getLong(2);
            modeLabel = RunEngine.Mode.scoreLabel(c.getString(3));
            source = c.getString(4);
        }
    }

    static final class Summary {
        long runs, valid, best, lowest;
        double mean, median;
    }

    static final class Stats {
        final List<Row> latest = new ArrayList<>();
        // Key by the mode recorded at the time, including retired versions.
        final Map<String, Summary> byMode = new LinkedHashMap<>();
    }

    private void run(Consumer<SQLiteDatabase> job) {
        IO.execute(
                () -> {
                    try (Database helper = new Database(app)) {
                        job.accept(helper.getWritableDatabase());
                    } catch (RuntimeException error) {
                        new Handler(Looper.getMainLooper())
                                .post(
                                        () ->
                                                Toast.makeText(
                                                                app,
                                                                "Could not access local run"
                                                                        + " history",
                                                                Toast.LENGTH_LONG)
                                                        .show());
                    }
                });
    }

    void add(RunTelemetry.Result result) {
        long ended = System.currentTimeMillis();
        run(
                db -> {
                    ContentValues row = new ContentValues();
                    row.put("mode", result.mode.scoreKey());
                    row.put("ended", ended);
                    row.put("elapsed", result.durationMs);
                    row.put("source", result.atZero ? "clock" : "estimate");
                    if (result.score >= 0) row.put("points", result.score);
                    db.insertOrThrow("runs", null, row);
                });
    }

    void correct(long id, long score) {
        run(
                db -> {
                    ContentValues row = new ContentValues();
                    row.put("points", score);
                    row.put("source", "manual");
                    db.update("runs", row, "id=?", new String[] {Long.toString(id)});
                });
    }

    // Select just the middle row or pair. This works on the SQLite
    // versions bundled with Android 11 without a percentile extension.
    private static double median(SQLiteDatabase db, String mode, long count) {
        long offset = (count - 1) / 2;
        String rows = count % 2 == 0 ? "2" : "1";
        try (Cursor c =
                db.rawQuery(
                        "SELECT AVG(points) FROM (SELECT points FROM runs"
                                + " WHERE mode=? AND source!='estimate' AND points IS NOT NULL"
                                + " ORDER BY points LIMIT ? OFFSET ?)",
                        new String[] {mode, rows, Long.toString(offset)})) {
            return c.moveToFirst() ? c.getDouble(0) : 0;
        }
    }

    void read(Consumer<Stats> callback) {
        run(
                db -> {
                    Stats stats = new Stats();
                    try (Cursor c =
                            db.rawQuery(
                                    "SELECT mode,COUNT(*),COUNT(p),AVG(p),MAX(p),MIN(p) FROM"
                                        + " (SELECT mode,CASE WHEN source!='estimate' THEN points"
                                        + " END AS p FROM runs) GROUP BY mode",
                                    null)) {
                        while (c.moveToNext()) {
                            String id = c.getString(0);
                            Summary summary = new Summary();
                            summary.runs = c.getLong(1);
                            summary.valid = c.getLong(2);
                            summary.mean = c.getDouble(3);
                            summary.best = c.getLong(4);
                            summary.lowest = c.getLong(5);
                            if (summary.valid > 0) summary.median = median(db, id, summary.valid);
                            stats.byMode.put(id, summary);
                        }
                    }
                    try (Cursor c =
                            db.rawQuery(
                                    "SELECT id,ended,points,mode,source FROM runs ORDER BY id DESC"
                                            + " LIMIT 20",
                                    null)) {
                        while (c.moveToNext()) stats.latest.add(new Row(c));
                    }
                    new Handler(Looper.getMainLooper()).post(() -> callback.accept(stats));
                });
    }
}
