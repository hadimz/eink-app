package org.einkdash.ha;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** All user settings, stored in one SharedPreferences file. */
final class Prefs {
    static final String URL = "url";
    static final String TOKEN = "token";
    static final String INSECURE_SSL = "insecure_ssl";
    static final String ENTITIES = "entities";
    static final String INTERVAL = "interval";
    static final String COLUMNS = "columns";
    static final String ROWS = "rows";
    static final String KEEP_ON = "keep_on";          // old on/off form of KEEP_MODE, read to migrate
    static final String KEEP_MODE = "keep_mode";      // KEEP_NEVER, KEEP_CHARGING or KEEP_ALWAYS
    static final int KEEP_NEVER = 0, KEEP_CHARGING = 1, KEEP_ALWAYS = 2;
    static final String HOME = "home";
    static final String SLEEP_PICTURE = "sleep_picture"; // dashboard as the (Boyue) sleep picture
    static final String FLASH = "flash";
    static final String TEXT_SCALE = "text_scale";
    static final String LIGHT_LOW = "light_low";      // front light "low" level, percent (0 = lowest step)
    static final String SOURCE = "source";            // SOURCE_ENTITIES or SOURCE_DASHBOARD
    static final String DASHBOARDS = "dashboards";    // JSON list of Dash (see below)
    static final String DASH_CURRENT = "dash_current"; // index of the dashboard on screen
    // Before several dashboards were supported: one dashboard. Read once to migrate.
    private static final String OLD_DASH_PATH = "dash_path", OLD_DASH_TITLE = "dash_title", OLD_DASH_CONFIG = "dash_config";

    static final String SOURCE_ENTITIES = "entities";
    static final String SOURCE_DASHBOARD = "dashboard";

    private final SharedPreferences sp;

    Prefs(Context c) {
        sp = c.getSharedPreferences("einkha", Context.MODE_PRIVATE);
    }

    String url() { return sp.getString(URL, ""); }
    String token() { return sp.getString(TOKEN, ""); }
    boolean insecureSsl() { return sp.getBoolean(INSECURE_SSL, false); }
    int intervalSec() { return Math.max(5, sp.getInt(INTERVAL, 30)); }
    int columns() { return clamp(sp.getInt(COLUMNS, 3), 1, 6); }
    int rows() { return clamp(sp.getInt(ROWS, 4), 1, 8); }
    /** When the dashboard keeps the screen on. An existing "Keep screen on: ON" becomes Always. */
    int keepMode() {
        if (sp.contains(KEEP_MODE)) return clamp(sp.getInt(KEEP_MODE, KEEP_CHARGING), KEEP_NEVER, KEEP_ALWAYS);
        if (sp.contains(KEEP_ON)) return sp.getBoolean(KEEP_ON, true) ? KEEP_ALWAYS : KEEP_NEVER;
        return KEEP_CHARGING;
    }
    boolean homeLauncher() { return sp.getBoolean(HOME, false); }
    boolean sleepPicture() { return sp.getBoolean(SLEEP_PICTURE, false); }

    static final String SLEEP_SOURCE = "sleep_source"; // "" = what's on screen, else "<dashboard path>|<view index>"
    String sleepSource() { return sp.getString(SLEEP_SOURCE, ""); }

    static final String APP_DRAWER = "app_drawer"; // show the in-app app drawer page
    boolean appDrawer() { return sp.getBoolean(APP_DRAWER, false); }

    static final String APPS = "apps";             // drawer apps, "package/activity", one per line
    List<String> apps() { return split(sp.getString(APPS, "")); }

    static final String SLEEP_WAKE = "sleep_wake"; // wake briefly each minute so the firmware redraws the picture
    boolean sleepWake() { return sp.getBoolean(SLEEP_WAKE, false); }
    static final String BATTERY_SLEEP = "battery_sleep"; // on battery, sleep after this many minutes without a touch; 0 = never
    int batterySleepMinutes() { return Math.max(0, sp.getInt(BATTERY_SLEEP, 0)); }
    static final String SLEEP_EVERY = "sleep_every";     // update the sleep picture every this many minutes
    int sleepEveryMinutes() { return clamp(sp.getInt(SLEEP_EVERY, 1), 1, 60); }
    int flashMinutes() { return Math.max(0, sp.getInt(FLASH, 0)); }
    float textScale() { return sp.getFloat(TEXT_SCALE, 1f); }
    /**
     * Front light "on" level in percent, 1-50. Default 1%: the dimmest level, and it still glows on the
     * Fidibook's Rockchip rk28_bl light. An older saved "Lowest" (0) becomes 1%.
     */
    int lightLowPercent() {
        int v = sp.getInt(LIGHT_LOW, 1);
        return v <= 0 ? 1 : clamp(v, 1, 50);
    }
    List<String> entities() { return split(sp.getString(ENTITIES, "")); }

    boolean useDashboard() { return SOURCE_DASHBOARD.equals(sp.getString(SOURCE, SOURCE_ENTITIES)); }

    /** One chosen HA dashboard: its url path ("" = the default Overview), title, and last imported copy. */
    static final class Dash {
        final String path, title;
        String config; // Lovelace JSON, "" until imported

        Dash(String path, String title, String config) {
            this.path = path == null ? "" : path;
            this.title = title == null ? "" : title;
            this.config = config == null ? "" : config;
        }

        /** For HaSocket: null means the default dashboard. */
        String urlPath() { return path.length() == 0 ? null : path; }

        /**
         * The parsed dashboard. Parsing the saved layout is slow on the tablet, so the result is
         * kept as long as the saved text is the same (also across Dash objects for this path).
         */
        Lovelace lovelace() {
            synchronized (PARSED) {
                Object[] hit = PARSED.get(path);
                if (hit != null && hit[0] == config) return (Lovelace) hit[1];       // same String object: free
                if (hit != null && config.equals(hit[0])) {
                    hit[0] = config;
                    return (Lovelace) hit[1];
                }
                Lovelace lv = Lovelace.fromJson(config);
                if (lv != null) PARSED.put(path, new Object[]{config, lv});
                return lv;
            }
        }

        /** Remembers an already parsed copy of this config (e.g. just imported), so it isn't parsed again. */
        void adopt(Lovelace lv) {
            if (lv == null) return;
            synchronized (PARSED) {
                PARSED.put(path, new Object[]{config, lv});
            }
        }

        /** Dashboard path -> {config text, parsed Lovelace}: one entry per chosen dashboard. */
        private static final Map<String, Object[]> PARSED = new HashMap<String, Object[]>();
    }

    List<Dash> dashboards() {
        List<Dash> out = parseDashboards(sp.getString(DASHBOARDS, ""));
        if (out.isEmpty() && sp.getString(OLD_DASH_CONFIG, "").length() > 0) {
            out.add(new Dash(sp.getString(OLD_DASH_PATH, ""), sp.getString(OLD_DASH_TITLE, "Dashboard"),
                    sp.getString(OLD_DASH_CONFIG, "")));
            sp.edit().putString(DASHBOARDS, dashboardsJson(out))
                    .remove(OLD_DASH_PATH).remove(OLD_DASH_TITLE).remove(OLD_DASH_CONFIG).commit();
        }
        return out;
    }

    int dashCurrent(int count) {
        return count == 0 ? 0 : clamp(sp.getInt(DASH_CURRENT, 0), 0, count - 1);
    }

    /** Stores a freshly imported copy of one dashboard. */
    void saveDashConfig(String path, String json) {
        List<Dash> all = dashboards();
        for (Dash d : all) if (d.path.equals(path)) d.config = json;
        sp.edit().putString(DASHBOARDS, dashboardsJson(all)).apply(); // apply: written in the background
    }

    private static String lastJson;
    private static List<Dash> lastParsed;

    /** Parses the saved list (fresh Dash objects each time; the parse itself is reused while the text is the same). */
    static List<Dash> parseDashboards(String json) {
        List<Dash> out = new ArrayList<Dash>();
        if (json == null || json.length() == 0) return out;
        synchronized (Prefs.class) {
            if (lastParsed != null && (json == lastJson || json.equals(lastJson))) {
                for (Dash d : lastParsed) out.add(new Dash(d.path, d.title, d.config));
                return out;
            }
        }
        try {
            org.json.JSONArray a = new org.json.JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONObject o = a.getJSONObject(i);
                out.add(new Dash(o.optString("path"), o.optString("title"), o.optString("config")));
            }
        } catch (org.json.JSONException ignored) {}
        synchronized (Prefs.class) {
            lastJson = json;
            lastParsed = new ArrayList<Dash>();
            for (Dash d : out) lastParsed.add(new Dash(d.path, d.title, d.config));
        }
        return out;
    }

    static String dashboardsJson(List<Dash> list) {
        org.json.JSONArray a = new org.json.JSONArray();
        try {
            for (Dash d : list) a.put(new org.json.JSONObject().put("path", d.path).put("title", d.title).put("config", d.config));
        } catch (org.json.JSONException ignored) {}
        return a.toString();
    }

    boolean isConfigured() { return url().length() > 0 && token().length() > 0; }

    SharedPreferences.Editor edit() { return sp.edit(); }

    static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    static List<String> split(String s) {
        List<String> out = new ArrayList<String>();
        if (s == null) return out;
        for (String part : s.split("\n")) {
            String p = part.trim();
            if (p.length() > 0 && !out.contains(p)) out.add(p);
        }
        return out;
    }

    static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(s);
        }
        return sb.toString();
    }
}
