package org.einkdash.ha;

import org.json.JSONException;
import org.json.JSONObject;

/** One Home Assistant state object (immutable). */
final class Entity {
    static final String NOT_FOUND = "not_found";

    final String id;
    final String domain;
    final String state;
    final JSONObject attrs;
    final String lastChanged;

    Entity(String id, String state, JSONObject attrs, String lastChanged) {
        this.id = id;
        int dot = id.indexOf('.');
        this.domain = dot > 0 ? id.substring(0, dot) : id;
        this.state = state == null ? "" : state;
        this.attrs = attrs == null ? new JSONObject() : attrs;
        this.lastChanged = lastChanged == null ? "" : lastChanged;
    }

    static Entity from(JSONObject o) throws JSONException {
        return new Entity(o.getString("entity_id"), o.optString("state", ""),
                o.optJSONObject("attributes"), o.optString("last_changed", ""));
    }

    static Entity missing(String id) {
        return new Entity(id, NOT_FOUND, null, "");
    }

    String name() {
        String n = attr("friendly_name");
        return n.length() > 0 ? n : id;
    }

    boolean has(String key) {
        return attrs.has(key) && !attrs.isNull(key);
    }

    String attr(String key) {
        return has(key) ? attrs.optString(key, "") : "";
    }

    double num(String key, double fallback) {
        if (!has(key)) return fallback;
        double v = attrs.optDouble(key, fallback);
        return Double.isNaN(v) ? fallback : v;
    }

    /** Copy with one attribute changed, used for optimistic updates (e.g. thermostat +/-). */
    Entity withAttr(String key, Object value) {
        try {
            JSONObject copy = new JSONObject(attrs.toString());
            copy.put(key, value);
            return new Entity(id, state, copy, lastChanged);
        } catch (JSONException e) {
            return this;
        }
    }
}
