package org.einkdash.ha;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small helpers for building views in code. */
final class Ui {
    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                c.getResources().getDisplayMetrics()));
    }

    static TextView text(Context c, CharSequence s, float sp, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextColor(Color.BLACK);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static Button button(Context c, String label) {
        Button b = new Button(c);
        b.setText(label);
        b.setBackgroundResource(R.drawable.btn_eink);
        b.setTextColor(Color.BLACK);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        b.setMinHeight(dp(c, 52));
        b.setMinimumHeight(dp(c, 52));
        int p = dp(c, 8);
        b.setPadding(p, p, p, p);
        return b;
    }

    /** Lays views out in rows of perRow, equal widths. */
    static void addGrid(Context c, LinearLayout parent, java.util.List<? extends View> views, int perRow) {
        LinearLayout row = null;
        int m = dp(c, 3);
        for (int i = 0; i < views.size(); i++) {
            if (i % perRow == 0) {
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                parent.addView(row, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(m, m, m, m);
            row.addView(views.get(i), lp);
        }
        // Pad the last row so buttons keep the same width.
        if (row != null) {
            for (int i = views.size() % perRow; i != 0 && i < perRow; i++) {
                View filler = new View(c);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1f);
                lp.setMargins(m, m, m, m);
                row.addView(filler, lp);
            }
        }
    }

    /** Grey dimming behind a dialog renders as dithered noise on e-ink; use a plain white backdrop instead. */
    static void noDim(android.app.Dialog d) {
        if (d.getWindow() != null) d.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
    }

    static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(Color.BLACK);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(c, 1));
        lp.setMargins(0, dp(c, 10), 0, dp(c, 10));
        v.setLayoutParams(lp);
        return v;
    }
}
