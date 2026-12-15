package org.einkdash.ha;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.regex.Pattern;

/** Popular custom cards: Mushroom, Bubble Card, button-card, mini-graph-card, auto-entities, stacks. */
final class CustomCards {
    private CustomCards() {}

    static Cards.Card create(JSONObject cfg, Lv.Host h) {
        String type = cfg.optString("type").substring("custom:".length());
        if (type.startsWith("mushroom-")) {
            if ("mushroom-chips-card".equals(type)) return new Chips(cfg, h);
            if ("mushroom-title-card".equals(type)) return new MushroomTitle(cfg, h);
            return new Mushroom(cfg, h, type.substring(9).replace("-card", ""));
        }
        switch (type) {
            case "bubble-card": return Bubble.create(cfg, h);
            case "mod-card": return new ModCard(cfg, h);
            case "button-card": return new ButtonCardCustom(cfg, h);
            case "mini-graph-card": return new MiniGraph(cfg, h);
            case "auto-entities": return new AutoEntities(cfg, h);
            case "stack-in-card":
            case "vertical-stack-in-card":
            case "layout-card":
                return new Cards.Stack(withType(cfg, "horizontal".equals(cfg.optString("mode")) ? "horizontal-stack" : "vertical-stack"), h);
            case "clock-weather-card":
            case "simple-weather-card":
            case "weather-card":
                return new Cards.Weather(cfg, h);
            default:
                // Unknown custom card: fall back on what its config looks like.
                if (cfg.has("cards")) return new Cards.Stack(withType(cfg, "vertical-stack"), h);
                if (cfg.optJSONArray("entities") != null) return new Cards.Entities(cfg, h);
                if (cfg.optString("entity").indexOf('.') > 0) return new Mushroom(cfg, h, "entity");
                return null;
        }
    }

    /**
     * card-mod's mod-card: one card ("card:") inside a frame styled by the mod-card's own card_mod
     * (background, border, radius). Its stack gap variables (--vertical-stack-card-gap...) set the
     * inner stack's spacing, and the content is centered vertically like display:flex; center.
     */
    static final class ModCard extends Cards.Card {
        private final Cards.Card kid;

        ModCard(JSONObject cfg, Lv.Host h) {
            super(cfg, h);
            JSONObject inner = cfg.optJSONObject("card");
            if (inner != null) {
                java.util.Map<String, String> p = Css.of(cfg).props("ha-card");
                String gap = p.get("--vertical-stack-card-gap");
                if (gap == null) gap = p.get("--stack-card-gap");
                float g = gap == null ? -1 : Css.length(gap, 14);
                try {
                    inner = new JSONObject(inner.toString());
                    if (g >= 0) inner.put("_gap", g);
                    // The slot's width, for cards inside that adapt to narrow slots (e.g. the weather card).
                    inner.put("_columns", Lv.gridSize(cfg, 12, 0)[0]);
                } catch (org.json.JSONException ignored) {}
            }
            kid = inner == null ? null : Cards.create(inner, h);
        }

        @Override int[] grid() { return kid == null ? super.grid() : Lv.gridSize(cfg, kid.grid()[0], kid.grid()[1]); }

        @Override List<Cards.Card> children() {
            List<Cards.Card> out = new ArrayList<Cards.Card>();
            if (kid != null) out.add(kid);
            return out;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            if (kid != null) kid.needs(n);
        }

        @Override View build() {
            LinearLayout root = col();
            root.setGravity(Gravity.CENTER_VERTICAL);
            // No inner padding (the frame's line only), unless card_mod gives ha-card one, as HA does.
            float[] cp = Css.box(Css.of(cfg).props("ha-card"), "padding", 14);
            root.setPadding(dp(1 + Math.max(0, cp[3])), dp(1 + Math.max(0, cp[0])),
                    dp(1 + Math.max(0, cp[1])), dp(1 + Math.max(0, cp[2])));
            if (kid != null) root.addView(kid.view(), lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return root;
        }
    }

    static JSONObject withType(JSONObject cfg, String type) {
        try {
            JSONObject o = new JSONObject(cfg.toString());
            o.put("type", type);
            return o;
        } catch (JSONException e) {
            return cfg;
        }
    }

    /** button-card and others use [[[ JavaScript ]]] templates, which can't run here. */
    static boolean isJs(String s) { return s != null && s.trim().startsWith("[[["); }

    // ================================================================== Mushroom

    static final class Mushroom extends Cards.Card {
        private final String kind;
        private Widgets.IconView icon, badge;
        private TextView primary, secondary;
        private final List<Features.Feature> controls = new ArrayList<Features.Feature>();

        Mushroom(JSONObject cfg, Lv.Host h, String kind) {
            super(cfg, h);
            this.kind = kind;
            String id = entity();
            switch (kind) {
                case "light":
                    if (cfg.optBoolean("show_brightness_control")) add("light-brightness");
                    break;
                case "cover":
                    if (cfg.optBoolean("show_buttons_control")) add("cover-open-close");
                    if (cfg.optBoolean("show_position_control")) add("cover-position");
                    break;
                case "fan":
                    if (cfg.optBoolean("show_percentage_control")) add("fan-speed");
                    break;
                case "climate":
                    if (cfg.optBoolean("show_temperature_control")) add("target-temperature");
                    if (cfg.optJSONArray("hvac_modes") != null) addCfg(Lv.data(null, "type", "climate-hvac-modes", "hvac_modes", cfg.optJSONArray("hvac_modes")));
                    break;
                case "media-player":
                    if (cfg.optJSONArray("media_controls") != null) add("media-player-playback");
                    if (cfg.optJSONArray("volume_controls") != null) add("media-player-volume-slider");
                    break;
                case "number":
                    add("numeric-input");
                    break;
                case "select":
                    add("select-options");
                    break;
                case "lock":
                    add("lock-commands");
                    break;
                case "vacuum":
                    if (cfg.optJSONArray("commands") != null) add("vacuum-commands");
                    break;
                case "humidifier":
                    if (cfg.optBoolean("show_target_humidity_control")) add("target-humidity");
                    break;
                default:
                    break;
            }
            if (id.length() == 0) controls.clear();
        }

        private void add(String type) { addCfg(Lv.data(null, "type", type)); }

        private void addCfg(JSONObject f) {
            Features.Feature ft = Features.create(f, this, entity());
            if (ft != null) controls.add(ft);
        }

        private boolean vertical() { return "vertical".equals(cfg.optString("layout")); }

        @Override int[] grid() { return Lv.gridSize(cfg, 6, (vertical() ? 2 : 1) + controls.size()); }

        @Override View build() {
            LinearLayout root = col();
            root.setPadding(dp(10), dp(6), dp(10), dp(6));
            icon = icon();
            badge = icon();
            primary = line(15, true);
            secondary = line(13, false);
            secondary.setTextColor(0xFF333333);
            if (cfg.optBoolean("multiline_secondary", false)) {
                secondary.setSingleLine(false);
                secondary.setMaxLines(4);
            }
            FrameLayout iconBox = new FrameLayout(c);
            iconBox.addView(icon, new FrameLayout.LayoutParams(dp(38), dp(38)));
            iconBox.addView(badge, new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.RIGHT | Gravity.TOP));
            LinearLayout top;
            if (vertical()) {
                top = col();
                top.setGravity(Gravity.CENTER);
                top.addView(iconBox, lp(dp(40), dp(40)));
                primary.setGravity(Gravity.CENTER);
                secondary.setGravity(Gravity.CENTER);
                top.addView(primary, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                top.addView(secondary, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            } else {
                top = row();
                top.addView(iconBox, lp(dp(40), dp(40)));
                LinearLayout texts = col();
                texts.addView(primary);
                texts.addView(secondary);
                LinearLayout.LayoutParams tl = weight(1);
                tl.leftMargin = dp(10);
                top.addView(texts, tl);
            }
            root.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            for (Features.Feature f : controls) {
                LinearLayout.LayoutParams fl = lp(ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
                fl.topMargin = dp(8);
                root.addView(f.view(), fl);
            }
            String id = entity();
            String def = "template".equals(kind) ? "none" : ("light".equals(kind) || "fan".equals(kind) ? "toggle" : (id.length() > 0 ? "more-info" : "none"));
            bind(root, id, def);
            final JSONObject iconTap = cfg.optJSONObject("icon_tap_action");
            if (iconTap != null) {
                icon.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) { h.action(iconTap, entity(), "none"); }
                });
            }
            return root;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            JSONObject v = Lv.vars(cfg);
            for (String k : new String[]{"primary", "secondary", "icon", "badge_icon", "content"}) n.template(cfg.optString(k, ""), v);
            n.entity(cfg.optString("entity", ""));
        }

        private String info(String what, Entity e, boolean isPrimary) {
            if (e == null) return "";
            switch (what) {
                case "none": return "";
                case "name": return Lv.name(h, cfg, e);
                case "state": return Lv.stateLine(e);
                case "last-changed":
                case "last-updated": {
                    long t = Fmt.parseIso(e.lastChanged);
                    return t > 0 ? Fmt.ago(t) : "";
                }
                default:
                    return e.has(what) ? Fmt.number(e.attr(what)) : (isPrimary ? Lv.name(h, cfg, e) : Lv.stateLine(e));
            }
        }

        @Override void update() {
            Entity e = e();
            JSONObject v = Lv.vars(cfg);
            String p, s, ic;
            if ("template".equals(kind)) {
                p = Lv.text(h, cfg.optString("primary", ""), v);
                s = Lv.text(h, cfg.optString("secondary", ""), v);
                ic = Lv.text(h, cfg.optString("icon", ""), v);
                if (ic.length() == 0 && e != null) ic = Icons.forEntity(e);
            } else {
                p = info(cfg.optString("primary_info", "name"), e, true);
                s = info(cfg.optString("secondary_info", "state"), e, false);
                ic = cfg.optString("icon", "");
                ic = ic.length() > 0 ? Lv.text(h, ic, v) : Icons.forEntity(e);
                if ("person".equals(kind) && e != null) s = "home".equals(e.state) ? "Home" : Fmt.pretty(e.state);
            }
            Lv.set(primary, p);
            Lv.set(secondary, s);
            Lv.visible(primary, p.length() > 0);
            Lv.visible(secondary, s.length() > 0);
            boolean showIcon = !cfg.optBoolean("hide_icon", false) && ic.length() > 0;
            Lv.visible((View) icon.getParent(), showIcon);
            icon.set(ic, Color.BLACK, Lv.active(e) ? Widgets.IconView.CIRCLE_FILLED : Widgets.IconView.CIRCLE_GREY);
            String b = Lv.text(h, cfg.optString("badge_icon", ""), v);
            badge.set(b.length() > 0 ? b : null, Color.BLACK, b.length() > 0 ? Widgets.IconView.CIRCLE_OUTLINE : Widgets.IconView.PLAIN);
            for (Features.Feature f : controls) f.update(e);
        }
    }

    static final class MushroomTitle extends Cards.Card {
        private TextView title, subtitle;

        MushroomTitle(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override boolean framed() { return false; }

        @Override View build() {
            LinearLayout root = col();
            root.setPadding(dp(4), dp(10), dp(4), dp(4));
            int g = "center".equals(cfg.optString("alignment")) ? Gravity.CENTER : "end".equals(cfg.optString("alignment")) ? Gravity.RIGHT : Gravity.LEFT;
            title = text(24, true);
            subtitle = text(16, false);
            subtitle.setTextColor(0xFF333333);
            title.setGravity(g);
            subtitle.setGravity(g);
            root.addView(title, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(subtitle, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return root;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            n.template(cfg.optString("title", ""), new JSONObject());
            n.template(cfg.optString("subtitle", ""), new JSONObject());
        }

        @Override void update() {
            String t = Lv.text(h, cfg.optString("title", ""), new JSONObject());
            String s = Lv.text(h, cfg.optString("subtitle", ""), new JSONObject());
            Lv.set(title, t);
            Lv.set(subtitle, s);
            Lv.visible(title, t.length() > 0);
            Lv.visible(subtitle, s.length() > 0);
        }
    }

    /** mushroom-chips-card: a row of small pills. */
    static final class Chips extends Cards.Card {
        private final List<Object[]> chips = new ArrayList<Object[]>(); // {cfg, pill, icon, text}

        Chips(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override boolean framed() { return false; }

        @Override int[] grid() { return Lv.gridSize(cfg, 12, 0); }

        @Override View build() {
            LinearLayout row = row();
            String al = cfg.optString("alignment", "start");
            row.setGravity(Gravity.CENTER_VERTICAL | ("center".equals(al) ? Gravity.CENTER_HORIZONTAL : "end".equals(al) ? Gravity.RIGHT : Gravity.LEFT));
            JSONArray cs = cfg.optJSONArray("chips");
            if (cs != null) {
                for (int i = 0; i < cs.length(); i++) {
                    JSONObject chip = cs.optJSONObject(i);
                    if (chip == null) continue;
                    if ("conditional".equals(chip.optString("type")) && chip.optJSONObject("chip") != null) {
                        try {
                            JSONObject inner = new JSONObject(chip.optJSONObject("chip").toString());
                            inner.put("_conditions", chip.optJSONArray("conditions"));
                            chip = inner;
                        } catch (JSONException ignored) {}
                    }
                    if ("spacer".equals(chip.optString("type"))) {
                        row.addView(new View(c), weight(1));
                        continue;
                    }
                    addChip(row, chip);
                }
            }
            HorizontalScrollView sv = new HorizontalScrollView(c);
            sv.setHorizontalScrollBarEnabled(false);
            sv.setFillViewport(true);
            sv.addView(row);
            return sv;
        }

        private void addChip(LinearLayout row, final JSONObject chip) {
            LinearLayout pill = row();
            pill.setBackgroundDrawable(Widgets.pill(c, false, 18));
            pill.setPadding(dp(10), dp(4), dp(12), dp(4));
            pill.setMinimumHeight(dp(36));
            Widgets.IconView iv = icon();
            pill.addView(iv, lp(dp(20), dp(20)));
            TextView t = line(14, false);
            LinearLayout.LayoutParams tl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.leftMargin = dp(5);
            pill.addView(t, tl);
            LinearLayout.LayoutParams pl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pl.rightMargin = dp(6);
            row.addView(pill, pl);
            final String id = chip.optString("entity", "");
            final String type = chip.optString("type", "entity");
            pill.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    h.action(chip.optJSONObject("tap_action"), id, "light".equals(type) ? "toggle" : id.length() > 0 ? "more-info" : "none");
                }
            });
            chips.add(new Object[]{chip, pill, iv, t});
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            for (Object[] o : chips) {
                JSONObject chip = (JSONObject) o[0];
                n.entity(chip.optString("entity", ""));
                Lv.conditionEntities(chip.optJSONArray("_conditions"), n);
                JSONObject v = Lv.vars(chip);
                n.template(chip.optString("content", ""), v);
                n.template(chip.optString("icon", ""), v);
            }
        }

        @Override void update() {
            for (Object[] o : chips) {
                JSONObject chip = (JSONObject) o[0];
                Entity e = h.state(chip.optString("entity", ""));
                JSONObject v = Lv.vars(chip);
                String type = chip.optString("type", "entity");
                String ic = Lv.text(h, chip.optString("icon", ""), v);
                String txt;
                if ("template".equals(type)) {
                    txt = Lv.text(h, chip.optString("content", ""), v);
                } else if ("weather".equals(type)) {
                    if (ic.length() == 0 && e != null) ic = Icons.weather(e.state);
                    txt = e == null ? "" : Fmt.number(e.attr("temperature")) + e.attr("temperature_unit");
                } else if ("back".equals(type)) {
                    ic = "mdi:arrow-left";
                    txt = "";
                } else if ("action".equals(type) || "menu".equals(type)) {
                    if (ic.length() == 0) ic = "menu".equals(type) ? "mdi:menu" : "mdi:flash";
                    txt = "";
                } else {
                    txt = e == null ? "" : ("name".equals(chip.optString("content_info")) ? e.name() : Lv.stateLine(e));
                }
                if (ic.length() == 0) ic = Icons.forEntity(e);
                ((Widgets.IconView) o[2]).set(ic, Color.BLACK, Widgets.IconView.PLAIN);
                Lv.set((TextView) o[3], txt);
                Lv.visible((View) o[3], txt.length() > 0);
                JSONArray conds = chip.optJSONArray("_conditions");
                Lv.visible((View) o[1], conds == null || Lv.all(h, conds));
            }
        }
    }

    // ================================================================== button-card

    static final class ButtonCardCustom extends Cards.Card {
        private Widgets.IconView icon;
        private TextView name, state, label;

        ButtonCardCustom(JSONObject cfg, Lv.Host h) { super(cfg, h); }

        @Override int[] grid() { return Lv.gridSize(cfg, 3, 2); }

        @Override View build() {
            LinearLayout root = col();
            root.setGravity(Gravity.CENTER);
            icon = icon();
            if (cfg.optBoolean("show_icon", true)) root.addView(icon, lp(dp(44), dp(44)));
            name = line(15, false);
            name.setGravity(Gravity.CENTER);
            if (cfg.optBoolean("show_name", true)) root.addView(name, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            state = line(13, false);
            state.setGravity(Gravity.CENTER);
            if (cfg.optBoolean("show_state", false)) root.addView(state, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            label = line(13, false);
            label.setGravity(Gravity.CENTER);
            if (cfg.optBoolean("show_label", false)) root.addView(label, lp(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            bind(root, entity(), entity().length() > 0 ? "toggle" : "none");
            return root;
        }

        @Override void update() {
            Entity e = e();
            String ic = cfg.optString("icon", "");
            icon.set(ic.length() > 0 && !isJs(ic) ? ic : Icons.forEntity(e), Color.BLACK,
                    Lv.active(e) ? Widgets.IconView.CIRCLE_FILLED : Widgets.IconView.PLAIN);
            String n = cfg.optString("name", "");
            Lv.set(name, n.length() > 0 && !isJs(n) ? n : (e != null ? e.name() : ""));
            Lv.set(state, e == null ? "" : Lv.stateLine(e));
            String l = cfg.optString("label", "");
            Lv.set(label, isJs(l) ? "" : l);
        }
    }

    // ================================================================== mini-graph-card

    static final class MiniGraph extends Cards.Card {
        private TextView name, value, unit;
        private Widgets.IconView icon;
        private Widgets.LineGraph graph;
        private Widgets.BarGraph bars; // show: {graph: bar}
        private String id = "";

        MiniGraph(JSONObject cfg, Lv.Host h) {
            super(cfg, h);
            JSONArray es = cfg.optJSONArray("entities");
            if (es != null && es.length() > 0) {
                Object o = es.opt(0);
                id = o instanceof JSONObject ? ((JSONObject) o).optString("entity", "") : String.valueOf(o);
            } else {
                id = cfg.optString("entity", "");
            }
        }

        @Override int[] grid() { return Lv.gridSize(cfg, 6, 0); }

        @Override View build() {
            LinearLayout root = col();
            LinearLayout head = row();
            icon = icon();
            head.addView(icon, lp(dp(22), dp(22)));
            name = line(15, false);
            LinearLayout.LayoutParams nl = weight(1);
            nl.leftMargin = dp(6);
            head.addView(name, nl);
            root.addView(head);
            LinearLayout vr = row();
            vr.setGravity(Gravity.BOTTOM);
            value = text(32, true);
            unit = text(16, false);
            vr.addView(value);
            LinearLayout.LayoutParams ul = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ul.leftMargin = dp(4);
            ul.bottomMargin = dp(3);
            vr.addView(unit, ul);
            root.addView(vr);
            JSONObject show = cfg.optJSONObject("show");
            int gh = dp(cfg.optInt("height", 100) * 0.6f);
            if (show != null && "bar".equals(show.optString("graph"))) {
                bars = new Widgets.BarGraph(c);
                bars.setFromZero(false);
                root.addView(bars, lp(ViewGroup.LayoutParams.MATCH_PARENT, gh));
            } else if (show == null || !"false".equals(String.valueOf(show.opt("graph")))) {
                graph = new Widgets.LineGraph(c);
                root.addView(graph, lp(ViewGroup.LayoutParams.MATCH_PARENT, gh));
            }
            bind(root, id, "more-info");
            return root;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            n.entity(id);
            n.history.put(id, cfg.optInt("hours_to_show", 24) * 100 + Math.max(1, cfg.optInt("points_per_hour", 1)));
        }

        @Override void update() {
            Entity e = h.state(id);
            Lv.set(name, cfg.has("name") ? cfg.optString("name") : (e != null ? e.name() : id));
            icon.set(cfg.has("icon") ? cfg.optString("icon") : Icons.forEntity(e), Color.BLACK, Widgets.IconView.PLAIN);
            Lv.set(value, e == null ? "" : Fmt.value(e));
            Lv.set(unit, e == null ? "" : (cfg.has("unit") ? cfg.optString("unit") : Fmt.unit(e)));
            if (graph != null) graph.setValues(h.history(id));
            if (bars != null) bars.setData(h.history(id), null);
        }
    }

    // ================================================================== auto-entities

    /** Fills a card with the entities matching include/exclude filters; rebuilds when the list changes. */
    static final class AutoEntities extends Cards.Card {
        private FrameLayout box;
        private Cards.Card inner;
        private String listSig = null;
        private final List<String> candidates = new ArrayList<String>();

        AutoEntities(JSONObject cfg, Lv.Host h) {
            super(cfg, h);
            Lovelace lv = h.dashboard();
            if (lv != null) candidates.addAll(lv.allEntities());
            JSONArray es = cfg.optJSONArray("entities");
            if (es != null) for (int i = 0; i < es.length(); i++) {
                Object o = es.opt(i);
                candidates.add(o instanceof JSONObject ? ((JSONObject) o).optString("entity") : String.valueOf(o));
            }
            JSONObject f = cfg.optJSONObject("filter");
            JSONArray inc = f == null ? null : f.optJSONArray("include");
            if (inc != null) {
                for (int i = 0; i < inc.length(); i++) {
                    JSONObject r = inc.optJSONObject(i);
                    String eid = r == null ? "" : r.optString("entity_id", "");
                    if (eid.indexOf('.') > 0 && eid.indexOf('*') < 0 && !candidates.contains(eid)) candidates.add(eid);
                }
            }
            // Pre-filter by rules that do not depend on state, to keep polling small.
            List<String> keep = new ArrayList<String>();
            for (String id : candidates) if (staticMatch(id)) keep.add(id);
            candidates.clear();
            candidates.addAll(keep);
        }

        @Override boolean framed() { return false; }

        @Override List<Cards.Card> children() {
            List<Cards.Card> l = new ArrayList<Cards.Card>();
            if (inner != null) l.add(inner);
            return l;
        }

        @Override View build() {
            box = new FrameLayout(c);
            return box;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            for (String id : candidates) n.entity(id);
            if (inner != null) inner.needs(n);
        }

        private JSONArray rules(String which) {
            JSONObject f = cfg.optJSONObject("filter");
            return f == null ? null : f.optJSONArray(which);
        }

        private boolean staticMatch(String id) {
            JSONArray inc = rules("include");
            if (inc == null) return true;
            for (int i = 0; i < inc.length(); i++) {
                JSONObject r = inc.optJSONObject(i);
                if (r != null && ruleMatches(r, id, null, true)) return true;
            }
            return false;
        }

        /** With staticOnly, rules about state/attributes/name count as matching. */
        private boolean ruleMatches(JSONObject r, String id, Entity e, boolean staticOnly) {
            Iterator<String> it = r.keys();
            while (it.hasNext()) {
                String k = it.next();
                Object v = r.opt(k);
                switch (k) {
                    case "domain":
                        if (!glob(String.valueOf(v), id.substring(0, Math.max(0, id.indexOf('.'))))) return false;
                        break;
                    case "entity_id":
                        if (!glob(String.valueOf(v), id)) return false;
                        break;
                    case "area": {
                        Lovelace lv = h.dashboard();
                        if (lv == null || !lv.areaId(String.valueOf(v)).equals(lv.entityArea(id))) return false;
                        break;
                    }
                    case "state":
                        if (!staticOnly && (e == null || !compare(String.valueOf(v), e.state))) return false;
                        break;
                    case "name":
                        if (!staticOnly && (e == null || !glob(String.valueOf(v), e.name()))) return false;
                        break;
                    case "attributes":
                        if (!staticOnly && v instanceof JSONObject) {
                            JSONObject a = (JSONObject) v;
                            Iterator<String> ak = a.keys();
                            while (ak.hasNext()) {
                                String an = ak.next();
                                if (e == null || !compare(a.optString(an), e.attr(an))) return false;
                            }
                        }
                        break;
                    case "options":
                    case "type":
                        break;
                    default:
                        break; // integration, label, device...: not known here, ignore
                }
            }
            return true;
        }

        private static boolean glob(String pattern, String s) {
            if (pattern.startsWith("/") && pattern.endsWith("/") && pattern.length() > 1) {
                return Pattern.compile(pattern.substring(1, pattern.length() - 1)).matcher(s).find();
            }
            String re = ("\\Q" + pattern + "\\E").replace("*", "\\E.*\\Q").replace("?", "\\E.\\Q");
            return s.matches(re);
        }

        private static boolean compare(String rule, String value) {
            String r = rule.trim();
            String[] ops = {">=", "<=", "!=", ">", "<", "=="};
            for (String op : ops) {
                if (r.startsWith(op)) {
                    String target = r.substring(op.length()).trim();
                    double a = Fmt.parseDouble(value), b = Fmt.parseDouble(target);
                    switch (op) {
                        case "!=": return !value.equals(target);
                        case "==": return value.equals(target);
                        case ">": return a > b;
                        case "<": return a < b;
                        case ">=": return a >= b;
                        default: return a <= b;
                    }
                }
            }
            return glob(r, value);
        }

        @Override void update() {
            List<JSONObject> rows = new ArrayList<JSONObject>();
            JSONArray inc = rules("include"), exc = rules("exclude");
            for (String id : candidates) {
                Entity e = h.state(id);
                JSONObject matchedRule = null;
                if (inc == null) matchedRule = new JSONObject();
                else for (int i = 0; i < inc.length() && matchedRule == null; i++) {
                    JSONObject r = inc.optJSONObject(i);
                    if (r != null && ruleMatches(r, id, e, false)) matchedRule = r;
                }
                if (matchedRule == null) continue;
                boolean excluded = false;
                if (exc != null) for (int i = 0; i < exc.length() && !excluded; i++) {
                    JSONObject r = exc.optJSONObject(i);
                    if (r != null && ruleMatches(r, id, e, false)) excluded = true;
                }
                if (excluded) continue;
                JSONObject row = new JSONObject();
                try {
                    JSONObject opts = matchedRule.optJSONObject("options");
                    if (opts != null) row = new JSONObject(opts.toString());
                    row.put("entity", id);
                } catch (JSONException ignored) {}
                rows.add(row);
            }
            sort(rows);
            String sig = rows.toString();
            if (!sig.equals(listSig)) {
                listSig = sig;
                box.removeAllViews();
                inner = null;
                if (!rows.isEmpty() || cfg.optBoolean("show_empty", true)) {
                    JSONObject cardCfg = cfg.optJSONObject("card");
                    try {
                        JSONObject ic = cardCfg == null ? new JSONObject().put("type", "entities") : new JSONObject(cardCfg.toString());
                        String param = cfg.optString("card_param", "entities");
                        JSONArray arr = new JSONArray();
                        for (JSONObject r : rows) arr.put(r);
                        if ("cards".equals(param)) {
                            JSONArray cards = new JSONArray();
                            for (JSONObject r : rows) cards.put(new JSONObject(r.toString()).put("type", r.optString("type", "tile")));
                            ic.put("cards", cards);
                        } else {
                            ic.put(param, arr);
                        }
                        inner = Cards.create(ic, h);
                        box.addView(inner.view(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                    } catch (JSONException ignored) {}
                }
            }
            if (inner != null) inner.update();
        }

        private void sort(List<JSONObject> rows) {
            JSONObject s = cfg.optJSONObject("sort");
            if (s == null) return;
            final String method = s.optString("method", "none");
            final boolean reverse = s.optBoolean("reverse", false), numeric = s.optBoolean("numeric", false);
            if ("none".equals(method)) return;
            Collections.sort(rows, new Comparator<JSONObject>() {
                public int compare(JSONObject a, JSONObject b) {
                    Entity ea = h.state(a.optString("entity")), eb = h.state(b.optString("entity"));
                    String ka = key(ea, a.optString("entity")), kb = key(eb, b.optString("entity"));
                    int r;
                    if (numeric) r = Double.compare(nz(Fmt.parseDouble(ka)), nz(Fmt.parseDouble(kb)));
                    else r = ka.compareToIgnoreCase(kb);
                    return reverse ? -r : r;
                }

                private double nz(double d) { return Double.isNaN(d) ? Double.MAX_VALUE : d; }

                private String key(Entity e, String id) {
                    if ("entity_id".equals(method)) return id;
                    if (e == null) return "";
                    if ("state".equals(method)) return e.state;
                    if ("last_changed".equals(method)) return e.lastChanged;
                    return e.name();
                }
            });
        }
    }
}
