package org.einkdash.ha;

import android.content.Context;
import android.graphics.Bitmap;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Shared plumbing for the Lovelace (HA dashboard) renderer. */
final class Lv {
    private Lv() {}

    /** What cards can ask of the app. Implemented by the dashboard screen. */
    interface Host {
        Context ctx();
        Entity state(String entityId);
        /** Latest rendered value of a Jinja template, or null if not rendered yet. */
        String template(String template, JSONObject variables);
        /** Recent numeric history, oldest first, or null. */
        float[] history(String entityId);
        /** Weather forecast list, or null. */
        JSONArray forecast(String entityId);
        /** Long-term statistics for a Needs.statistics key, or null until fetched. */
        Stats statistics(String key);
        Bitmap image(String url);
        Lovelace dashboard();
        /** Runs a Lovelace action config (tap_action etc.); fallback is used when cfg is null/empty. */
        void action(JSONObject actionCfg, String entityId, String fallback);
        void call(String domain, String service, JSONObject data);
        float scale();
        int widthDp();
    }

    /** Data the visible cards need; collected before each poll. */
    static final class Needs {
        final Set<String> entities = new LinkedHashSet<String>();
        final Map<String, Object[]> templates = new HashMap<String, Object[]>(); // key -> {template, vars}
        final Map<String, Integer> history = new HashMap<String, Integer>();    // entity -> hours
        final Map<String, String> forecasts = new HashMap<String, String>();    // entity -> daily/hourly/twice_daily
        final Set<String> images = new LinkedHashSet<String>();
        /** "entity|period|days|type" -> the same (see statsKey), for statistics-graph bars. */
        final Set<String> statistics = new LinkedHashSet<String>();

        void entity(String id) {
            if (id != null && id.indexOf('.') > 0) entities.add(id);
        }

        void template(String tpl, JSONObject vars) {
            if (isTemplate(tpl)) templates.put(key(tpl, vars), new Object[]{tpl, vars});
        }
    }

    /** HA long-term statistics: one value per period, oldest first. */
    static final class Stats {
        final long[] starts;   // period start, epoch ms
        final float[] values;
        final String period;

        Stats(long[] starts, float[] values, String period) {
            this.starts = starts;
            this.values = values;
            this.period = period;
        }
    }

    /** Key for one statistics request: entity, period (5minute/hour/day/week/month), days, stat type. */
    static String statsKey(String entity, String period, int days, String type) {
        return entity + "|" + period + "|" + days + "|" + type;
    }

    static boolean isTemplate(String s) {
        return s != null && (s.contains("{{") || s.contains("{%"));
    }

    static String key(String tpl, JSONObject vars) {
        return tpl + '\u0001' + (vars == null ? "" : vars.toString());
    }

    /** Template text: rendered value, or (until rendered / for plain text) the text itself. */
    static String text(Host h, String s, JSONObject vars) {
        if (s == null) return "";
        if (!isTemplate(s)) return s;
        String r = h.template(s, vars);
        return r == null ? "" : r.trim();
    }

    /** Template variables HA gives card templates (Mushroom: entity, config). */
    static JSONObject vars(JSONObject cfg) {
        JSONObject v = new JSONObject();
        try {
            String e = cfg.optString("entity", "");
            if (e.length() > 0) v.put("entity", e);
        } catch (JSONException ignored) {}
        return v;
    }

    /** Only touches the view if the text changed: unchanged text means no e-ink redraw. */
    static void set(TextView tv, CharSequence s) {
        if (s == null) s = "";
        if (!s.toString().contentEquals(tv.getText())) tv.setText(s);
    }

    static void visible(android.view.View v, boolean show) {
        int want = show ? android.view.View.VISIBLE : android.view.View.GONE;
        if (v.getVisibility() != want) v.setVisibility(want);
    }

    // ------------------------------------------------------------------ names and states

    /** Card "name": a string, a {type: entity|device|area|text} object, or the entity's own name. */
    static String name(Host h, JSONObject cfg, Entity e) {
        Object n = cfg.opt("name");
        if (n instanceof String) return text(h, (String) n, vars(cfg));
        if (n instanceof JSONObject && "text".equals(((JSONObject) n).optString("type"))) {
            return ((JSONObject) n).optString("text", "");
        }
        if (e != null) return e.name();
        String id = cfg.optString("entity", "");
        return id;
    }

    /** "On · 60%" style one-line state, like the tile card shows. */
    static String stateLine(Entity e) {
        if (e == null) return "";
        if (Fmt.unavailable(e)) return Fmt.pretty(e.state);
        String v = Fmt.value(e), u = Fmt.unit(e), sub = Fmt.sub(e);
        String main = u.length() == 0 ? v : (u.startsWith("°") || u.equals("%") ? v + u : v + " " + u);
        switch (e.domain) {
            case "climate": {
                String action = e.has("hvac_action") ? e.attr("hvac_action") : e.state;
                return Fmt.pretty(action) + (e.has("current_temperature") ? " " + v + " " + u : "");
            }
            case "weather": return Fmt.pretty(e.state) + " · " + main;
            case "cover":
                return e.has("current_position") && !"closed".equals(e.state)
                        ? main + " · " + Math.round(e.num("current_position", 0)) + "%" : main;
            case "light":
            case "fan":
                return sub.length() > 0 ? main + " · " + sub : main;
            default:
                return main;
        }
    }

    /** Whether HA shows this entity as "active" (filled icon). */
    static boolean active(Entity e) {
        return e != null && Fmt.isActive(e);
    }

    static boolean toggleable(String domain) {
        switch (domain) {
            case "light": case "switch": case "fan": case "input_boolean": case "automation":
            case "siren": case "humidifier": case "cover": case "lock": case "valve": case "group":
            case "media_player": case "script": case "scene": case "button": case "input_button":
                return true;
            default:
                return false;
        }
    }

    // ------------------------------------------------------------------ grid options

    /** Columns (of 12) and rows (0 = auto) for a card in a sections view. */
    static int[] gridSize(JSONObject cfg, int defCols, int defRows) {
        int cols = defCols, rows = defRows;
        JSONObject g = cfg.optJSONObject("grid_options");
        if (g != null) {
            Object c = g.opt("columns");
            if ("full".equals(c)) cols = 12;
            else if (c instanceof Number) cols = ((Number) c).intValue();
            Object r = g.opt("rows");
            if ("auto".equals(r)) rows = 0;
            else if (r instanceof Number) rows = ((Number) r).intValue();
        } else {
            JSONObject lo = cfg.optJSONObject("layout_options"); // pre-2024.11 name, 4-column grid
            if (lo != null) {
                Object c = lo.opt("grid_columns");
                if ("full".equals(c)) cols = 12;
                else if (c instanceof Number) cols = ((Number) c).intValue() * 3;
                Object r = lo.opt("grid_rows");
                if ("auto".equals(r)) rows = 0;
                else if (r instanceof Number) rows = ((Number) r).intValue();
            }
        }
        return new int[]{Math.max(1, Math.min(12, cols)), Math.max(0, rows)};
    }

    // ------------------------------------------------------------------ conditions

    /** Evaluates a card's "visibility" list (all must pass). */
    static boolean visibleByConfig(Host h, JSONObject cfg) {
        JSONArray vis = cfg.optJSONArray("visibility");
        return vis == null || all(h, vis);
    }

    static boolean all(Host h, JSONArray conds) {
        for (int i = 0; i < conds.length(); i++) {
            JSONObject c = conds.optJSONObject(i);
            if (c != null && !check(h, c)) return false;
        }
        return true;
    }

    static boolean check(Host h, JSONObject c) {
        String type = c.optString("condition", "state");
        switch (type) {
            case "and": {
                JSONArray a = c.optJSONArray("conditions");
                return a == null || all(h, a);
            }
            case "or": {
                JSONArray a = c.optJSONArray("conditions");
                if (a == null || a.length() == 0) return true;
                for (int i = 0; i < a.length(); i++) {
                    JSONObject x = a.optJSONObject(i);
                    if (x != null && check(h, x)) return true;
                }
                return false;
            }
            case "not": {
                JSONArray a = c.optJSONArray("conditions");
                if (a == null) return true;
                for (int i = 0; i < a.length(); i++) {
                    JSONObject x = a.optJSONObject(i);
                    if (x != null && check(h, x)) return false;
                }
                return true;
            }
            case "screen": return screen(h, c.optString("media_query", ""));
            case "numeric_state": {
                Entity e = h.state(c.optString("entity"));
                if (e == null) return false;
                double v = Fmt.parseDouble(e.state);
                if (Double.isNaN(v)) return false;
                double above = numberOrState(h, c.opt("above")), below = numberOrState(h, c.opt("below"));
                if (!Double.isNaN(above) && !(v > above)) return false;
                if (!Double.isNaN(below) && !(v < below)) return false;
                return true;
            }
            case "state": {
                Entity e = h.state(c.optString("entity"));
                String s = e == null ? "unavailable" : e.state;
                if (c.has("state")) return matches(h, c.opt("state"), s);
                if (c.has("state_not")) return !matches(h, c.opt("state_not"), s);
                return true;
            }
            default:
                return true; // user, location, time...: treat as met
        }
    }

    private static boolean matches(Host h, Object want, String s) {
        if (want instanceof JSONArray) {
            JSONArray a = (JSONArray) want;
            for (int i = 0; i < a.length(); i++) if (resolve(h, a.optString(i)).equals(s)) return true;
            return false;
        }
        return resolve(h, String.valueOf(want)).equals(s);
    }

    /** A condition value may name another entity, whose state is then used. */
    private static String resolve(Host h, String v) {
        if (v.indexOf('.') > 0 && v.indexOf(' ') < 0) {
            Entity other = h.state(v);
            if (other != null) return other.state;
        }
        return v;
    }

    private static double numberOrState(Host h, Object o) {
        if (o == null) return Double.NaN;
        if (o instanceof Number) return ((Number) o).doubleValue();
        return Fmt.parseDouble(resolve(h, String.valueOf(o)));
    }

    private static boolean screen(Host h, String q) {
        int w = h.widthDp();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(min|max)-width:\\s*(\\d+)").matcher(q);
        while (m.find()) {
            int px = Integer.parseInt(m.group(2));
            if ("min".equals(m.group(1)) && w < px) return false;
            if ("max".equals(m.group(1)) && w > px) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ conditions' entities

    static void conditionEntities(JSONArray conds, Needs n) {
        if (conds == null) return;
        for (int i = 0; i < conds.length(); i++) {
            JSONObject c = conds.optJSONObject(i);
            if (c == null) continue;
            n.entity(c.optString("entity", ""));
            conditionEntities(c.optJSONArray("conditions"), n);
        }
    }

    /** Builds {"entity_id": id, key: value} service data. */
    static JSONObject data(String entityId, Object... kv) {
        JSONObject o = new JSONObject();
        try {
            if (entityId != null) o.put("entity_id", entityId);
            for (int i = 0; i + 1 < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]);
        } catch (JSONException ignored) {}
        return o;
    }
}
