package org.einkdash.ha;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;

import java.util.Calendar;

/** Small custom-drawn views used by the dashboard cards. All black/white/grey, no animation. */
final class Widgets {
    private Widgets() {}

    static final int GREY = 0xFF888888;
    static final int LIGHT = 0xFFDDDDDD;

    /** HA's card outline: white, thin black border, rounded corners. */
    static GradientDrawable cardBackground(Context c, boolean border, boolean filled) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(filled ? Color.BLACK : Color.WHITE);
        g.setCornerRadius(Ui.dp(c, 12));
        if (border) g.setStroke(Ui.dp(c, 1.5f), Color.BLACK);
        return g;
    }

    /** True for colours dark enough to need light text on them. */
    static boolean isDark(int color) {
        if (Color.alpha(color) < 128) return false;
        return 0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color) < 128;
    }

    static GradientDrawable pill(Context c, boolean filled, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(filled ? Color.BLACK : Color.WHITE);
        g.setCornerRadius(Ui.dp(c, radiusDp));
        g.setStroke(Ui.dp(c, 1.5f), Color.BLACK);
        return g;
    }

    // ------------------------------------------------------------------ icon

    /**
     * Battery level for the top bar: an outlined battery filled to the level, a bolt while
     * charging, and the percentage beside it. Redraws only when the level or charging changes.
     */
    static final class BatteryView extends View {
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Path bolt = new Path();
        private final float scale; // the bar's size factor
        private int level = -1;
        private boolean charging;
        private static final float BW = 18, BH = 10; // the battery's size, in dp before scaling

        BatteryView(Context c, float scale) {
            super(c);
            this.scale = scale;
            float d = c.getResources().getDisplayMetrics().density;
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(1.5f * d * scale);
            line.setColor(Color.BLACK);
            fill.setStyle(Paint.Style.FILL);
            fill.setColor(Color.BLACK);
            text.setColor(Color.BLACK);
            text.setFakeBoldText(true);
            text.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            text.setTextSize(11 * c.getResources().getDisplayMetrics().scaledDensity * scale);
        }

        /** level 0-100, or -1 when unknown (then nothing is drawn). */
        void set(int level, boolean charging) {
            if (level == this.level && charging == this.charging) return;
            boolean resize = (level < 0) != (this.level < 0);
            this.level = level;
            this.charging = charging;
            if (resize) requestLayout();
            invalidate();
        }

        private float dp(float v) { return v * getResources().getDisplayMetrics().density * scale; }

        @Override protected void onMeasure(int wSpec, int hSpec) {
            // Fixed width (for "100%"), so the bar doesn't shift as the level changes.
            int w = level < 0 ? 0 : (int) Math.ceil(dp(BW + 2 + 4) + text.measureText("100%"));
            setMeasuredDimension(w, level < 0 ? 0 : (int) dp(BH + 3));
        }

        @Override protected void onDraw(Canvas cv) {
            if (level < 0) return;
            float h = getHeight(), sw = line.getStrokeWidth();
            float bw = dp(BW), bh = dp(BH), top = (h - bh) / 2;
            r.set(sw / 2, top, bw, top + bh);
            cv.drawRoundRect(r, dp(2), dp(2), line);
            // the terminal
            cv.drawRect(bw + dp(0.5f), top + bh * 0.3f, bw + dp(2), top + bh * 0.7f, fill);
            // the charge, inside a small gap
            float in = sw + dp(1);
            float fw = (bw - sw / 2 - 2 * in) * Math.max(0, Math.min(100, level)) / 100f;
            if (fw > 0) cv.drawRect(sw / 2 + in, top + in, sw / 2 + in + fw, top + bh - in, fill);
            if (charging) {
                // a bolt, white with a black edge so it shows on the charge and on white
                float cx = bw / 2 + sw / 4, cy = top + bh / 2, u = bh / 2.6f;
                bolt.reset();
                bolt.moveTo(cx + u * 0.25f, cy - u * 1.2f);
                bolt.lineTo(cx - u * 0.6f, cy + u * 0.15f);
                bolt.lineTo(cx - u * 0.05f, cy + u * 0.15f);
                bolt.lineTo(cx - u * 0.25f, cy + u * 1.2f);
                bolt.lineTo(cx + u * 0.6f, cy - u * 0.15f);
                bolt.lineTo(cx + u * 0.05f, cy - u * 0.15f);
                bolt.close();
                fill.setColor(Color.WHITE);
                cv.drawPath(bolt, fill);
                fill.setColor(Color.BLACK);
                Paint edge = new Paint(line);
                edge.setStrokeWidth(sw * 0.6f);
                cv.drawPath(bolt, edge);
            }
            Paint.FontMetrics fm = text.getFontMetrics();
            cv.drawText(level + "%", bw + dp(2 + 4), h / 2 - (fm.ascent + fm.descent) / 2, text);
        }
    }

    static final class IconView extends View {
        static final int PLAIN = 0, CIRCLE_FILLED = 1, CIRCLE_OUTLINE = 2, CIRCLE_GREY = 3;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix m = new Matrix();
        private final Path scaled = new Path();
        private final RectF bounds = new RectF();
        private Path icon;
        private String name;
        private int color = Color.BLACK;
        private int style = PLAIN;

        IconView(Context c) { super(c); }

        /** Returns true if anything changed (and a redraw was requested). */
        boolean set(String iconName, int color, int style) {
            if (eq(iconName, name) && color == this.color && style == this.style) return false;
            name = iconName;
            icon = Icons.get(getContext(), iconName);
            this.color = color;
            this.style = style;
            invalidate();
            return true;
        }

        private static boolean eq(String a, String b) { return a == null ? b == null : a.equals(b); }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), size = Math.min(w, h);
            if (size <= 0) return;
            float cx = w / 2, cy = h / 2;
            int fg = color;
            if (style != PLAIN) {
                paint.setStyle(style == CIRCLE_OUTLINE ? Paint.Style.STROKE : Paint.Style.FILL);
                paint.setStrokeWidth(Ui.dp(getContext(), 1.5f));
                paint.setColor(style == CIRCLE_GREY ? LIGHT : Color.BLACK);
                canvas.drawCircle(cx, cy, size / 2 - paint.getStrokeWidth(), paint);
                if (style == CIRCLE_FILLED) fg = Color.WHITE;
                size = size * 0.6f;
            }
            if (icon == null) return;
            m.reset();
            float s = size / 24f;
            m.setScale(s, s);
            if (style == PLAIN) {
                m.postTranslate(cx - size / 2, cy - size / 2);
            } else {
                // In a circle, center the glyph's actual shape: some icons sit off-center in their 24x24 grid.
                icon.computeBounds(bounds, true);
                m.postTranslate(cx - bounds.centerX() * s, cy - bounds.centerY() * s);
            }
            icon.transform(m, scaled);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(fg);
            canvas.drawPath(scaled, paint);
        }
    }

    // ------------------------------------------------------------------ slider

    /** A horizontal bar 0..100, filled black up to the value. The value is sent once, on release. */
    static final class BarSlider extends View {
        interface Listener { void onSet(int value); }

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private Listener listener;
        private int value = -1;
        private boolean dragging;

        BarSlider(Context c) { super(c); }

        void setListener(Listener l) { listener = l; }

        void setValue(int v) {
            if (dragging || v == value) return;
            value = v;
            invalidate();
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (!isEnabled()) return false;
            int v = Math.max(0, Math.min(100, Math.round(ev.getX() * 100f / Math.max(1, getWidth()))));
            switch (ev.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    dragging = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    value = v;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    value = v;
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    dragging = false;
                    value = v;
                    invalidate();
                    if (listener != null) listener.onSet(v);
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    return true;
                default:
                    return true;
            }
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = Ui.dp(getContext(), 10);
            float stroke = Ui.dp(getContext(), 1.5f);
            r.set(stroke, stroke, w - stroke, h - stroke);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.WHITE);
            c.drawRoundRect(r, rad, rad, paint);
            if (value > 0) {
                paint.setColor(Color.BLACK);
                RectF f = new RectF(r.left, r.top, r.left + (r.width() * value / 100f), r.bottom);
                c.save();
                c.clipRect(f);
                c.drawRoundRect(r, rad, rad, paint);
                c.restore();
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(Color.BLACK);
            c.drawRoundRect(r, rad, rad, paint);
        }
    }

    // ------------------------------------------------------------------ line graph

    /** History line with a light fill, like the sensor card's graph footer. */
    static final class LineGraph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float[] values;
        private int signature;

        LineGraph(Context c) { super(c); }

        void setValues(float[] v) {
            int sig = v == null ? 0 : java.util.Arrays.hashCode(v);
            if (sig == signature) return;
            signature = sig;
            values = v;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            if (values == null || values.length < 2) return;
            float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
            for (float v : values) {
                min = Math.min(min, v);
                max = Math.max(max, v);
            }
            if (max - min < 1e-6f) {
                max += 0.5f;
                min -= 0.5f;
            }
            float w = getWidth(), h = getHeight();
            float stroke = Ui.dp(getContext(), 2.5f);
            float top = stroke, bottom = h - stroke / 2;
            Path line = new Path();
            for (int i = 0; i < values.length; i++) {
                float x = w * i / (values.length - 1);
                float y = bottom - (values[i] - min) / (max - min) * (bottom - top);
                if (i == 0) line.moveTo(x, y);
                else line.lineTo(x, y);
            }
            Path fill = new Path(line);
            fill.lineTo(w, h);
            fill.lineTo(0, h);
            fill.close();
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(LIGHT);
            c.drawPath(fill, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(Color.BLACK);
            c.drawPath(line, paint);
        }
    }

    // ------------------------------------------------------------------ bar graph

    /**
     * Black bars from a zero baseline (or from the lowest value when some are negative), with
     * optional labels under them (only as many as fit, evenly spaced). Redraws only on new data.
     */
    static final class BarGraph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float[] values;
        private String[] labels;
        private int signature;
        private boolean fromZero = true;
        private String[] amounts; // drawn on top of each bar (only those that fit)
        private boolean lastRunning = true; // the last bar's period isn't over yet: drawn grey

        BarGraph(Context c) { super(c); }

        void setLastRunning(boolean running) {
            if (running == lastRunning) return;
            lastRunning = running;
            invalidate();
        }

        void setValueLabels(String[] a) {
            if (java.util.Arrays.equals(a, amounts)) return;
            amounts = a;
            signature = 0; // redraw with the next setData
        }

        /** 4.03 -> "4.0", 12.6 -> "13", 0.25 -> "0.25": short enough to sit above a bar. */
        static String shortNumber(float v) {
            float a = Math.abs(v);
            if (a >= 10) return String.valueOf(Math.round(v));
            if (a >= 1) return String.format(java.util.Locale.getDefault(), "%.1f", v);
            return String.format(java.util.Locale.getDefault(), "%.2f", v);
        }

        /** false: bars start a little below the lowest value (like mini-graph-card), for values far from 0. */
        void setFromZero(boolean z) { fromZero = z; }

        void setData(float[] v, String[] l) {
            int sig = (v == null ? 0 : java.util.Arrays.hashCode(v)) * 31 + (l == null ? 0 : java.util.Arrays.hashCode(l));
            if (sig == signature && values != null) return;
            signature = sig;
            values = v;
            labels = l;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            if (values == null || values.length == 0) return;
            float density = getResources().getDisplayMetrics().density;
            float textPx = 11 * getResources().getDisplayMetrics().scaledDensity;
            boolean withLabels = labels != null && labels.length == values.length;
            boolean withAmounts = amounts != null && amounts.length == values.length;
            float labelH = withLabels ? textPx * 1.4f : 0;
            float topH = withAmounts ? textPx * 1.3f : 0; // room above the tallest bar for its amount
            float w = getWidth(), h = getHeight() - labelH - topH;
            float min = fromZero ? 0 : Float.MAX_VALUE, max = fromZero ? 0 : -Float.MAX_VALUE;
            for (float v : values) {
                min = Math.min(min, v);
                max = Math.max(max, v);
            }
            if (!fromZero) min -= (max - min) * 0.15f + 0.01f; // the lowest bar stays visible
            if (max - min < 1e-6f) max = min + 1;
            float slot = w / values.length;
            float gap = Math.min(slot * 0.25f, 4 * density);
            c.save();
            c.translate(0, topH);
            float zero = fromZero ? h - (0 - min) / (max - min) * h : h;
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < values.length; i++) {
                float y = h - (values[i] - min) / (max - min) * h;
                float left = i * slot + gap / 2, right = (i + 1) * slot - gap / 2;
                paint.setColor(lastRunning && i == values.length - 1 ? 0xFF555555 : Color.BLACK); // the period still running
                c.drawRect(left, Math.min(y, zero), right, Math.max(y, zero), paint);
            }
            paint.setColor(Color.BLACK);
            c.drawRect(0, zero - density / 2, w, zero + density / 2, paint);
            if (withAmounts) {
                // Each bar's amount just above it; when they don't all fit, every n-th (the latest always).
                paint.setTextSize(textPx);
                paint.setTextAlign(Paint.Align.CENTER);
                float widest = 0;
                for (String s : amounts) widest = Math.max(widest, paint.measureText(s == null ? "" : s));
                boolean all = widest + 4 * density <= slot;
                int peak = 0;
                for (int i = 1; i < values.length; i++) if (values[i] > values[peak]) peak = i;
                for (int i = values.length - 1; i >= 0; i--) {
                    // Every bar when they're wide enough; otherwise only the highest and the latest,
                    // so the numbers never sit on top of the neighbouring bars.
                    if (!all && i != values.length - 1 && i != peak) continue;
                    if (!all && i == peak && Math.abs(peak - (values.length - 1)) * slot < widest + 4 * density
                            && peak != values.length - 1) continue; // too close to the latest's label
                    String t = amounts[i] == null ? "" : amounts[i];
                    float half = paint.measureText(t) / 2;
                    float x = Math.max(half, Math.min(w - half, i * slot + slot / 2)); // stay inside the card
                    float y = h - (values[i] - min) / (max - min) * h;
                    c.drawText(t, x, Math.min(y, zero) - textPx * 0.25f, paint);
                }
            }
            c.restore();
            if (withLabels) {
                paint.setTextSize(textPx);
                paint.setTextAlign(Paint.Align.CENTER);
                float widest = 0;
                for (String s : labels) widest = Math.max(widest, paint.measureText(s == null ? "" : s));
                int every = Math.max(1, (int) Math.ceil((widest + 6 * density) / slot));
                for (int i = values.length - 1; i >= 0; i -= every) { // keep the latest one labelled
                    String s = labels[i] == null ? "" : labels[i];
                    c.drawText(s, i * slot + slot / 2, getHeight() - textPx * 0.3f, paint);
                }
            }
        }
    }

    // ------------------------------------------------------------------ gauge

    /** Half-circle gauge: grey track, black value arc (or a needle), value text in the middle. */
    static final class Gauge extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private double min = 0, max = 100, value = Double.NaN;
        private String text = "", unit = "";
        private boolean needle;
        private float scale = 1;

        Gauge(Context c) { super(c); }

        void setup(double min, double max, boolean needle, float scale) {
            this.min = min;
            this.max = max > min ? max : min + 1;
            this.needle = needle;
            this.scale = scale;
        }

        void setValue(double v, String text, String unit) {
            boolean same = (Double.isNaN(v) ? Double.isNaN(value) : v == value) && text.equals(this.text) && unit.equals(this.unit);
            if (same) return;
            value = v;
            this.text = text;
            this.unit = unit;
            invalidate();
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            int desired = Math.min(w / 2 + Ui.dp(getContext(), 8), Ui.dp(getContext(), 150));
            int mode = MeasureSpec.getMode(hSpec), limit = MeasureSpec.getSize(hSpec);
            // Respect the card's height: a gauge in a fixed-size card shrinks instead of overflowing.
            int h = mode == MeasureSpec.EXACTLY ? limit : mode == MeasureSpec.AT_MOST ? Math.min(desired, limit) : desired;
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float thick = Math.max(Ui.dp(getContext(), 6), Math.min(w, h * 2) * 0.12f);
            float radius = Math.min(w / 2, h - Ui.dp(getContext(), 4)) - thick / 2 - Ui.dp(getContext(), 2);
            if (radius <= thick) radius = thick;
            // Center the half circle vertically when the card is taller than it needs.
            float arcH = radius + thick / 2;
            float cx = w / 2, cy = Math.max(arcH, (h + arcH) / 2);
            oval.set(cx - radius, cy - radius, cx + radius, cy + radius);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(thick);
            paint.setStrokeCap(Paint.Cap.BUTT);
            paint.setColor(LIGHT);
            c.drawArc(oval, 180, 180, false, paint);
            double frac = Double.isNaN(value) ? 0 : Math.max(0, Math.min(1, (value - min) / (max - min)));
            if (needle) {
                // A marker across the arc band (not a full needle), so it never covers the number.
                double a = Math.PI * (1 - frac);
                float r0 = radius - thick / 2 - Ui.dp(getContext(), 3), r1 = radius + thick / 2 + Ui.dp(getContext(), 2);
                paint.setColor(Color.BLACK);
                paint.setStrokeWidth(Ui.dp(getContext(), 5));
                paint.setStrokeCap(Paint.Cap.ROUND);
                c.drawLine(cx + (float) (Math.cos(a) * r0), cy - (float) (Math.sin(a) * r0),
                        cx + (float) (Math.cos(a) * r1), cy - (float) (Math.sin(a) * r1), paint);
            } else if (frac > 0) {
                paint.setColor(Color.BLACK);
                c.drawArc(oval, 180, (float) (180 * frac), false, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Color.BLACK);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setFakeBoldText(true);
            // The number sits in the hole inside the arc, sized so it never touches the arc.
            float inner = radius - thick / 2;
            float ts = Math.min(radius * 0.42f * scale, inner * 0.75f);
            ts = Math.max(ts, Ui.dp(getContext(), 9));
            paint.setTextSize(ts);
            String t = text + (unit.length() > 0 ? " " + unit : "");
            float maxW = inner * 1.7f;
            while (paint.measureText(t) > maxW && ts > Ui.dp(getContext(), 8)) {
                ts *= 0.9f;
                paint.setTextSize(ts);
            }
            c.drawText(t, cx, cy - Ui.dp(getContext(), 2), paint);
            paint.setFakeBoldText(false);
        }
    }

    // ------------------------------------------------------------------ analog clock

    static final class AnalogClock extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean seconds, numbers;

        AnalogClock(Context c, boolean seconds, boolean numbers) {
            super(c);
            this.seconds = seconds;
            this.numbers = numbers;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2 - Ui.dp(getContext(), 4);
            float cx = w / 2, cy = h / 2;
            paint.setColor(Color.BLACK);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Ui.dp(getContext(), 2));
            c.drawCircle(cx, cy, r, paint);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(r * 0.18f);
            for (int i = 0; i < 12; i++) {
                double a = Math.PI * 2 * i / 12;
                float sx = (float) Math.sin(a), sy = (float) -Math.cos(a);
                if (numbers) {
                    paint.setStyle(Paint.Style.FILL);
                    c.drawText(String.valueOf(i == 0 ? 12 : i), cx + sx * r * 0.8f, cy + sy * r * 0.8f + r * 0.06f, paint);
                } else {
                    paint.setStyle(Paint.Style.STROKE);
                    c.drawLine(cx + sx * r * 0.85f, cy + sy * r * 0.85f, cx + sx * r * 0.95f, cy + sy * r * 0.95f, paint);
                }
            }
            Calendar now = Calendar.getInstance();
            float min = now.get(Calendar.MINUTE) + now.get(Calendar.SECOND) / 60f;
            float hour = (now.get(Calendar.HOUR) + min / 60f);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            hand(c, cx, cy, hour / 12f, r * 0.5f, Ui.dp(getContext(), 5));
            hand(c, cx, cy, min / 60f, r * 0.75f, Ui.dp(getContext(), 3));
            if (seconds) hand(c, cx, cy, now.get(Calendar.SECOND) / 60f, r * 0.85f, Ui.dp(getContext(), 1));
        }

        private void hand(Canvas c, float cx, float cy, float frac, float len, float width) {
            double a = Math.PI * 2 * frac;
            paint.setStrokeWidth(width);
            c.drawLine(cx, cy, cx + (float) Math.sin(a) * len, cy - (float) Math.cos(a) * len, paint);
        }
    }
}
