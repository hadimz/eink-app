package org.einkdash.ha;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.text.Html;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** HA's built-in dashboard cards, redrawn natively in black and white. */
final class Cards {
    private Cards() {}

    // ================================================================== base

    abstract static class Card {
        final JSONObject cfg;
        final Lv.Host h;
        final Context c;
        private View root;

        Card(JSONObject cfg, Lv.Host h) {
            this.cfg = cfg;
            this.h = h;
            this.c = h.ctx();
        }

        abstract View build();

        /** Refreshes the card from current data. Must only touch views whose content changed. */
        void update() {}

        void needs(Lv.Needs n) {
            n.entity(entity());
            Lv.conditionEntities(cfg.optJSONArray("visibility"), n);
        }

        /** {columns of 12, rows (0 = natural height)} in a sections view. */
        int[] grid() { return Lv.gridSize(cfg, 12, 0); }

        boolean framed() { return true; }

        boolean visible() { return Lv.visibleByConfig(h, cfg); }

        List<Card> children() { return new ArrayList<Card>(); }

        final View view() {
            if (root == null) {
                root = build();
                if (framed()) {
                    root.setBackgroundDrawable(frame(c, cfg));
                    if (root.getPaddingLeft() == 0 && root.getPaddingTop() == 0) {
                        // card_mod's ha-card padding where given (e.g. "padding: 0" in a tight slot), else 12.
                        float[] cp = Css.box(Css.of(cfg).props("ha-card"), "padding", 14);
                        root.setPadding(dp(cp[3] >= 0 ? cp[3] : 12), dp(cp[0] >= 0 ? cp[0] : 12),
                                dp(cp[1] >= 0 ? cp[1] : 12), dp(cp[2] >= 0 ? cp[2] : 12));
                    }
                }
                update();
            }
            return root;
        }

        String entity() { return cfg.optString("entity", ""); }

        /** The card's frame: white with a black outline, or card_mod's ha-card background/border/radius. */
        static android.graphics.drawable.GradientDrawable frame(Context c, JSONObject cfg) {
            android.graphics.drawable.GradientDrawable g = Widgets.cardBackground(c, true, false);
            java.util.Map<String, String> p = Css.of(cfg).props("ha-card");
            if (p.isEmpty()) return g;
            String bgv = p.get("background-color");
            if (bgv == null) bgv = p.get("background");
            if (bgv != null) {
                Integer fill = Css.firstColor(bgv);
                g.setColor(fill != null ? fill : Color.TRANSPARENT);
            }
            if (p.containsKey("border") || p.containsKey("border-width") || p.containsKey("border-color")) {
                Css.Border b = Css.side(p, "top", Color.BLACK);
                if (b == null) g.setStroke(0, Color.TRANSPARENT);
                else g.setStroke(Math.max(1, Ui.dp(c, b.width)), b.color);
            }
            float r = Css.length(p.get("border-radius"), 14);
            if (r >= 0) g.setCornerRadius(Ui.dp(c, r));
            return g;
        }

        /** card_mod's ha-card background colour, or null. */
        static Integer cardColor(JSONObject cfg) {
            java.util.Map<String, String> p = Css.of(cfg).props("ha-card");
            String bgv = p.get("background-color");
            if (bgv == null) bgv = p.get("background");
            return Css.firstColor(bgv);
        }

        Entity e() { return h.state(entity()); }

        int dp(float v) { return Ui.dp(c, v); }

        float sp(float v) { return v * h.scale(); }

        TextView text(float size, boolean bold) {
            TextView t = new TextView(c);
            t.setTextColor(Color.BLACK);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(size));
            if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setIncludeFontPadding(false);
            return t;
        }

        TextView line(float size, boolean bold) {
            TextView t = text(size, bold);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            return t;
        }

        Widgets.IconView icon() { return new Widgets.IconView(c); }

        LinearLayout row() {
            LinearLayout l = new LinearLayout(c);
            l.setOrientation(LinearLayout.HORIZONTAL);
            l.setGravity(Gravity.CENTER_VERTICAL);
            return l;
        }

        LinearLayout col() {
            LinearLayout l = new LinearLayout(c);
            l.setOrientation(LinearLayout.VERTICAL);
            return l;
        }

        LinearLayout.LayoutParams lp(int w, int h) { return new LinearLayout.LayoutParams(w, h); }

        LinearLayout.LayoutParams weight(float wt) {
            return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, wt);
        }

        /** tap_action / hold_action for a view. */
        void bind(View v, final String entityId, final String defaultTap) {
            v.setOnClickListener(new View.OnClickListener() {
                public void onClick(View x) { h.action(cfg.optJSONObject("tap_action"), entityId, defaultTap); }
            });
            v.setOnLongClickListener(new View.OnLongClickListener() {
                public boolean onLongClick(View x) {
                    h.action(cfg.optJSONObject("hold_action"), entityId, entityId.length() > 0 ? "more-info" : "none");
                    return true;
                }
            });
        }

        String defaultTap(String entityId) {
            int dot = entityId.indexOf('.');
            return dot > 0 && Lv.toggleable(entityId.substring(0, dot)) ? "toggle" : "more-info";
        }

        String iconFor(Entity e) {
            String i = cfg.optString("icon", "");
            return i.length() > 0 ? Lv.text(h, i, Lv.vars(cfg)) : Icons.forEntity(e);
        }
    }

    // ================================================================== factory

    static Card create(JSONObject cfg, Lv.Host h) {
        if (cfg == null) return new Placeholder(new JSONObject(), h, "?");
        String type = cfg.optString("type", "");
        switch (type) {
            case "tile": return new Tile(cfg, h);
            case "heading": return new Heading(cfg, h);
            case "sensor": return new Sensor(cfg, h);
            case "gauge": return new GaugeCard(cfg, h);
            case "weather-forecast": return new Weather(cfg, h);
            case "clock": return new Clock(cfg, h);
            case "entities": return new Entities(cfg, h);
            case "glance": return new Glance(cfg, h);
            case "button": return new ButtonCard(cfg, h);
            case "entity": return new EntityCard(cfg, h);
            case "alarm-panel": return new EntityCard(cfg, h);
            case "markdown": return new Markdown(cfg, h);
            case "thermostat":
            case "humidifier": return new Thermostat(cfg, h);
            case "light": return new LightCard(cfg, h);
            case "media-control": return new Media(cfg, h);
            case "picture":
            case "picture-entity":
            case "picture-glance":
            case "picture-elements": return new Picture(cfg, h);
            case "statistics-graph":
                if ("bar".equals(cfg.optString("chart_type"))) return new StatisticsBars(cfg, h);
                return new History(cfg, h);
            case "history-graph":
            case "statistic": return new History(cfg, h);
            case "vertical-stack":
            case "horizontal-stack":
            case "grid": return new Stack(cfg, h);
            case "conditional": return new Conditional(cfg, h);
            case "area": return new Area(cfg, h);
            default:
                if (type.startsWith("custom:")) {
                    Card cc = CustomCards.create(cfg, h);
                    if (cc != null) return cc;
                }
                return new Placeholder(cfg, h, type);
        }
    }

    // ================================================================== tile

    static final class Tile extends Card {
        private Widgets.IconView icon;
        private TextView name, state;
        private final List<Features.Feature> features = new ArrayList<Features.Feature>();

        Tile(JSONObject cfg, Lv.Host h) {
            super(cfg, h);
            JSONArray f = cfg.optJSONArray("features");
            if (f != null) {
                for (int i = 0; i < f.length(); i++) {
                    Features.Feature ft = Features.create(f.optJSONObject(i), this, entity());
                    if (ft != null) features.add(ft);
                }
            }
        }

        @Override int[] grid() {
            boolean vertical = cfg.optBoolean("vertical", false);
            boolean inline = "inline".equals(cfg.optString("features_position"));
            int rows = (vertical ? 2 : 1) + (inline ? 0 : features.size());
            return Lv.gridSize(cfg, 6, rows);
        }

        @Override View build() {
            LinearLayout root = col();
            int p = dp(10);
            root.setPadding(p, dp(6), p, dp(6));
            boolean vertical = cfg.optBoolean("vertical", false);
            icon = icon();
            name = line(15, true);
            state = line(13, false);
            state.setTextColor(0xFF333333);
            LinearLayout top;
            if (vertical) {
                top = col();
                top.setGravity(Gravity.CENTER);
                top.addView(icon, lp(dp(36), dp(36)));
                name.setGravity(Gravity.CENTER);
                state.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams l = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                l.topMargin = dp(4);
                top.addView(name, l);
                top.addView(state, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                top = row();
                top.addView(icon, lp(dp(36), dp(36)));
                LinearLayout texts = col();
                texts.addView(name);
                LinearLayout.LayoutParams l = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                l.topMargin = dp(3);
                texts.addView(state, l);
                LinearLayout.LayoutParams tl = weight(1);
                tl.leftMargin = dp(10);
                top.addView(texts, tl);
            }
            boolean inline = "inline".equals(cfg.optString("features_position"));
            if (inline && !vertical) {
                // Inline features share the row with the name. In a wide tile (8+ columns, e.g. a
                // row per blind) they take most of it, so their buttons stay big; else a fixed 130 dp.
                int cols = cfg.has("grid_options") ? Lv.gridSize(cfg, 6, 0)[0] : cfg.optInt("_columns", 6);
                boolean wide = cols >= 8;
                for (Features.Feature f : features) {
                    LinearLayout.LayoutParams fl = wide
                            ? new LinearLayout.LayoutParams(0, dp(44), 1.9f)
                            : lp(dp(130), dp(40));
                    fl.leftMargin = dp(8);
                    top.addView(f.view(), fl);
                }
            }
            root.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            if (!inline || vertical) {
                // Taller than it needs (grid_options rows above the natural count): the spare rows make
                // the feature buttons taller, up to 64 dp, which is easier to hit on e-ink.
                boolean inl = inline && !vertical;
                int natural = (vertical ? 2 : 1) + (inl ? 0 : features.size());
                int extra = Math.max(0, Lv.gridSize(cfg, 6, natural)[1] - natural);
                int fh = features.isEmpty() ? 40 : Math.min(64, 40 + extra * 56 / features.size());
                for (Features.Feature f : features) {
                    LinearLayout.LayoutParams fl = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(fh));
                    fl.topMargin = dp(8);
                    root.addView(f.view(), fl);
                }
            }
            String id = entity();
            bind(root, id, "more-info");
            final JSONObject iconTap = cfg.optJSONObject("icon_tap_action");
            final String eid = id;
            icon.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { h.action(iconTap, eid, defaultTap(eid)); }
            });
            return root;
        }

        @Override void update() {
            Entity e = e();
            Lv.set(name, Lv.name(h, cfg, e));
            Lv.set(state, cfg.optBoolean("hide_state", false) ? "" : stateContent(h, cfg, e));
            icon.set(iconFor(e), Color.BLACK, Lv.active(e) ? Widgets.IconView.CIRCLE_FILLED : Widgets.IconView.CIRCLE_GREY);
            for (Features.Feature f : features) f.update(e);
        }
    }

    /** The tile card's "state_content": state, last-changed, or attribute names. */
    static String stateContent(Lv.Host h, JSONObject cfg, Entity e) {
        if (e == null) return "";
        Object sc = cfg.opt("state_content");
        List<String> parts = new ArrayList<String>();
        if (sc instanceof String) parts.add((String) sc);
        else if (sc instanceof JSONArray) {
            JSONArray a = (JSONArray) sc;
            for (int i = 0; i < a.length(); i++) parts.add(a.optString(i));
        }
        if (parts.isEmpty()) return Lv.stateLine(e);
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            String v;
            if ("state".equals(p)) {
                String u = Fmt.unit(e);
                v = Fmt.value(e) + (u.length() > 0 ? (u.startsWith("°") || "%".equals(u) ? u : " " + u) : "");
            } else if ("last_changed".equals(p) || "last-changed".equals(p) || "last_updated".equals(p)) {
                long t = Fmt.parseIso(e.lastChanged);
                v = t > 0 ? Fmt.ago(t) : "";
            } else if ("brightness".equals(p) && e.has("brightness")) {
                v = Math.round(e.num("brightness", 0) * 100 / 255) + "%";
            } else if (e.has(p)) {
                v = Fmt.number(e.attr(p));
                if ("current_position".equals(p) || "percentage".equals(p) || "humidity".equals(p)) v += "%";
                else if (p.contains("temperature")) v += "°";
            } else {
                v = "";
            }
            if (v.length() == 0) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(v);
        }
        return sb.toString();
    }

    // ================================================================== heading

    static final class Heading extends Card {
        private Widgets.IconView icon;
        private TextView title;
        private final List<Object[]> badges = new ArrayList<Object[]>(); // {cfg, IconView, TextView}

        Heading(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override boolean framed() { return false; }

        @Override View build() {
            LinearLayout root = row();
            root.setPadding(dp(4), dp(10), dp(4), dp(2));
            boolean subtitle = "subtitle".equals(cfg.optString("heading_style"));
            String ic = cfg.optString("icon", "");
            if (ic.length() > 0) {
                icon = icon();
                root.addView(icon, lp(dp(subtitle ? 18 : 22), dp(subtitle ? 18 : 22)));
                icon.set(ic, Color.BLACK, Widgets.IconView.PLAIN);
            }
            title = line(subtitle ? 15 : 20, !subtitle);
            if (subtitle) title.setTextColor(0xFF333333);
            LinearLayout.LayoutParams tl = weight(1);
            tl.leftMargin = icon != null ? dp(6) : 0;
            root.addView(title, tl);
            JSONArray b = cfg.optJSONArray("badges");
            if (b != null) {
                for (int i = 0; i < b.length(); i++) {
                    Object o = b.opt(i);
                    JSONObject bc = o instanceof JSONObject ? (JSONObject) o : Lv.data(null, "entity", String.valueOf(o));
                    Widgets.IconView bi = icon();
                    TextView bt = line(14, false);
                    LinearLayout pill = row();
                    pill.setPadding(dp(6), 0, 0, 0);
                    if (bc.optBoolean("show_icon", true)) pill.addView(bi, lp(dp(18), dp(18)));
                    LinearLayout.LayoutParams l = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    l.leftMargin = dp(3);
                    pill.addView(bt, l);
                    final String be = bc.optString("entity", "");
                    final JSONObject tap = bc.optJSONObject("tap_action");
                    pill.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) { h.action(tap, be, "more-info"); }
                    });
                    root.addView(pill);
                    badges.add(new Object[]{bc, bi, bt});
                }
            }
            JSONObject tap = cfg.optJSONObject("tap_action");
            if (tap != null) bind(title, "", "none");
            return root;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            n.template(cfg.optString("heading", ""), Lv.vars(cfg));
            for (Object[] b : badges) {
                JSONObject bc = (JSONObject) b[0];
                n.entity(bc.optString("entity", ""));
                Lv.conditionEntities(bc.optJSONArray("visibility"), n);
            }
        }

        @Override void update() {
            Lv.set(title, Lv.text(h, cfg.optString("heading", ""), Lv.vars(cfg)));
            for (Object[] b : badges) {
                JSONObject bc = (JSONObject) b[0];
                Entity e = h.state(bc.optString("entity", ""));
                String ic = bc.optString("icon", "");
                ((Widgets.IconView) b[1]).set(ic.length() > 0 ? ic : Icons.forEntity(e), Color.BLACK, Widgets.IconView.PLAIN);
                String txt = bc.optBoolean("show_state", true) ? stateContent(h, bc, e) : "";
                Lv.set((TextView) b[2], txt);
                View pill = (View) ((View) b[1]).getParent();
                JSONArray vis = bc.optJSONArray("visibility");
                Lv.visible(pill, vis == null || Lv.all(h, vis));
            }
        }
    }

    // ================================================================== sensor (value + line graph)

    static final class Sensor extends Card {
        private TextView name, value, unit;
        private Widgets.IconView icon;
        private Widgets.LineGraph graph;

        Sensor(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override int[] grid() { return Lv.gridSize(cfg, 6, 2); }

        /** card_mod "ha-card { flex-direction: row }": icon, name and value on one line (a compact row). */
        private boolean rowLayout() {
            String fd = Css.of(cfg).props("ha-card").get("flex-direction");
            return fd != null && fd.trim().startsWith("row");
        }

        private View buildRow() {
            LinearLayout root = row();
            float[] pad = Css.box(Css.of(cfg).props("ha-card"), "padding", 14);
            root.setPadding(dp(pad[3] >= 0 ? pad[3] : 12), dp(pad[0] >= 0 ? pad[0] : 6),
                    dp(pad[1] >= 0 ? pad[1] : 12), dp(pad[2] >= 0 ? pad[2] : 6));
            icon = icon();
            float ipx = CardMod.cssPx(cfg, ".icon", "--mdc-icon-size");
            int is = dp(ipx > 0 ? ipx : 24);
            LinearLayout.LayoutParams il = lp(is, is);
            il.rightMargin = dp(6);
            root.addView(icon, il);
            name = line(15, false);
            float npx = CardMod.fontPx(cfg, ".name");
            if (npx > 0) name.setTextSize(TypedValue.COMPLEX_UNIT_DIP, npx * h.scale());
            name.setTextColor(0xFF333333);
            CardMod.style(cfg, ".name", name);
            LinearLayout.LayoutParams nl = weight(1);
            nl.rightMargin = dp(8);
            root.addView(name, nl);
            value = text(28, false);
            float vpx = CardMod.fontPx(cfg, ".value");
            if (vpx > 0) value.setTextSize(TypedValue.COMPLEX_UNIT_DIP, vpx * h.scale());
            value.setSingleLine(true);
            CardMod.style(cfg, ".value", value);
            // Value and unit share a bottom line, like HA's align-items: baseline.
            LinearLayout vu = new LinearLayout(c);
            vu.setOrientation(LinearLayout.HORIZONTAL);
            vu.setGravity(Gravity.BOTTOM);
            vu.addView(value);
            unit = text(16, false);
            float upx = CardMod.fontPx(cfg, ".measurement");
            if (upx > 0) unit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, upx * h.scale());
            unit.setTextColor(0xFF333333);
            CardMod.style(cfg, ".measurement", unit);
            unit.setSingleLine(true);
            LinearLayout.LayoutParams ul = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ul.leftMargin = dp(2);
            ul.bottomMargin = dp(2);
            vu.addView(unit, ul);
            root.addView(vu);
            bind(root, entity(), "more-info");
            return root;
        }

        @Override View build() {
            if (rowLayout() && !"line".equals(cfg.optString("graph"))) return buildRow();
            LinearLayout root = col();
            root.setPadding(dp(12), dp(10), dp(12), dp(4));
            boolean center = CardMod.centered(cfg);
            LinearLayout head = row();
            name = line(15, false);
            name.setTextColor(0xFF333333);
            icon = icon();
            if (center) {
                name.setGravity(Gravity.CENTER);
                head.addView(new View(c), lp(dp(24), dp(24))); // balances the icon so the name is centered
            }
            head.addView(name, weight(1));
            head.addView(icon, lp(dp(24), dp(24)));
            root.addView(head);
            LinearLayout vrow = row();
            vrow.setGravity((center ? Gravity.CENTER_HORIZONTAL : Gravity.LEFT) | Gravity.BOTTOM);
            value = text(36, false);
            float vpx = CardMod.fontPx(cfg, ".value");
            if (vpx > 0) value.setTextSize(TypedValue.COMPLEX_UNIT_DIP, vpx * h.scale());
            unit = text(18, false);
            float upx = CardMod.fontPx(cfg, ".measurement");
            if (upx > 0) unit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, upx * h.scale());
            unit.setTextColor(0xFF333333);
            vrow.addView(value);
            LinearLayout.LayoutParams ul = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ul.leftMargin = dp(4);
            ul.bottomMargin = dp(3);
            vrow.addView(unit, ul);
            root.addView(vrow, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            if ("line".equals(cfg.optString("graph"))) {
                graph = new Widgets.LineGraph(c);
                LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
                gl.topMargin = dp(2);
                root.addView(graph, gl);
                graph.setMinimumHeight(dp(16));
            }
            bind(root, entity(), "more-info");
            return root;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            if (graph != null) {
                int hours = cfg.optInt("hours_to_show", 24);
                n.history.put(entity(), hours * 100 + (cfg.optInt("detail", 1) == 2 ? 12 : 1));
            }
        }

        @Override void update() {
            Entity e = e();
            Lv.set(name, Lv.name(h, cfg, e));
            String ic = iconFor(e);
            icon.set(ic, Color.BLACK, Widgets.IconView.PLAIN);
            Lv.set(value, e == null ? "" : Fmt.value(e));
            Lv.set(unit, e == null ? "" : (cfg.has("unit") ? cfg.optString("unit") : Fmt.unit(e)));
            if (graph != null) graph.setValues(h.history(entity()));
        }
    }

    /** Reads the few card_mod CSS settings that matter for layout (font sizes, centering). */
    static final class CardMod {
        private CardMod() {}

        static String css(JSONObject cfg) {
            JSONObject cm = cfg.optJSONObject("card_mod");
            if (cm == null) return "";
            Object st = cm.opt("style");
            return st == null ? "" : st.toString();
        }

        /** The raw value of a property in the block for selector, or null. */
        static String cssValue(JSONObject cfg, String selector, String property) {
            String css = css(cfg);
            int i = css.indexOf(selector);
            if (i < 0) return null;
            int end = css.indexOf('}', i);
            String block = css.substring(i, end < 0 ? css.length() : end);
            Matcher m = Pattern.compile("(?<![\\w-])" + Pattern.quote(property) + ":\\s*([^;}]+)").matcher(block);
            return m.find() ? m.group(1).replace("!important", "").trim() : null;
        }

        /** card_mod color and font-weight for a part of the card (".name", ".value"...). */
        static void style(JSONObject cfg, String selector, TextView t) {
            Integer col = Css.color(cssValue(cfg, selector, "color"));
            if (col != null) t.setTextColor(col);
            String fw = cssValue(cfg, selector, "font-weight");
            if (fw != null) t.setTypeface(Css.bold(fw, false) ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }

        /** A px value of any property in the block for selector (e.g. ".icon", "--mdc-icon-size"), or -1. */
        static float cssPx(JSONObject cfg, String selector, String property) {
            String css = css(cfg);
            int i = css.indexOf(selector);
            if (i < 0) return -1;
            int end = css.indexOf('}', i);
            String block = css.substring(i, end < 0 ? css.length() : end);
            Matcher m = Pattern.compile(Pattern.quote(property) + ":\\s*([0-9.]+)px").matcher(block);
            return m.find() ? Float.parseFloat(m.group(1)) : -1;
        }

        static float fontPx(JSONObject cfg, String selector) {
            String css = css(cfg);
            int i = css.indexOf(selector);
            if (i < 0) return -1;
            int end = css.indexOf('}', i);
            String block = css.substring(i, end < 0 ? css.length() : end);
            Matcher m = Pattern.compile("font-size:\\s*([0-9.]+)px").matcher(block);
            return m.find() ? Float.parseFloat(m.group(1)) : -1;
        }

        static boolean centered(JSONObject cfg) {
            return css(cfg).replace(" ", "").contains("text-align:center");
        }
    }

    // ================================================================== gauge

    static final class GaugeCard extends Card {
        private Widgets.Gauge gauge;
        private TextView name;

        GaugeCard(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override int[] grid() { return Lv.gridSize(cfg, 6, 0); }

        @Override View build() {
            LinearLayout root = col();
            root.setGravity(Gravity.CENTER_HORIZONTAL);
            gauge = new Widgets.Gauge(c);
            root.setPadding(dp(8), dp(8), dp(8), dp(8));
            gauge.setup(cfg.optDouble("min", 0), cfg.optDouble("max", 100), cfg.optBoolean("needle", false), h.scale());
            // Weight: in a fixed-height card the gauge takes what's left after the name, never more.
            root.addView(gauge, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            name = line(15, false);
            name.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams nl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            nl.topMargin = dp(4);
            root.addView(name, nl);
            bind(root, entity(), "more-info");
            return root;
        }

        @Override void update() {
            Entity e = e();
            Lv.set(name, Lv.name(h, cfg, e));
            if (e == null) return;
            String u = cfg.has("unit") ? cfg.optString("unit") : Fmt.unit(e);
            gauge.setValue(Fmt.parseDouble(e.state), Fmt.value(e), u);
        }
    }

    // ================================================================== weather

    static final class Weather extends Card {
        private Widgets.IconView icon;
        private TextView cond, name, temp, unit, extra;
        private LinearLayout forecastRow;
        private String forecastSig = "";

        Weather(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        private boolean showForecast() { return cfg.optBoolean("show_forecast", true); }

        private boolean showCurrent() { return cfg.optBoolean("show_current", true); }

        @Override int[] grid() { return Lv.gridSize(cfg, 12, showForecast() && showCurrent() ? 4 : 2); }

        /**
         * Half width or less (6 of 12 columns, its own or a mod-card's around it): the condition goes
         * on top with the icon under it, so both fit next to the temperature.
         */
        private boolean narrow() {
            int cols = cfg.has("grid_options") ? Lv.gridSize(cfg, 12, 0)[0] : cfg.optInt("_columns", 12);
            return cols <= 6;
        }

        @Override View build() {
            LinearLayout root = col();
            root.setGravity(Gravity.CENTER_VERTICAL);
            if (showCurrent()) {
                LinearLayout cur = row();
                icon = icon();
                cond = line(18, true);
                name = line(14, false);
                name.setTextColor(0xFF333333);
                if (narrow()) {
                    LinearLayout stack = col();
                    stack.addView(cond);
                    LinearLayout.LayoutParams il = lp(dp(44), dp(44));
                    il.topMargin = dp(2);
                    stack.addView(icon, il);
                    cur.addView(stack, weight(1));
                } else {
                    cur.addView(icon, lp(dp(56), dp(56)));
                    LinearLayout left = col();
                    left.addView(cond);
                    left.addView(name);
                    LinearLayout.LayoutParams ll = weight(1);
                    ll.leftMargin = dp(10);
                    cur.addView(left, ll);
                }
                LinearLayout right = col();
                right.setGravity(Gravity.RIGHT);
                // Only as wide as its text: a fixed minimum left a narrow (6-column) card no room
                // for the condition, so only the icon showed.
                LinearLayout.LayoutParams rl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rl.leftMargin = dp(6);
                LinearLayout tr = row();
                tr.setGravity(Gravity.BOTTOM);
                temp = text(32, false);
                unit = text(16, false);
                tr.addView(temp);
                LinearLayout.LayoutParams ul = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                ul.bottomMargin = dp(4);
                ul.leftMargin = dp(2);
                tr.addView(unit, ul);
                LinearLayout.LayoutParams rr = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rr.gravity = Gravity.RIGHT;
                right.addView(tr, rr);
                extra = line(13, false);
                extra.setTextColor(0xFF333333);
                LinearLayout.LayoutParams er = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                er.gravity = Gravity.RIGHT;
                right.addView(extra, er);
                cur.addView(right, rl);
                root.addView(cur, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            if (showForecast()) {
                forecastRow = row();
                forecastRow.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams fl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                fl.topMargin = dp(10);
                root.addView(forecastRow, fl);
            }
            bind(root, entity(), "more-info");
            return root;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            if (showForecast()) n.forecasts.put(entity(), cfg.optString("forecast_type", "daily"));
        }

        private String t(Object v) {
            double d = v instanceof Number ? ((Number) v).doubleValue() : Fmt.parseDouble(String.valueOf(v));
            if (Double.isNaN(d)) return "";
            return cfg.optBoolean("round_temperature", false) ? String.valueOf(Math.round(d)) : Fmt.number(String.valueOf(d));
        }

        @Override void update() {
            Entity e = e();
            if (e == null) return;
            String u = e.attr("temperature_unit");
            if (icon != null) {
                icon.set(Icons.weather(e.state), Color.BLACK, Widgets.IconView.PLAIN);
                Lv.set(cond, Fmt.pretty(e.state));
                Lv.set(name, Lv.name(h, cfg, e));
                Lv.set(temp, t(e.attrs.opt("temperature")));
                Lv.set(unit, u);
                String x = "";
                String attr = cfg.optString("secondary_info_attribute", "");
                if (attr.length() > 0 && e.has(attr)) x = Fmt.pretty(attr) + " " + Fmt.number(e.attr(attr));
                else if (e.has("apparent_temperature")) x = "Feels like " + t(e.attrs.opt("apparent_temperature")) + u;
                else if (e.has("humidity")) x = "Humidity " + Fmt.number(e.attr("humidity")) + "%";
                Lv.set(extra, x);
            }
            if (forecastRow != null) {
                JSONArray f = h.forecast(entity());
                String sig = f == null ? "" : f.toString();
                if (sig.equals(forecastSig)) return;
                forecastSig = sig;
                forecastRow.removeAllViews();
                if (f == null) return;
                boolean daily = !"hourly".equals(cfg.optString("forecast_type", "daily"));
                int count = Math.min(f.length(), Math.max(3, Math.min(8, h.widthDp() / 75)));
                for (int i = 0; i < count; i++) {
                    JSONObject it = f.optJSONObject(i);
                    if (it == null) continue;
                    LinearLayout cell = col();
                    cell.setGravity(Gravity.CENTER_HORIZONTAL);
                    long ts = Fmt.parseIso(it.optString("datetime"));
                    String label = ts < 0 ? "" : new SimpleDateFormat(daily ? "EEE" : "HH:mm", Locale.getDefault()).format(new Date(ts));
                    if (it.has("is_daytime") && !it.optBoolean("is_daytime")) label += " night";
                    TextView d = line(13, false);
                    d.setText(label);
                    d.setGravity(Gravity.CENTER);
                    cell.addView(d);
                    Widgets.IconView wi = icon();
                    wi.set(Icons.weather(it.optString("condition")), Color.BLACK, Widgets.IconView.PLAIN);
                    cell.addView(wi, lp(dp(30), dp(30)));
                    TextView hi = line(14, true);
                    hi.setText(t(it.opt("temperature")) + "°");
                    cell.addView(hi);
                    if (it.has("templow")) {
                        TextView lo = line(13, false);
                        lo.setTextColor(0xFF444444);
                        lo.setText(t(it.opt("templow")) + "°");
                        cell.addView(lo);
                    }
                    forecastRow.addView(cell, weight(1));
                }
            }
        }
    }

    // ================================================================== clock

    static final class Clock extends Card {
        private TextView time, date;
        private Widgets.AnalogClock analog;
        private final Handler tick = new Handler();
        private boolean running;

        Clock(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override boolean framed() { return !cfg.optBoolean("no_background", false); }

        @Override int[] grid() {
            String size = cfg.optString("clock_size", "small");
            boolean analogStyle = "analog".equals(cfg.optString("clock_style"));
            return Lv.gridSize(cfg, 6, analogStyle ? 0 : "small".equals(size) ? 1 : 2);
        }

        @Override View build() {
            LinearLayout root = col();
            root.setGravity(Gravity.CENTER);
            String size = cfg.optString("clock_size", "small");
            if ("analog".equals(cfg.optString("clock_style"))) {
                analog = new Widgets.AnalogClock(c, cfg.optBoolean("show_seconds", false),
                        "numbers".equals(cfg.optString("face_style")));
                int s = dp("large".equals(size) ? 220 : "medium".equals(size) ? 160 : 110);
                root.addView(analog, lp(s, s));
            } else {
                time = text("large".equals(size) ? 64 : "medium".equals(size) ? 44 : 28, false);
                time.setGravity(Gravity.CENTER);
                root.addView(time);
            }
            JSONArray df = cfg.optJSONArray("date_format");
            if (df != null && df.length() > 0) {
                date = line(17, false);
                date.setGravity(Gravity.CENTER);
                root.addView(date);
            }
            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                public void onViewAttachedToWindow(View v) {
                    running = true;
                    ticker.run();
                }

                public void onViewDetachedFromWindow(View v) {
                    running = false;
                    tick.removeCallbacks(ticker);
                }
            });
            return root;
        }

        private final Runnable ticker = new Runnable() {
            public void run() {
                if (!running) return;
                update();
                long ms = System.currentTimeMillis();
                long period = cfg.optBoolean("show_seconds", false) ? 1000 : 60000;
                tick.postDelayed(this, period - (ms % period) + 20);
            }
        };

        @Override void update() {
            Date now = new Date();
            if (time != null) {
                String tf = cfg.optString("time_format", "");
                boolean h24 = "24".equals(tf) || (!"12".equals(tf) && android.text.format.DateFormat.is24HourFormat(c));
                boolean sec = cfg.optBoolean("show_seconds", false);
                String pattern = (h24 ? "HH:mm" : "h:mm") + (sec ? ":ss" : "") + (h24 ? "" : " a");
                Lv.set(time, new SimpleDateFormat(pattern, Locale.getDefault()).format(now));
            }
            if (analog != null) analog.invalidate();
            if (date != null) Lv.set(date, formatDate(cfg.optJSONArray("date_format"), now));
        }

        static String formatDate(JSONArray parts, Date d) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                String p = parts.optString(i);
                String f;
                switch (p) {
                    case "weekday-short": f = "EEE"; break;
                    case "weekday-long": f = "EEEE"; break;
                    case "day-numeric": f = "d"; break;
                    case "day-2-digit": f = "dd"; break;
                    case "month-numeric": f = "M"; break;
                    case "month-2-digit": f = "MM"; break;
                    case "month-short": f = "MMM"; break;
                    case "month-long": f = "MMMM"; break;
                    case "year-numeric": f = "yyyy"; break;
                    case "year-2-digit": f = "yy"; break;
                    default: f = null;
                }
                if (f != null) {
                    if (sb.length() > 0 && !endsWithSeparator(sb)) sb.append(' ');
                    sb.append(new SimpleDateFormat(f, Locale.getDefault()).format(d));
                } else if (p.startsWith("separator-")) {
                    String s = p.substring(10);
                    sb.append("dash".equals(s) ? "-" : "slash".equals(s) ? "/" : "dot".equals(s) ? "." :
                            "comma".equals(s) ? ", " : "new-line".equals(s) ? "\n" : " ");
                }
            }
            return sb.toString();
        }

        private static boolean endsWithSeparator(StringBuilder sb) {
            char ch = sb.charAt(sb.length() - 1);
            return ch == '-' || ch == '/' || ch == '.' || ch == ' ' || ch == '\n';
        }
    }

    // ================================================================== entities

    static final class Entities extends Card {
        private final List<Object[]> rows = new ArrayList<Object[]>(); // {cfg, icon, name, secondary, right}

        Entities(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override View build() {
            LinearLayout root = col();
            String title = cfg.optString("title", "");
            if (title.length() > 0) {
                TextView t = line(19, true);
                t.setText(title);
                t.setPadding(0, 0, 0, dp(6));
                root.addView(t);
            }
            JSONArray es = cfg.optJSONArray("entities");
            if (es != null) for (int i = 0; i < es.length(); i++) addRow(root, es.opt(i));
            return root;
        }

        private void addRow(LinearLayout root, Object o) {
            final JSONObject rc = o instanceof JSONObject ? (JSONObject) o : Lv.data(null, "entity", String.valueOf(o));
            String type = rc.optString("type", "");
            if ("divider".equals(type)) {
                View d = new View(c);
                d.setBackgroundColor(Widgets.GREY);
                LinearLayout.LayoutParams l = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
                l.setMargins(0, dp(6), 0, dp(6));
                root.addView(d, l);
                return;
            }
            if ("section".equals(type)) {
                TextView t = line(15, true);
                t.setText(rc.optString("label", ""));
                t.setPadding(0, dp(10), 0, dp(4));
                root.addView(t);
                return;
            }
            if ("buttons".equals(type)) {
                LinearLayout r = row();
                JSONArray bs = rc.optJSONArray("entities");
                if (bs != null) {
                    for (int i = 0; i < bs.length(); i++) {
                        Object b = bs.opt(i);
                        JSONObject bc = b instanceof JSONObject ? (JSONObject) b : Lv.data(null, "entity", String.valueOf(b));
                        Widgets.IconView iv = icon();
                        r.addView(iv, lp(0, dp(40)));
                        ((LinearLayout.LayoutParams) iv.getLayoutParams()).weight = 1;
                        rows.add(new Object[]{bc, iv, null, null, null});
                        bindRow(iv, bc);
                    }
                }
                root.addView(r);
                return;
            }
            LinearLayout r = row();
            r.setMinimumHeight(dp(40));
            Widgets.IconView iv = icon();
            r.addView(iv, lp(dp(24), dp(24)));
            LinearLayout texts = col();
            TextView name = line(16, false);
            texts.addView(name);
            TextView secondary = null;
            if (rc.has("secondary_info") || "attribute".equals(type)) {
                secondary = line(12, false);
                secondary.setTextColor(0xFF444444);
                texts.addView(secondary);
            }
            LinearLayout.LayoutParams tl = weight(1);
            tl.leftMargin = dp(14);
            r.addView(texts, tl);
            TextView right = line(15, false);
            right.setGravity(Gravity.CENTER);
            r.addView(right);
            LinearLayout.LayoutParams rl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rl.topMargin = dp(2);
            root.addView(r, rl);
            rows.add(new Object[]{rc, iv, name, secondary, right});
            bindRow(r, rc);
            String eid = rc.optString("entity", "");
            if (isSwitch(eid) && !"button".equals(type) && !rc.has("action_name")) {
                right.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) { h.action(null, rc.optString("entity"), "toggle"); }
                });
            }
        }

        private boolean isSwitch(String id) {
            int dot = id.indexOf('.');
            if (dot < 0) return false;
            String d = id.substring(0, dot);
            return "light".equals(d) || "switch".equals(d) || "input_boolean".equals(d) || "fan".equals(d)
                    || "automation".equals(d) || "siren".equals(d) || "humidifier".equals(d) || "group".equals(d);
        }

        private void bindRow(View v, final JSONObject rc) {
            final String id = rc.optString("entity", "");
            final String type = rc.optString("type", "");
            v.setOnClickListener(new View.OnClickListener() {
                public void onClick(View x) {
                    JSONObject tap = rc.optJSONObject("tap_action");
                    if (tap == null && ("call-service".equals(type) || "perform-action".equals(type) || "button".equals(type))) {
                        String svc = rc.optString("perform_action", rc.optString("service", rc.optString("action", "")));
                        tap = Lv.data(null, "action", "perform-action", "perform_action", svc,
                                "data", rc.optJSONObject("data") != null ? rc.optJSONObject("data") : rc.optJSONObject("service_data"));
                    }
                    h.action(tap, id, id.length() > 0 ? ("button".equals(type) ? defaultTap(id) : "more-info") : "none");
                }
            });
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            for (Object[] r : rows) {
                JSONObject rc = (JSONObject) r[0];
                n.entity(rc.optString("entity", ""));
                Lv.conditionEntities(rc.optJSONArray("conditions"), n);
            }
        }

        @Override void update() {
            for (Object[] r : rows) {
                JSONObject rc = (JSONObject) r[0];
                Entity e = h.state(rc.optString("entity", ""));
                String ic = rc.optString("icon", "");
                ((Widgets.IconView) r[1]).set(ic.length() > 0 ? ic : (e != null ? Icons.forEntity(e) : "mdi:gesture-tap"),
                        Color.BLACK, Widgets.IconView.PLAIN);
                if (r[2] == null) continue;
                String type = rc.optString("type", "");
                TextView name = (TextView) r[2], right = (TextView) r[4];
                Lv.set(name, rc.has("name") ? Lv.name(h, rc, e) : (e != null ? e.name() : rc.optString("name", "")));
                if ("conditional".equals(type)) {
                    JSONArray cs = rc.optJSONArray("conditions");
                    Lv.visible((View) name.getParent().getParent(), cs == null || Lv.all(h, cs));
                }
                if ("button".equals(type) || "call-service".equals(type) || "perform-action".equals(type) || rc.has("action_name")) {
                    styleButton(right, rc.optString("action_name", "Run"));
                } else if ("weblink".equals(type)) {
                    Lv.set(right, "");
                } else if ("attribute".equals(type) && e != null) {
                    Lv.set(right, rc.optString("prefix", "") + Fmt.number(e.attr(rc.optString("attribute"))) + rc.optString("suffix", ""));
                } else if (e != null && isSwitch(e.id) && !Fmt.unavailable(e)) {
                    styleSwitch(right, "on".equals(e.state));
                } else {
                    right.setBackgroundDrawable(null);
                    Lv.set(right, e == null ? "" : Lv.stateLine(e));
                }
                TextView sec = (TextView) r[3];
                if (sec != null && e != null) Lv.set(sec, secondary(rc.optString("secondary_info"), e));
            }
        }

        private void styleSwitch(TextView t, boolean on) {
            String want = on ? "ON" : "OFF";
            if (want.contentEquals(t.getText()) && t.getBackground() != null) return;
            t.setText(want);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(12));
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setTextColor(on ? Color.WHITE : Color.BLACK);
            t.setBackgroundDrawable(Widgets.pill(c, on, 12));
            t.setPadding(dp(10), dp(4), dp(10), dp(4));
            t.setMinWidth(dp(52));
        }

        private void styleButton(TextView t, String label) {
            if (label.contentEquals(t.getText()) && t.getBackground() != null) return;
            t.setText(label);
            t.setBackgroundDrawable(Widgets.pill(c, false, 6));
            t.setPadding(dp(12), dp(6), dp(12), dp(6));
        }

        private String secondary(String what, Entity e) {
            switch (what) {
                case "entity-id": return e.id;
                case "last-changed":
                case "last-updated": {
                    long t = Fmt.parseIso(e.lastChanged);
                    return t > 0 ? Fmt.ago(t) : "";
                }
                case "brightness": return e.has("brightness") ? Math.round(e.num("brightness", 0) * 100 / 255) + "%" : "";
                case "position": return e.has("current_position") ? Math.round(e.num("current_position", 0)) + "%" : "";
                default: return "";
            }
        }
    }

    // ================================================================== glance

    static final class Glance extends Card {
        private final List<Object[]> items = new ArrayList<Object[]>(); // {cfg, icon, name, state}

        Glance(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override View build() {
            LinearLayout root = col();
            String title = cfg.optString("title", "");
            if (title.length() > 0) {
                TextView t = line(19, true);
                t.setText(title);
                t.setPadding(0, 0, 0, dp(8));
                root.addView(t);
            }
            JSONArray es = cfg.optJSONArray("entities");
            int n = es == null ? 0 : es.length();
            int cols = cfg.optInt("columns", Math.min(Math.max(1, n), 5));
            List<View> cells = new ArrayList<View>();
            for (int i = 0; i < n; i++) {
                Object o = es.opt(i);
                final JSONObject ec = o instanceof JSONObject ? (JSONObject) o : Lv.data(null, "entity", String.valueOf(o));
                LinearLayout cell = col();
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(0, dp(4), 0, dp(4));
                TextView name = line(13, false);
                name.setGravity(Gravity.CENTER);
                Widgets.IconView iv = icon();
                TextView st = line(13, false);
                st.setGravity(Gravity.CENTER);
                if (cfg.optBoolean("show_name", true)) cell.addView(name, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                if (cfg.optBoolean("show_icon", true)) cell.addView(iv, lp(dp(28), dp(28)));
                if (cfg.optBoolean("show_state", true)) cell.addView(st, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                final String id = ec.optString("entity", "");
                cell.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) {
                        JSONObject tap = ec.optJSONObject("tap_action");
                        h.action(tap != null ? tap : cfg.optJSONObject("tap_action"), id, "more-info");
                    }
                });
                cells.add(cell);
                items.add(new Object[]{ec, iv, name, st});
            }
            Ui.addGrid(c, root, cells, cols);
            return root;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            for (Object[] it : items) n.entity(((JSONObject) it[0]).optString("entity", ""));
        }

        @Override void update() {
            for (Object[] it : items) {
                JSONObject ec = (JSONObject) it[0];
                Entity e = h.state(ec.optString("entity", ""));
                String ic = ec.optString("icon", "");
                ((Widgets.IconView) it[1]).set(ic.length() > 0 ? ic : Icons.forEntity(e), Color.BLACK, Widgets.IconView.PLAIN);
                Lv.set((TextView) it[2], Lv.name(h, ec, e));
                Lv.set((TextView) it[3], e == null ? "" : Lv.stateLine(e));
            }
        }
    }

    // ================================================================== button

    static final class ButtonCard extends Card {
        private Widgets.IconView icon;
        private TextView name, state;

        ButtonCard(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override int[] grid() { return Lv.gridSize(cfg, 3, 2); }

        @Override View build() {
            LinearLayout root = col();
            root.setGravity(Gravity.CENTER);
            root.setPadding(dp(6), dp(6), dp(6), dp(6));
            icon = icon();
            int size = dp(48);
            String ih = cfg.optString("icon_height", "");
            Matcher m = Pattern.compile("([0-9.]+)px").matcher(ih);
            if (m.find()) size = dp(Float.parseFloat(m.group(1)));
            if (cfg.optBoolean("show_icon", true)) root.addView(icon, new LinearLayout.LayoutParams(size, size, 0));
            name = line(15, false);
            name.setGravity(Gravity.CENTER);
            if (cfg.optBoolean("show_name", true)) root.addView(name, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            state = line(13, false);
            state.setGravity(Gravity.CENTER);
            if (cfg.optBoolean("show_state", false)) root.addView(state, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            bind(root, entity(), entity().length() > 0 ? defaultTap(entity()) : "none");
            return root;
        }

        @Override void update() {
            Entity e = e();
            icon.set(entity().length() > 0 || cfg.has("icon") ? iconFor(e) : "mdi:gesture-tap-button",
                    Color.BLACK, Lv.active(e) ? Widgets.IconView.CIRCLE_FILLED : Widgets.IconView.PLAIN);
            Lv.set(name, cfg.has("name") || e != null ? Lv.name(h, cfg, e) : "");
            Lv.set(state, e == null ? "" : Lv.stateLine(e));
        }
    }

    // ================================================================== entity

    static final class EntityCard extends Card {
        private TextView name, value, unit;
        private Widgets.IconView icon;

        EntityCard(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override int[] grid() { return Lv.gridSize(cfg, 6, 2); }

        @Override View build() {
            LinearLayout root = col();
            LinearLayout head = row();
            name = line(15, false);
            name.setTextColor(0xFF333333);
            head.addView(name, weight(1));
            icon = icon();
            head.addView(icon, lp(dp(24), dp(24)));
            root.addView(head);
            LinearLayout vr = row();
            vr.setGravity(Gravity.BOTTOM);
            value = text(32, false);
            unit = text(16, false);
            vr.addView(value);
            LinearLayout.LayoutParams ul = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ul.leftMargin = dp(4);
            ul.bottomMargin = dp(3);
            vr.addView(unit, ul);
            LinearLayout.LayoutParams vl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            vl.topMargin = dp(6);
            root.addView(vr, vl);
            bind(root, entity(), "more-info");
            return root;
        }

        @Override void update() {
            Entity e = e();
            Lv.set(name, Lv.name(h, cfg, e));
            icon.set(iconFor(e), Color.BLACK, Widgets.IconView.PLAIN);
            if (e == null) return;
            String attr = cfg.optString("attribute", "");
            if (attr.length() > 0) {
                Lv.set(value, Fmt.number(e.attr(attr)));
                Lv.set(unit, cfg.optString("unit", ""));
            } else {
                Lv.set(value, Fmt.value(e));
                Lv.set(unit, cfg.has("unit") ? cfg.optString("unit") : Fmt.unit(e));
            }
        }
    }

    // ================================================================== markdown

    static final class Markdown extends Card {
        private static final float BASE = 15f; // body text, in CSS px (drawn as sp)
        private static final float[] H_SIZE = {2f, 1.5f, 1.17f, 1f, 0.83f, 0.67f};
        private LinearLayout body;
        private TextView title;
        private String last = null;
        private Css css;
        private Style base;

        Markdown(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override boolean framed() { return !cfg.optBoolean("text_only", false); }

        /** Text style passed down from card to table to cell, like CSS inheritance. */
        private static final class Style {
            int color;
            float size;
            boolean mono, bold, upper;
            boolean nowrap, ellipsis; // white-space: nowrap; text-overflow: ellipsis
            boolean top;              // vertical-align: top (table cells)
            float lineHeight;         // line-height as a multiple; 0 = normal
            int align = Gravity.LEFT;

            Style copy() {
                Style s = new Style();
                s.color = color;
                s.size = size;
                s.mono = mono;
                s.bold = bold;
                s.upper = upper;
                s.nowrap = nowrap;
                s.ellipsis = ellipsis;
                s.top = top;
                s.lineHeight = lineHeight;
                s.align = align;
                return s;
            }

            Style with(java.util.Map<String, String> p) {
                Style s = copy();
                Integer col = Css.color(p.get("color"));
                if (col != null) s.color = col;
                s.size = Css.fontSize(p.get("font-size"), size);
                String fam = p.get("font-family");
                if (fam != null) s.mono = fam.toLowerCase(Locale.US).contains("mono") || fam.toLowerCase(Locale.US).contains("courier");
                s.bold = Css.bold(p.get("font-weight"), bold);
                String tt = p.get("text-transform");
                if (tt != null) s.upper = tt.trim().equalsIgnoreCase("uppercase");
                String ws = p.get("white-space");
                if (ws != null) s.nowrap = ws.trim().startsWith("nowrap") || ws.trim().equals("pre");
                String to = p.get("text-overflow");
                if (to != null) s.ellipsis = to.trim().equals("ellipsis");
                String va = p.get("vertical-align");
                if (va != null) s.top = va.trim().equals("top");
                String lh = p.get("line-height");
                if (lh != null) {
                    String v = lh.trim();
                    try {
                        if (v.matches("[0-9.]+")) s.lineHeight = Float.parseFloat(v);           // 1.3
                        else if (v.endsWith("%")) s.lineHeight = Float.parseFloat(v.substring(0, v.length() - 1)) / 100f;
                        else if (v.endsWith("em")) s.lineHeight = Float.parseFloat(v.substring(0, v.length() - 2));
                    } catch (NumberFormatException ignored) {}
                }
                int a = alignOf(p.get("text-align"));
                if (a != -1) s.align = a;
                return s;
            }
        }

        private static int alignOf(String v) {
            if (v == null) return -1;
            v = v.trim().toLowerCase(Locale.US);
            if (v.equals("right") || v.equals("end")) return Gravity.RIGHT;
            if (v.equals("center")) return Gravity.CENTER_HORIZONTAL;
            if (v.equals("left") || v.equals("start") || v.equals("justify")) return Gravity.LEFT;
            return -1;
        }

        @Override View build() {
            css = Css.of(cfg);
            base = new Style();
            base.size = BASE;
            base.color = Widgets.isDark(cardFill()) ? Color.WHITE : Color.BLACK;
            base = base.with(css.props("ha-card")).with(css.props("ha-markdown"));
            LinearLayout root = col();
            String t = cfg.optString("title", "");
            if (t.length() > 0) {
                title = styled(base.copy(), 19 / BASE * base.size, true);
                title.setText(t);
                title.setPadding(0, 0, 0, dp(6));
                root.addView(title);
            }
            body = col();
            root.addView(body, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return root;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            n.template(cfg.optString("content", ""), new JSONObject());
        }

        @Override void update() {
            String md = Lv.text(h, cfg.optString("content", ""), new JSONObject());
            if (md.equals(last)) return;
            last = md;
            body.removeAllViews();
            render(md);
        }

        // ------------------------------------------------------------ blocks

        private void render(String md) {
            String[] lines = md.replace("\r", "").split("\n", -1);
            List<String> para = new ArrayList<String>();
            Pattern heading = Pattern.compile("^(#{1,6})\\s+(.*?)\\s*#*$");
            for (int i = 0; i < lines.length; i++) {
                String t = lines[i].trim();
                if (t.length() == 0) {
                    paragraph(para);
                    continue;
                }
                if (t.startsWith("|")) {
                    paragraph(para);
                    List<String> rows = new ArrayList<String>();
                    int j = i;
                    for (; j < lines.length; j++) {
                        String r = lines[j].trim();
                        if (r.startsWith("|")) rows.add(r);
                        else if (r.length() > 0) break;
                    }
                    i = j - 1;
                    table(rows);
                    continue;
                }
                Matcher m = heading.matcher(t);
                if (m.find()) {
                    paragraph(para);
                    heading(m.group(1).length(), m.group(2));
                    continue;
                }
                if (t.matches("(\\*\\s*){3,}|(-\\s*){3,}|(_\\s*){3,}")) {
                    paragraph(para);
                    rule();
                    continue;
                }
                if (t.startsWith("- ") || t.startsWith("* ") || t.startsWith("+ ")) t = "• " + t.substring(2);
                para.add(t);
            }
            paragraph(para);
        }

        private void paragraph(List<String> lines) {
            if (lines.isEmpty()) return;
            StringBuilder sb = new StringBuilder();
            for (String l : lines) {
                if (sb.length() > 0) sb.append("<br>");
                sb.append(inline(l));
            }
            lines.clear();
            java.util.Map<String, String> p = css.props("p");
            Style st = base.with(p);
            TextView t = styled(st, st.size, st.bold);
            t.setLineSpacing(0, 1.15f);
            t.setText(html(st, st.bold, sb.toString()));
            add(t, p, 0, 6, st);
        }

        private void heading(int level, String text) {
            java.util.Map<String, String> p = css.props("h" + level);
            Style def = base.copy();
            def.size = base.size * H_SIZE[level - 1];
            def.bold = true;
            Style st = def.with(p);
            TextView t = styled(st, st.size, st.bold);
            String html = inline(text);
            t.setText(html(st, st.bold, html));
            add(t, p, 8, 4, st);
        }

        private void rule() {
            java.util.Map<String, String> p = css.props("hr");
            View v = new View(c);
            Css.Border b = Css.side(p, "top", base.color);
            if (b == null) b = new Css.Border(1, "solid", base.color);
            v.setBackgroundDrawable(new Css.BoxDrawable(c, null, b, null, null, null));
            LinearLayout.LayoutParams l = lp(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(b.width)));
            l.topMargin = dp(8);
            l.bottomMargin = dp(8);
            body.addView(v, l);
        }

        private void table(List<String> lines) {
            List<String[]> rows = new ArrayList<String[]>();
            int[] aligns = null;
            for (String l : lines) {
                String[] cells = cells(l);
                if (rows.size() == 1 && aligns == null && l.replaceAll("[|:\\- ]", "").length() == 0 && l.contains("-")) {
                    aligns = new int[cells.length];
                    for (int k = 0; k < cells.length; k++) {
                        String a = cells[k].trim();
                        boolean left = a.startsWith(":"), right = a.endsWith(":");
                        aligns[k] = left && right ? Gravity.CENTER_HORIZONTAL : right ? Gravity.RIGHT : left ? Gravity.LEFT : -1;
                    }
                    continue;
                }
                rows.add(cells);
            }
            if (rows.isEmpty()) return;
            int n = 0;
            for (String[] r : rows) n = Math.max(n, r.length);

            java.util.Map<String, String> tp = css.props("table");
            Style ts = base.with(tp);
            LinearLayout table = col();

            // Column widths: CSS width % where given, the rest shared by content length.
            float[] weight = new float[n];
            float given = 0;
            int unset = 0;
            for (int k = 0; k < n; k++) {
                String w = css.props("td", k + 1, n).get("width");
                if (w == null) w = css.props("th", k + 1, n).get("width");
                if (w != null && w.trim().endsWith("%")) {
                    weight[k] = Math.max(1, Css.length(w, 100));
                    given += weight[k];
                } else {
                    unset++;
                }
            }
            if (unset > 0) {
                float[] len = new float[n];
                float total = 0;
                for (int k = 0; k < n; k++) {
                    if (weight[k] > 0) continue;
                    for (String[] r : rows) if (k < r.length) len[k] = Math.max(len[k], plain(r[k]).length());
                    len[k] = Math.max(3, Math.min(30, len[k]));
                    total += len[k];
                }
                float rest = given > 0 ? Math.max(10 * unset, 100 - given) : 100;
                for (int k = 0; k < n; k++) if (weight[k] == 0) weight[k] = rest * len[k] / total;
            }

            for (int ri = 0; ri < rows.size(); ri++) {
                boolean header = ri == 0;
                String[] r = rows.get(ri);
                LinearLayout row = row();
                row.setGravity(Gravity.NO_GRAVITY);
                java.util.Map<String, String> rp = css.props("tr", ri + 1, rows.size());
                Drawable rowBg = box(rp, ts.color);
                if (rowBg != null) row.setBackgroundDrawable(rowBg);
                for (int k = 0; k < n; k++) {
                    String tag = header ? "th" : "td";
                    java.util.Map<String, String> p = css.props(tag, k + 1, n);
                    Style def = ts.copy();
                    if (header) def.bold = true;
                    int a = aligns != null && k < aligns.length ? aligns[k] : -1;
                    def.align = a != -1 ? a : header ? Gravity.CENTER_HORIZONTAL : Gravity.LEFT;
                    Style st = def.with(p);
                    TextView cell = styled(st, st.size, st.bold);
                    String html = k < r.length ? inline(r[k].trim()) : "";
                    cell.setText(html(st, st.bold, html));
                    cell.setGravity(st.align | (st.top ? Gravity.TOP : Gravity.CENTER_VERTICAL));
                    float[] pad = Css.box(p, "padding", st.size);
                    float[] bw = borders(p, st.color);
                    cell.setPadding(dp(side(pad[3], 4) + bw[3]), dp(side(pad[0], 3) + bw[0]),
                            dp(side(pad[1], 4) + bw[1]), dp(side(pad[2], 3) + bw[2]));
                    Drawable bg = box(p, st.color);
                    if (bg != null) cell.setBackgroundDrawable(bg);
                    row.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight[k]));
                }
                table.addView(row, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            Drawable tbg = box(tp, ts.color);
            if (tbg != null) table.setBackgroundDrawable(tbg);
            add(table, tp, 0, 6, ts);
        }

        private static float side(float v, float def) { return v >= 0 ? v : def; }

        /** Border widths {top, right, bottom, left}: CSS draws borders outside the padding. */
        private static float[] borders(java.util.Map<String, String> p, int color) {
            String[] names = {"top", "right", "bottom", "left"};
            float[] out = new float[4];
            for (int i = 0; i < 4; i++) {
                Css.Border b = Css.side(p, names[i], color);
                out[i] = b == null ? 0 : b.width;
            }
            return out;
        }

        private static String[] cells(String line) {
            String t = line.trim();
            if (t.startsWith("|")) t = t.substring(1);
            if (t.endsWith("|") && !t.endsWith("\\|")) t = t.substring(0, t.length() - 1);
            String[] parts = t.split("(?<!\\\\)\\|", -1);
            for (int i = 0; i < parts.length; i++) parts[i] = parts[i].replace("\\|", "|");
            return parts;
        }

        private static String plain(String md) {
            return md.replaceAll("[*_`]", "").replaceAll("<[^>]*>", "").trim();
        }

        /** Background colour and borders from CSS, or null if there are none. */
        private Drawable box(java.util.Map<String, String> p, int textColor) {
            String bgv = p.get("background-color");
            if (bgv == null) bgv = p.get("background");
            Integer fill = Css.firstColor(bgv);
            Css.BoxDrawable d = new Css.BoxDrawable(c, fill, Css.side(p, "top", textColor), Css.side(p, "right", textColor),
                    Css.side(p, "bottom", textColor), Css.side(p, "left", textColor));
            return d.empty() ? null : d;
        }

        /** Adds a block with its CSS margins (or the defaults), padding, background and borders. */
        private void add(View v, java.util.Map<String, String> p, float defTop, float defBottom, Style st) {
            float[] margin = Css.box(p, "margin", st.size);
            float[] pad = Css.box(p, "padding", st.size);
            float[] bw = borders(p, st.color);
            v.setPadding(dp(side(pad[3], 0) + bw[3]), dp(side(pad[0], 0) + bw[0]),
                    dp(side(pad[1], 0) + bw[1]), dp(side(pad[2], 0) + bw[2]));
            if (!(v.getBackground() != null)) {
                Drawable bg = box(p, st.color);
                if (bg != null) v.setBackgroundDrawable(bg);
            }
            if (v instanceof TextView) ((TextView) v).setGravity(st.align);
            LinearLayout.LayoutParams l = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            l.topMargin = body.getChildCount() == 0 ? 0 : dp(side(margin[0], defTop));
            l.bottomMargin = dp(side(margin[2], defBottom));
            body.addView(v, l);
        }

        /**
         * Text for a styled view. Monospace has no bold face and Android's fake bold is faint or
         * missing, so bold monospace text gets a bold span plus one that thickens its strokes (newer
         * Android draws the extra stroke only on text that also has the bold span).
         */
        private static CharSequence html(Style st, boolean bold, String html) {
            if (st.upper) html = html.toUpperCase(Locale.getDefault());
            boolean thick = bold && st.mono;
            CharSequence text = Html.fromHtml(thick ? "<b>" + html + "</b>" : html);
            if (!thick || text.length() == 0) return text;
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(text);
            sb.setSpan(new Thick(), 0, sb.length(), android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE);
            return sb;
        }

        /** Draws text with a thin outline added, as bold for fonts without a bold face. */
        private static final class Thick extends android.text.style.CharacterStyle
                implements android.text.style.UpdateAppearance {
            @Override public void updateDrawState(android.text.TextPaint tp) {
                tp.setStyle(android.graphics.Paint.Style.FILL_AND_STROKE);
                tp.setStrokeWidth(tp.getTextSize() * 0.045f);
            }
        }

        private TextView styled(Style st, float px, boolean bold) {
            TextView t = new TextView(c);
            if (st.lineHeight > 0.5f && st.lineHeight < 4) t.setLineSpacing(0, st.lineHeight);
            if (st.nowrap) { // one line; cut with "..." when text-overflow: ellipsis
                t.setSingleLine(true);
                t.setEllipsize(st.ellipsis ? TextUtils.TruncateAt.END : null);
                t.setHorizontallyScrolling(!st.ellipsis);
            }
            t.setTextColor(st.color);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp(px));
            if (st.mono) {
                // Monospace has no bold face, and newer Android won't fake one by itself: thicken the strokes.
                t.setTypeface(Typeface.MONOSPACE); // bold comes from a span: see html()
            } else {
                t.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            }
            t.setIncludeFontPadding(false);
            return t;
        }

        /** The card's background colour (from card_mod's ha-card rule), white if none. */
        private int cardFill() {
            Integer f = cardColor(cfg);
            return f != null ? f : Color.WHITE;
        }

        /** Inline Markdown to the HTML Html.fromHtml understands; simple HTML tags are kept. */
        static String inline(String md) {
            String t = md.replaceAll("<ha-icon[^>]*>(</ha-icon>)?", "").replaceAll("</?ha-alert[^>]*>", "");
            t = t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            t = t.replaceAll("&lt;(/?(?:b|i|u|br|strong|em|small|big|sub|sup|s|del|font)(?:\\s[^&]*)?/?)&gt;", "<$1>");
            t = t.replace("&lt;br&gt;", "<br>");
            return t.replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>").replaceAll("__(.+?)__", "<b>$1</b>")
                    .replaceAll("(?<![*\\w])\\*(?!\\s)(.+?)\\*", "<i>$1</i>")
                    .replaceAll("~~(.+?)~~", "<strike>$1</strike>")
                    .replaceAll("`(.+?)`", "<tt>$1</tt>")
                    .replaceAll("\\[(.+?)\\]\\((.+?)\\)", "$1");
        }
    }

    // ================================================================== thermostat / humidifier

    static final class Thermostat extends Card {
        private TextView name, current, action;
        private Features.Stepper stepper;
        private final List<Features.Feature> features = new ArrayList<Features.Feature>();

        Thermostat(JSONObject cfg, Lv.Host h) {
            super(cfg, h);
            JSONArray f = cfg.optJSONArray("features");
            if (f != null) {
                for (int i = 0; i < f.length(); i++) {
                    Features.Feature ft = Features.create(f.optJSONObject(i), this, entity());
                    if (ft != null) features.add(ft);
                }
            }
        }

        @Override View build() {
            LinearLayout root = col();
            root.setGravity(Gravity.CENTER_HORIZONTAL);
            name = line(17, true);
            name.setGravity(Gravity.CENTER);
            root.addView(name, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            action = line(14, false);
            action.setGravity(Gravity.CENTER);
            root.addView(action, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            boolean humid = "humidifier".equals(cfg.optString("type"));
            stepper = Features.stepper(this, entity(), humid ? "humidity" : "temperature", 44);
            LinearLayout.LayoutParams sl = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(76));
            sl.topMargin = dp(6);
            root.addView(stepper.view(), sl);
            current = line(14, false);
            current.setGravity(Gravity.CENTER);
            root.addView(current, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            for (Features.Feature f : features) {
                LinearLayout.LayoutParams fl = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
                fl.topMargin = dp(8);
                root.addView(f.view(), fl);
            }
            name.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { h.action(null, entity(), "more-info"); }
            });
            return root;
        }

        @Override void update() {
            Entity e = e();
            Lv.set(name, Lv.name(h, cfg, e));
            if (e == null) return;
            Lv.set(action, Fmt.pretty(e.has("hvac_action") ? e.attr("hvac_action") : e.state));
            String cur = e.has("current_temperature") ? "Currently " + Fmt.number(e.attr("current_temperature")) + "°"
                    : e.has("current_humidity") ? "Currently " + Fmt.number(e.attr("current_humidity")) + "%" : "";
            Lv.set(current, cur);
            stepper.update(e);
            for (Features.Feature f : features) f.update(e);
        }
    }

    // ================================================================== light

    static final class LightCard extends Card {
        private Widgets.IconView icon;
        private TextView name, level;
        private Widgets.BarSlider slider;

        LightCard(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override View build() {
            LinearLayout root = col();
            root.setGravity(Gravity.CENTER_HORIZONTAL);
            icon = icon();
            root.addView(icon, lp(dp(72), dp(72)));
            level = line(20, true);
            level.setGravity(Gravity.CENTER);
            root.addView(level);
            name = line(15, false);
            name.setGravity(Gravity.CENTER);
            root.addView(name, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            slider = new Widgets.BarSlider(c);
            slider.setListener(new Widgets.BarSlider.Listener() {
                public void onSet(int v) { h.call("light", "turn_on", Lv.data(entity(), "brightness_pct", v)); }
            });
            LinearLayout.LayoutParams sl = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(36));
            sl.topMargin = dp(8);
            root.addView(slider, sl);
            final JSONObject tap = cfg.optJSONObject("tap_action");
            icon.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { h.action(tap, entity(), "toggle"); }
            });
            name.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { h.action(null, entity(), "more-info"); }
            });
            return root;
        }

        @Override void update() {
            Entity e = e();
            boolean on = e != null && "on".equals(e.state);
            icon.set(iconFor(e), Color.BLACK, on ? Widgets.IconView.CIRCLE_FILLED : Widgets.IconView.CIRCLE_OUTLINE);
            int pct = on && e.has("brightness") ? (int) Math.round(e.num("brightness", 0) * 100 / 255) : 0;
            Lv.set(level, e == null ? "" : on ? (e.has("brightness") ? pct + "%" : "On") : Fmt.pretty(e.state));
            Lv.set(name, Lv.name(h, cfg, e));
            slider.setValue(pct);
            Lv.visible(slider, e != null && (e.has("brightness") || !on) && !"onoff".equals(firstMode(e)));
        }

        private String firstMode(Entity e) {
            JSONArray m = e == null ? null : e.attrs.optJSONArray("supported_color_modes");
            return m != null && m.length() == 1 ? m.optString(0) : "";
        }
    }

    // ================================================================== media

    static final class Media extends Card {
        private TextView name, title, artist;
        private Widgets.IconView play;

        Media(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override View build() {
            LinearLayout root = col();
            LinearLayout head = row();
            Widgets.IconView ic = icon();
            head.addView(ic, lp(dp(22), dp(22)));
            ic.set("mdi:speaker", Color.BLACK, Widgets.IconView.PLAIN);
            name = line(15, false);
            LinearLayout.LayoutParams nl = weight(1);
            nl.leftMargin = dp(8);
            head.addView(name, nl);
            Widgets.IconView power = Features.iconButton(this, "mdi:power", "media_player", "toggle", entity());
            head.addView(power, lp(dp(36), dp(36)));
            root.addView(head);
            title = line(18, true);
            artist = line(14, false);
            LinearLayout.LayoutParams tl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.topMargin = dp(8);
            root.addView(title, tl);
            root.addView(artist);
            LinearLayout ctl = row();
            ctl.setGravity(Gravity.CENTER);
            ctl.addView(Features.iconButton(this, "mdi:skip-previous", "media_player", "media_previous_track", entity()), lp(dp(48), dp(48)));
            play = Features.iconButton(this, "mdi:play-pause", "media_player", "media_play_pause", entity());
            LinearLayout.LayoutParams pl = lp(dp(56), dp(56));
            pl.setMargins(dp(20), 0, dp(20), 0);
            ctl.addView(play, pl);
            ctl.addView(Features.iconButton(this, "mdi:skip-next", "media_player", "media_next_track", entity()), lp(dp(48), dp(48)));
            LinearLayout.LayoutParams cl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cl.topMargin = dp(6);
            root.addView(ctl, cl);
            name.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { h.action(null, entity(), "more-info"); }
            });
            return root;
        }

        @Override void update() {
            Entity e = e();
            Lv.set(name, Lv.name(h, cfg, e));
            if (e == null) return;
            String t = e.attr("media_title");
            Lv.set(title, t.length() > 0 ? t : Fmt.pretty(e.state));
            Lv.set(artist, e.attr("media_artist"));
            play.set("playing".equals(e.state) ? "mdi:pause" : "mdi:play", Color.BLACK, Widgets.IconView.CIRCLE_FILLED);
        }
    }

    // ================================================================== pictures

    static final class Picture extends Card {
        private ImageView img;
        private FrameLayout frame;
        private TextView caption;
        private LinearLayout glanceRow;
        private final List<Object[]> elements = new ArrayList<Object[]>(); // {cfg, view}
        private final List<Object[]> glance = new ArrayList<Object[]>();   // {cfg, icon}
        private Bitmap shown;

        Picture(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override boolean framed() { return false; }

        private String url() {
            String type = cfg.optString("type");
            String camera = cfg.optString("camera_image", "");
            if (camera.length() == 0 && "picture-entity".equals(type) && entity().startsWith("camera.")) camera = entity();
            if (camera.length() > 0) return "/api/camera_proxy/" + camera;
            String image = cfg.optString("image", "");
            if (image.length() > 0) return image;
            Entity e = e();
            if (e != null && e.attr("entity_picture").length() > 0) return e.attr("entity_picture");
            return "";
        }

        @Override View build() {
            frame = new FrameLayout(c);
            frame.setBackgroundDrawable(Widgets.cardBackground(c, true, false));
            frame.setPadding(dp(2), dp(2), dp(2), dp(2));
            img = new AspectImage(c, aspect(cfg.optString("aspect_ratio", "")));
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            ColorMatrix cm = new ColorMatrix();
            cm.setSaturation(0);
            img.setColorFilter(new ColorMatrixColorFilter(cm));
            frame.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            String type = cfg.optString("type");
            if ("picture-entity".equals(type) || "picture-glance".equals(type)) {
                LinearLayout bar = row();
                bar.setBackgroundColor(0xCC000000);
                bar.setPadding(dp(10), dp(6), dp(10), dp(6));
                caption = line(15, true);
                caption.setTextColor(Color.WHITE);
                bar.addView(caption, weight(1));
                if ("picture-glance".equals(type)) {
                    glanceRow = row();
                    JSONArray es = cfg.optJSONArray("entities");
                    if (es != null) {
                        for (int i = 0; i < es.length(); i++) {
                            Object o = es.opt(i);
                            final JSONObject ec = o instanceof JSONObject ? (JSONObject) o : Lv.data(null, "entity", String.valueOf(o));
                            Widgets.IconView iv = icon();
                            LinearLayout.LayoutParams il = lp(dp(28), dp(28));
                            il.leftMargin = dp(8);
                            glanceRow.addView(iv, il);
                            final String id = ec.optString("entity");
                            iv.setOnClickListener(new View.OnClickListener() {
                                public void onClick(View v) { h.action(ec.optJSONObject("tap_action"), id, defaultTap(id)); }
                            });
                            glance.add(new Object[]{ec, iv});
                        }
                    }
                    bar.addView(glanceRow);
                }
                FrameLayout.LayoutParams bl = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
                frame.addView(bar, bl);
            }
            if ("picture-elements".equals(type)) {
                JSONArray els = cfg.optJSONArray("elements");
                if (els != null) {
                    for (int i = 0; i < els.length(); i++) {
                        JSONObject el = els.optJSONObject(i);
                        if (el == null) continue;
                        View v = elementView(el);
                        if (v == null) continue;
                        frame.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                        elements.add(new Object[]{el, v});
                    }
                    frame.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                        public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                            placeElements(r - l, b - t);
                        }
                    });
                }
            }
            String id = entity();
            bind(frame, id, id.length() > 0 ? "more-info" : "none");
            return frame;
        }

        private View elementView(final JSONObject el) {
            String type = el.optString("type");
            final String id = el.optString("entity", "");
            View v;
            if ("state-icon".equals(type) || "icon".equals(type) || "state-badge".equals(type)) {
                Widgets.IconView iv = icon();
                iv.setLayoutParams(new FrameLayout.LayoutParams(dp(32), dp(32)));
                v = iv;
            } else if ("state-label".equals(type) || "service-button".equals(type) || "perform-action".equals(type)) {
                TextView t = line(15, true);
                t.setBackgroundColor(Color.WHITE);
                t.setPadding(dp(4), dp(2), dp(4), dp(2));
                v = t;
            } else {
                return null;
            }
            v.setOnClickListener(new View.OnClickListener() {
                public void onClick(View x) { h.action(el.optJSONObject("tap_action"), id, id.length() > 0 ? "more-info" : "none"); }
            });
            return v;
        }

        private void placeElements(int w, int hgt) {
            for (Object[] o : elements) {
                JSONObject st = ((JSONObject) o[0]).optJSONObject("style");
                View v = (View) o[1];
                double left = pct(st, "left", 50), top = pct(st, "top", 50);
                int vw = v.getMeasuredWidth(), vh = v.getMeasuredHeight();
                v.setTranslationX((float) (w * left / 100 - vw / 2.0));
                v.setTranslationY((float) (hgt * top / 100 - vh / 2.0));
            }
        }

        private static double pct(JSONObject st, String k, double def) {
            if (st == null) return def;
            Matcher m = Pattern.compile("(-?[0-9.]+)%").matcher(st.optString(k, ""));
            return m.find() ? Double.parseDouble(m.group(1)) : def;
        }

        private static float aspect(String s) {
            if (s.length() == 0) return 0;
            try {
                if (s.endsWith("%")) return Float.parseFloat(s.substring(0, s.length() - 1)) / 100f;
                if (s.contains(":") || s.contains("x")) {
                    String[] p = s.split("[:x]");
                    return Float.parseFloat(p[1].trim()) / Float.parseFloat(p[0].trim());
                }
                return 1f / Float.parseFloat(s);
            } catch (Exception e) {
                return 0;
            }
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            n.entity(cfg.optString("camera_image", ""));
            for (Object[] o : elements) n.entity(((JSONObject) o[0]).optString("entity", ""));
            for (Object[] o : glance) n.entity(((JSONObject) o[0]).optString("entity", ""));
            String u = url();
            if (u.length() > 0) n.images.add(u);
        }

        @Override void update() {
            String u = url();
            Bitmap b = u.length() > 0 ? h.image(u) : null;
            if (b != shown) {
                shown = b;
                img.setImageBitmap(b);
            }
            Entity e = e();
            if (caption != null) {
                String t = cfg.optString("title", "");
                if ("picture-entity".equals(cfg.optString("type"))) {
                    StringBuilder sb = new StringBuilder();
                    if (cfg.optBoolean("show_name", true)) sb.append(Lv.name(h, cfg, e));
                    if (cfg.optBoolean("show_state", true) && e != null) {
                        if (sb.length() > 0) sb.append("  ·  ");
                        sb.append(Lv.stateLine(e));
                    }
                    t = sb.toString();
                }
                Lv.set(caption, t);
            }
            for (Object[] o : glance) {
                Entity ge = h.state(((JSONObject) o[0]).optString("entity", ""));
                ((Widgets.IconView) o[1]).set(Icons.forEntity(ge), Color.WHITE, Widgets.IconView.PLAIN);
            }
            for (Object[] o : elements) {
                JSONObject el = (JSONObject) o[0];
                Entity ee = h.state(el.optString("entity", ""));
                if (o[1] instanceof Widgets.IconView) {
                    String ic = el.optString("icon", "");
                    ((Widgets.IconView) o[1]).set(ic.length() > 0 ? ic : Icons.forEntity(ee), Color.BLACK,
                            Lv.active(ee) ? Widgets.IconView.CIRCLE_FILLED : Widgets.IconView.CIRCLE_GREY);
                } else {
                    String t = el.optString("title", el.optString("prefix", ""));
                    if (ee != null) t = el.optString("prefix", "") + Lv.stateLine(ee) + el.optString("suffix", "");
                    Lv.set((TextView) o[1], t);
                }
            }
        }
    }

    /** ImageView that keeps a fixed aspect ratio (height = width * ratio), or 16:9 until loaded. */
    static final class AspectImage extends ImageView {
        private final float ratio;

        AspectImage(Context c, float ratio) {
            super(c);
            this.ratio = ratio;
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            float r = ratio;
            if (r <= 0) {
                android.graphics.drawable.Drawable d = getDrawable();
                r = d != null && d.getIntrinsicWidth() > 0 ? (float) d.getIntrinsicHeight() / d.getIntrinsicWidth() : 9f / 16f;
            }
            int hgt = Math.round(w * r);
            if (MeasureSpec.getMode(hSpec) == MeasureSpec.EXACTLY) hgt = MeasureSpec.getSize(hSpec);
            setMeasuredDimension(w, hgt);
        }
    }

    // ================================================================== history graph

    static final class History extends Card {
        private final List<Object[]> lines = new ArrayList<Object[]>(); // {id, name, value, graph}

        History(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override View build() {
            LinearLayout root = col();
            String title = cfg.optString("title", "");
            if (title.length() > 0) {
                TextView t = line(19, true);
                t.setText(title);
                root.addView(t);
            }
            JSONArray es = cfg.optJSONArray("entities");
            if (es == null && cfg.has("entity")) es = new JSONArray().put(cfg.optString("entity"));
            if (es != null) {
                for (int i = 0; i < es.length(); i++) {
                    Object o = es.opt(i);
                    JSONObject ec = o instanceof JSONObject ? (JSONObject) o : Lv.data(null, "entity", String.valueOf(o));
                    LinearLayout head = row();
                    TextView name = line(14, false);
                    TextView value = line(14, true);
                    head.addView(name, weight(1));
                    head.addView(value);
                    LinearLayout.LayoutParams hl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    hl.topMargin = dp(8);
                    root.addView(head, hl);
                    Widgets.LineGraph g = new Widgets.LineGraph(c);
                    root.addView(g, lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
                    lines.add(new Object[]{ec, name, value, g});
                }
            }
            return root;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            int hours = cfg.optInt("hours_to_show", cfg.optInt("days_to_show", 1) * 24);
            for (Object[] l : lines) {
                String id = ((JSONObject) l[0]).optString("entity", "");
                n.entity(id);
                n.history.put(id, hours * 100 + 4);
            }
        }

        @Override void update() {
            for (Object[] l : lines) {
                JSONObject ec = (JSONObject) l[0];
                Entity e = h.state(ec.optString("entity", ""));
                Lv.set((TextView) l[1], Lv.name(h, ec, e));
                Lv.set((TextView) l[2], e == null ? "" : Lv.stateLine(e));
                ((Widgets.LineGraph) l[3]).setValues(h.history(ec.optString("entity", "")));
            }
        }
    }

    // ================================================================== statistics-graph, chart_type: bar

    /**
     * HA's statistics graph as bars (e.g. energy per day): one bar graph per entity, from the
     * long-term statistics (recorder), with the period's labels under it.
     */
    static final class StatisticsBars extends Card {
        private final List<Object[]> rows = new ArrayList<Object[]>(); // {entity cfg, name, value, graph}

        StatisticsBars(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        private int days() { return Math.max(1, cfg.optInt("days_to_show", 30)); }

        /** HA's choice when no period is given: hours for a short span, then days, weeks, months. */
        private String period() {
            String p = cfg.optString("period", "");
            if (p.length() > 0) return p;
            int d = days();
            return d <= 2 ? "hour" : d <= 35 ? "day" : d <= 210 ? "week" : "month";
        }

        private String statType() {
            JSONArray t = cfg.optJSONArray("stat_types");
            if (t != null && t.length() > 0) return t.optString(0, "change");
            String s = cfg.optString("stat_types", "");
            return s.length() > 0 ? s : "change";
        }

        /**
         * offset_days (E-Ink HA only; HA's own card ignores it): for sources that record a day late,
         * like Hydro-Québec, each bar holds the previous day's amount. The bars are moved back by this
         * many days, so their dates and values line up, and today (not in yet) isn't shown.
         */
        private int offsetDays() { return Math.max(0, cfg.optInt("offset_days", 0)); }

        /** Fetch enough to still show days_to_show bars after shifting. */
        private String key(String id) { return Lv.statsKey(id, period(), days() + offsetDays() + 1, statType()); }

        private static long periodMs(String period) {
            return "5minute".equals(period) ? 300000L : "hour".equals(period) ? 3600000L
                    : "day".equals(period) ? 86400000L : "week".equals(period) ? 7 * 86400000L : 31 * 86400000L;
        }

        /** How many bars days_to_show covers in this period: 7 days of days = 7 bars, of hours = 168. */
        private int barCount(String period) {
            int d = days();
            if ("5minute".equals(period)) return d * 288;
            if ("hour".equals(period)) return d * 24;
            if ("day".equals(period)) return d;
            if ("week".equals(period)) return Math.max(1, (d + 6) / 7);
            return Math.max(1, Math.round(d / 30f));
        }

        @Override View build() {
            LinearLayout root = col();
            String title = cfg.optString("title", "");
            boolean hideLegend = cfg.optBoolean("hide_legend", false);
            JSONArray es = cfg.optJSONArray("entities");
            if (es == null && cfg.has("entity")) es = new JSONArray().put(cfg.optString("entity"));
            // A fixed height (grid_options rows): the bars take whatever the header lines leave.
            boolean fill = Lv.gridSize(cfg, 12, 0)[1] > 0 && !cfg.has("chart_height");
            int chartDp = cfg.has("chart_height") ? cfg.optInt("chart_height") : 90;
            if (es != null) {
                for (int i = 0; i < es.length(); i++) {
                    Object o = es.opt(i);
                    JSONObject ec = o instanceof JSONObject ? (JSONObject) o : Lv.data(null, "entity", String.valueOf(o));
                    // One line above the bars: the card's title (first entity only), the entity's name
                    // (the legend, unless hide_legend) and the sensor's current total on the right.
                    LinearLayout head = row();
                    if (i == 0 && title.length() > 0) {
                        TextView t = line(17, true);
                        t.setText(title);
                        LinearLayout.LayoutParams tl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        tl.rightMargin = dp(8);
                        head.addView(t, tl);
                    }
                    TextView name = line(14, false);
                    TextView value = line(14, true);
                    head.addView(name, weight(1));
                    head.addView(value);
                    if (hideLegend) name.setText(""); // keeps the total pushed to the right
                    LinearLayout.LayoutParams hl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (i > 0) hl.topMargin = dp(8);
                    root.addView(head, hl);
                    Widgets.BarGraph g = new Widgets.BarGraph(c);
                    LinearLayout.LayoutParams gl = fill
                            ? new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                            : lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(chartDp));
                    gl.topMargin = dp(4);
                    root.addView(g, gl);
                    rows.add(new Object[]{ec, name, value, g, hideLegend});
                }
            }
            return root;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            for (Object[] r : rows) {
                String id = ((JSONObject) r[0]).optString("entity", "");
                n.entity(id);
                n.statistics.add(key(id));
            }
        }

        @Override void update() {
            String period = period();
            SimpleDateFormat df = null;
            for (Object[] r : rows) {
                JSONObject ec = (JSONObject) r[0];
                String id = ec.optString("entity", "");
                Entity e = h.state(id);
                if (!(Boolean) r[4]) Lv.set((TextView) r[1], Lv.name(h, ec, e));
                Lv.Stats st = h.statistics(key(id));
                Widgets.BarGraph g = (Widgets.BarGraph) r[3];
                // The sensor's current value: for a meter, its running total (e.g. "Total 12,345 kWh").
                String u = e == null ? "" : Fmt.unit(e);
                String total = e == null ? "" : Fmt.value(e) + (u.length() > 0 ? " " + u : "");
                Lv.set((TextView) r[2], total.length() == 0 ? "" : "Total " + total);
                if (st == null || st.values.length == 0) {
                    g.setData(null, null);
                    continue;
                }
                // Shift (offset_days) and keep the last days_to_show bars.
                long shift = offsetDays() * 86400000L;
                int n = Math.min(st.values.length, barCount(period));
                int from = st.values.length - n;
                long[] starts = new long[n];
                float[] values = new float[n];
                for (int i = 0; i < n; i++) {
                    starts[i] = st.starts[from + i] - shift;
                    values[i] = st.values[from + i];
                }
                if (df == null) {
                    // Weekday names while there's room for them (up to 8 bars), else day numbers.
                    String fmt = "5minute".equals(period) || "hour".equals(period) ? "HH"
                            : "day".equals(period) ? (n <= 8 ? "EEE" : "d")
                            : "week".equals(period) ? "d MMM" : "MMM";
                    df = new SimpleDateFormat(fmt, Locale.getDefault());
                }
                String[] labels = new String[n];
                String[] amounts = new String[n];
                for (int i = 0; i < n; i++) {
                    labels[i] = df.format(new Date(starts[i]));
                    amounts[i] = Widgets.BarGraph.shortNumber(values[i]);
                }
                g.setValueLabels(amounts);
                // Grey only if the last bar's period (after the shift) is still running.
                g.setLastRunning(System.currentTimeMillis() < starts[n - 1] + periodMs(period));
                g.setData(values, labels);
            }
        }
    }

    // ================================================================== stacks and grid

    static final class Stack extends Card {
        final List<Card> kids = new ArrayList<Card>();

        Stack(JSONObject cfg, Lv.Host h) {
            super(cfg, h);
            JSONArray cs = cfg.optJSONArray("cards");
            int cols = cfg.optInt("_columns", 0); // slot width from a mod-card around it
            boolean across = "horizontal-stack".equals(cfg.optString("type"));
            if (cs != null) for (int i = 0; i < cs.length(); i++) {
                JSONObject k = cs.optJSONObject(i);
                if (cols > 0 && k != null && !k.has("grid_options")) {
                    try {
                        k = new JSONObject(k.toString());
                        k.put("_columns", across ? Math.max(1, cols / cs.length()) : cols);
                    } catch (org.json.JSONException ignored) {}
                }
                kids.add(create(k, h));
            }
        }

        @Override boolean framed() { return false; }

        @Override List<Card> children() { return kids; }

        @Override View build() {
            String type = cfg.optString("type");
            LinearLayout root = col();
            String title = cfg.optString("title", "");
            if (title.length() > 0) {
                TextView t = line(19, true);
                t.setText(title);
                t.setPadding(dp(4), dp(4), 0, dp(6));
                root.addView(t);
            }
            int gap = dp((float) cfg.optDouble("_gap", 8)); // _gap: set by mod-card (card_mod's stack gap variables)
            if ("horizontal-stack".equals(type)) {
                LinearLayout r = new LinearLayout(c);
                r.setOrientation(LinearLayout.HORIZONTAL);
                for (int i = 0; i < kids.size(); i++) {
                    LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                    if (i > 0) l.leftMargin = gap;
                    r.addView(kids.get(i).view(), l);
                }
                root.addView(r);
            } else if ("grid".equals(type)) {
                int cols = Math.max(1, cfg.optInt("columns", 3));
                boolean square = cfg.optBoolean("square", true);
                LinearLayout r = null;
                for (int i = 0; i < kids.size(); i++) {
                    if (i % cols == 0) {
                        r = new LinearLayout(c);
                        r.setOrientation(LinearLayout.HORIZONTAL);
                        LinearLayout.LayoutParams rl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        if (i > 0) rl.topMargin = gap;
                        root.addView(r, rl);
                    }
                    View v = kids.get(i).view();
                    View cell = square ? new SquareFrame(c, v) : v;
                    LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                    if (i % cols > 0) l.leftMargin = gap;
                    r.addView(cell, l);
                }
                for (int i = kids.size() % cols; r != null && i != 0 && i < cols; i++) {
                    LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, 1, 1f);
                    l.leftMargin = gap;
                    r.addView(new View(c), l);
                }
            } else {
                for (int i = 0; i < kids.size(); i++) {
                    LinearLayout.LayoutParams l = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (i > 0) l.topMargin = gap;
                    root.addView(kids.get(i).view(), l);
                }
            }
            return root;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            for (Card k : kids) k.needs(n);
        }
    }

    /** Square cell for the grid card. */
    static final class SquareFrame extends FrameLayout {
        SquareFrame(Context c, View child) {
            super(c);
            addView(child, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            super.onMeasure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY));
        }
    }

    // ================================================================== conditional

    static final class Conditional extends Card {
        private final Card kid;

        Conditional(JSONObject cfg, Lv.Host h) {
            super(cfg, h);
            kid = create(cfg.optJSONObject("card"), h);
        }

        @Override boolean framed() { return false; }

        @Override int[] grid() { return cfg.has("grid_options") ? Lv.gridSize(cfg, 12, 0) : kid.grid(); }

        @Override List<Card> children() {
            List<Card> l = new ArrayList<Card>();
            l.add(kid);
            return l;
        }

        @Override boolean visible() {
            JSONArray cs = cfg.optJSONArray("conditions");
            return super.visible() && (cs == null || Lv.all(h, cs));
        }

        @Override View build() {
            FrameLayout f = new FrameLayout(c);
            f.addView(kid.view(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            return f;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            Lv.conditionEntities(cfg.optJSONArray("conditions"), n);
            kid.needs(n);
        }
    }

    // ================================================================== area

    static final class Area extends Card {
        private TextView name, sensors;
        private LinearLayout toggles;
        private final List<String> sensorIds = new ArrayList<String>();
        private final List<Object[]> toggleIcons = new ArrayList<Object[]>(); // {id, icon}

        Area(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override int[] grid() { return Lv.gridSize(cfg, 12, 0); }

        @Override View build() {
            LinearLayout root = col();
            Lovelace lv = h.dashboard();
            String area = cfg.optString("area", "");
            name = line(20, true);
            name.setText(lv != null ? lv.areaName(area) : Fmt.pretty(area));
            root.addView(name);
            sensors = line(15, false);
            root.addView(sensors);
            toggles = row();
            LinearLayout.LayoutParams tl = lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.topMargin = dp(8);
            root.addView(toggles, tl);
            if (lv != null) {
                for (final String id : lv.entitiesInArea(area)) {
                    String d = id.substring(0, id.indexOf('.'));
                    if ("sensor".equals(d)) {
                        sensorIds.add(id);
                    } else if (("light".equals(d) || "switch".equals(d) || "fan".equals(d)) && toggleIcons.size() < 6) {
                        Widgets.IconView iv = icon();
                        LinearLayout.LayoutParams il = lp(dp(40), dp(40));
                        il.rightMargin = dp(8);
                        toggles.addView(iv, il);
                        iv.setOnClickListener(new View.OnClickListener() {
                            public void onClick(View v) { h.action(null, id, "toggle"); }
                        });
                        toggleIcons.add(new Object[]{id, iv});
                    }
                }
            }
            bind(root, "", "none");
            return root;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            for (String s : sensorIds) n.entity(s);
            for (Object[] t : toggleIcons) n.entity((String) t[0]);
        }

        @Override void update() {
            StringBuilder sb = new StringBuilder();
            boolean temp = false, hum = false;
            for (String id : sensorIds) {
                Entity e = h.state(id);
                if (e == null || Fmt.unavailable(e)) continue;
                String dc = e.attr("device_class");
                if (("temperature".equals(dc) && !temp) || ("humidity".equals(dc) && !hum)) {
                    if ("temperature".equals(dc)) temp = true;
                    else hum = true;
                    if (sb.length() > 0) sb.append("  ·  ");
                    sb.append(Lv.stateLine(e));
                }
            }
            Lv.set(sensors, sb.toString());
            for (Object[] t : toggleIcons) {
                Entity e = h.state((String) t[0]);
                ((Widgets.IconView) t[1]).set(Icons.forEntity(e), Color.BLACK,
                        Lv.active(e) ? Widgets.IconView.CIRCLE_FILLED : Widgets.IconView.CIRCLE_OUTLINE);
            }
        }
    }

    // ================================================================== placeholder

    static final class Placeholder extends Card {
        private final String type;

        Placeholder(JSONObject cfg, Lv.Host h, String type) {
            super(cfg, h);
            this.type = type;
        }

        @Override int[] grid() { return Lv.gridSize(cfg, 12, 1); }

        @Override View build() {
            TextView t = line(13, false);
            t.setTextColor(Widgets.GREY);
            t.setGravity(Gravity.CENTER);
            String title = cfg.optString("title", cfg.optString("name", ""));
            t.setText((title.length() > 0 ? title + " · " : "") + type.replace("custom:", "") + " (not supported)");
            return t;
        }
    }

    /** Pick-one dialog for select options, presets, modes. */
    static void choose(final Card card, String title, final List<String> options, final String current, final Chooser then) {
        final String[] labels = new String[options.size()];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = (options.get(i).equals(current) ? "✓ " : "    ") + Fmt.pretty(options.get(i));
        }
        AlertDialog d = new AlertDialog.Builder(card.c, AlertDialog.THEME_HOLO_LIGHT)
                .setTitle(title)
                .setItems(labels, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) { then.chosen(options.get(which)); }
                })
                .setNegativeButton("Cancel", null)
                .show();
        Ui.noDim(d);
    }

    interface Chooser { void chosen(String option); }
}
