package org.einkdash.ha;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * An imported HA dashboard: the raw Lovelace config, plus registry details HA's own frontend
 * also uses (display precision, areas, favorite cover positions, the list of all entities).
 */
final class Lovelace {
    final JSONObject config;
    final JSONObject extras;

    Lovelace(JSONObject config, JSONObject extras) {
        this.config = config;
        this.extras = extras == null ? new JSONObject() : extras;
    }

    static Lovelace fromJson(String s) {
        if (s == null || s.length() == 0) return null;
        try {
            JSONObject o = new JSONObject(s);
            JSONObject cfg = o.optJSONObject("config");
            return cfg == null ? null : new Lovelace(cfg, o.optJSONObject("extras"));
        } catch (JSONException e) {
            return null;
        }
    }

    String toJson() {
        try {
            return new JSONObject().put("config", config).put("extras", extras).toString();
        } catch (JSONException e) {
            return "";
        }
    }

    JSONArray views() {
        JSONArray v = config.optJSONArray("views");
        return v == null ? new JSONArray() : v;
    }

    int viewCount() { return views().length(); }

    JSONObject view(int i) {
        JSONObject v = views().optJSONObject(i);
        return v == null ? new JSONObject() : v;
    }

    String viewTitle(int i) {
        JSONObject v = view(i);
        String t = v.optString("title", "");
        if (t.length() == 0) t = v.optString("path", "");
        return t.length() == 0 ? "View " + (i + 1) : t;
    }

    /** Index of the view with this path (or numeric index), or -1. */
    int findView(String path) {
        if (path == null) return -1;
        for (int i = 0; i < viewCount(); i++) {
            if (path.equals(view(i).optString("path", ""))) return i;
        }
        try {
            int n = Integer.parseInt(path);
            return n >= 0 && n < viewCount() ? n : -1;
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** Number of cards, for the settings summary. */
    int cardCount() {
        return countCards(config);
    }

    private static int countCards(Object o) {
        int n = 0;
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            if (j.has("type") && !j.has("cards") && !j.has("sections")) n++;
            Iterator<String> it = j.keys();
            while (it.hasNext()) {
                String k = it.next();
                if ("views".equals(k) || "cards".equals(k) || "sections".equals(k) || "card".equals(k)) {
                    n += countCards(j.opt(k));
                }
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) n += countCards(a.opt(i));
        }
        return n;
    }

    // ------------------------------------------------------------------ extras

    Map<String, Integer> precision() {
        Map<String, Integer> m = new HashMap<String, Integer>();
        JSONObject p = extras.optJSONObject("precision");
        if (p != null) {
            Iterator<String> it = p.keys();
            while (it.hasNext()) {
                String k = it.next();
                m.put(k, p.optInt(k));
            }
        }
        return m;
    }

    String tempUnit() { return extras.optString("temp_unit", ""); }

    String areaName(String areaId) {
        JSONObject a = extras.optJSONObject("areas");
        String n = a == null ? "" : a.optString(areaId, "");
        return n.length() > 0 ? n : Fmt.pretty(areaId);
    }

    /** Area id given as an id or a name. */
    String areaId(String idOrName) {
        JSONObject a = extras.optJSONObject("areas");
        if (a == null || a.has(idOrName)) return idOrName;
        Iterator<String> it = a.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (idOrName.equalsIgnoreCase(a.optString(k))) return k;
        }
        return idOrName;
    }

    String entityArea(String entityId) {
        JSONObject m = extras.optJSONObject("entity_area");
        return m == null ? "" : m.optString(entityId, "");
    }

    List<String> entitiesInArea(String areaId) {
        List<String> out = new ArrayList<String>();
        JSONObject m = extras.optJSONObject("entity_area");
        if (m == null) return out;
        Iterator<String> it = m.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (areaId.equals(m.optString(k))) out.add(k);
        }
        java.util.Collections.sort(out);
        return out;
    }

    /** Every entity HA lists (for auto-entities), or an empty list. */
    List<String> allEntities() {
        List<String> out = new ArrayList<String>();
        JSONArray a = extras.optJSONArray("entities");
        if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        return out;
    }

    /** A cover's favorite (tilt) positions from HA's entity registry, or null if HA has none saved. */
    JSONArray favorites(String entityId, boolean tilt) {
        JSONObject f = extras.optJSONObject(tilt ? "favorites_tilt" : "favorites");
        return f == null ? null : f.optJSONArray(entityId);
    }
}
