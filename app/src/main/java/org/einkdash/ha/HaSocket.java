package org.einkdash.ha;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * A minimal WebSocket client for Home Assistant's WebSocket API
 * (https://developers.home-assistant.io/docs/api/websocket). Android 4.2 has no WebSocket
 * support, and dashboard configs are only available over this API. Blocking: background thread only.
 */
final class HaSocket {
    /** A dashboard as listed in HA's sidebar. urlPath null = the default "Overview" dashboard. */
    static final class Dashboard {
        final String urlPath, title;

        Dashboard(String urlPath, String title) {
            this.urlPath = urlPath;
            this.title = title;
        }
    }

    static final class CommandError extends IOException {
        final String code;

        CommandError(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    private static final int MAX_MESSAGE = 16 * 1024 * 1024;
    private final Socket socket;
    private final InputStream in;
    private final OutputStream out;
    private final SecureRandom random = new SecureRandom();
    private int nextId = 1;

    private HaSocket(Socket s) throws IOException {
        socket = s;
        in = s.getInputStream();
        out = s.getOutputStream();
    }

    /** Connects and authenticates. */
    static HaSocket open(String baseUrl, String token, boolean insecure) throws IOException {
        URL u = new URL(HaClient.normalizeUrl(baseUrl));
        boolean tls = "https".equals(u.getProtocol());
        String host = u.getHost();
        int port = u.getPort() != -1 ? u.getPort() : (tls ? 443 : 80);

        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), 8000);
        s.setSoTimeout(20000);
        if (tls) {
            SSLSocketFactory f = Tls.factory(insecure);
            if (f == null) f = (SSLSocketFactory) SSLSocketFactory.getDefault();
            SSLSocket ssl = (SSLSocket) f.createSocket(s, host, port, true);
            ssl.startHandshake();
            // Unlike HttpsURLConnection, a raw SSLSocket does not check the host name.
            if (!insecure && !HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ssl.getSession())) {
                ssl.close();
                throw new javax.net.ssl.SSLException("certificate does not match " + host);
            }
            s = ssl;
        }

        HaSocket ws = new HaSocket(s);
        try {
            ws.handshake(host, port, u.getPath());
            ws.authenticate(token == null ? "" : token.trim());
        } catch (IOException e) {
            ws.close();
            throw e;
        }
        return ws;
    }

    private void handshake(String host, int port, String basePath) throws IOException {
        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = Base64.encodeToString(nonce, Base64.NO_WRAP);
        String req = "GET " + basePath + "/api/websocket HTTP/1.1\r\n"
                + "Host: " + host + ":" + port + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n\r\n";
        out.write(req.getBytes("UTF-8"));
        out.flush();

        // Read the HTTP response headers, up to the blank line.
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        int state = 0;
        while (state < 4) {
            int b = in.read();
            if (b < 0) throw new EOFException("connection closed during handshake");
            head.write(b);
            if (head.size() > 16384) throw new IOException("bad handshake response");
            state = (b == '\r' && (state == 0 || state == 2)) || (b == '\n' && (state == 1 || state == 3)) ? state + 1 : 0;
        }
        String status = head.toString("UTF-8").split("\r\n")[0];
        if (!status.contains(" 101")) throw new IOException("WebSocket refused: " + status);
    }

    private void authenticate(String token) throws IOException {
        try {
            JSONObject first = new JSONObject(readMessage());
            if (!"auth_required".equals(first.optString("type"))) throw new IOException("unexpected greeting");
            JSONObject auth = new JSONObject();
            auth.put("type", "auth");
            auth.put("access_token", token);
            sendText(auth.toString());
            JSONObject r = new JSONObject(readMessage());
            if ("auth_invalid".equals(r.optString("type"))) throw new HaClient.HttpError(401, "invalid access token");
            if (!"auth_ok".equals(r.optString("type"))) throw new IOException("authentication failed");
        } catch (JSONException e) {
            throw new IOException("unexpected response (is this a Home Assistant URL?)");
        }
    }

    /** Sends a command and returns its "result" value (may be JSONObject, JSONArray or null). */
    Object command(JSONObject msg) throws IOException {
        int id = nextId++;
        try {
            msg.put("id", id);
            sendText(msg.toString());
            while (true) {
                JSONObject r = new JSONObject(readMessage());
                if (r.optInt("id", -1) != id || !"result".equals(r.optString("type"))) continue;
                if (r.optBoolean("success")) return r.opt("result");
                JSONObject err = r.optJSONObject("error");
                throw new CommandError(err != null ? err.optString("code") : "",
                        err != null ? err.optString("message", "command failed") : "command failed");
            }
        } catch (JSONException e) {
            throw new IOException("unexpected response: " + e.getMessage());
        }
    }

    /** All dashboards in the sidebar (uses get_panels, which non-admin users may call too). */
    List<Dashboard> dashboards() throws IOException {
        JSONObject msg = new JSONObject();
        try {
            msg.put("type", "get_panels");
        } catch (JSONException ignored) {}
        Object res = command(msg);
        List<Dashboard> out = new ArrayList<Dashboard>();
        out.add(new Dashboard(null, "Overview"));
        if (res instanceof JSONObject) {
            JSONObject panels = (JSONObject) res;
            Iterator<String> it = panels.keys();
            while (it.hasNext()) {
                JSONObject p = panels.optJSONObject(it.next());
                if (p == null || !"lovelace".equals(p.optString("component_name"))) continue;
                String path = p.optString("url_path");
                if (path.length() == 0 || "lovelace".equals(path)) continue; // the default, already added
                String title = p.isNull("title") ? path : p.optString("title", path);
                out.add(new Dashboard(path, title));
            }
        }
        return out;
    }

    /** The dashboard's raw config (views, cards...). */
    JSONObject dashboardConfig(String urlPath) throws IOException {
        JSONObject msg = new JSONObject();
        try {
            msg.put("type", "lovelace/config");
            msg.put("url_path", urlPath == null ? JSONObject.NULL : urlPath);
            msg.put("force", false);
        } catch (JSONException ignored) {}
        Object res;
        try {
            res = command(msg);
        } catch (CommandError e) {
            if ("config_not_found".equals(e.code)) {
                throw new CommandError(e.code, "this dashboard is auto-generated by HA. In HA, open it, "
                        + "choose the pencil > 'Take control', or pick another dashboard");
            }
            throw e;
        }
        if (!(res instanceof JSONObject)) throw new IOException("dashboard has no config");
        return (JSONObject) res;
    }

    void close() {
        try {
            sendFrame(0x8, new byte[0]);
        } catch (IOException ignored) {}
        try {
            socket.close();
        } catch (IOException ignored) {}
    }

    // ------------------------------------------------------------------ framing (RFC 6455)

    private void sendText(String s) throws IOException {
        sendFrame(0x1, s.getBytes("UTF-8"));
    }

    private void sendFrame(int opcode, byte[] payload) throws IOException {
        ByteArrayOutputStream f = new ByteArrayOutputStream(payload.length + 14);
        f.write(0x80 | opcode);
        int n = payload.length;
        if (n < 126) {
            f.write(0x80 | n);
        } else if (n < 65536) {
            f.write(0x80 | 126);
            f.write(n >>> 8);
            f.write(n);
        } else {
            f.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) f.write(i >= 4 ? 0 : (n >>> (8 * i)));
        }
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        f.write(mask, 0, 4);
        for (int i = 0; i < n; i++) f.write(payload[i] ^ mask[i & 3]);
        synchronized (out) {
            out.write(f.toByteArray());
            out.flush();
        }
    }

    private String readMessage() throws IOException {
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        while (true) {
            int b0 = readByte(), b1 = readByte();
            boolean fin = (b0 & 0x80) != 0;
            int opcode = b0 & 0x0f;
            boolean masked = (b1 & 0x80) != 0;
            long len = b1 & 0x7f;
            if (len == 126) {
                len = (readByte() << 8) | readByte();
            } else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = (len << 8) | readByte();
            }
            if (len < 0 || len + msg.size() > MAX_MESSAGE) throw new IOException("message too large");
            byte[] mask = null;
            if (masked) {
                mask = new byte[4];
                readFully(mask);
            }
            byte[] payload = new byte[(int) len];
            readFully(payload);
            if (mask != null) for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];

            if (opcode == 0x8) throw new EOFException("server closed the connection");
            if (opcode == 0x9) {
                sendFrame(0xA, payload); // ping -> pong
                continue;
            }
            if (opcode == 0xA) continue;
            msg.write(payload, 0, payload.length);
            if (fin) return msg.toString("UTF-8");
        }
    }

    private int readByte() throws IOException {
        int b = in.read();
        if (b < 0) throw new EOFException("connection closed");
        return b;
    }

    private void readFully(byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) throw new EOFException("connection closed");
            off += n;
        }
    }

    /**
     * Long-term statistics of one entity (recorder/statistics_during_period): one value per period
     * over the last days. type is the preferred statistic (change, mean, sum, state, min, max);
     * when a period lacks it, the first available of change/mean/state/sum is used.
     */
    Lv.Stats statistics(String entityId, String period, int days, String type) throws IOException {
        try {
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US);
            f.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
            long now = System.currentTimeMillis();
            JSONObject m = new JSONObject().put("type", "recorder/statistics_during_period")
                    .put("start_time", f.format(new java.util.Date(now - days * 86400000L)))
                    .put("end_time", f.format(new java.util.Date(now)))
                    .put("statistic_ids", new JSONArray().put(entityId))
                    .put("period", period)
                    .put("types", new JSONArray().put("change").put("mean").put("sum").put("state").put("min").put("max"));
            Object r = command(m);
            if (!(r instanceof JSONObject)) return null;
            JSONArray rows = ((JSONObject) r).optJSONArray(entityId);
            if (rows == null) return null;
            String[] order = {type, "change", "mean", "state", "sum"};
            List<Long> starts = new ArrayList<Long>();
            List<Float> values = new ArrayList<Float>();
            for (int i = 0; i < rows.length(); i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                double v = Double.NaN;
                for (String k : order) {
                    if (k != null && row.has(k) && !row.isNull(k)) {
                        v = row.optDouble(k, Double.NaN);
                        if (!Double.isNaN(v)) break;
                    }
                }
                if (Double.isNaN(v)) continue;
                Object st = row.opt("start");
                long t = st instanceof Number ? ((Number) st).longValue() : Fmt.parseIso(String.valueOf(st));
                if (t > 0 && t < 100000000000L) t *= 1000; // seconds (older HA) -> ms
                starts.add(t);
                values.add((float) v);
            }
            long[] s = new long[starts.size()];
            float[] v = new float[values.size()];
            for (int i = 0; i < s.length; i++) {
                s[i] = starts.get(i);
                v[i] = values.get(i);
            }
            return new Lv.Stats(s, v, period);
        } catch (JSONException e) {
            throw new IOException("unexpected statistics response");
        }
    }

    /** Weather forecast via weather/subscribe_forecast: waits for the first event, then returns. */
    JSONArray forecast(String entityId, String type) throws IOException {
        int id = nextId++;
        try {
            JSONObject msg = new JSONObject();
            msg.put("id", id);
            msg.put("type", "weather/subscribe_forecast");
            msg.put("entity_id", entityId);
            msg.put("forecast_type", type == null ? "daily" : type);
            sendText(msg.toString());
            for (int guard = 0; guard < 50; guard++) {
                JSONObject r = new JSONObject(readMessage());
                if (r.optInt("id", -1) != id) continue;
                if ("result".equals(r.optString("type")) && !r.optBoolean("success")) return null;
                if ("event".equals(r.optString("type"))) {
                    JSONObject ev = r.optJSONObject("event");
                    return ev == null ? null : ev.optJSONArray("forecast");
                }
            }
            return null;
        } catch (JSONException e) {
            throw new IOException("unexpected forecast response");
        }
    }

    private Object tryCommand(String type, Object... kv) {
        try {
            JSONObject m = new JSONObject().put("type", type);
            for (int i = 0; i + 1 < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
            return command(m);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Fetches a dashboard config plus the registry details HA's frontend uses with it:
     * display precision, areas (for area cards and auto-entities), favorite cover positions.
     */
    static Lovelace importDashboard(String url, String token, boolean insecure, String urlPath) throws IOException {
        HaSocket ws = open(url, token, insecure);
        try {
            JSONObject config = ws.dashboardConfig(urlPath);
            if (config.optJSONArray("views") == null) {
                throw new CommandError("strategy", "this dashboard is generated automatically. In HA, open it, "
                        + "choose the pencil > 'Take control', or pick another dashboard");
            }
            JSONObject extras = new JSONObject();
            try {
                Object cfg = ws.tryCommand("get_config");
                JSONObject units = cfg instanceof JSONObject ? ((JSONObject) cfg).optJSONObject("unit_system") : null;
                if (units != null) extras.put("temp_unit", units.optString("temperature", ""));
                JSONObject precision = new JSONObject(), entityArea = new JSONObject(), areas = new JSONObject();
                JSONArray all = new JSONArray();
                JSONObject deviceArea = new JSONObject();
                Object devs = ws.tryCommand("config/device_registry/list");
                if (devs instanceof JSONArray) {
                    JSONArray a = (JSONArray) devs;
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject d = a.optJSONObject(i);
                        if (d != null && !d.isNull("area_id")) deviceArea.put(d.optString("id"), d.optString("area_id"));
                    }
                }
                Object ar = ws.tryCommand("config/area_registry/list");
                if (ar instanceof JSONArray) {
                    JSONArray a = (JSONArray) ar;
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject o = a.optJSONObject(i);
                        if (o != null) areas.put(o.optString("area_id"), o.optString("name"));
                    }
                }
                Object reg = ws.tryCommand("config/entity_registry/list_for_display");
                JSONArray ents = reg instanceof JSONObject ? ((JSONObject) reg).optJSONArray("entities") : null;
                if (ents != null) {
                    for (int i = 0; i < ents.length(); i++) {
                        JSONObject o = ents.optJSONObject(i);
                        if (o == null) continue;
                        String eid = o.optString("ei", o.optString("entity_id", ""));
                        if (eid.length() == 0) continue;
                        all.put(eid);
                        if (o.has("dp")) precision.put(eid, o.optInt("dp"));
                        String area = o.optString("ai", "");
                        if (area.length() == 0 && o.has("di")) area = deviceArea.optString(o.optString("di"), "");
                        if (area.length() > 0) entityArea.put(eid, area);
                    }
                }
                extras.put("precision", precision).put("entity_area", entityArea).put("areas", areas).put("entities", all);

                // Favorite positions, only for covers that use the favorite feature.
                JSONObject favorites = new JSONObject(), favoritesTilt = new JSONObject();
                String text = config.toString();
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"entity\":\"(cover\\.[a-z0-9_]+)\"").matcher(text);
                java.util.Set<String> covers = new java.util.HashSet<String>();
                if (text.contains("-favorite")) while (m.find()) covers.add(m.group(1));
                for (String cover : covers) {
                    Object r = ws.tryCommand("config/entity_registry/get", "entity_id", cover);
                    if (!(r instanceof JSONObject)) {
                        // Fallback: the batch form ({entity_id: entry}).
                        Object batch = ws.tryCommand("config/entity_registry/get_entries", "entity_ids", new JSONArray().put(cover));
                        r = batch instanceof JSONObject ? ((JSONObject) batch).optJSONObject(cover) : null;
                    }
                    if (!(r instanceof JSONObject)) continue;
                    JSONObject opts = ((JSONObject) r).optJSONObject("options");
                    JSONObject co = opts == null ? null : opts.optJSONObject("cover");
                    JSONArray fav = co == null ? null : co.optJSONArray("favorite_positions");
                    if (fav != null) favorites.put(cover, fav);
                    JSONArray favTilt = co == null ? null : co.optJSONArray("favorite_tilt_positions");
                    if (favTilt != null) favoritesTilt.put(cover, favTilt);
                }
                extras.put("favorites", favorites).put("favorites_tilt", favoritesTilt);
            } catch (JSONException ignored) {}
            return new Lovelace(config, extras);
        } finally {
            ws.close();
        }
    }

}
