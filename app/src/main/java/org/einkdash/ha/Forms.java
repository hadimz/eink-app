package org.einkdash.ha;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Black-and-white form controls sized for a small e-ink screen: everything is a tap
 * (no typing numbers), with big targets and solid black for "selected".
 */
final class Forms {
    private Forms() {}

    interface OnChange { void changed(); }

    static TextView text(Context c, String s, float sp, boolean bold, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView hint(Context c, String s) {
        TextView t = text(c, s, 13, false, 0xFF333333);
        t.setPadding(0, Ui.dp(c, 3), 0, 0);
        return t;
    }

    /**
     * A label on the left and its control on the right, on one row: the compact layout for a
     * setting with a short name. The control takes controlShare of the width.
     */
    static LinearLayout row(Context c, String label, View control, float controlShare) {
        LinearLayout r = new LinearLayout(c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(0, Ui.dp(c, 10), 0, 0);
        TextView t = text(c, label, 16, true, Color.BLACK);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f - controlShare);
        tl.rightMargin = Ui.dp(c, 10);
        r.addView(t, tl);
        r.addView(control, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, controlShare));
        return r;
    }

    /** Section heading with a rule under it. */
    static View section(Context c, String title) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Ui.dp(c, 22), 0, Ui.dp(c, 6));
        box.addView(text(c, title, 19, true, Color.BLACK));
        View rule = new View(c);
        rule.setBackgroundColor(Color.BLACK);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 2));
        l.topMargin = Ui.dp(c, 4);
        box.addView(rule, l);
        return box;
    }

    /** Label above a control. */
    static TextView label(Context c, String s) {
        TextView t = text(c, s, 16, true, Color.BLACK);
        t.setPadding(0, Ui.dp(c, 12), 0, Ui.dp(c, 5));
        return t;
    }

    static GradientDrawable box(Context c, boolean filled) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(filled ? Color.BLACK : Color.WHITE);
        g.setCornerRadius(Ui.dp(c, 8));
        g.setStroke(Ui.dp(c, 1.5f), Color.BLACK);
        return g;
    }

    /** A boxed text field (instead of Holo's thin blue underline, which is faint on e-ink). */
    static EditText field(Context c, String hintText, int inputType) {
        EditText e = new EditText(c);
        e.setHint(hintText);
        e.setSingleLine(true);
        e.setInputType(inputType);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        e.setTextColor(Color.BLACK);
        e.setHintTextColor(0xFF777777);
        e.setBackgroundDrawable(box(c, false));
        int p = Ui.dp(c, 10);
        e.setPadding(p, p, p, p);
        e.setMinHeight(Ui.dp(c, 46));
        return e;
    }

    static final int URI = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI;
    static final int SECRET = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD;
    static final int VISIBLE_SECRET = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;

    /** Outlined button; primary = filled black. */
    static TextView button(Context c, String label, boolean primary) {
        TextView b = text(c, label, 17, primary, primary ? Color.WHITE : Color.BLACK);
        b.setGravity(Gravity.CENTER);
        b.setBackgroundDrawable(box(c, primary));
        b.setPadding(Ui.dp(c, 16), 0, Ui.dp(c, 16), 0);
        b.setMinHeight(Ui.dp(c, 46));
        b.setMinimumHeight(Ui.dp(c, 46));
        b.setClickable(true);
        return b;
    }

    static LinearLayout.LayoutParams fill(Context c, int topDp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l.topMargin = Ui.dp(c, topDp);
        return l;
    }

    // ------------------------------------------------------------------ segmented choice

    /** One-of-several choice as a row of equal buttons; the chosen one is solid black. */
    static final class Segmented extends LinearLayout {
        private final TextView[] items;
        private int selected = -1;
        private OnChange listener;

        Segmented(Context c, String[] labels) {
            super(c);
            setOrientation(HORIZONTAL);
            items = new TextView[labels.length];
            for (int i = 0; i < labels.length; i++) {
                final int index = i;
                TextView t = text(c, labels[i], 15, false, Color.BLACK);
                t.setGravity(Gravity.CENTER);
                t.setSingleLine(true);
                t.setOnClickListener(new OnClickListener() {
                    public void onClick(View v) {
                        if (index == selected) return;
                        select(index);
                        if (listener != null) listener.changed();
                    }
                });
                LayoutParams l = new LayoutParams(0, Ui.dp(c, 44), 1f);
                if (i > 0) l.leftMargin = Ui.dp(c, 5);
                addView(t, l);
                items[i] = t;
            }
            select(0);
        }

        void setListener(OnChange l) { listener = l; }

        int selected() { return selected; }

        void select(int index) {
            selected = index;
            for (int i = 0; i < items.length; i++) {
                boolean on = i == index;
                items[i].setBackgroundDrawable(box(getContext(), on));
                items[i].setTextColor(on ? Color.WHITE : Color.BLACK);
                items[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
        }
    }

    // ------------------------------------------------------------------ on/off row

    /** A whole-row switch: label and explanation on the left, an ON/OFF pill on the right. */
    static final class Toggle extends LinearLayout {
        private final TextView pill;
        private boolean on;
        private OnChange listener;

        Toggle(Context c, String label, String explanation) {
            super(c);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 4));
            setMinimumHeight(Ui.dp(c, 50));
            LinearLayout texts = new LinearLayout(c);
            texts.setOrientation(VERTICAL);
            texts.addView(text(c, label, 16, true, Color.BLACK));
            if (explanation != null) texts.addView(hint(c, explanation));
            LayoutParams tl = new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            tl.rightMargin = Ui.dp(c, 12);
            addView(texts, tl);
            pill = text(c, "OFF", 15, true, Color.BLACK);
            pill.setGravity(Gravity.CENTER);
            addView(pill, new LayoutParams(Ui.dp(c, 68), Ui.dp(c, 38)));
            setClickable(true);
            setOnClickListener(new OnClickListener() {
                public void onClick(View v) {
                    setChecked(!on);
                    if (listener != null) listener.changed();
                }
            });
            setChecked(false);
        }

        void setListener(OnChange l) { listener = l; }

        boolean isChecked() { return on; }

        void setChecked(boolean value) {
            on = value;
            pill.setText(on ? "ON" : "OFF");
            pill.setTextColor(on ? Color.WHITE : Color.BLACK);
            pill.setBackgroundDrawable(Widgets.pill(getContext(), on, 19));
        }
    }

    // ------------------------------------------------------------------ - n +

    /** A small number chosen with - and + buttons. */
    static final class Stepper extends LinearLayout {
        private final TextView value;
        private final int min, max;
        private final String suffix;
        private int current;
        private OnChange listener;

        Stepper(Context c, String label, int min, int max) { this(c, label, min, max, ""); }

        Stepper(Context c, String label, int min, int max, String suffix) {
            super(c);
            this.min = min;
            this.max = max;
            this.suffix = suffix;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(Ui.dp(c, 50));
            setPadding(0, Ui.dp(c, 8), 0, 0);
            addView(text(c, label, 16, true, Color.BLACK), new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView minus = button(c, "-", false);
            TextView plus = button(c, "+", false);
            minus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
            plus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
            minus.setPadding(0, 0, 0, 0);
            plus.setPadding(0, 0, 0, 0);
            value = text(c, "", 20, true, Color.BLACK);
            value.setGravity(Gravity.CENTER);
            addView(minus, new LayoutParams(Ui.dp(c, 56), Ui.dp(c, 44)));
            addView(value, new LayoutParams(Ui.dp(c, suffix.length() > 0 ? 72 : 52), ViewGroup.LayoutParams.WRAP_CONTENT));
            addView(plus, new LayoutParams(Ui.dp(c, 56), Ui.dp(c, 44)));
            minus.setOnClickListener(new OnClickListener() {
                public void onClick(View v) { step(-1); }
            });
            plus.setOnClickListener(new OnClickListener() {
                public void onClick(View v) { step(1); }
            });
        }

        private void step(int d) {
            int next = Math.max(min, Math.min(max, current + d));
            if (next == current) return;
            setValue(next);
            if (listener != null) listener.changed();
        }

        void setListener(OnChange l) { listener = l; }

        int value() { return current; }

        void setValue(int v) {
            current = Math.max(min, Math.min(max, v));
            value.setText(current + suffix);
        }
    }

    /** Index of the option closest to v. */
    static int nearest(int[] options, int v) {
        int best = 0;
        for (int i = 1; i < options.length; i++) {
            if (Math.abs(options[i] - v) < Math.abs(options[best] - v)) best = i;
        }
        return best;
    }
}
