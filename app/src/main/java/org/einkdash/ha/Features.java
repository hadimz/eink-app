package org.einkdash.ha;

import android.graphics.Color;
import android.os.Handler;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Tile-card features (the control row under a tile), also used by thermostat cards. */
final class Features {
    private Features() {}

    abstract static class Feature {
        final JSONObject f;
        final Cards.Card card;
        final String id;
        private View view;

        Feature(JSONObject f, Cards.Card card, String id) {
            this.f = f == null ? new JSONObject() : f;
            this.card = card;
            this.id = id;
        }

        abstract View build();

        abstract void update(Entity e);

        final View view() {
            if (view == null) view = build();
            return view;
        }

        String domain() { int d = id.indexOf('.'); return d > 0 ? id.substring(0, d) : ""; }

        void call(String service, Object... kv) { card.h.call(domain(), service, Lv.data(id, kv)); }
    }

    static Feature create(JSONObject f, Cards.Card card, String entityId) {
        if (f == null) return null;
        switch (f.optString("type")) {
            case "toggle": return new Toggle(f, card, entityId);
            case "cover-open-close": return new Buttons(f, card, entityId, new String[][]{
                    {"mdi:arrow-up", "open_cover"}, {"mdi:stop", "stop_cover"}, {"mdi:arrow-down", "close_cover"}});
            case "cover-tilt": return new Buttons(f, card, entityId, new String[][]{
                    {"mdi:arrow-top-right", "open_cover_tilt"}, {"mdi:stop", "stop_cover_tilt"}, {"mdi:arrow-bottom-left", "close_cover_tilt"}});
            case "cover-position-favorite": return new Favorite(f, card, entityId, false);
            case "cover-tilt-favorite":
            case "cover-tilt-position-favorite": return new Favorite(f, card, entityId, true);
            case "cover-position": return new Slider(f, card, entityId, "current_position", "set_cover_position", "position");
            case "cover-tilt-position": return new Slider(f, card, entityId, "current_tilt_position", "set_cover_tilt_position", "tilt_position");
            case "light-brightness": return new Slider(f, card, entityId, "brightness", "turn_on", "brightness_pct");
            case "fan-speed": return new Slider(f, card, entityId, "percentage", "set_percentage", "percentage");
            case "media-player-volume-slider": return new Slider(f, card, entityId, "volume_level", "volume_set", "volume_level");
            case "target-temperature": return stepper(card, entityId, "temperature", 22);
            case "target-humidity": return stepper(card, entityId, "humidity", 22);
            case "numeric-input": return stepper(card, entityId, "value", 22);
            case "climate-hvac-modes": return new Modes(f, card, entityId, "hvac_modes", "set_hvac_mode", "hvac_mode", true);
            case "water-heater-operation-modes": return new Modes(f, card, entityId, "operation_list", "set_operation_mode", "operation_mode", false);
            case "climate-preset-modes":
            case "fan-preset-modes": return new Pick(f, card, entityId, "preset_modes", "preset_mode", "set_preset_mode", "preset_mode");
            case "climate-fan-modes": return new Pick(f, card, entityId, "fan_modes", "fan_mode", "set_fan_mode", "fan_mode");
            case "climate-swing-modes": return new Pick(f, card, entityId, "swing_modes", "swing_mode", "set_swing_mode", "swing_mode");
            case "select-options": return new Pick(f, card, entityId, "options", null, "select_option", "option");
            case "vacuum-commands": return new Buttons(f, card, entityId, new String[][]{
                    {"mdi:play", "start"}, {"mdi:pause", "pause"}, {"mdi:stop", "stop"}, {"mdi:home-map-marker", "return_to_base"}});
            case "lawn-mower-commands": return new Buttons(f, card, entityId, new String[][]{
                    {"mdi:play", "start_mowing"}, {"mdi:pause", "pause"}, {"mdi:home-import-outline", "dock"}});
            case "lock-commands": return new Buttons(f, card, entityId, new String[][]{
                    {"mdi:lock", "lock"}, {"mdi:lock-open-variant", "unlock"}});
            case "valve-open-close": return new Buttons(f, card, entityId, new String[][]{
                    {"mdi:valve-open", "open_valve"}, {"mdi:stop", "stop_valve"}, {"mdi:valve-closed", "close_valve"}});
            case "counter-actions": return new Buttons(f, card, entityId, new String[][]{
                    {"mdi:minus", "decrement"}, {"mdi:restore", "reset"}, {"mdi:plus", "increment"}});
            case "media-player-playback": return new Buttons(f, card, entityId, new String[][]{
                    {"mdi:skip-previous", "media_previous_track"}, {"mdi:play-pause", "media_play_pause"}, {"mdi:skip-next", "media_next_track"}});
            default: return null;
        }
    }

    // ------------------------------------------------------------------ shared pieces

    /** A round icon button calling domain.service on the entity. */
    static Widgets.IconView iconButton(final Cards.Card card, String icon, final String domain, final String service, final String entityId) {
        Widgets.IconView b = new Widgets.IconView(card.c);
        b.set(icon, Color.BLACK, Widgets.IconView.CIRCLE_OUTLINE);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if ("toggle".equals(service)) card.h.action(null, entityId, "toggle");
                else card.h.call(domain, service, Lv.data(entityId));
            }
        });
        return b;
    }

    /** A pill-outlined segment that can be "selected" (filled black). */
    static final class Segment extends LinearLayout {
        final Widgets.IconView icon;
        final TextView label;
        private final String iconName;
        private Boolean selected;

        Segment(Cards.Card card, String iconName, String text) {
            super(card.c);
            this.iconName = iconName;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER);
            icon = new Widgets.IconView(card.c);
            label = new TextView(card.c);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, card.sp(14));
            label.setSingleLine(true);
            if (iconName != null) addView(icon, new LayoutParams(card.dp(22), card.dp(22)));
            if (text != null) {
                LayoutParams l = new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (iconName != null) l.leftMargin = card.dp(4);
                addView(label, l);
                label.setText(text);
            }
            setSelectedState(false, card);
        }

        void setSelectedState(boolean on, Cards.Card card) {
            if (selected != null && selected == on) return;
            selected = on;
            setBackgroundDrawable(Widgets.pill(card.c, on, 10));
            label.setTextColor(on ? Color.WHITE : Color.BLACK);
            icon.set(iconName, on ? Color.WHITE : Color.BLACK, Widgets.IconView.PLAIN);
        }
    }

    static LinearLayout segmentRow(Cards.Card card, List<Segment> segs) { return segmentRow(card, segs, 6); }

    static LinearLayout segmentRow(Cards.Card card, List<Segment> segs, float gapDp) {
        LinearLayout r = new LinearLayout(card.c);
        r.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < segs.size(); i++) {
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i > 0) l.leftMargin = card.dp(gapDp);
            r.addView(segs.get(i), l);
        }
        return r;
    }

    static Segment segment(Cards.Card card, String icon, String text) {
        return new Segment(card, icon, text);
    }

    // ------------------------------------------------------------------ toggle

    static final class Toggle extends Feature {
        private Segment off, on;

        Toggle(JSONObject f, Cards.Card card, String id) { super(f, card, id); }

        @Override View build() {
            List<Segment> s = new ArrayList<Segment>();
            off = segment(card, "mdi:power-off", null);
            on = segment(card, "mdi:power", null);
            s.add(off);
            s.add(on);
            off.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { card.h.call("homeassistant", "turn_off", Lv.data(id)); }
            });
            on.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { card.h.call("homeassistant", "turn_on", Lv.data(id)); }
            });
            return segmentRow(card, s);
        }

        @Override void update(Entity e) {
            boolean isOn = e != null && Fmt.isActive(e);
            on.setSelectedState(isOn, card);
            off.setSelectedState(!isOn, card);
        }
    }

    // ------------------------------------------------------------------ fixed buttons

    static final class Buttons extends Feature {
        private final String[][] spec;

        Buttons(JSONObject f, Cards.Card card, String id, String[][] spec) {
            super(f, card, id);
            this.spec = spec;
        }

        @Override View build() {
            List<Segment> s = new ArrayList<Segment>();
            for (final String[] b : spec) {
                Segment seg = segment(card, b[0], null);
                seg.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) { call(b[1]); }
                });
                s.add(seg);
            }
            return segmentRow(card, s);
        }

        @Override void update(Entity e) {}
    }

    // ------------------------------------------------------------------ favorite cover position

    /**
     * cover-position-favorite / cover-tilt-favorite: one button per favorite position saved in HA
     * ("25%", "50%"...), the current position highlighted. Like HA: without saved favorites it
     * offers 0/25/75/100%, and an explicitly empty list shows nothing.
     */
    static final class Favorite extends Feature {
        static final int[] DEFAULTS = {0, 25, 75, 100};
        private final boolean tilt;
        private final List<Object[]> segs = new ArrayList<Object[]>(); // {position, Segment}

        Favorite(JSONObject f, Cards.Card card, String id, boolean tilt) {
            super(f, card, id);
            this.tilt = tilt;
        }

        private List<Integer> positions() {
            Lovelace lv = card.h.dashboard();
            JSONArray saved = lv == null ? null : lv.favorites(id, tilt);
            List<Integer> out = new ArrayList<Integer>();
            if (saved == null) {
                for (int p : DEFAULTS) out.add(p);
                return out;
            }
            for (int i = 0; i < saved.length(); i++) {
                double v = saved.optDouble(i, Double.NaN);
                if (Double.isNaN(v)) continue;
                int p = (int) Math.round(Math.max(0, Math.min(100, v)));
                if (!out.contains(p)) out.add(p);
            }
            return out;
        }

        @Override View build() {
            List<Segment> s = new ArrayList<Segment>();
            List<Integer> positions = positions();
            // The tile's own width (its share of the 12 columns), not the screen's: in a third-width
            // tile five "100%" buttons don't fit, so narrow buttons drop the "%" and sit closer.
            int cols = card.cfg.has("grid_options") ? Lv.gridSize(card.cfg, 6, 0)[0] : card.cfg.optInt("_columns", 6);
            float tileDp = card.h.widthDp() * Math.max(1, Math.min(12, cols)) / 12f - 24;
            // Inline (next to the name): a wide tile gives the buttons about 2/3 of its width, a narrow one 130 dp.
            if ("inline".equals(card.cfg.optString("features_position")) && !card.cfg.optBoolean("vertical", false)) {
                tileDp = cols >= 8 ? tileDp * 0.62f : 130;
            }
            int max = Math.max(1, (int) (tileDp / 26));
            int n = Math.min(positions.size(), max);
            float per = n == 0 ? 0 : tileDp / n;
            boolean compact = per < 44;
            for (int i = 0; i < n; i++) {
                final int p = positions.get(i);
                Segment seg = segment(card, null, compact ? String.valueOf(p) : p + "%");
                if (compact) seg.label.setTextSize(TypedValue.COMPLEX_UNIT_SP, card.sp(per < 32 ? 12 : 13));
                seg.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        if (tilt) call("set_cover_tilt_position", "tilt_position", p);
                        else call("set_cover_position", "position", p);
                    }
                });
                s.add(seg);
                segs.add(new Object[]{p, seg});
            }
            LinearLayout row = segmentRow(card, s, compact ? 3 : 6);
            if (s.isEmpty()) row.setVisibility(View.GONE);
            return row;
        }

        @Override void update(Entity e) {
            long cur = e == null ? -1 : Math.round(e.num(tilt ? "current_tilt_position" : "current_position", -1));
            for (Object[] o : segs) ((Segment) o[1]).setSelectedState(((Integer) o[0]) == cur, card);
        }
    }

    // ------------------------------------------------------------------ slider

    static final class Slider extends Feature {
        private final String attr, service, key;
        private Widgets.BarSlider bar;

        Slider(JSONObject f, Cards.Card card, String id, String attr, String service, String key) {
            super(f, card, id);
            this.attr = attr;
            this.service = service;
            this.key = key;
        }

        @Override View build() {
            bar = new Widgets.BarSlider(card.c);
            bar.setListener(new Widgets.BarSlider.Listener() {
                public void onSet(int v) {
                    Object value = "volume_level".equals(key) ? (Object) (v / 100.0) : (Object) v;
                    call(service, key, value);
                }
            });
            return bar;
        }

        @Override void update(Entity e) {
            if (e == null) return;
            double v = e.num(attr, 0);
            int pct;
            if ("brightness".equals(attr)) pct = "on".equals(e.state) ? (int) Math.round(v * 100 / 255) : 0;
            else if ("volume_level".equals(attr)) pct = (int) Math.round(v * 100);
            else pct = (int) Math.round(v);
            bar.setValue(pct);
        }
    }

    // ------------------------------------------------------------------ - value +

    static Stepper stepper(Cards.Card card, String id, String attr, float textSp) {
        return new Stepper(new JSONObject(), card, id, attr, textSp);
    }

    /** "-  21 °C  +". Taps add up locally; the service is called once taps stop for a moment. */
    static final class Stepper extends Feature {
        private final String attr;
        private final float textSp;
        private final Handler debounce = new Handler();
        private TextView label;
        private double pending = Double.NaN;
        private long pendingUntil;

        Stepper(JSONObject f, Cards.Card card, String id, String attr, float textSp) {
            super(f, card, id);
            this.attr = attr;
            this.textSp = textSp;
        }

        @Override View build() {
            LinearLayout r = new LinearLayout(card.c);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER);
            int size = textSp > 30 ? card.dp(56) : card.dp(40);
            Widgets.IconView minus = new Widgets.IconView(card.c);
            minus.set("mdi:minus", Color.BLACK, Widgets.IconView.CIRCLE_OUTLINE);
            Widgets.IconView plus = new Widgets.IconView(card.c);
            plus.set("mdi:plus", Color.BLACK, Widgets.IconView.CIRCLE_OUTLINE);
            label = card.text(textSp, true);
            label.setGravity(Gravity.CENTER);
            r.addView(minus, new LinearLayout.LayoutParams(size, size));
            r.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            r.addView(plus, new LinearLayout.LayoutParams(size, size));
            minus.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { step(-1); }
            });
            plus.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { step(1); }
            });
            return r;
        }

        private String key() { return "value".equals(attr) ? "state" : attr; }

        private double current(Entity e) {
            if (e == null) return Double.NaN;
            return "value".equals(attr) ? Fmt.parseDouble(e.state) : e.num(attr, Double.NaN);
        }

        private double stepSize(Entity e) {
            if ("value".equals(attr)) return e.num("step", 1);
            if ("humidity".equals(attr)) return 1;
            String unit = e.attr("temperature_unit");
            return e.num("target_temp_step", "°F".equals(unit) ? 1 : 0.5);
        }

        private void step(int dir) {
            Entity e = card.h.state(id);
            if (e == null) return;
            double base = !Double.isNaN(pending) ? pending : current(e);
            if (Double.isNaN(base)) return;
            double s = stepSize(e);
            double lo = e.num("value".equals(attr) ? "min" : "humidity".equals(attr) ? "min_humidity" : "min_temp", -1e9);
            double hi = e.num("value".equals(attr) ? "max" : "humidity".equals(attr) ? "max_humidity" : "max_temp", 1e9);
            pending = Math.max(lo, Math.min(hi, Math.round((base + dir * s) / s) * s));
            pendingUntil = System.currentTimeMillis() + 6000;
            Lv.set(label, fmt(pending, s, e));
            debounce.removeCallbacksAndMessages(null);
            debounce.postDelayed(new Runnable() {
                public void run() { send(); }
            }, 1200);
        }

        private void send() {
            if (Double.isNaN(pending)) return;
            Entity e = card.h.state(id);
            double s = e == null ? 1 : stepSize(e);
            Object v = s >= 1 && s == Math.rint(s) ? (Object) Math.round(pending) : (Object) pending;
            String d = domain();
            if ("value".equals(attr)) card.h.call(d, "set_value", Lv.data(id, "value", v));
            else if ("humidity".equals(attr)) card.h.call(d, "set_humidity", Lv.data(id, "humidity", v));
            else card.h.call(d, "set_temperature", Lv.data(id, "temperature", v));
        }

        private String fmt(double v, double s, Entity e) {
            String n = s >= 1 && s == Math.rint(s) ? String.valueOf(Math.round(v)) : String.format(Locale.US, "%.1f", v);
            if ("humidity".equals(attr)) return n + " %";
            if ("value".equals(attr)) {
                String u = e.attr("unit_of_measurement");
                return u.length() > 0 ? n + " " + u : n;
            }
            String u = e.attr("temperature_unit");
            if (u.length() == 0) u = Fmt.tempUnit;
            return n + (u.length() > 0 ? " " + u : " °");
        }

        @Override void update(Entity e) {
            if (e == null) return;
            double v = current(e);
            if (!Double.isNaN(pending)) {
                if (System.currentTimeMillis() < pendingUntil && Math.abs(v - pending) > 1e-6) return; // still sending
                pending = Double.NaN;
            }
            if (Double.isNaN(v) && e.has("target_temp_low")) {
                Lv.set(label, Fmt.number(e.attr("target_temp_low")) + " - " + Fmt.number(e.attr("target_temp_high")) + " °");
                return;
            }
            Lv.set(label, Double.isNaN(v) ? "—" : fmt(v, stepSize(e), e));
        }
    }

    // ------------------------------------------------------------------ mode buttons

    static final class Modes extends Feature {
        private final String listAttr, service, key;
        private final boolean hvac;
        private final List<Object[]> segs = new ArrayList<Object[]>(); // {mode, Segment}

        Modes(JSONObject f, Cards.Card card, String id, String listAttr, String service, String key, boolean hvac) {
            super(f, card, id);
            this.listAttr = listAttr;
            this.service = service;
            this.key = key;
            this.hvac = hvac;
        }

        @Override View build() {
            JSONArray modes = f.optJSONArray(listAttr);
            Entity e = card.h.state(id);
            if (modes == null && e != null) modes = e.attrs.optJSONArray(listAttr);
            List<Segment> s = new ArrayList<Segment>();
            if (modes != null) {
                for (int i = 0; i < modes.length(); i++) {
                    final String m = modes.optString(i);
                    Segment seg = hvac ? segment(card, hvacIcon(m), null) : segment(card, null, Fmt.pretty(m));
                    seg.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) { call(service, key, m); }
                    });
                    s.add(seg);
                    segs.add(new Object[]{m, seg});
                }
            }
            return segmentRow(card, s);
        }

        static String hvacIcon(String m) {
            switch (m) {
                case "off": return "mdi:power";
                case "heat": return "mdi:fire";
                case "cool": return "mdi:snowflake";
                case "heat_cool": return "mdi:sun-snowflake-variant";
                case "auto": return "mdi:thermostat-auto";
                case "dry": return "mdi:water-percent";
                case "fan_only": return "mdi:fan";
                default: return "mdi:thermostat";
            }
        }

        @Override void update(Entity e) {
            String cur = e == null ? "" : ("operation_list".equals(listAttr) ? e.attr("operation_mode") : e.state);
            for (Object[] s : segs) ((Segment) s[1]).setSelectedState(s[0].equals(cur), card);
        }
    }

    // ------------------------------------------------------------------ pick from a list

    static final class Pick extends Feature {
        private final String listAttr, currentAttr, service, key;
        private Segment seg;

        Pick(JSONObject f, Cards.Card card, String id, String listAttr, String currentAttr, String service, String key) {
            super(f, card, id);
            this.listAttr = listAttr;
            this.currentAttr = currentAttr;
            this.service = service;
            this.key = key;
        }

        @Override View build() {
            List<Segment> s = new ArrayList<Segment>();
            seg = segment(card, "mdi:menu-down", "");
            seg.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    Entity e = card.h.state(id);
                    if (e == null) return;
                    JSONArray opts = e.attrs.optJSONArray(listAttr);
                    if (opts == null) return;
                    List<String> list = new ArrayList<String>();
                    for (int i = 0; i < opts.length(); i++) list.add(opts.optString(i));
                    Cards.choose(card, e.name(), list, current(e), new Cards.Chooser() {
                        public void chosen(String option) { call(service, key, option); }
                    });
                }
            });
            s.add(seg);
            return segmentRow(card, s);
        }

        private String current(Entity e) { return currentAttr == null ? e.state : e.attr(currentAttr); }

        @Override void update(Entity e) {
            if (e != null) Lv.set(seg.label, Fmt.pretty(current(e)));
        }
    }
}
