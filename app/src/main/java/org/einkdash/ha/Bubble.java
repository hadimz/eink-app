package org.einkdash.ha;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Bubble Card (custom:bubble-card). Pill-shaped buttons with an icon bubble, sub-buttons,
 * separators, button stacks that open pop-ups, and cover/media/climate/select variants.
 * Pop-ups themselves are handled by the layout (they open as a dialog when navigated to).
 */
final class Bubble extends Cards.Card {
    private final String cardType;
    private LinearLayout pill;
    private Widgets.IconView icon;
    private TextView name, state;
    private Widgets.BarSlider slider;
    private Features.Stepper stepper;
    private final List<Object[]> subs = new ArrayList<Object[]>();   // {cfg, pill, icon, text}
    private final List<Object[]> stack = new ArrayList<Object[]>();  // {entity, pill, icon, text} for horizontal stacks
    private Boolean filled;

    private Bubble(JSONObject cfg, Lv.Host h) {
        super(cfg, h);
        cardType = cfg.optString("card_type", "button");
    }

    static Cards.Card create(JSONObject cfg, Lv.Host h) {
        return new Bubble(cfg, h);
    }

    static boolean isPopup(JSONObject cfg) {
        return cfg != null && "custom:bubble-card".equals(cfg.optString("type")) && "pop-up".equals(cfg.optString("card_type"));
    }

    @Override boolean framed() { return false; }

    @Override boolean visible() {
        return super.visible() && !"pop-up".equals(cardType);
    }

    @Override int[] grid() {
        if ("separator".equals(cardType)) return Lv.gridSize(cfg, 12, 0);
        if ("empty-column".equals(cardType)) return Lv.gridSize(cfg, 3, 1);
        String layout = cfg.optString("card_layout", "normal");
        return Lv.gridSize(cfg, "horizontal-buttons-stack".equals(cardType) || layout.startsWith("large") ? 12 : 12,
                "large-2-rows".equals(layout) ? 2 : 1);
    }

    private String buttonType() {
        String bt = cfg.optString("button_type", "");
        if (bt.length() > 0) return bt;
        String id = entity();
        if (id.length() == 0) return "name";
        String d = id.substring(0, id.indexOf('.'));
        return Lv.toggleable(d) ? "switch" : "state";
    }

    @Override View build() {
        switch (cardType) {
            case "separator": return separator();
            case "horizontal-buttons-stack": return buttonsStack();
            case "empty-column":
            case "pop-up": return new View(c);
            case "sub-buttons": {
                LinearLayout r = row();
                addSubButtons(r);
                return r;
            }
            default: return button();
        }
    }

    // ------------------------------------------------------------------ separator

    private View separator() {
        LinearLayout r = row();
        r.setPadding(dp(4), dp(12), dp(4), dp(4));
        String ic = cfg.optString("icon", "");
        if (ic.length() > 0) {
            Widgets.IconView iv = icon();
            iv.set(ic, Color.BLACK, Widgets.IconView.PLAIN);
            r.addView(iv, lp(dp(22), dp(22)));
        }
        TextView t = line(17, true);
        t.setText(cfg.optString("name", ""));
        LinearLayout.LayoutParams tl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tl.leftMargin = ic.length() > 0 ? dp(8) : 0;
        tl.rightMargin = dp(10);
        r.addView(t, tl);
        View lineView = new View(c);
        lineView.setBackgroundColor(Color.BLACK);
        r.addView(lineView, new LinearLayout.LayoutParams(0, dp(2), 1f));
        addSubButtons(r);
        return r;
    }

    // ------------------------------------------------------------------ main pill button

    private View button() {
        pill = row();
        pill.setPadding(dp(6), dp(5), dp(10), dp(5));
        icon = icon();
        pill.addView(icon, lp(dp(40), dp(40)));
        LinearLayout texts = col();
        name = line(15, true);
        state = line(13, false);
        texts.addView(name);
        texts.addView(state);
        LinearLayout.LayoutParams tl = weight(1);
        tl.leftMargin = dp(10);
        pill.addView(texts, tl);

        final String id = entity();
        switch (cardType) {
            case "cover":
                pill.addView(round(cfg.optString("icon_open", "mdi:arrow-up"), "cover", cfg.optString("open_service", "open_cover")));
                pill.addView(round("mdi:stop", "cover", cfg.optString("stop_service", "stop_cover")));
                pill.addView(round(cfg.optString("icon_close", "mdi:arrow-down"), "cover", cfg.optString("close_service", "close_cover")));
                break;
            case "media-player":
                if (!cfg.optBoolean("hide_previous_button", false)) pill.addView(round("mdi:skip-previous", "media_player", "media_previous_track"));
                if (!cfg.optBoolean("hide_play_pause_button", false)) pill.addView(round("mdi:play-pause", "media_player", "media_play_pause"));
                if (!cfg.optBoolean("hide_next_button", false)) pill.addView(round("mdi:skip-next", "media_player", "media_next_track"));
                break;
            case "climate": {
                stepper = Features.stepper(this, id, "temperature", 16);
                pill.addView(stepper.view(), lp(dp(150), dp(40)));
                break;
            }
            case "select": {
                Widgets.IconView open = icon();
                open.set("mdi:menu-down", Color.BLACK, Widgets.IconView.PLAIN);
                pill.addView(open, lp(dp(28), dp(28)));
                break;
            }
            default:
                if ("slider".equals(buttonType())) {
                    slider = new Widgets.BarSlider(c);
                    slider.setListener(new Widgets.BarSlider.Listener() {
                        public void onSet(int v) { setSlider(v); }
                    });
                    LinearLayout.LayoutParams sl = lp(dp(120), dp(30));
                    sl.leftMargin = dp(8);
                    pill.addView(slider, sl);
                }
                break;
        }
        addSubButtons(pill);

        // Whole-button actions: "button_action"; the icon uses "tap_action" (Bubble Card's split).
        final JSONObject buttonAction = cfg.optJSONObject("button_action");
        final String bt = buttonType();
        pill.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if ("select".equals(cardType)) {
                    choose();
                    return;
                }
                String def = "switch".equals(bt) ? "toggle" : "state".equals(bt) || "slider".equals(bt) ? "more-info" : "none";
                if (!"button".equals(cardType)) def = id.length() > 0 ? "more-info" : "none";
                h.action(buttonAction != null ? buttonAction : ("name".equals(bt) ? cfg.optJSONObject("tap_action") : null), id, def);
            }
        });
        pill.setOnLongClickListener(new View.OnLongClickListener() {
            public boolean onLongClick(View v) {
                JSONObject hold = buttonAction != null ? buttonAction.optJSONObject("hold_action") : null;
                h.action(hold != null ? hold : cfg.optJSONObject("hold_action"), id, id.length() > 0 ? "more-info" : "none");
                return true;
            }
        });
        icon.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { h.action(cfg.optJSONObject("tap_action"), id, id.length() > 0 ? "more-info" : "none"); }
        });
        return pill;
    }

    private void setSlider(int v) {
        String id = entity();
        String d = id.substring(0, id.indexOf('.'));
        switch (d) {
            case "light": h.call("light", "turn_on", Lv.data(id, "brightness_pct", v)); break;
            case "cover": h.call("cover", "set_cover_position", Lv.data(id, "position", v)); break;
            case "media_player": h.call("media_player", "volume_set", Lv.data(id, "volume_level", v / 100.0)); break;
            case "fan": h.call("fan", "set_percentage", Lv.data(id, "percentage", v)); break;
            case "input_number":
            case "number": {
                Entity e = e();
                double lo = e == null ? 0 : e.num("min", 0), hi = e == null ? 100 : e.num("max", 100);
                h.call(d, "set_value", Lv.data(id, "value", lo + (hi - lo) * v / 100.0));
                break;
            }
            default: break;
        }
    }

    private void choose() {
        final Entity e = e();
        if (e == null) return;
        JSONArray opts = e.attrs.optJSONArray("options");
        if (opts == null) return;
        List<String> list = new ArrayList<String>();
        for (int i = 0; i < opts.length(); i++) list.add(opts.optString(i));
        Cards.choose(this, e.name(), list, e.state, new Cards.Chooser() {
            public void chosen(String option) { h.call(e.domain, "select_option", Lv.data(e.id, "option", option)); }
        });
    }

    private Widgets.IconView round(String ic, final String domain, final String service) {
        Widgets.IconView b = Features.iconButton(this, ic, domain, service, entity());
        LinearLayout.LayoutParams l = lp(dp(38), dp(38));
        l.leftMargin = dp(6);
        b.setLayoutParams(l);
        return b;
    }

    // ------------------------------------------------------------------ sub-buttons

    private void addSubButtons(LinearLayout parent) {
        Object sb = cfg.opt("sub_button");
        JSONArray list = null;
        if (sb instanceof JSONArray) list = (JSONArray) sb;
        else if (sb instanceof JSONObject) {
            list = new JSONArray();
            for (String k : new String[]{"main", "bottom"}) {
                JSONArray a = ((JSONObject) sb).optJSONArray(k);
                if (a != null) for (int i = 0; i < a.length(); i++) list.put(a.opt(i));
            }
        }
        if (list == null) return;
        for (int i = 0; i < list.length(); i++) {
            final JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            LinearLayout p = row();
            p.setPadding(dp(8), 0, dp(8), 0);
            if (s.optBoolean("show_background", true)) p.setBackgroundDrawable(Widgets.pill(c, false, 16));
            Widgets.IconView iv = icon();
            p.addView(iv, lp(dp(20), dp(20)));
            TextView t = line(13, false);
            LinearLayout.LayoutParams tl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.leftMargin = dp(4);
            p.addView(t, tl);
            LinearLayout.LayoutParams pl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
            pl.leftMargin = dp(6);
            parent.addView(p, pl);
            final String id = s.optString("entity", entity());
            p.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { h.action(s.optJSONObject("tap_action"), id, id.length() > 0 ? "more-info" : "none"); }
            });
            subs.add(new Object[]{s, p, iv, t});
        }
    }

    // ------------------------------------------------------------------ horizontal buttons stack

    private View buttonsStack() {
        LinearLayout r = row();
        for (int i = 1; i <= 20; i++) {
            String link = cfg.optString(i + "_link", "");
            String nm = cfg.optString(i + "_name", "");
            if (link.length() == 0 && nm.length() == 0) continue;
            LinearLayout p = row();
            p.setBackgroundDrawable(Widgets.pill(c, false, 22));
            p.setPadding(dp(12), 0, dp(16), 0);
            Widgets.IconView iv = icon();
            String ic = cfg.optString(i + "_icon", "");
            iv.set(ic.length() > 0 ? ic : null, Color.BLACK, Widgets.IconView.PLAIN);
            if (ic.length() > 0) p.addView(iv, lp(dp(22), dp(22)));
            TextView t = line(15, false);
            t.setText(nm);
            LinearLayout.LayoutParams tl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tl.leftMargin = dp(6);
            p.addView(t, tl);
            LinearLayout.LayoutParams pl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44));
            pl.rightMargin = dp(8);
            r.addView(p, pl);
            final String target = link;
            p.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    h.action(Lv.data(null, "action", "navigate", "navigation_path", target), "", "none");
                }
            });
            String ent = cfg.optString(i + "_entity", cfg.optString(i + "_pir_sensor", ""));
            stack.add(new Object[]{ent, p, iv, t, ic});
        }
        HorizontalScrollView sv = new HorizontalScrollView(c);
        sv.setHorizontalScrollBarEnabled(false);
        sv.addView(r);
        return sv;
    }

    // ------------------------------------------------------------------ data

    @Override void needs(Lv.Needs n) {
        super.needs(n);
        for (Object[] s : subs) n.entity(((JSONObject) s[0]).optString("entity", ""));
        for (Object[] s : stack) n.entity((String) s[0]);
    }

    @Override void update() {
        Entity e = e();
        if (pill != null) {
            String bt = buttonType();
            boolean on = "button".equals(cardType) && "switch".equals(bt) && Lv.active(e);
            if (filled == null || filled != on) {
                filled = on;
                pill.setBackgroundDrawable(Widgets.pill(c, on, 26));
            }
            int fg = on ? Color.WHITE : Color.BLACK;
            name.setTextColor(fg);
            state.setTextColor(fg);
            String ic = cfg.optString("icon", "");
            if (ic.length() == 0) ic = e != null ? Icons.forEntity(e) : "mdi:gesture-tap";
            if ("cover".equals(cardType) && e != null) {
                boolean open = "open".equals(e.state) || "opening".equals(e.state);
                String custom = cfg.optString(open ? "icon_open" : "icon_close", "");
                if (cfg.has("icon")) custom = cfg.optString("icon");
                ic = custom.length() > 0 && !custom.contains("arrow") ? custom : Icons.forEntity(e);
            }
            icon.set(ic, on ? Color.BLACK : Color.BLACK, on ? Widgets.IconView.CIRCLE_GREY : (Lv.active(e) ? Widgets.IconView.CIRCLE_FILLED : Widgets.IconView.CIRCLE_GREY));
            Lv.visible(icon, cfg.optBoolean("show_icon", true));
            String nm = Lv.name(h, cfg, e);
            Lv.set(name, cfg.optBoolean("show_name", true) ? nm : "");
            StringBuilder st = new StringBuilder();
            boolean showState = cfg.optBoolean("show_state", !"button".equals(cardType) || "state".equals(bt));
            if (e != null && showState) st.append("select".equals(cardType) ? e.state : Lv.stateLine(e));
            if (e != null && cfg.optBoolean("show_attribute", false)) {
                String a = cfg.optString("attribute", "");
                if (a.length() > 0 && e.has(a)) {
                    if (st.length() > 0) st.append(" · ");
                    st.append(Fmt.number(e.attr(a)));
                }
            }
            if (e != null && cfg.optBoolean("show_last_changed", false)) {
                long t = Fmt.parseIso(e.lastChanged);
                if (t > 0) {
                    if (st.length() > 0) st.append(" · ");
                    st.append(Fmt.ago(t));
                }
            }
            Lv.set(state, st.toString());
            Lv.visible(state, st.length() > 0);
            if (slider != null && e != null) {
                int pct;
                if ("light".equals(e.domain)) pct = "on".equals(e.state) ? (int) Math.round(e.num("brightness", 0) * 100 / 255) : 0;
                else if ("cover".equals(e.domain)) pct = (int) Math.round(e.num("current_position", 0));
                else if ("media_player".equals(e.domain)) pct = (int) Math.round(e.num("volume_level", 0) * 100);
                else if ("fan".equals(e.domain)) pct = (int) Math.round(e.num("percentage", 0));
                else {
                    double lo = e.num("min", 0), hi = e.num("max", 100), v = Fmt.parseDouble(e.state);
                    pct = Double.isNaN(v) || hi <= lo ? 0 : (int) Math.round((v - lo) * 100 / (hi - lo));
                }
                slider.setValue(pct);
            }
            if (stepper != null) stepper.update(e);
        }
        for (Object[] s : subs) {
            JSONObject sc = (JSONObject) s[0];
            Entity se = h.state(sc.optString("entity", entity()));
            String ic = sc.optString("icon", "");
            if (ic.length() == 0 && se != null) ic = Icons.forEntity(se);
            boolean showIcon = sc.optBoolean("show_icon", true) && ic.length() > 0;
            ((Widgets.IconView) s[2]).set(ic, Color.BLACK, Widgets.IconView.PLAIN);
            Lv.visible((View) s[2], showIcon);
            StringBuilder t = new StringBuilder();
            if (sc.optBoolean("show_name", false)) t.append(sc.optString("name", se != null ? se.name() : ""));
            if (se != null && sc.optBoolean("show_state", false)) {
                if (t.length() > 0) t.append(" · ");
                t.append(Lv.stateLine(se));
            }
            if (se != null && sc.optBoolean("show_attribute", false) && se.has(sc.optString("attribute"))) {
                if (t.length() > 0) t.append(" · ");
                t.append(Fmt.number(se.attr(sc.optString("attribute"))));
            }
            if (t.length() == 0 && !showIcon) t.append(sc.optString("name", ""));
            Lv.set((TextView) s[3], t.toString());
            Lv.visible((View) s[3], t.length() > 0);
            JSONArray vis = sc.optJSONArray("visibility");
            Lv.visible((View) s[1], vis == null || Lv.all(h, vis));
        }
        for (Object[] s : stack) {
            Entity se = h.state((String) s[0]);
            boolean on = Lv.active(se);
            LinearLayout p = (LinearLayout) s[1];
            Object tag = p.getTag();
            if (tag == null || (Boolean) tag != on) {
                p.setTag(on);
                p.setBackgroundDrawable(Widgets.pill(c, on, 22));
                ((TextView) s[3]).setTextColor(on ? Color.WHITE : Color.BLACK);
                String ic = (String) s[4];
                ((Widgets.IconView) s[2]).set(ic.length() > 0 ? ic : null, on ? Color.WHITE : Color.BLACK, Widgets.IconView.PLAIN);
            }
        }
    }
}
