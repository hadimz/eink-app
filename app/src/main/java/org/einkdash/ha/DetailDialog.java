package org.einkdash.ha;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Color;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Long-press (or tap on a read-only tile): full state, attributes and domain-specific controls. */
final class DetailDialog {
    private static final Set<String> HIDDEN_ATTRS = new HashSet<String>(Arrays.asList(
            "friendly_name", "icon", "entity_picture", "supported_features", "supported_color_modes",
            "attribution", "editable", "id", "context_id", "entity_picture_local", "access_token",
            "hs_color", "rgb_color", "xy_color", "rgbw_color", "rgbww_color", "color_mode",
            "min_color_temp_kelvin", "max_color_temp_kelvin", "min_mireds", "max_mireds"));

    final String id;
    private final DashboardActivity act;
    private Entity e;
    private LinearLayout body;
    private AlertDialog dialog;

    DetailDialog(DashboardActivity act, Entity e) {
        this.act = act;
        this.e = e;
        this.id = e.id;
    }

    void show() {
        ScrollView sv = new ScrollView(act);
        sv.setBackgroundColor(Color.WHITE);
        sv.setVerticalFadingEdgeEnabled(false);
        body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(act, 16);
        body.setPadding(p, p, p, p);
        sv.addView(body);
        build();

        dialog = new AlertDialog.Builder(act, AlertDialog.THEME_HOLO_LIGHT)
                .setView(sv)
                .setPositiveButton("Close", null)
                .create();
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface d) { act.detailClosed(DetailDialog.this); }
        });
        dialog.show();
        Ui.noDim(dialog);
    }

    void update(Entity fresh) {
        e = fresh;
        build();
    }

    // ------------------------------------------------------------------ content

    private void build() {
        body.removeAllViews();
        body.addView(Ui.text(act, e.name(), 24, true));
        TextView idView = Ui.text(act, e.id, 13, false);
        idView.setTextColor(0xFF444444);
        body.addView(idView);

        String v = Fmt.value(e), u = Fmt.unit(e), s = Fmt.sub(e);
        String line = v + (u.length() == 0 ? "" : (u.startsWith("°") || u.equals("%") ? u : " " + u));
        TextView state = Ui.text(act, line, 34, true);
        state.setPadding(0, Ui.dp(act, 10), 0, 0);
        body.addView(state);
        if (s.length() > 0) body.addView(Ui.text(act, s, 17, false));
        long changed = Fmt.parseIso(e.lastChanged);
        if (changed > 0) body.addView(Ui.text(act, "Changed " + Fmt.ago(changed), 14, false));

        if (!Entity.NOT_FOUND.equals(e.state)) addControls();

        List<String> keys = new ArrayList<String>();
        Iterator<String> it = e.attrs.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (!HIDDEN_ATTRS.contains(k)) keys.add(k);
        }
        if (!keys.isEmpty()) {
            Collections.sort(keys);
            body.addView(Ui.divider(act));
            for (String k : keys) {
                String val = String.valueOf(e.attrs.opt(k));
                if (val.length() > 200) val = val.substring(0, 200) + "...";
                TextView t = Ui.text(act, Fmt.pretty(k) + ": " + val, 14, false);
                t.setPadding(0, Ui.dp(act, 2), 0, Ui.dp(act, 2));
                body.addView(t);
            }
        }
    }

    private void addControls() {
        List<Button> b = new ArrayList<Button>();
        String d = e.domain;
        switch (d) {
            case "light":
                b.add(svc("Off", "turn_off", null));
                b.add(svc("On", "turn_on", null));
                section(b, 2);
                if (dimmable()) {
                    int[] levels = {10, 25, 50, 75, 100};
                    for (int lv : levels) b.add(svc(lv + "%", "turn_on", data("brightness_pct", lv)));
                    section(b, 5);
                }
                break;
            case "switch":
            case "input_boolean":
            case "automation":
            case "siren":
            case "humidifier":
                b.add(svc("Off", "turn_off", null));
                b.add(svc("On", "turn_on", null));
                section(b, 2);
                break;
            case "group":
                b.add(svcIn("homeassistant", "Off", "turn_off", null));
                b.add(svcIn("homeassistant", "On", "turn_on", null));
                section(b, 2);
                break;
            case "fan":
                b.add(svc("Off", "turn_off", null));
                b.add(svc("On", "turn_on", null));
                section(b, 2);
                if (e.has("percentage")) {
                    int[] speeds = {25, 50, 75, 100};
                    for (int sp : speeds) b.add(svc(sp + "%", "set_percentage", data("percentage", sp)));
                    section(b, 4);
                }
                break;
            case "cover":
                b.add(svc("Open", "open_cover", null));
                b.add(svc("Stop", "stop_cover", null));
                b.add(svc("Close", "close_cover", null));
                section(b, 3);
                break;
            case "lock":
                b.add(svc("Lock", "lock", null));
                b.add(svc("Unlock", "unlock", null));
                section(b, 2);
                break;
            case "climate":
                climate();
                break;
            case "media_player":
                b.add(svc("Prev", "media_previous_track", null));
                b.add(svc("Play/Pause", "media_play_pause", null));
                b.add(svc("Next", "media_next_track", null));
                section(b, 3);
                b.add(svc("Vol -", "volume_down", null));
                b.add(svc("Vol +", "volume_up", null));
                b.add(svc("Off", "turn_off", null));
                b.add(svc("On", "turn_on", null));
                section(b, 4);
                break;
            case "script":
                b.add(svc("Run", "turn_on", null));
                b.add(svc("Stop", "turn_off", null));
                section(b, 2);
                break;
            case "scene":
                b.add(svc("Activate", "turn_on", null));
                section(b, 1);
                break;
            case "button":
            case "input_button":
                b.add(svc("Press", "press", null));
                section(b, 1);
                break;
            case "vacuum":
                b.add(svc("Start", "start", null));
                b.add(svc("Pause", "pause", null));
                b.add(svc("Dock", "return_to_base", null));
                section(b, 3);
                break;
            case "timer":
                b.add(svc("Start", "start", null));
                b.add(svc("Pause", "pause", null));
                b.add(svc("Cancel", "cancel", null));
                section(b, 3);
                break;
            case "input_select":
            case "select": {
                JSONArray opts = e.attrs.optJSONArray("options");
                if (opts != null) {
                    for (int i = 0; i < opts.length(); i++) {
                        String o = opts.optString(i);
                        Button btn = svc(o.equals(e.state) ? "[ " + o + " ]" : o, "select_option", data("option", o));
                        b.add(btn);
                    }
                    section(b, 2);
                }
                break;
            }
            case "input_number":
            case "number":
                stepper("value", "set_value", parse(e.state), e.num("step", 1), e.num("min", -1e9), e.num("max", 1e9), false);
                break;
            default:
                break;
        }
    }

    private void climate() {
        if (e.has("temperature")) {
            double step = e.num("target_temp_step", 0.5);
            stepper("temperature", "set_temperature", e.num("temperature", 20), step,
                    e.num("min_temp", 5), e.num("max_temp", 35), true);
        }
        JSONArray modes = e.attrs.optJSONArray("hvac_modes");
        if (modes != null && modes.length() > 0) {
            List<Button> b = new ArrayList<Button>();
            for (int i = 0; i < modes.length(); i++) {
                String m = modes.optString(i);
                String label = Fmt.pretty(m);
                if (m.equals(e.state)) label = "[ " + label + " ]";
                b.add(svc(label, "set_hvac_mode", data("hvac_mode", m)));
            }
            section(b, 3);
        }
    }

    /** "-  value  +" row. Updates the shown value at once, so repeated taps add up. */
    private void stepper(final String key, final String service, final double current, final double step,
                         final double min, final double max, final boolean isAttr) {
        if (Double.isNaN(current)) return;
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(act, 12), 0, 0);

        Button minus = Ui.button(act, "-");
        Button plus = Ui.button(act, "+");
        TextView label = Ui.text(act, fmt(current, step) + (isAttr ? "°" : ""), 28, true);
        label.setGravity(android.view.Gravity.CENTER);

        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Ui.dp(act, 90), Ui.dp(act, 60));
        row.addView(minus, blp);
        row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(plus, new LinearLayout.LayoutParams(Ui.dp(act, 90), Ui.dp(act, 60)));
        body.addView(row);

        View.OnClickListener l = new View.OnClickListener() {
            public void onClick(View v) {
                double target = Math.max(min, Math.min(max, current + (v.getTag() == null ? -step : step)));
                target = Math.round(target / step) * step;
                Object val = step >= 1 && step == Math.rint(step) ? (Object) Math.round(target) : (Object) target;
                // Optimistic: show the new target right away.
                e = isAttr ? e.withAttr(key, val)
                        : new Entity(e.id, String.valueOf(val), e.attrs, e.lastChanged);
                build();
                act.call(e.domain, service, data(key, val));
            }
        };
        plus.setTag("+");
        minus.setOnClickListener(l);
        plus.setOnClickListener(l);
    }

    // ------------------------------------------------------------------ helpers

    private boolean dimmable() {
        JSONArray modes = e.attrs.optJSONArray("supported_color_modes");
        if (modes == null) return e.has("brightness");
        for (int i = 0; i < modes.length(); i++) {
            if (!"onoff".equals(modes.optString(i))) return true;
        }
        return false;
    }

    private void section(List<Button> buttons, int perRow) {
        if (buttons.isEmpty()) return;
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, Ui.dp(act, 10), 0, 0);
        Ui.addGrid(act, box, buttons, perRow);
        body.addView(box);
        buttons.clear();
    }

    private Button svc(String label, String service, JSONObject extra) {
        return svcIn(e.domain, label, service, extra);
    }

    private Button svcIn(final String domain, String label, final String service, final JSONObject extra) {
        Button b = Ui.button(act, label);
        b.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                act.call(domain, service, extra == null ? data(null, null) : extra);
            }
        });
        return b;
    }

    private JSONObject data(String key, Object value) {
        JSONObject o = new JSONObject();
        try {
            o.put("entity_id", e.id);
            if (key != null) o.put(key, value);
        } catch (JSONException ignored) {}
        return o;
    }

    private static double parse(String s) {
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException ex) {
            return Double.NaN;
        }
    }

    private static String fmt(double v, double step) {
        if (step >= 1 && step == Math.rint(step)) return String.valueOf(Math.round(v));
        return String.format(Locale.US, "%.1f", v);
    }
}
