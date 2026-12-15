package org.einkdash.ha;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;
import java.util.TimeZone;

/** Turns raw states into short text for tiles, and decides what a tap does. */
final class Fmt {
    private Fmt() {}

    /** Display precision per entity, from HA's entity registry (set when a dashboard is loaded). */
    static volatile java.util.Map<String, Integer> precision = new java.util.HashMap<String, Integer>();

    /** HA's temperature unit (unit_system), e.g. "°C"; empty until a dashboard is loaded. */
    static volatile String tempUnit = "";

    static double parseDouble(String s) {
        if (s == null) return Double.NaN;
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /** A sensor/number state, rounded the way HA shows it when the registry gives a precision. */
    static String numberFor(Entity e, String raw) {
        Integer dp = precision.get(e.id);
        double v = parseDouble(raw);
        if (dp != null && !Double.isNaN(v)) {
            return String.format(Locale.US, "%." + Math.max(0, Math.min(6, dp)) + "f", v);
        }
        return number(raw);
    }

    /** A service call: domain.service with data. confirm != null means ask first. */
    static final class Call {
        final String domain, service, confirm;
        final JSONObject data;

        Call(String domain, String service, String entityId, String confirm) {
            this.domain = domain;
            this.service = service;
            this.confirm = confirm;
            this.data = new JSONObject();
            try {
                data.put("entity_id", entityId);
            } catch (JSONException ignored) {}
        }
    }

    static boolean unavailable(Entity e) {
        return "unavailable".equals(e.state) || "unknown".equals(e.state) || Entity.NOT_FOUND.equals(e.state);
    }

    /** Active tiles are drawn inverted (white on black). */
    static boolean isActive(Entity e) {
        if (unavailable(e)) return false;
        String s = e.state;
        switch (e.domain) {
            case "climate": return !"off".equals(s);
            case "lock": return "unlocked".equals(s) || "open".equals(s) || "unlocking".equals(s) || "jammed".equals(s);
            case "cover": return "open".equals(s) || "opening".equals(s) || "closing".equals(s);
            case "media_player": return "playing".equals(s);
            case "person":
            case "device_tracker": return "home".equals(s);
            case "vacuum": return "cleaning".equals(s) || "returning".equals(s);
            case "alarm_control_panel": return s.startsWith("armed") || "triggered".equals(s);
            case "timer": return "active".equals(s);
            case "sensor":
            case "weather":
            case "sun":
            case "scene":
            case "button":
            case "input_button": return false;
            default: return "on".equals(s);
        }
    }

    /** The big text on a tile. */
    static String value(Entity e) {
        if (Entity.NOT_FOUND.equals(e.state)) return "?";
        if (unavailable(e)) return "—";
        String s = e.state;
        switch (e.domain) {
            case "sensor":
                if ("timestamp".equals(e.attr("device_class"))) return shortTime(s);
                return numberFor(e, s);
            case "input_number":
            case "number": return numberFor(e, s);
            case "binary_sensor": return binary(e);
            case "climate":
                return e.has("current_temperature") ? number(e.attr("current_temperature")) : pretty(s);
            case "weather":
                return e.has("temperature") ? number(e.attr("temperature")) : pretty(s);
            case "person":
            case "device_tracker":
                if ("home".equals(s)) return "Home";
                if ("not_home".equals(s)) return "Away";
                return pretty(s);
            case "sun": return "above_horizon".equals(s) ? "Up" : "Down";
            case "script": return "on".equals(s) ? "Running" : "Run";
            case "scene": return "Activate";
            case "button":
            case "input_button": return "Press";
            case "input_select":
            case "select":
            case "input_text":
            case "text": return s;
            default: return pretty(s);
        }
    }

    /** Unit shown next to the value, smaller. */
    static String unit(Entity e) {
        if (unavailable(e)) return "";
        switch (e.domain) {
            case "sensor":
            case "number":
            case "input_number": return e.attr("unit_of_measurement");
            case "climate": return e.has("current_temperature") ? (tempUnit.length() > 0 ? tempUnit : "°") : "";
            case "weather": return e.attr("temperature_unit");
            default: return "";
        }
    }

    /** Small line under the value. */
    static String sub(Entity e) {
        if (Entity.NOT_FOUND.equals(e.state)) return "entity not found";
        if (unavailable(e)) return e.state;
        String s = e.state;
        switch (e.domain) {
            case "light":
                if ("on".equals(s) && e.has("brightness")) {
                    return Math.round(e.num("brightness", 0) * 100 / 255) + "%";
                }
                return "";
            case "fan":
                return "on".equals(s) && e.has("percentage") ? Math.round(e.num("percentage", 0)) + "%" : "";
            case "cover":
                return e.has("current_position") ? Math.round(e.num("current_position", 0)) + "% open" : "";
            case "climate": {
                StringBuilder sb = new StringBuilder();
                if (e.has("temperature")) {
                    sb.append("set ").append(number(e.attr("temperature"))).append('°');
                } else if (e.has("target_temp_low") && e.has("target_temp_high")) {
                    sb.append("set ").append(number(e.attr("target_temp_low"))).append('-')
                            .append(number(e.attr("target_temp_high"))).append('°');
                }
                String mode = e.has("hvac_action") ? e.attr("hvac_action") : s;
                if (sb.length() > 0) sb.append(" · ");
                sb.append(pretty(mode));
                return sb.toString();
            }
            case "media_player": {
                String t = e.attr("media_title");
                String a = e.attr("media_artist");
                if (t.length() > 0 && a.length() > 0) return a + " · " + t;
                return t.length() > 0 ? t : "";
            }
            case "weather": {
                String h = e.has("humidity") ? " · " + number(e.attr("humidity")) + "%" : "";
                return pretty(s) + h;
            }
            case "scene":
            case "button":
            case "input_button": {
                long t = parseIso(s);
                return t > 0 ? "last " + ago(t) : "";
            }
            default: return "";
        }
    }

    /** What a plain tap on a tile does; null means "open the detail view". */
    static Call tapAction(Entity e) {
        String d = e.domain, s = e.state, id = e.id;
        switch (d) {
            case "light":
            case "switch":
            case "fan":
            case "input_boolean":
            case "automation":
            case "siren":
            case "humidifier":
            case "cover":
                return new Call(d, "toggle", id, null);
            case "group":
                return new Call("homeassistant", "toggle", id, null);
            case "lock":
                return "locked".equals(s)
                        ? new Call(d, "unlock", id, "Unlock " + e.name() + "?")
                        : new Call(d, "lock", id, null);
            case "script":
            case "scene":
                return new Call(d, "turn_on", id, null);
            case "button":
            case "input_button":
                return new Call(d, "press", id, null);
            case "media_player":
                return new Call(d, "media_play_pause", id, null);
            default:
                return null;
        }
    }

    // ---- text helpers ----

    static String pretty(String s) {
        if (s == null || s.length() == 0) return "";
        switch (s) {
            case "partlycloudy": return "Partly cloudy";
            case "clear-night": return "Clear, night";
            case "lightning-rainy": return "Lightning, rainy";
            case "snowy-rainy": return "Snowy, rainy";
            case "windy-variant": return "Windy";
            case "heat_cool": return "Heat/Cool";
            case "fan_only": return "Fan only";
            case "not_home": return "Away";
            default: break;
        }
        s = s.replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** Leaves short numbers alone, rounds noisy ones ("21.4567" -> "21.5"). */
    static String number(String s) {
        if (s == null) return "";
        s = s.trim();
        try {
            double v = Double.parseDouble(s);
            if (Double.isNaN(v) || Double.isInfinite(v)) return s;
            int dot = s.indexOf('.');
            if (dot >= 0 && s.length() - dot - 1 > 2) {
                return String.format(Locale.US, Math.abs(v) >= 100 ? "%.0f" : "%.1f", v);
            }
            if (s.endsWith(".0")) return s.substring(0, s.length() - 2);
            return s;
        } catch (NumberFormatException ex) {
            return s;
        }
    }

    private static String binary(Entity e) {
        boolean on = "on".equals(e.state);
        String dc = e.attr("device_class");
        switch (dc) {
            case "door":
            case "window":
            case "opening":
            case "garage_door": return on ? "Open" : "Closed";
            case "motion":
            case "occupancy":
            case "presence":
            case "moving":
            case "sound":
            case "vibration":
            case "smoke":
            case "gas":
            case "carbon_monoxide":
            case "tamper": return on ? "Detected" : "Clear";
            case "moisture": return on ? "Wet" : "Dry";
            case "connectivity": return on ? "Online" : "Offline";
            case "battery": return on ? "Low" : "OK";
            case "battery_charging": return on ? "Charging" : "Not charging";
            case "lock": return on ? "Unlocked" : "Locked";
            case "plug": return on ? "Plugged in" : "Unplugged";
            case "problem": return on ? "Problem" : "OK";
            case "safety": return on ? "Unsafe" : "Safe";
            case "light": return on ? "Light" : "Dark";
            case "cold": return on ? "Cold" : "Normal";
            case "heat": return on ? "Hot" : "Normal";
            case "update": return on ? "Update" : "Up to date";
            default: return on ? "On" : "Off";
        }
    }

    // ---- time helpers ----

    /** Parses HA timestamps like 2026-12-12T20:30:15.123456+00:00. Returns -1 on failure. */
    static long parseIso(String s) {
        if (s == null || s.length() < 19 || s.charAt(4) != '-' || s.charAt(10) != 'T') return -1;
        try {
            String rest = s.substring(19);
            int i = 0;
            if (rest.startsWith(".")) {
                i = 1;
                while (i < rest.length() && Character.isDigit(rest.charAt(i))) i++;
            }
            String tz = rest.substring(i);
            TimeZone zone = (tz.length() == 0 || tz.equals("Z"))
                    ? TimeZone.getTimeZone("UTC") : TimeZone.getTimeZone("GMT" + tz);
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
            f.setTimeZone(zone);
            return f.parse(s.substring(0, 19)).getTime();
        } catch (Exception e) {
            return -1;
        }
    }

    static String ago(long t) {
        long sec = (System.currentTimeMillis() - t) / 1000;
        if (sec < 60) return "just now";
        if (sec < 3600) return (sec / 60) + " min ago";
        if (sec < 86400) return (sec / 3600) + " h ago";
        return (sec / 86400) + " d ago";
    }

    /** "14:05" if today, otherwise "3 Jan 14:05". */
    static String shortTime(String iso) {
        long t = parseIso(iso);
        if (t < 0) return iso;
        Calendar now = Calendar.getInstance();
        Calendar then = Calendar.getInstance();
        then.setTimeInMillis(t);
        boolean today = now.get(Calendar.YEAR) == then.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR);
        return new SimpleDateFormat(today ? "HH:mm" : "d MMM HH:mm", Locale.getDefault()).format(then.getTime());
    }
}
