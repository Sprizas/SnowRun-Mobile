package com.snowrun.mobile;

import static com.snowrun.mobile.ControlState.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;

/** One tightly bounded accessibility window. No full-screen touch layer. Main looper only. */
final class RocketPanel {
    interface Commands {
        void toggleRace();

        void visibility(Mode mode);
    }

    private final Context context;
    private final WindowManager wm;
    private final SharedPreferences prefs;
    private final Commands commands;
    private final int slop;
    private final Rect safe = new Rect(), display = new Rect();
    private WindowManager.LayoutParams params;
    private DragRow root;
    private TextView status, info;
    private View indicator;
    private ControlState area;
    private boolean bubble, dragging, running, legacy, debug;
    private int width, height;
    private long attachedAt;

    RocketPanel(Context c, WindowManager wm, SharedPreferences prefs, Commands commands) {
        this.context = c;
        this.wm = wm;
        this.prefs = prefs;
        this.commands = commands;
        this.slop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    private int dp(float d) {
        return Math.round(d * context.getResources().getDisplayMetrics().density);
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    private TextView text(String value, int sp, String description, View.OnClickListener tap) {
        TextView t = new TextView(context);
        t.setText(value);
        t.setTextColor(Color.WHITE);
        t.setTextSize(sp);
        t.setGravity(Gravity.CENTER);
        if (description != null) t.setContentDescription(description);
        if (tap != null) t.setOnClickListener(tap);
        return t;
    }

    @android.annotation.SuppressLint("RtlHardcoded")
    private void create() {
        root = new DragRow(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackground(shape(bubble ? 0xB719263A : 0xE6142134, bubble ? 48 : 15));
        root.setElevation(0);
        if (bubble) {
            FrameLayout icon = new FrameLayout(context);
            icon.addView(
                    text(
                            "🚀",
                            21,
                            "Expand Rocket Race controls",
                            v -> commands.visibility(Mode.EXPANDED)),
                    new FrameLayout.LayoutParams(-1, -1));
            indicator = new View(context);
            FrameLayout.LayoutParams dot =
                    new FrameLayout.LayoutParams(dp(10), dp(10), Gravity.END | Gravity.BOTTOM);
            dot.setMargins(0, 0, dp(5), dp(5));
            icon.addView(indicator, dot);
            root.addView(icon, new LinearLayout.LayoutParams(-1, -1));
        } else {
            LinearLayout row = new LinearLayout(context);
            row.setGravity(Gravity.CENTER);
            status = text("", 11, null, v -> commands.toggleRace());
            status.setMaxLines(2);
            status.setAutoSizeTextTypeUniformWithConfiguration(
                    8, 12, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
            row.addView(status, new LinearLayout.LayoutParams(0, -1, 1));
            row.addView(
                    text("−", 23, "Minimize", v -> commands.visibility(Mode.MINIMIZED)),
                    new LinearLayout.LayoutParams(dp(40), -1));
            row.addView(
                    text("Hide", 12, "Hide controls", v -> commands.visibility(Mode.HIDDEN)),
                    new LinearLayout.LayoutParams(dp(44), -1));
            root.addView(row, new LinearLayout.LayoutParams(-1, dp(46)));
            if (debug) {
                info = text("", 10, null, null);
                info.setGravity(Gravity.CENTER);
                info.setAutoSizeTextTypeUniformWithConfiguration(
                        7, 10, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
                root.addView(info, new LinearLayout.LayoutParams(-1, 0, 1));
            }
        }
        params =
                new WindowManager.LayoutParams(
                        width,
                        height,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT);
        // Physical display coordinates are also used by dispatchGesture.
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.setFitInsetsTypes(0);
        params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        params.setTitle("Rocket Race controls");
    }

    boolean attached() {
        return root != null && root.isAttachedToWindow();
    }

    boolean detached(Mode mode, long now) {
        return ControlState.needsRepair(mode, root != null, attached(), now - attachedAt);
    }

    void show(
            Mode mode,
            boolean active,
            boolean diagnostics,
            boolean displayCapture,
            String label,
            String detail) {
        if (mode == Mode.HIDDEN) {
            if (root != null) remove();
            return;
        }
        WindowMetrics metrics = wm.getCurrentWindowMetrics();
        Rect bounds = metrics.getBounds();
        Insets bars =
                metrics.getWindowInsets()
                        .getInsetsIgnoringVisibility(
                                WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        Rect next =
                new Rect(
                        bars.left,
                        bars.top,
                        bounds.width() - bars.right,
                        bounds.height() - bars.bottom);
        if (next.isEmpty()) return;
        boolean mini = mode == Mode.MINIMIZED;
        diagnostics &= !mini;
        boolean compact = active && displayCapture && !mini;
        boolean rebuild =
                compact != (running && legacy && !bubble)
                        || root == null
                        || bubble != mini
                        || debug != diagnostics
                        || !display.equals(bounds)
                        || !safe.equals(next);
        boolean reposition = rebuild || running != active || legacy != displayCapture;
        running = active;
        legacy = displayCapture;
        if (rebuild) {
            remove();
            display.set(bounds);
            safe.set(next);
            debug = diagnostics;
            bubble = mini;
            width = Math.min(safe.width(), dp(mini ? 46 : 236));
            if (compact)
                width =
                        Math.min(
                                width,
                                Math.max(dp(158), (int) (.30f * display.width()) - safe.left));
            height = Math.min(safe.height(), dp(mini || !debug ? 46 : 122));
            area = new ControlState(safe.left, safe.top, safe.right, safe.bottom, width, height);
            create();
        }
        if (reposition && !dragging) {
            Position at =
                    area.restore(
                            prefs.getFloat(bubble ? BUBBLE_X : PANEL_X, 1),
                            prefs.getFloat(bubble ? BUBBLE_Y : PANEL_Y, .09f),
                            bubble);
            setPosition(at, !rebuild);
        }
        if (rebuild || reposition) {
            if (indicator != null) {
                indicator.setBackground(shape(active ? 0xFF42EB8C : 0xFF9CA3AF, 10));
                indicator.setContentDescription(active ? "Running" : "Stopped");
            }
        }
        if (status != null && !label.contentEquals(status.getText())) {
            status.setText(label);
            status.setTextColor(active ? 0xFF92F3B1 : Color.WHITE);
        }
        if (info != null && !detail.contentEquals(info.getText())) info.setText(detail);
        if (rebuild) {
            try {
                wm.addView(root, params);
                attachedAt = android.os.SystemClock.elapsedRealtime();
            } catch (RuntimeException e) {
                RocketLog.failure("Adding Rocket Race controls", e);
                remove();
            }
        }
    }

    private void setPosition(Position p, boolean update) {
        Position visible =
                area.forCapture(
                        p, display.width(), display.height(), !dragging && running && legacy);
        params.x = visible.x;
        params.y = visible.y;
        if (update) updateWindow();
    }

    private void updateWindow() {
        if (root == null || !root.isAttachedToWindow()) return;
        try {
            wm.updateViewLayout(root, params);
        } catch (RuntimeException failure) {
            RocketLog.failure("Updating Rocket Race controls", failure);
            remove();
        }
    }

    Rect bounds() {
        return root == null
                ? null
                : new Rect(params.x, params.y, params.x + width, params.y + height);
    }

    // Only the first contact of an injected gesture chooses its target window.
    void passThrough(float x, float y) {
        Rect b = bounds();
        if (b != null && b.contains((int) x, (int) y)) {
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            updateWindow();
        }
    }

    void touchable() {
        if (root != null && (params.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) {
            params.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            updateWindow();
        }
    }

    boolean touching() {
        return root != null && root.tracking;
    }

    void remove() {
        DragRow old = root;
        root = null;
        dragging = false;
        status = info = null;
        indicator = null;
        if (old != null) {
            try {
                wm.removeViewImmediate(old);
            } catch (RuntimeException ignored) {
            }
        }
    }

    private final class DragRow extends LinearLayout {
        float downX, downY;
        int startX, startY;
        boolean tracking;

        DragRow(Context c) {
            super(c);
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            if (root != this) return false;
            // A gesture delivered before WindowManager applies pass-through
            // must never press a macro button.
            if ((params.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
                    && event.getActionMasked() == MotionEvent.ACTION_DOWN) return true;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                downX = event.getRawX();
                downY = event.getRawY();
                startX = params.x;
                startY = params.y;
                tracking = true;
                dragging = false;
            }
            if (!tracking) return true;
            float dx = event.getRawX() - downX, dy = event.getRawY() - downY;
            if (action == MotionEvent.ACTION_POINTER_DOWN) {
                cancelChildren(event);
                if (!dragging) {
                    tracking = false;
                    return true;
                }
                action = MotionEvent.ACTION_CANCEL;
            }
            if (!dragging && action != MotionEvent.ACTION_CANCEL && dragged(dx, dy, slop)) {
                dragging = true;
                cancelChildren(event);
            }
            boolean end = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
            if (end) tracking = false;
            if (!dragging) {
                super.dispatchTouchEvent(event);
                return true;
            }
            Position at =
                    action == MotionEvent.ACTION_CANCEL
                            ? area.place(params.x, params.y, bubble)
                            : area.place(
                                    startX + Math.round(dx),
                                    startY + Math.round(dy),
                                    end && bubble);
            if (end) {
                dragging = false;
                prefs.edit()
                        .putFloat(bubble ? BUBBLE_X : PANEL_X, area.fractionX(at.x))
                        .putFloat(bubble ? BUBBLE_Y : PANEL_Y, area.fractionY(at.y))
                        .apply();
            }
            setPosition(at, true);
            return true;
        }

        private void cancelChildren(MotionEvent e) {
            MotionEvent cancel = MotionEvent.obtain(e);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            super.dispatchTouchEvent(cancel);
            cancel.recycle();
        }
    }
}
