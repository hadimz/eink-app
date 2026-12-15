package org.einkdash.ha;

import android.content.Context;
import android.graphics.Path;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Material Design Icons (assets/mdi.txt, from @mdi/js, Apache-2.0) drawn as vector paths
 * on a 24x24 grid. Paths are drawn directly, so no icon-font support is needed on Android 4.2.
 *
 * Memory: the table holds about 7,000 icons (2.6 MB of text). Only an index is kept (name ->
 * where its line is); an icon's path is read from the file the first time it's drawn. The file is
 * stored uncompressed in the APK (build.sh: -0 txt) so it can be read at an offset.
 */
final class Icons {
    private static Map<String, Long> index;           // PascalName -> offset << 24 | length
    private static byte[] all;                         // whole file, only if it can't be read at an offset
    private static final Map<String, Path> parsed = new HashMap<String, Path>();

    private Icons() {}

    /** Builds the index once; call early from a background thread. */
    static synchronized void load(Context c) {
        if (index != null) return;
        Map<String, Long> m = new HashMap<String, Long>(10000);
        byte[] data = null;
        try {
            InputStream in = c.getAssets().open("mdi.txt");
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream(2800000);
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                data = bos.toByteArray();
            } finally {
                in.close();
            }
        } catch (IOException ignored) {
            // No icons: views just stay empty.
        }
        if (data != null) {
            int lineStart = 0;
            for (int i = 0; i <= data.length; i++) {
                if (i < data.length && data[i] != '\n') continue;
                int tab = -1;
                for (int j = lineStart; j < i; j++) {
                    if (data[j] == '\t') {
                        tab = j;
                        break;
                    }
                }
                if (tab > lineStart) {
                    int end = i > lineStart && data[i - 1] == '\r' ? i - 1 : i;
                    String name = new String(data, lineStart, tab - lineStart, java.nio.charset.Charset.forName("US-ASCII"));
                    long off = tab + 1, len = end - tab - 1;
                    m.put(name, off << 24 | len);
                }
                lineStart = i + 1;
            }
            // Keep the bytes only if the file can't be read at an offset (stored compressed).
            if (!canSeek(c)) all = data;
        }
        index = m;
    }

    private static boolean canSeek(Context c) {
        try {
            c.getAssets().openFd("mdi.txt").close();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** The SVG path text of one icon, read from the file (or the kept bytes). */
    private static String read(Context c, long entry) {
        int off = (int) (entry >>> 24), len = (int) (entry & 0xFFFFFF);
        byte[] out = new byte[len];
        if (all != null) {
            System.arraycopy(all, off, out, 0, len);
        } else {
            try {
                android.content.res.AssetFileDescriptor fd = c.getAssets().openFd("mdi.txt");
                InputStream in = fd.createInputStream();
                try {
                    long skip = off;
                    while (skip > 0) {
                        long k = in.skip(skip);
                        if (k <= 0) return null;
                        skip -= k;
                    }
                    int got = 0;
                    while (got < len) {
                        int k = in.read(out, got, len - got);
                        if (k <= 0) return null;
                        got += k;
                    }
                } finally {
                    in.close();
                }
            } catch (IOException e) {
                return null;
            }
        }
        return new String(out, java.nio.charset.Charset.forName("US-ASCII"));
    }

    /** "mdi:lightbulb-on" or "lightbulb-on" -> Path, or null if unknown. */
    static synchronized Path get(Context c, String name) {
        if (name == null || name.length() == 0) return null;
        int colon = name.indexOf(':');
        if (colon >= 0) {
            if (!name.startsWith("mdi:") && !name.startsWith("hass:")) return null; // other icon packs
            name = name.substring(colon + 1);
        }
        Path p = parsed.get(name);
        if (p != null) return p;
        load(c);
        Long entry = index.get(pascal(name));
        if (entry == null) return null;
        String data = read(c, entry);
        if (data == null) return null;
        p = SvgPath.parse(data);
        parsed.put(name, p);
        return p;
    }

    private static String pascal(String kebab) {
        StringBuilder sb = new StringBuilder(kebab.length());
        boolean up = true;
        for (int i = 0; i < kebab.length(); i++) {
            char ch = kebab.charAt(i);
            if (ch == '-') {
                up = true;
            } else {
                sb.append(up ? Character.toUpperCase(ch) : ch);
                up = false;
            }
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ default icons, like HA's

    /** The icon HA would show for this entity (explicit icon attribute first). */
    static String forEntity(Entity e) {
        if (e == null) return "mdi:help-circle-outline";
        String icon = e.attr("icon");
        if (icon.length() > 0) return icon;
        String s = e.state, dc = e.attr("device_class");
        boolean on = "on".equals(s);
        switch (e.domain) {
            case "light": return on ? "mdi:lightbulb" : "mdi:lightbulb-outline";
            case "switch":
                if ("outlet".equals(dc)) return on ? "mdi:power-plug" : "mdi:power-plug-off";
                return on ? "mdi:toggle-switch-variant" : "mdi:toggle-switch-variant-off";
            case "input_boolean": return on ? "mdi:check-circle-outline" : "mdi:close-circle-outline";
            case "fan": return on ? "mdi:fan" : "mdi:fan-off";
            case "climate": return "mdi:thermostat";
            case "water_heater": return "mdi:water-boiler";
            case "humidifier": return on ? "mdi:air-humidifier" : "mdi:air-humidifier-off";
            case "lock": return "unlocked".equals(s) || "open".equals(s) ? "mdi:lock-open-variant" : "mdi:lock";
            case "cover": return coverIcon(dc, s);
            case "person": return "home".equals(s) || "not_home".equals(s) ? ("home".equals(s) ? "mdi:account" : "mdi:account-arrow-right") : "mdi:account";
            case "device_tracker": return "home".equals(s) ? "mdi:account" : "mdi:account-arrow-right";
            case "weather": return weather(s);
            case "sun": return "above_horizon".equals(s) ? "mdi:white-balance-sunny" : "mdi:weather-night";
            case "scene": return "mdi:palette";
            case "script": return "mdi:script-text";
            case "automation": return on ? "mdi:robot" : "mdi:robot-off";
            case "media_player":
                if ("tv".equals(dc)) return "mdi:television";
                return "off".equals(s) ? "mdi:speaker-off" : "mdi:speaker";
            case "vacuum": return "mdi:robot-vacuum";
            case "lawn_mower": return "mdi:robot-mower";
            case "button":
            case "input_button": return "mdi:gesture-tap-button";
            case "input_select":
            case "select": return "mdi:format-list-bulleted";
            case "input_number":
            case "number": return "mdi:ray-vertex";
            case "input_text":
            case "text": return "mdi:form-textbox";
            case "input_datetime":
            case "date":
            case "datetime": return "mdi:calendar-clock";
            case "time": return "mdi:clock-outline";
            case "timer": return "mdi:timer-outline";
            case "counter": return "mdi:counter";
            case "camera": return "mdi:video";
            case "alarm_control_panel": return "disarmed".equals(s) ? "mdi:shield-off" : "mdi:shield-home";
            case "update": return on ? "mdi:package-up" : "mdi:package";
            case "zone": return "mdi:map-marker-radius";
            case "siren": return "mdi:bullhorn";
            case "remote": return "mdi:remote";
            case "valve": return "open".equals(s) ? "mdi:valve-open" : "mdi:valve-closed";
            case "calendar": return "mdi:calendar";
            case "todo": return "mdi:clipboard-list";
            case "event": return "mdi:eye-check";
            case "image": return "mdi:image";
            case "binary_sensor": return binaryIcon(dc, on);
            case "sensor": return sensorIcon(dc, e);
            default: return "mdi:bookmark";
        }
    }

    static String weather(String condition) {
        switch (condition == null ? "" : condition) {
            case "clear-night": return "mdi:weather-night";
            case "cloudy": return "mdi:weather-cloudy";
            case "exceptional": return "mdi:alert-circle-outline";
            case "fog": return "mdi:weather-fog";
            case "hail": return "mdi:weather-hail";
            case "lightning": return "mdi:weather-lightning";
            case "lightning-rainy": return "mdi:weather-lightning-rainy";
            case "partlycloudy": return "mdi:weather-partly-cloudy";
            case "pouring": return "mdi:weather-pouring";
            case "rainy": return "mdi:weather-rainy";
            case "snowy": return "mdi:weather-snowy";
            case "snowy-rainy": return "mdi:weather-snowy-rainy";
            case "sunny": return "mdi:weather-sunny";
            case "windy": return "mdi:weather-windy";
            case "windy-variant": return "mdi:weather-windy-variant";
            default: return "mdi:weather-cloudy";
        }
    }

    private static String coverIcon(String dc, String s) {
        boolean open = "open".equals(s) || "opening".equals(s);
        switch (dc) {
            case "blind":
            case "curtain":
            case "shade": return open ? "mdi:blinds-open" : "mdi:blinds";
            case "shutter": return open ? "mdi:window-shutter-open" : "mdi:window-shutter";
            case "garage": return open ? "mdi:garage-open" : "mdi:garage";
            case "gate": return open ? "mdi:gate-open" : "mdi:gate";
            case "door": return open ? "mdi:door-open" : "mdi:door-closed";
            case "awning": return open ? "mdi:awning-outline" : "mdi:awning";
            default: return open ? "mdi:window-open" : "mdi:window-closed";
        }
    }

    private static String binaryIcon(String dc, boolean on) {
        switch (dc) {
            case "door": return on ? "mdi:door-open" : "mdi:door-closed";
            case "garage_door": return on ? "mdi:garage-open" : "mdi:garage";
            case "window": return on ? "mdi:window-open" : "mdi:window-closed";
            case "opening": return on ? "mdi:square-outline" : "mdi:square";
            case "motion": return on ? "mdi:motion-sensor" : "mdi:motion-sensor-off";
            case "occupancy":
            case "presence": return on ? "mdi:home" : "mdi:home-outline";
            case "moisture": return on ? "mdi:water" : "mdi:water-off";
            case "smoke": return on ? "mdi:smoke-detector-alert" : "mdi:smoke-detector";
            case "connectivity": return on ? "mdi:check-network-outline" : "mdi:close-network-outline";
            case "battery": return on ? "mdi:battery-outline" : "mdi:battery";
            case "plug": return on ? "mdi:power-plug" : "mdi:power-plug-off";
            case "power": return on ? "mdi:power-plug" : "mdi:power-plug-off";
            case "lock": return on ? "mdi:lock-open" : "mdi:lock";
            case "problem": return on ? "mdi:alert-circle" : "mdi:check-circle";
            case "light": return on ? "mdi:brightness-7" : "mdi:brightness-5";
            case "vibration": return on ? "mdi:vibrate" : "mdi:crop-portrait";
            default: return on ? "mdi:checkbox-marked-circle" : "mdi:radiobox-blank";
        }
    }

    private static String sensorIcon(String dc, Entity e) {
        switch (dc) {
            case "temperature": return "mdi:thermometer";
            case "humidity": return "mdi:water-percent";
            case "battery": {
                double v = Fmt.parseDouble(e.state);
                if (Double.isNaN(v)) return "mdi:battery-unknown";
                int level = (int) Math.round(v / 10) * 10;
                if (level >= 100) return "mdi:battery";
                if (level <= 0) return "mdi:battery-outline";
                return "mdi:battery-" + level;
            }
            case "energy": return "mdi:lightning-bolt";
            case "power": return "mdi:flash";
            case "current": return "mdi:current-ac";
            case "voltage": return "mdi:sine-wave";
            case "illuminance": return "mdi:brightness-5";
            case "pressure":
            case "atmospheric_pressure": return "mdi:gauge";
            case "carbon_dioxide": return "mdi:molecule-co2";
            case "carbon_monoxide": return "mdi:molecule-co";
            case "pm25":
            case "pm10":
            case "pm1": return "mdi:blur";
            case "timestamp": return "mdi:clock";
            case "date": return "mdi:calendar";
            case "duration": return "mdi:progress-clock";
            case "gas": return "mdi:meter-gas";
            case "water": return "mdi:water";
            case "monetary": return "mdi:cash";
            case "signal_strength": return "mdi:wifi";
            case "wind_speed": return "mdi:weather-windy";
            case "precipitation":
            case "precipitation_intensity": return "mdi:weather-rainy";
            case "speed": return "mdi:speedometer";
            case "distance": return "mdi:arrow-left-right";
            case "volatile_organic_compounds":
            case "volatile_organic_compounds_parts": return "mdi:molecule";
            case "aqi": return "mdi:air-filter";
            default: {
                String unit = e.attr("unit_of_measurement");
                if ("°C".equals(unit) || "°F".equals(unit)) return "mdi:thermometer";
                if ("kWh".equals(unit) || "Wh".equals(unit)) return "mdi:lightning-bolt";
                if ("W".equals(unit) || "kW".equals(unit)) return "mdi:flash";
                return "mdi:eye";
            }
        }
    }
}
