package org.einkdash.ha;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Just enough CSS to follow card_mod styles: flat rules ("sel, sel { prop: value; }"), matched on
 * the last part of each selector (a tag, with :nth-child(n) / :first-child / :last-child).
 */
final class Css {
    private static final class Rule {
        final String tag, pseudo;
        final int order, specificity;
        final Map<String, String> decl;

        Rule(String tag, String pseudo, int order, Map<String, String> decl) {
            this.tag = tag;
            this.pseudo = pseudo;
            this.order = order;
            this.specificity = pseudo.length() > 0 ? 1 : 0;
            this.decl = decl;
        }
    }

    private final List<Rule> rules = new ArrayList<Rule>();
    static final Css EMPTY = new Css("");

    private Css(String css) { parse(css); }

    /** The card's card_mod style: a string, or an object whose values are CSS for its parts. */
    static Css of(JSONObject cfg) {
        JSONObject cm = cfg == null ? null : cfg.optJSONObject("card_mod");
        if (cm == null) return EMPTY;
        Object st = cm.opt("style");
        if (st instanceof String) return new Css((String) st);
        if (st instanceof JSONObject) {
            StringBuilder sb = new StringBuilder();
            JSONObject o = (JSONObject) st;
            for (Iterator<?> it = o.keys(); it.hasNext(); ) {
                Object v = o.opt((String) it.next());
                if (v instanceof String) sb.append(v).append('\n');
            }
            return new Css(sb.toString());
        }
        return EMPTY;
    }

    boolean isEmpty() { return rules.isEmpty(); }

    private void parse(String css) {
        css = css.replaceAll("(?s)/\\*.*?\\*/", "");
        int i = 0, order = 0;
        while (true) {
            int open = css.indexOf('{', i);
            if (open < 0) break;
            int close = css.indexOf('}', open);
            if (close < 0) close = css.length();
            String sel = css.substring(i, open).trim();
            // A nested block ("x { y { ... } }") isn't supported: skip to its selector's last part.
            int inner = sel.lastIndexOf(';');
            if (inner >= 0) sel = sel.substring(inner + 1).trim();
            Map<String, String> decl = new HashMap<String, String>();
            for (String d : css.substring(open + 1, close).split(";")) {
                int colon = d.indexOf(':');
                if (colon <= 0) continue;
                String k = d.substring(0, colon).trim().toLowerCase(Locale.US);
                String v = resolveVars(d.substring(colon + 1).replace("!important", "")).trim();
                if (k.length() > 0 && v.length() > 0) decl.put(k, v);
            }
            for (String one : sel.split(",")) {
                String[] parts = one.trim().split("[\\s>+~]+");
                String last = parts[parts.length - 1];
                if (last.length() == 0) continue;
                int colon = last.indexOf(':');
                String tag = (colon < 0 ? last : last.substring(0, colon)).toLowerCase(Locale.US);
                String pseudo = colon < 0 ? "" : last.substring(colon).toLowerCase(Locale.US).replace(" ", "");
                rules.add(new Rule(tag, pseudo, order++, decl));
            }
            i = close + 1;
        }
    }

    /**
     * HA theme variables aren't known here: var(--name, fallback) becomes its fallback (nested
     * ones too), and var(--name) without one becomes nothing.
     */
    static String resolveVars(String v) {
        for (int guard = 0; guard < 20; guard++) {
            int i = v.lastIndexOf("var(");
            if (i < 0) return v;
            int depth = 0, comma = -1, end = -1;
            for (int j = i + 4; j < v.length(); j++) {
                char ch = v.charAt(j);
                if (ch == '(') depth++;
                else if (ch == ')') {
                    if (depth == 0) {
                        end = j;
                        break;
                    }
                    depth--;
                } else if (ch == ',' && depth == 0 && comma < 0) comma = j;
            }
            if (end < 0) return v.substring(0, i); // unbalanced: drop the rest
            String fallback = comma < 0 ? "" : v.substring(comma + 1, end).trim();
            v = v.substring(0, i) + fallback + v.substring(end + 1);
        }
        return v;
    }

    /** Declarations for an element: tag "th", 1-based position among count siblings (0 = not known). */
    Map<String, String> props(String tag, int index, int count) {
        List<Rule> hit = new ArrayList<Rule>();
        for (Rule r : rules) {
            if (!(r.tag.equals(tag) || r.tag.equals("*") || (tag.equals("ha-card") && r.tag.equals(":host")))) continue;
            if (r.pseudo.length() > 0 && !pseudoMatches(r.pseudo, index, count)) continue;
            hit.add(r);
        }
        // Lower specificity first, then source order: later and more specific rules win.
        java.util.Collections.sort(hit, new java.util.Comparator<Rule>() {
            public int compare(Rule a, Rule b) {
                if (a.specificity != b.specificity) return a.specificity - b.specificity;
                return a.order - b.order;
            }
        });
        Map<String, String> out = new HashMap<String, String>();
        for (Rule r : hit) out.putAll(r.decl);
        return out;
    }

    Map<String, String> props(String tag) { return props(tag, 0, 0); }

    private static boolean pseudoMatches(String p, int index, int count) {
        if (p.equals(":first-child")) return index == 1;
        if (p.equals(":last-child")) return index > 0 && index == count;
        Matcher m = Pattern.compile(":nth-child\\((odd|even|\\d+)\\)").matcher(p);
        if (m.matches()) {
            String a = m.group(1);
            if (a.equals("odd")) return index % 2 == 1;
            if (a.equals("even")) return index > 0 && index % 2 == 0;
            return index == Integer.parseInt(a);
        }
        return false; // :hover and the like never apply on a tablet
    }

    // ------------------------------------------------------------------ values

    /** A CSS colour, or null (none, transparent, var(), unknown). Alpha is kept. */
    static Integer color(String v) {
        if (v == null) return null;
        v = v.trim().toLowerCase(Locale.US);
        try {
            if (v.startsWith("#")) {
                String hx = v.substring(1);
                if (hx.length() == 3 || hx.length() == 4) {
                    StringBuilder sb = new StringBuilder();
                    for (char ch : hx.toCharArray()) sb.append(ch).append(ch);
                    hx = sb.toString();
                }
                if (hx.length() == 6) return 0xFF000000 | (int) Long.parseLong(hx, 16);
                if (hx.length() == 8) {
                    long rgba = Long.parseLong(hx, 16);
                    return (int) (((rgba & 0xFF) << 24) | (rgba >> 8));
                }
                return null;
            }
            Matcher m = Pattern.compile("rgba?\\(\\s*([\\d.]+)[\\s,]+([\\d.]+)[\\s,]+([\\d.]+)(?:[\\s,/]+([\\d.]+%?))?\\s*\\)").matcher(v);
            if (m.matches()) {
                int a = 255;
                if (m.group(4) != null) {
                    String s = m.group(4);
                    float f = s.endsWith("%") ? Float.parseFloat(s.substring(0, s.length() - 1)) / 100f : Float.parseFloat(s);
                    a = Math.round(Math.max(0, Math.min(1, f)) * 255);
                }
                return Color.argb(a, (int) Float.parseFloat(m.group(1)), (int) Float.parseFloat(m.group(2)),
                        (int) Float.parseFloat(m.group(3)));
            }
        } catch (NumberFormatException e) {
            return null;
        }
        if (v.equals("none") || v.equals("transparent") || v.startsWith("var(")) return null;
        try {
            return Color.parseColor(v); // black, white, red, gray, ...
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** The first colour in a value like "linear-gradient(...)" or "#000 url(x)"; null if none. */
    static Integer firstColor(String v) {
        if (v == null) return null;
        Integer whole = color(v);
        if (whole != null) return whole;
        Matcher m = Pattern.compile("#[0-9a-fA-F]{3,8}\\b|rgba?\\([^)]*\\)").matcher(v);
        return m.find() ? color(m.group()) : null;
    }

    /** A length in CSS px (≈ dp here): "12px", "1.2em"/"120%" of em, "1rem" = 14px. -1 if not a length. */
    static float length(String v, float em) {
        if (v == null) return -1;
        v = v.trim().toLowerCase(Locale.US);
        Matcher m = Pattern.compile("(-?[\\d.]+)(px|em|rem|%|pt)?").matcher(v);
        if (!m.matches()) return -1;
        float n;
        try {
            n = Float.parseFloat(m.group(1));
        } catch (NumberFormatException e) {
            return -1;
        }
        String u = m.group(2);
        if (u == null || u.equals("px")) return n;
        if (u.equals("em")) return n * em;
        if (u.equals("rem")) return n * 14f;
        if (u.equals("%")) return n * em / 100f;
        return n * 4f / 3f; // pt
    }

    /** Font size in px given the parent's: also small/large and friends. */
    static float fontSize(String v, float parent) {
        if (v == null) return parent;
        String k = v.trim().toLowerCase(Locale.US);
        if (k.equals("smaller") || k.equals("small")) return parent * 0.83f;
        if (k.equals("larger") || k.equals("large")) return parent * 1.2f;
        if (k.equals("x-large")) return parent * 1.5f;
        if (k.equals("xx-large")) return parent * 2f;
        if (k.equals("x-small")) return parent * 0.7f;
        float px = length(k, parent);
        return px > 0 ? px : parent;
    }

    static boolean bold(String v, boolean parent) {
        if (v == null) return parent;
        v = v.trim().toLowerCase(Locale.US);
        if (v.equals("bold") || v.equals("bolder")) return true;
        if (v.equals("normal") || v.equals("lighter")) return false;
        try {
            return Integer.parseInt(v) >= 600;
        } catch (NumberFormatException e) {
            return parent;
        }
    }

    /** Four sides {top, right, bottom, left} in px from "padding" and "padding-top"... -1 = not set. */
    static float[] box(Map<String, String> p, String name, float em) {
        float[] out = {-1, -1, -1, -1};
        String all = p.get(name);
        if (all != null) {
            String[] s = all.trim().split("\\s+");
            float[] v = new float[s.length];
            for (int i = 0; i < s.length; i++) v[i] = Math.max(0, length(s[i], em));
            if (s.length == 1) out = new float[]{v[0], v[0], v[0], v[0]};
            else if (s.length == 2) out = new float[]{v[0], v[1], v[0], v[1]};
            else if (s.length == 3) out = new float[]{v[0], v[1], v[2], v[1]};
            else if (s.length >= 4) out = new float[]{v[0], v[1], v[2], v[3]};
        }
        String[] sides = {"-top", "-right", "-bottom", "-left"};
        for (int i = 0; i < 4; i++) {
            String one = p.get(name + sides[i]);
            if (one != null) out[i] = Math.max(0, length(one, em));
        }
        return out;
    }

    /** A border like "3px double #FFD000". */
    static final class Border {
        final float width;  // px
        final String style; // solid, double, dashed, dotted
        final int color;

        Border(float width, String style, int color) {
            this.width = width;
            this.style = style;
            this.color = color;
        }

        static Border parse(String v, int fallbackColor) {
            if (v == null) return null;
            String s = v.trim().toLowerCase(Locale.US);
            if (s.equals("none") || s.equals("0") || s.equals("hidden")) return null;
            float w = 1;
            String style = "solid";
            Integer col = null;
            Matcher m = Pattern.compile("rgba?\\([^)]*\\)|\\S+").matcher(s);
            while (m.find()) {
                String t = m.group();
                if (t.matches("solid|double|dashed|dotted|groove|ridge|inset|outset")) style = t;
                else if (t.equals("none") || t.equals("hidden")) return null;
                else if (t.equals("thin")) w = 1;
                else if (t.equals("medium")) w = 3;
                else if (t.equals("thick")) w = 5;
                else if (length(t, 14) >= 0 && Character.isDigit(t.charAt(0)) || t.startsWith(".")) w = length(t, 14);
                else if (color(t) != null) col = color(t);
            }
            if (w <= 0) return null;
            return new Border(w, style, col != null ? col : fallbackColor);
        }
    }

    /** A background colour with optional bottom border (any of the four, drawn like CSS). */
    static final class BoxDrawable extends Drawable {
        private final Integer fill;
        private final Border[] sides; // top, right, bottom, left
        private final float density;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        BoxDrawable(Context c, Integer fill, Border top, Border right, Border bottom, Border left) {
            this.fill = fill;
            this.sides = new Border[]{top, right, bottom, left};
            this.density = c.getResources().getDisplayMetrics().density;
        }

        boolean empty() {
            return fill == null && sides[0] == null && sides[1] == null && sides[2] == null && sides[3] == null;
        }

        @Override public void draw(Canvas cv) {
            android.graphics.Rect b = getBounds();
            if (fill != null) {
                paint.setStyle(Paint.Style.FILL);
                paint.setPathEffect(null);
                paint.setColor(fill);
                cv.drawRect(b, paint);
            }
            for (int i = 0; i < 4; i++) {
                Border br = sides[i];
                if (br == null) continue;
                float w = Math.max(1, br.width * density);
                if (i == 0) line(cv, br, w, b.left, b.top, b.right, b.top, true);
                else if (i == 2) line(cv, br, w, b.left, b.bottom, b.right, b.bottom, false);
                else if (i == 3) line(cv, br, w, b.left, b.top, b.left, b.bottom, true);
                else line(cv, br, w, b.right, b.top, b.right, b.bottom, false);
            }
        }

        /** One side, drawn inside the box. inward: + direction is into the box. */
        private void line(Canvas cv, Border br, float w, float x1, float y1, float x2, float y2, boolean startSide) {
            boolean horizontal = y1 == y2;
            float dir = startSide ? 1 : -1;
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(br.color);
            if (br.style.equals("double") && w >= 3) {
                float t = w / 3f;
                paint.setStrokeWidth(t);
                paint.setPathEffect(null);
                for (float off : new float[]{t / 2f, w - t / 2f}) {
                    float o = dir * off;
                    if (horizontal) cv.drawLine(x1, y1 + o, x2, y2 + o, paint);
                    else cv.drawLine(x1 + o, y1, x2 + o, y2, paint);
                }
                return;
            }
            paint.setStrokeWidth(w);
            if (br.style.equals("dashed")) paint.setPathEffect(new DashPathEffect(new float[]{3 * w + 2 * density, 2 * w + 2 * density}, 0));
            else if (br.style.equals("dotted")) paint.setPathEffect(new DashPathEffect(new float[]{w, w}, 0));
            else paint.setPathEffect(null);
            float o = dir * w / 2f;
            if (horizontal) cv.drawLine(x1, y1 + o, x2, y2 + o, paint);
            else cv.drawLine(x1 + o, y1, x2 + o, y2, paint);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Border for one side from "border" / "border-bottom" (and border-color / -width / -style). */
    static Border side(Map<String, String> p, String side, int textColor) {
        String v = p.get("border-" + side);
        if (v == null) v = p.get("border");
        Border b = Border.parse(v, textColor);
        if (b == null) return null;
        Integer c = color(p.get("border-color"));
        float w = length(p.get("border-width"), 14);
        String st = p.get("border-style");
        return new Border(w > 0 ? w : b.width, st != null ? st.trim().toLowerCase(Locale.US) : b.style, c != null ? c : b.color);
    }
}
