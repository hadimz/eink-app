package org.einkdash.ha;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;

/**
 * Minimal Home Assistant REST API client (https://developers.home-assistant.io/docs/api/rest).
 * Blocking: call it from a background thread only.
 */
final class HaClient {

    static final class HttpError extends IOException {
        final int code;

        HttpError(int code, String msg) {
            super("HTTP " + code + (msg != null && msg.length() > 0 ? ": " + msg : ""));
            this.code = code;
        }
    }

    static {
        // Android 4.2's HttpURLConnection can fail with EOFException when it reuses a pooled
        // connection the server already closed. Requests are cheap on a LAN, so skip pooling.
        System.setProperty("http.keepAlive", "false");
    }

    private final String base;
    private final String token;
    private final boolean insecure;

    HaClient(String url, String token, boolean insecure) {
        this.base = normalizeUrl(url);
        this.token = token == null ? "" : token.trim();
        this.insecure = insecure;
    }

    static HaClient from(Prefs p) {
        return new HaClient(p.url(), p.token(), p.insecureSsl());
    }

    static String normalizeUrl(String u) {
        if (u == null) return "";
        u = u.trim();
        if (u.length() == 0) return u;
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://" + u;
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }

    /** GET /api/config: location_name, version, unit_system... */
    JSONObject getConfig() throws IOException, JSONException {
        return new JSONObject(request("GET", "/api/config", null));
    }

    List<Entity> getStates() throws IOException, JSONException {
        JSONArray a = new JSONArray(request("GET", "/api/states", null));
        List<Entity> out = new ArrayList<Entity>(a.length());
        for (int i = 0; i < a.length(); i++) out.add(Entity.from(a.getJSONObject(i)));
        return out;
    }

    /** Returns null when the entity does not exist. */
    Entity getState(String entityId) throws IOException, JSONException {
        try {
            return Entity.from(new JSONObject(request("GET", "/api/states/" + entityId, null)));
        } catch (HttpError e) {
            if (e.code == 404) return null;
            throw e;
        }
    }

    /** POST /api/services/domain/service. Returns the states HA reports as changed by the call. */
    List<Entity> callService(String domain, String service, JSONObject data) throws IOException {
        String body = request("POST", "/api/services/" + domain + "/" + service,
                data == null ? "{}" : data.toString());
        List<Entity> out = new ArrayList<Entity>();
        try {
            JSONArray a = new JSONArray(body);
            for (int i = 0; i < a.length(); i++) out.add(Entity.from(a.getJSONObject(i)));
        } catch (JSONException ignored) {
            // Some services return nothing useful; the next poll picks the change up.
        }
        return out;
    }

    /** Renders a Jinja template on the server (POST /api/template; needs an admin user's token). */
    /** What one combined request returns: entity states, and rendered templates by key. */
    static final class Batch {
        final java.util.Map<String, Entity> states = new java.util.HashMap<String, Entity>();
        final java.util.Map<String, String> templates = new java.util.HashMap<String, String>();
    }

    private static final String MARK_STATES = "\u0001S", MARK_TEMPLATE = "\u0001T", MARK_END = "\u0002";
    private static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    /**
     * Fetches the states of the given entities and renders the given templates (key -> {template,
     * variables}) in ONE request, with one template that does it all. On Android 4.2 every request
     * opens a new connection, so this replaces one request per entity and per card template.
     * Needs an admin token (like any template). Throws HttpError if HA refuses or a template fails.
     */
    Batch batch(java.util.Collection<String> ids, java.util.Map<String, Object[]> templates)
            throws IOException, JSONException {
        StringBuilder t = new StringBuilder();
        t.append(MARK_STATES).append("[{%- for s in states if s.entity_id in ids -%}")
                .append("{{ ',' if not loop.first else '' }}")
                .append("{{ {'entity_id': s.entity_id, 'state': s.state, 'attributes': s.attributes,")
                .append(" 'last_changed': s.last_changed.isoformat()} | to_json }}")
                .append("{%- endfor -%}]");
        JSONObject vars = new JSONObject();
        vars.put("ids", new JSONArray(ids));
        List<String> keys = new ArrayList<String>(templates.keySet());
        for (int i = 0; i < keys.size(); i++) {
            Object[] tv = templates.get(keys.get(i));
            String tpl = (String) tv[0];
            JSONObject v = (JSONObject) tv[1];
            t.append(MARK_TEMPLATE).append(i).append(MARK_END);
            // Each card's template in its own scope, with its own variables, so they can't clash.
            t.append("{% with %}");
            if (v != null && v.length() > 0) {
                vars.put("v" + i, v);
                for (java.util.Iterator<?> it = v.keys(); it.hasNext(); ) {
                    String k = (String) it.next();
                    if (NAME.matcher(k).matches()) t.append("{% set ").append(k).append(" = v").append(i).append("['").append(k).append("'] %}");
                }
            }
            t.append(tpl).append("{% endwith %}");
        }
        String out = renderTemplate(t.toString(), vars);

        Batch b = new Batch();
        int s = out.indexOf(MARK_STATES);
        if (s < 0) throw new IOException("Unexpected reply to the combined request");
        int first = out.indexOf(MARK_TEMPLATE, s);
        JSONArray arr = new JSONArray(out.substring(s + MARK_STATES.length(), first < 0 ? out.length() : first));
        for (int i = 0; i < arr.length(); i++) {
            Entity e = Entity.from(arr.getJSONObject(i));
            b.states.put(e.id, e);
        }
        int at = first;
        while (at >= 0) {
            int end = out.indexOf(MARK_END, at);
            int next = out.indexOf(MARK_TEMPLATE, at + MARK_TEMPLATE.length());
            if (end < 0) break;
            int i = Integer.parseInt(out.substring(at + MARK_TEMPLATE.length(), end));
            if (i >= 0 && i < keys.size()) b.templates.put(keys.get(i), out.substring(end + 1, next < 0 ? out.length() : next));
            at = next;
        }
        return b;
    }

    String renderTemplate(String template, JSONObject variables) throws IOException {
        JSONObject body = new JSONObject();
        try {
            body.put("template", template);
            if (variables != null && variables.length() > 0) body.put("variables", variables);
        } catch (JSONException ignored) {}
        return request("POST", "/api/template", body.toString());
    }

    /**
     * Numeric history of one entity over the last hours, as averages of hours*perHour equal
     * buckets (empty buckets repeat the previous value). Null if the entity is not numeric.
     */
    float[] history(String entityId, int hours, int perHour) throws IOException, JSONException {
        long now = System.currentTimeMillis(), start = now - hours * 3600000L;
        java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US);
        f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        String path = "/api/history/period/" + f.format(new java.util.Date(start)) + "?filter_entity_id=" + entityId
                + "&end_time=" + f.format(new java.util.Date(now)) + "&minimal_response&no_attributes";
        JSONArray outer = new JSONArray(request("GET", path, null));
        if (outer.length() == 0) return null;
        JSONArray items = outer.getJSONArray(0);
        int n = Math.max(2, hours * perHour);
        double[] sum = new double[n];
        int[] count = new int[n];
        double last = Double.NaN;
        boolean any = false;
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.getJSONObject(i);
            double v = Fmt.parseDouble(it.optString("state"));
            long t = Fmt.parseIso(it.optString("last_changed", it.optString("last_updated")));
            if (Double.isNaN(v) || t < 0) continue;
            any = true;
            int b = (int) Math.max(0, Math.min(n - 1, (t - start) * n / (now - start)));
            sum[b] += v;
            count[b]++;
            if (b == 0 && Double.isNaN(last)) last = v;
        }
        if (!any) return null;
        float[] out = new float[n];
        for (int b = 0; b < n; b++) {
            if (count[b] > 0) last = sum[b] / count[b];
            out[b] = (float) (Double.isNaN(last) ? 0 : last);
        }
        // Leading empty buckets take the first known value instead of 0.
        int first = 0;
        while (first < n && count[first] == 0) first++;
        for (int b = 0; b < first && first < n; b++) out[b] = out[first];
        return out;
    }

    /** Downloads an image (HA-relative paths get the token), scaled down to about maxPx wide. */
    android.graphics.Bitmap bitmap(String url, int maxPx) throws IOException {
        byte[] data;
        if (url.startsWith("http://") || url.startsWith("https://")) {
            data = url.startsWith(base) ? requestBytes("GET", url.substring(base.length()), null)
                    : fetchExternal(url);
        } else {
            data = requestBytes("GET", url.startsWith("/") ? url : "/" + url, null);
        }
        android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int sample = 1;
        while (o.outWidth / (sample * 2) >= maxPx) sample *= 2;
        o = new android.graphics.BitmapFactory.Options();
        o.inSampleSize = sample;
        return android.graphics.BitmapFactory.decodeByteArray(data, 0, data.length, o);
    }

    private static byte[] fetchExternal(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);
            c.setReadTimeout(20000);
            if (c.getResponseCode() != 200) throw new HttpError(c.getResponseCode(), "");
            return readBytes(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private String request(String method, String path, String body) throws IOException {
        return new String(requestBytes(method, path, body), "UTF-8");
    }

    private byte[] requestBytes(String method, String path, String body) throws IOException {
        if (base.length() == 0) throw new IOException("Server URL is not set");
        if (token.length() == 0) throw new IOException("Access token is not set");
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        try {
            if (c instanceof HttpsURLConnection) Tls.configure((HttpsURLConnection) c, insecure);
            c.setConnectTimeout(8000);
            c.setReadTimeout(20000);
            c.setUseCaches(false);
            c.setRequestMethod(method);
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Accept", "application/json");
            if (body != null) {
                byte[] bytes = body.getBytes("UTF-8");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(bytes.length);
                OutputStream os = c.getOutputStream();
                try {
                    os.write(bytes);
                } finally {
                    os.close();
                }
            }
            int code;
            try {
                code = c.getResponseCode();
            } catch (IOException e) {
                // Old Android throws instead of returning 401 when there is no WWW-Authenticate header.
                String m = String.valueOf(e.getMessage());
                if (m.contains("authentication challenge")) throw new HttpError(401, "invalid access token");
                throw e;
            }
            if (code == 401) throw new HttpError(401, "invalid access token");
            if (code < 200 || code >= 300) throw new HttpError(code, shorten(readQuietly(c.getErrorStream())));
            return readBytes(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private static byte[] readBytes(InputStream in) throws IOException {
        if (in == null) return new byte[0];
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(16384);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream(16384);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    private static String readQuietly(InputStream in) {
        try {
            return read(in);
        } catch (IOException e) {
            return "";
        }
    }

    private static String shorten(String s) {
        s = s.replace('\n', ' ').trim();
        return s.length() > 120 ? s.substring(0, 120) + "..." : s;
    }

    /** A short, human readable description of a failure. */
    static String describe(Throwable t) {
        if (t instanceof HttpError || t instanceof HaSocket.CommandError) return t.getMessage();
        if (t instanceof java.net.UnknownHostException) return "unknown host";
        if (t instanceof java.net.ConnectException) return "cannot connect (is the URL and port right?)";
        if (t instanceof java.net.SocketTimeoutException) return "timed out";
        if (t instanceof javax.net.ssl.SSLException) return "HTTPS failed - use the local http:// address";
        if (t instanceof JSONException) return "unexpected response (is this a Home Assistant URL?)";
        String m = t.getMessage();
        return t.getClass().getSimpleName() + (m != null ? ": " + m : "");
    }
}
