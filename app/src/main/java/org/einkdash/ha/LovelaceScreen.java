package org.einkdash.ha;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Shows an imported HA dashboard: a slim bar with view tabs, and the current view, scrollable. */
final class LovelaceScreen implements Lv.Host {
    private static final long HISTORY_MS = 5 * 60000L, FORECAST_MS = 30 * 60000L, CAMERA_MS = 60000L, IMAGE_MS = 60 * 60000L;

    private final DashboardActivity act;
    private final Map<String, Entity> states;
    private final Map<String, String> templates = new ConcurrentHashMap<String, String>();
    private final Map<String, float[]> history = new ConcurrentHashMap<String, float[]>();
    private final Map<String, Lv.Stats> stats = new ConcurrentHashMap<String, Lv.Stats>();
    private static final long STATS_MS = 15 * 60000L; // long-term statistics change slowly
    private final Map<String, JSONArray> forecasts = new ConcurrentHashMap<String, JSONArray>();
    private final Map<String, Bitmap> images = new ConcurrentHashMap<String, Bitmap>();
    private final Map<String, Long> fetchedAt = new ConcurrentHashMap<String, Long>();
    private volatile boolean templatesDenied;

    private Lovelace lv;
    private int viewIndex;
    private final List<Cards.Card> cards = new ArrayList<Cards.Card>();
    private final Map<String, JSONObject> popups = new HashMap<String, JSONObject>();
    private final List<Cards.Card> popupCards = new ArrayList<Cards.Card>();
    private Dialog popup;

    private final LinearLayout root;
    private final LinearLayout tabs;
    private final FitLabel dashLabel;
    private final android.widget.FrameLayout labelSlot; // holds dashLabel; takes the bar's free space on narrow screens
    private final HorizontalScrollView tabScroll;
    private final TextView status;
    private final TextView clock;
    private final Widgets.IconView light;
    private final Widgets.IconView statusIcon;
    /** Below this width the status text gives way to a small icon (shown only when something's up). */
    private static final int WIDE_DP = 1000;
    /** Size of everything in the top bar, relative to the original design. */
    static final float BAR = 1.5f;
    private final ScrollView scroll;

    LovelaceScreen(DashboardActivity act, Map<String, Entity> states) {
        this.act = act;
        this.states = states;
        Context c = act;
        root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(c, 6 * BAR), 0, Ui.dp(c, 4 * BAR), 0);
        // The dashboard's name when several are chosen; tap to pick one (volume keys also switch).
        dashLabel = new FitLabel(c);
        dashLabel.setTextColor(Color.WHITE);
        dashLabel.setBackgroundDrawable(Widgets.pill(c, true, 14 * BAR));
        dashLabel.setTypeface(Typeface.DEFAULT_BOLD);
        dashLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15 * BAR);
        dashLabel.setSingleLine(true);
        dashLabel.setPadding(Ui.dp(c, 12 * BAR), Ui.dp(c, 5 * BAR), Ui.dp(c, 12 * BAR), Ui.dp(c, 5 * BAR));
        dashLabel.setVisibility(View.GONE);
        // The pill wraps its text; its slot decides how wide it may get (see updateDashLabel).
        labelSlot = new android.widget.FrameLayout(c);
        labelSlot.addView(dashLabel, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.LEFT | Gravity.CENTER_VERTICAL));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
        slp.rightMargin = Ui.dp(c, 6 * BAR);
        bar.addView(labelSlot, slp);
        dashLabel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (compact() && lv != null && viewCount() > 1) chooseView();
                else act.chooseDashboard();
            }
        });
        tabScroll = new HorizontalScrollView(c);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabs = new LinearLayout(c);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        tabScroll.addView(tabs);
        bar.addView(tabScroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        status = new TextView(c);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12 * BAR);
        status.setTextColor(0xFF444444);
        status.setSingleLine(true);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        status.setMaxWidth(Ui.dp(c, 260 * BAR));
        bar.addView(status);
        // On narrow screens: an icon instead of the text, only while working or when there's a problem.
        // Tapping it shows the full message.
        statusIcon = new Widgets.IconView(c);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(c, 30 * BAR), Ui.dp(c, 30 * BAR));
        il.leftMargin = Ui.dp(c, 4 * BAR);
        bar.addView(statusIcon, il);
        statusIcon.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { Toast.makeText(act, status.getText(), Toast.LENGTH_LONG).show(); }
        });
        status.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(android.text.Editable s) { refreshStatus(); }
        });
        // The time, updated once a minute by the activity. Tapping it forces a full e-ink refresh.
        clock = new TextView(c);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20 * BAR);
        clock.setTypeface(Typeface.DEFAULT_BOLD);
        clock.setTextColor(Color.BLACK);
        clock.setSingleLine(true);
        clock.setIncludeFontPadding(false);
        clock.setGravity(Gravity.CENTER_HORIZONTAL);
        // The clock with the tablet's battery under it: the bar has spare height, not spare width.
        LinearLayout clockCol = new LinearLayout(c);
        clockCol.setOrientation(LinearLayout.VERTICAL);
        clockCol.setGravity(Gravity.CENTER);
        clockCol.setPadding(Ui.dp(c, 10 * BAR), 0, Ui.dp(c, 2 * BAR), 0);
        clockCol.addView(clock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        battery = new Widgets.BatteryView(c, BAR);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bl.topMargin = Ui.dp(c, 2 * BAR);
        clockCol.addView(battery, bl);
        bar.addView(clockCol, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        clock.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { act.fullRefreshFromScreen(); }
        });
        // Tablet controls: front light (low <-> off) and Android's own settings.
        // The app drawer (Settings › App drawer), first so it sits right after the clock.
        apps = barButton(bar, "mdi:apps");
        apps.setVisibility(View.GONE);
        apps.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { act.openAppDrawer(); }
        });
        light = barButton(bar, "mdi:lightbulb-on-outline");
        Widgets.IconView device = barButton(bar, "mdi:cellphone-cog");
        Widgets.IconView refresh = barButton(bar, "mdi:refresh");
        Widgets.IconView settings = barButton(bar, "mdi:cog");
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 44 * BAR)));
        View line = new View(c);
        line.setBackgroundColor(Color.BLACK);
        root.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 1)));

        scroll = new ScrollView(c);
        scroll.setVerticalFadingEdgeEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setSmoothScrollingEnabled(false);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        refresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { act.refreshNow(); }
        });
        light.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { act.toggleFrontLight(); }
        });
        device.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { act.openDeviceSettings(); }
        });
        settings.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { act.openSettingsFromScreen(); }
        });
        refreshStatus();
    }

    /** Shows whether the front light is off (crossed-out bulb) or on at the low level. */
    void setLightOff(boolean off) {
        light.set(off ? "mdi:lightbulb-off-outline" : "mdi:lightbulb-on-outline", Color.BLACK, Widgets.IconView.CIRCLE_OUTLINE);
    }

    private Widgets.IconView apps;
    private final List<View> barButtons = new ArrayList<View>();

    /**
     * Shows or hides the app drawer button. Five buttons on a narrow screen are drawn a little
     * smaller, so the dashboard name keeps some room.
     */
    void setAppsButton(boolean on) {
        Lv.visible(apps, on);
        boolean small = on && compact();
        int size = Ui.dp(act, small ? 32 * BAR : 36 * BAR), gap = Ui.dp(act, small ? 4 * BAR : 6 * BAR);
        for (View b : barButtons) {
            LinearLayout.LayoutParams l = (LinearLayout.LayoutParams) b.getLayoutParams();
            if (l.width != size || l.leftMargin != gap) {
                l.width = size;
                l.height = size;
                l.leftMargin = gap;
                b.setLayoutParams(l);
            }
        }
    }

    private Widgets.IconView barButton(LinearLayout bar, String icon) {
        Widgets.IconView b = new Widgets.IconView(act);
        barButtons.add(b);
        b.set(icon, Color.BLACK, Widgets.IconView.CIRCLE_OUTLINE);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(Ui.dp(act, 36 * BAR), Ui.dp(act, 36 * BAR));
        l.leftMargin = Ui.dp(act, 6 * BAR);
        bar.addView(b, l);
        return b;
    }

    View view() { return root; }

    TextView statusView() { return status; }

    /** Wide screens show the status text; narrow ones show an icon only when it matters. */
    private void refreshStatus() {
        String t = status.getText().toString();
        boolean wide = widthDp() >= WIDE_DP;
        Lv.visible(status, wide);
        String icon = null;
        if (!wide && t.length() > 0 && !t.startsWith("Updated")) {
            boolean busy = t.startsWith("Refreshing") || t.startsWith("Connecting") || t.startsWith("Sending");
            icon = busy ? "mdi:timer-sand" : "mdi:alert-circle";
        }
        Lv.visible(statusIcon, icon != null);
        if (icon != null) statusIcon.set(icon, Color.BLACK, Widgets.IconView.PLAIN);
    }

    void setTime(String time) { Lv.set(clock, time); }

    private final Widgets.BatteryView battery;

    /** level 0-100 (or -1 to hide it); redraws only when something changed. */
    void setBattery(int level, boolean charging) { battery.set(level, charging); }

    // ------------------------------------------------------------------ building

    /** One view, built: its root view, cards and pop-ups. Kept so coming back to it is instant. */
    private static final class Built {
        final Lovelace from; // the parsed layout it was built from (a re-imported layout is a new object)
        final View content;
        final List<Cards.Card> cards = new ArrayList<Cards.Card>();
        final Map<String, JSONObject> popups = new HashMap<String, JSONObject>();

        Built(Lovelace from, View content) {
            this.from = from;
            this.content = content;
        }
    }

    /** How many built views to keep (least recently shown are dropped first); raised to fit all dashboards. */
    private int keepBuilt = 8;

    void keepAtLeast(int n) { keepBuilt = Math.max(keepBuilt, n); }
    /** (dashboard, view) -> built view. Old layouts' views are never hit again and age out. */
    private final java.util.LinkedHashMap<String, Built> built = new java.util.LinkedHashMap<String, Built>(16, 0.75f, true) {
        protected boolean removeEldestEntry(Map.Entry<String, Built> e) { return size() > keepBuilt; }
    };
    private String shownKey;

    private static String builtKey(Lovelace dashboard, int index) {
        return System.identityHashCode(dashboard) + ":" + index;
    }

    void show(Lovelace dashboard, int index) {
        final long t0 = android.os.SystemClock.uptimeMillis();
        lv = dashboard;
        Fmt.precision = lv.precision();
        Fmt.tempUnit = lv.tempUnit();
        viewIndex = Math.max(0, Math.min(index, lv.viewCount() - 1));
        String key = builtKey(lv, viewIndex);
        buildTabs();
        Built b = built.get(key);
        if (b != null && b.from != lv) b = null; // a different layout that happens to share the key
        if (b != null && key.equals(shownKey) && scroll.getChildCount() > 0 && scroll.getChildAt(0) == b.content) {
            update(); // already on screen
            return;
        }
        scroll.removeAllViews();
        final boolean reused = b != null;
        if (b == null && lv.viewCount() > 0) {
            List<Cards.Card> c = new ArrayList<Cards.Card>();
            Map<String, JSONObject> p = new HashMap<String, JSONObject>();
            b = new Built(lv, LvLayout.build(this, lv.view(viewIndex), c, p));
            b.cards.addAll(c);
            b.popups.putAll(p);
            built.put(key, b);
        }
        cards.clear();
        popups.clear();
        if (b != null) {
            cards.addAll(b.cards);
            popups.putAll(b.popups);
            scroll.addView(b.content);
        }
        shownKey = key;
        scroll.scrollTo(0, 0);
        update();
        // Timing, for `adb logcat -s EinkHA`: how long a view switch takes, built or reused.
        final String what = dashTitle + " › " + lv.viewTitle(viewIndex);
        final long ready = android.os.SystemClock.uptimeMillis();
        final android.view.ViewTreeObserver vto = root.getViewTreeObserver();
        vto.addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            public boolean onPreDraw() {
                android.view.ViewTreeObserver o = root.getViewTreeObserver();
                if (o.isAlive()) o.removeOnPreDrawListener(this);
                long now = android.os.SystemClock.uptimeMillis();
                android.util.Log.i("EinkHA", "\"" + what + "\" " + (reused ? "reused" : "built") + ": "
                        + (ready - t0) + " ms, on screen after " + (now - t0) + " ms");
                return true;
            }
        });
    }

    int viewIndex() { return viewIndex; }

    private String dashTitle = "";
    private int dashCount;

    /**
     * For the sleep picture: draws the dashboard name over its label as black text in a white
     * outlined pill. Drawn by hand because Android 4.2 leaves this label's text (two lines,
     * ellipsized) out when the screen is drawn into a picture.
     */
    final SleepPicture.Overlay labelOverlay = new SleepPicture.Overlay() {
        public void draw(android.graphics.Canvas cv, View root) {
            if (dashLabel.getVisibility() != View.VISIBLE || dashLabel.getWidth() == 0) return;
            int x = 0, y = 0;
            View v = dashLabel;
            while (v != null && v != root) {
                x += v.getLeft() - v.getScrollX();
                y += v.getTop() - v.getScrollY();
                if (!(v.getParent() instanceof View)) return; // not inside root
                v = (View) v.getParent();
            }
            if (v != root) return;
            int w = dashLabel.getWidth(), h = dashLabel.getHeight();
            android.graphics.drawable.GradientDrawable pill = Widgets.pill(act, false, 14 * BAR);
            pill.setBounds(x, y, x + w, y + h);
            pill.draw(cv);

            android.text.TextPaint p = new android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            p.setColor(Color.BLACK);
            p.setTypeface(Typeface.DEFAULT_BOLD);
            p.setTextSize(dashLabel.getTextSize());
            p.setTextAlign(android.graphics.Paint.Align.CENTER);
            String[] lines = dashLabel.getText().toString().split("\n");
            int avail = w - dashLabel.getPaddingLeft() - dashLabel.getPaddingRight();
            android.graphics.Paint.FontMetrics fm = p.getFontMetrics();
            float lineH = fm.descent - fm.ascent;
            float top = y + (h - lineH * lines.length) / 2f - fm.ascent;
            for (int i = 0; i < lines.length; i++) {
                CharSequence t = android.text.TextUtils.ellipsize(lines[i], p, avail, android.text.TextUtils.TruncateAt.END);
                cv.drawText(t.toString(), x + w / 2f, top + i * lineH, p);
            }
        }
    };

    /**
     * A label as wide as its text, up to the space it's given. Each line is shortened with "..." on
     * its own, so a long dashboard name never pushes the view's name off its second line.
     */
    static final class FitLabel extends TextView {
        private String full = "";

        FitLabel(Context c) { super(c); }

        void setFull(String s) {
            if (s == null) s = "";
            if (s.equals(full)) return;
            full = s;
            setText(s);
            requestLayout();
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int avail = Integer.MAX_VALUE;
            if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) avail = MeasureSpec.getSize(widthSpec);
            avail = Math.min(avail, getMaxWidth()) - getCompoundPaddingLeft() - getCompoundPaddingRight() - 2;
            String fit = full;
            if (avail > 0 && avail < Integer.MAX_VALUE / 2) {
                StringBuilder sb = new StringBuilder();
                for (String line : full.split("\n", -1)) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(android.text.TextUtils.ellipsize(line, getPaint(), avail, android.text.TextUtils.TruncateAt.END));
                }
                fit = sb.toString();
            }
            if (!fit.contentEquals(getText())) setText(fit);
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    void setDashboard(String title, int count) {
        dashTitle = title;
        dashCount = count;
        updateDashLabel();
    }

    /** Narrow screens (portrait on a 6" tablet): one "Dashboard · View" button instead of a row of tabs. */
    private boolean compact() { return widthDp() < 700; }

    private void updateDashLabel() {
        boolean compact = compact();
        int views = viewCount();
        String text = dashTitle;
        boolean twoLines = compact && views > 1 && lv != null;
        if (twoLines) text = (dashCount > 1 ? dashTitle + "\n" : "") + lv.viewTitle(viewIndex);
        // Compact: dashboard and view on two smaller lines, so both fit next to the clock and buttons.
        dashLabel.setSingleLine(!twoLines);
        dashLabel.setMaxLines(twoLines ? 2 : 1);
        dashLabel.setGravity(Gravity.CENTER);
        dashLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, twoLines && dashCount > 1 ? 15 : 15 * BAR);
        dashLabel.setPadding(Ui.dp(act, 12 * BAR), Ui.dp(act, twoLines ? 3 : 5 * BAR), Ui.dp(act, 12 * BAR),
                Ui.dp(act, twoLines ? 3 : 5 * BAR));
        // Narrow screens have no tabs: the pill may use all the space the clock and buttons leave,
        // growing with its text and shortening it with "..." only if it still doesn't fit.
        // Wide screens: the tabs share the bar, so the pill is capped.
        LinearLayout.LayoutParams sl = (LinearLayout.LayoutParams) labelSlot.getLayoutParams();
        int want = compact ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
        float weight = compact ? 1f : 0f;
        if (sl.width != want || sl.weight != weight) {
            sl.width = want;
            sl.weight = weight;
            labelSlot.setLayoutParams(sl);
        }
        Lv.visible(tabScroll, !compact);
        dashLabel.setMaxWidth(compact ? Integer.MAX_VALUE : Ui.dp(act, Math.max(90, widthDp() / 3)));
        dashLabel.setFull(text);
        Lv.visible(dashLabel, dashCount > 1 || (compact && views > 1));
    }

    /** The compact button's menu: this dashboard's views, then the other dashboards. */
    private void chooseView() {
        final List<Integer> vis = visibleViews();
        final int other = dashCount > 1 ? 1 : 0;
        String[] items = new String[vis.size() + other];
        for (int i = 0; i < vis.size(); i++) {
            items[i] = (vis.get(i) == viewIndex ? "\u2713 " : "    ") + lv.viewTitle(vis.get(i));
        }
        if (other > 0) items[vis.size()] = "    Other dashboard\u2026";
        AlertDialog d = new AlertDialog.Builder(act, AlertDialog.THEME_HOLO_LIGHT)
                .setTitle(dashCount > 1 ? dashTitle : "View")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        if (which >= vis.size()) {
                            act.chooseDashboard();
                        } else if (vis.get(which) != viewIndex) {
                            closePopup();
                            show(lv, vis.get(which));
                            act.layoutChanged();
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
        Ui.noDim(d);
    }

    private List<Integer> visibleViews() {
        List<Integer> out = new ArrayList<Integer>();
        if (lv == null) return out;
        for (int i = 0; i < lv.viewCount(); i++) {
            JSONObject v = lv.view(i);
            if (v.optBoolean("subview", false) || (v.opt("visible") instanceof Boolean && !v.optBoolean("visible"))) continue;
            out.add(i);
        }
        return out;
    }

    int viewCount() { return visibleViews().size(); }

    /** Shows the first (or last) view, coming back from the app drawer. */
    void showEdgeView(boolean last) {
        List<Integer> vis = visibleViews();
        if (vis.isEmpty() || lv == null) return;
        int v = last ? vis.get(vis.size() - 1) : vis.get(0);
        if (v == viewIndex) return;
        closePopup();
        show(lv, v);
        act.layoutChanged();
    }

    /** Next/previous view of this dashboard (wraps around). */
    void stepView(int dir) {
        List<Integer> vis = visibleViews();
        if (vis.size() < 2) return;
        int pos = Math.max(0, vis.indexOf(viewIndex));
        int next = vis.get(((pos + dir) % vis.size() + vis.size()) % vis.size());
        closePopup();
        show(lv, next);
        act.layoutChanged();
    }

    private void buildTabs() {
        tabs.removeAllViews();
        updateDashLabel();
        List<Integer> visible = visibleViews();
        if (visible.size() < 2 || compact()) return; // compact: the label button lists the views
        for (final int i : visible) {
            JSONObject v = lv.view(i);
            boolean sel = i == viewIndex;
            String title = v.optString("title", "");
            String icon = v.optString("icon", "");
            View tab;
            if (title.length() == 0 && icon.length() > 0) {
                Widgets.IconView iv = new Widgets.IconView(act);
                iv.set(icon, Color.BLACK, sel ? Widgets.IconView.CIRCLE_GREY : Widgets.IconView.PLAIN);
                tab = iv;
                tabs.addView(iv, new LinearLayout.LayoutParams(Ui.dp(act, 40 * BAR), Ui.dp(act, 36 * BAR)));
            } else {
                TextView t = new TextView(act);
                t.setText(title.length() > 0 ? title : lv.viewTitle(i));
                t.setTextColor(Color.BLACK);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16 * BAR);
                t.setPadding(Ui.dp(act, 10 * BAR), Ui.dp(act, 6 * BAR), Ui.dp(act, 10 * BAR), Ui.dp(act, 6 * BAR));
                if (sel) {
                    t.setTypeface(Typeface.DEFAULT_BOLD);
                    t.setPaintFlags(t.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
                }
                tab = t;
                tabs.addView(t);
            }
            tab.setOnClickListener(new View.OnClickListener() {
                public void onClick(View x) {
                    if (i != viewIndex) {
                        show(lv, i);
                        act.layoutChanged();
                    }
                }
            });
        }
    }

    // ------------------------------------------------------------------ data

    // ------------------------------------------------------------------ building ahead (preload)

    /** True if this view of this layout is built and kept. */
    boolean isBuilt(Lovelace dashboard, int index) {
        Built b = built.get(builtKey(dashboard, index));
        return b != null && b.from == dashboard;
    }

    /**
     * Builds a view without showing it, so switching to it later is instant. UI thread; the view on
     * screen is left alone. Returns false if it was already built (or there's nothing to build).
     */
    boolean prebuild(Lovelace dashboard, int index, String dashName) {
        if (dashboard == null || dashboard.viewCount() == 0) return false;
        index = Math.max(0, Math.min(index, dashboard.viewCount() - 1));
        if (isBuilt(dashboard, index)) return false;
        long t0 = android.os.SystemClock.uptimeMillis();
        List<Cards.Card> c = new ArrayList<Cards.Card>();
        Map<String, JSONObject> p = new HashMap<String, JSONObject>();
        Built b = new Built(dashboard, LvLayout.build(this, dashboard.view(index), c, p));
        b.cards.addAll(c);
        b.popups.putAll(p);
        String key = builtKey(dashboard, index);
        built.put(key, b);
        if (shownKey != null) built.get(shownKey); // keep the view on screen the most recently used
        for (Cards.Card k : b.cards) refresh(k);
        long built = android.os.SystemClock.uptimeMillis() - t0;
        // Measure and lay it out now, at the width it will have on screen: the first showing then
        // doesn't have to size every card and text first (that took ~400 ms on the tablet).
        int w = scroll.getWidth() - scroll.getPaddingLeft() - scroll.getPaddingRight();
        if (w <= 0) w = act.getResources().getDisplayMetrics().widthPixels;
        b.content.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        b.content.layout(0, 0, b.content.getMeasuredWidth(), b.content.getMeasuredHeight());
        android.util.Log.i("EinkHA", "\"" + dashName + " › " + dashboard.viewTitle(index) + "\" built ahead: "
                + built + " ms, measured: " + (android.os.SystemClock.uptimeMillis() - t0 - built) + " ms");
        return true;
    }

    /** What a built (not necessarily shown) view needs fetched: entities, templates... */
    Lv.Needs needsOf(Lovelace dashboard, int index) {
        Lv.Needs n = new Lv.Needs();
        Built b = built.get(builtKey(dashboard, index));
        if (b != null && b.from == dashboard) for (Cards.Card c : b.cards) collect(c, n);
        return n;
    }

    /** Refreshes a built view's cards from the current states (after a background fetch). UI thread. */
    void refreshBuilt(Lovelace dashboard, int index) {
        Built b = built.get(builtKey(dashboard, index));
        if (b != null && b.from == dashboard && !builtKey(dashboard, index).equals(shownKey)) {
            for (Cards.Card k : b.cards) refresh(k);
        }
    }

    Lv.Needs needs() {
        Lv.Needs n = new Lv.Needs();
        for (Cards.Card c : cards) collect(c, n);
        for (Cards.Card c : popupCards) collect(c, n);
        return n;
    }

    private static void collect(Cards.Card c, Lv.Needs n) {
        c.needs(n); // cards add their children's needs themselves
    }

    void update() {
        for (Cards.Card c : cards) refresh(c);
        for (Cards.Card c : popupCards) refresh(c);
    }

    private void refresh(Cards.Card c) {
        View v = c.view();
        boolean vis = c.visible();
        Lv.visible(v, vis);
        if (!vis) return;
        c.update();
        for (Cards.Card k : c.children()) refresh(k);
    }

    /** False once HA refused templates (the token isn't an admin's): then they aren't asked for again. */
    boolean templatesAllowed() { return !templatesDenied; }

    void templatesRefused() { templatesDenied = true; }

    /** Templates rendered elsewhere (the combined request). */
    void putTemplates(Map<String, String> rendered, Lv.Needs n) {
        for (String k : n.templates.keySet()) {
            String v = rendered.get(k);
            if (v != null) templates.put(k, v);
        }
    }

    /** Runs on the background thread after states are fetched. templates: also render the templates. */
    void fetchExtras(HaClient client, Lv.Needs n, String url, String token, boolean insecure, boolean doTemplates) {
        long now = System.currentTimeMillis();
        if (doTemplates && !templatesDenied) {
            for (Map.Entry<String, Object[]> t : n.templates.entrySet()) {
                try {
                    templates.put(t.getKey(), client.renderTemplate((String) t.getValue()[0], (JSONObject) t.getValue()[1]));
                } catch (HaClient.HttpError e) {
                    if (e.code == 401 || e.code == 403) templatesDenied = true;
                    templates.put(t.getKey(), "");
                } catch (Exception ignored) {
                    // Keep the previous value.
                }
            }
        }
        for (Map.Entry<String, Integer> hItem : n.history.entrySet()) {
            String key = "h:" + hItem.getKey() + ":" + hItem.getValue();
            if (stale(key, now, HISTORY_MS)) {
                try {
                    int code = hItem.getValue();
                    history.put(hItem.getKey(), client.history(hItem.getKey(), code / 100, Math.max(1, code % 100)));
                    fetchedAt.put(key, now);
                } catch (Exception ignored) {}
            }
        }
        List<String> dueStats = new ArrayList<String>();
        for (String k : n.statistics) if (stale("s:" + k, now, STATS_MS)) dueStats.add(k);
        List<String> dueForecasts = new ArrayList<String>();
        for (String id : n.forecasts.keySet()) if (stale("f:" + id, now, FORECAST_MS)) dueForecasts.add(id);
        if (!dueStats.isEmpty()) {
            try {
                HaSocket ws = HaSocket.open(url, token, insecure);
                try {
                    for (String k : dueStats) {
                        String[] p = k.split("\\|");
                        if (p.length < 4) continue;
                        Lv.Stats st = ws.statistics(p[0], p[1], Integer.parseInt(p[2]), p[3]);
                        if (st != null) stats.put(k, st);
                        fetchedAt.put("s:" + k, now);
                    }
                } finally {
                    ws.close();
                }
            } catch (Exception ignored) {}
        }
        if (!dueForecasts.isEmpty()) {
            try {
                HaSocket ws = HaSocket.open(url, token, insecure);
                try {
                    for (String id : dueForecasts) {
                        JSONArray f = ws.forecast(id, n.forecasts.get(id));
                        if (f != null) forecasts.put(id, f);
                        fetchedAt.put("f:" + id, now);
                    }
                } finally {
                    ws.close();
                }
            } catch (Exception ignored) {}
        }
        int maxPx = Ui.dp(act, 500);
        for (String img : n.images) {
            boolean camera = img.contains("/api/camera_proxy/");
            if (stale("i:" + img, now, camera ? CAMERA_MS : IMAGE_MS)) {
                try {
                    Bitmap b = client.bitmap(img, maxPx);
                    if (b != null) images.put(img, b);
                    fetchedAt.put("i:" + img, now);
                } catch (Exception ignored) {}
            }
        }
    }

    private boolean stale(String key, long now, long maxAge) {
        Long t = fetchedAt.get(key);
        return t == null || now - t > maxAge;
    }

    // ------------------------------------------------------------------ Lv.Host

    public Context ctx() { return act; }

    public Entity state(String id) { return id == null || id.length() == 0 ? null : states.get(id); }

    public String template(String tpl, JSONObject vars) { return templates.get(Lv.key(tpl, vars)); }

    public float[] history(String id) { return history.get(id); }

    public JSONArray forecast(String id) { return forecasts.get(id); }

    public Lv.Stats statistics(String key) { return stats.get(key); }

    public Bitmap image(String url) { return images.get(url); }

    public Lovelace dashboard() { return lv; }

    public float scale() { return act.textScale(); }

    public int widthDp() { return act.getResources().getConfiguration().screenWidthDp; }

    public void call(String domain, String service, JSONObject data) { act.call(domain, service, data); }

    public void action(JSONObject cfg, String entityId, String fallback) {
        String a = cfg == null ? "" : cfg.optString("action", "");
        if (a.length() == 0) a = fallback;
        if (cfg != null && cfg.optString("entity", "").length() > 0) entityId = cfg.optString("entity");
        if ("none".equals(a)) return;
        final String action = a, id = entityId == null ? "" : entityId;
        final JSONObject conf = cfg;
        Object confirmation = cfg == null ? null : cfg.opt("confirmation");
        if (confirmation != null && !Boolean.FALSE.equals(confirmation)) {
            String text = confirmation instanceof JSONObject ? ((JSONObject) confirmation).optString("text", "") : "";
            AlertDialog d = new AlertDialog.Builder(act, AlertDialog.THEME_HOLO_LIGHT)
                    .setMessage(text.length() > 0 ? text : "Are you sure?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Yes", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface dialog, int which) { run(action, conf, id); }
                    })
                    .show();
            Ui.noDim(d);
            return;
        }
        run(action, conf, id);
    }

    private void run(String action, JSONObject cfg, String id) {
        switch (action) {
            case "more-info":
                if (id.length() > 0) act.showDetail(id);
                break;
            case "toggle":
                toggle(id);
                break;
            case "call-service":
            case "perform-action": {
                String svc = cfg.optString("perform_action", cfg.optString("service", ""));
                int dot = svc.indexOf('.');
                if (dot <= 0) break;
                JSONObject data = new JSONObject();
                merge(data, cfg.optJSONObject("data"));
                merge(data, cfg.optJSONObject("service_data"));
                merge(data, cfg.optJSONObject("target"));
                act.call(svc.substring(0, dot), svc.substring(dot + 1), data);
                break;
            }
            case "navigate":
                navigate(cfg == null ? "" : cfg.optString("navigation_path", ""));
                break;
            case "url":
                Toast.makeText(act, "Links can't be opened on this dashboard", Toast.LENGTH_SHORT).show();
                break;
            default:
                break; // assist, fire-dom-event...: not available here
        }
    }

    private static void merge(JSONObject into, JSONObject from) {
        if (from == null) return;
        Iterator<String> it = from.keys();
        while (it.hasNext()) {
            String k = it.next();
            try {
                into.put(k, from.get(k));
            } catch (JSONException ignored) {}
        }
    }

    private void toggle(String id) {
        int dot = id.indexOf('.');
        if (dot <= 0) return;
        String d = id.substring(0, dot);
        Entity e = states.get(id);
        JSONObject data = Lv.data(id);
        switch (d) {
            case "lock":
                act.call(d, e != null && "locked".equals(e.state) ? "unlock" : "lock", data);
                break;
            case "cover":
            case "valve":
                act.call(d, "toggle", data);
                break;
            case "scene":
            case "script":
                act.call(d, "turn_on", data);
                break;
            case "button":
            case "input_button":
                act.call(d, "press", data);
                break;
            case "media_player":
                act.call(d, "toggle", data);
                break;
            default:
                act.call("homeassistant", "toggle", data);
        }
    }

    private void navigate(String path) {
        if (path.length() == 0) return;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        if (path.startsWith("#")) {
            openPopup(path);
            return;
        }
        int hash = path.indexOf('#');
        String popupHash = hash >= 0 ? path.substring(hash) : null;
        if (hash >= 0) path = path.substring(0, hash);
        String[] parts = path.split("/");
        String last = parts.length > 0 ? parts[parts.length - 1] : "";
        int idx = lv == null ? -1 : lv.findView(last);
        if (idx >= 0) {
            if (idx != viewIndex) {
                show(lv, idx);
                act.layoutChanged();
            }
            if (popupHash != null) openPopup(popupHash);
        } else if (popupHash != null) {
            openPopup(popupHash);
        } else {
            Toast.makeText(act, "Only views of this dashboard can be opened", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------ Bubble pop-ups

    private void openPopup(String hash) {
        JSONObject p = popups.get(hash);
        if (p == null) {
            Toast.makeText(act, "Pop-up " + hash + " is not on this view", Toast.LENGTH_SHORT).show();
            return;
        }
        if (popup != null) popup.dismiss();
        Context c = act;
        JSONObject header = p.optJSONObject("header");
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundDrawable(Widgets.cardBackground(c, true, false));
        int pad = Ui.dp(c, 12);
        box.setPadding(pad, pad, pad, pad);

        LinearLayout head = new LinearLayout(c);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        String ic = header.optString("icon", "");
        if (ic.length() > 0) {
            Widgets.IconView iv = new Widgets.IconView(c);
            iv.set(ic, Color.BLACK, Widgets.IconView.CIRCLE_GREY);
            head.addView(iv, new LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40)));
        }
        TextView title = new TextView(c);
        String name = header.optString("name", "");
        Entity he = state(header.optString("entity", ""));
        if (name.length() == 0 && he != null) name = he.name();
        title.setText(name);
        title.setTextColor(Color.BLACK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20 * scale());
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tl.leftMargin = Ui.dp(c, 10);
        head.addView(title, tl);
        Widgets.IconView close = new Widgets.IconView(c);
        close.set("mdi:close", Color.BLACK, Widgets.IconView.CIRCLE_OUTLINE);
        head.addView(close, new LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40)));
        box.addView(head);

        ScrollView sv = new ScrollView(c);
        sv.setVerticalFadingEdgeEnabled(false);
        LinearLayout list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        popupCards.clear();
        JSONArray cs = p.optJSONArray("cards");
        if (cs != null) {
            for (int i = 0; i < cs.length(); i++) {
                Cards.Card card = Cards.create(cs.optJSONObject(i), this);
                popupCards.add(card);
                list.addView(card.view(), LvLayout.matchWrap(c, 10));
            }
        }
        sv.addView(list);
        box.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final Dialog d = new Dialog(c);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        FrameLayout outer = new FrameLayout(c);
        outer.addView(box, new FrameLayout.LayoutParams(
                Math.min(Ui.dp(c, 520), c.getResources().getDisplayMetrics().widthPixels - Ui.dp(c, 24)),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        d.setContentView(outer);
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        close.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { d.dismiss(); }
        });
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface dialog) {
                popupCards.clear();
                if (popup == d) popup = null;
            }
        });
        popup = d;
        update();
        d.show();
        Ui.noDim(d);
        act.refreshNow(); // fetch the pop-up's entities
    }

    void closePopup() {
        if (popup != null) popup.dismiss();
    }
}
