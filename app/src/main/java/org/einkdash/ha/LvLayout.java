package org.einkdash.ha;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Lays out one dashboard view like HA does: sections grid, masonry columns, panel or sidebar. */
final class LvLayout {
    private LvLayout() {}

    static final int MAX_SECTION_DP = 500, MIN_SECTION_DP = 320;

    /**
     * Builds the view. Top-level cards are added to {@code out}; Bubble pop-ups are stored in
     * {@code popups} (hash -> {"header": card, "cards": [...]}) instead of being shown.
     */
    /**
     * Space between cards, in dp. HA uses 8; a little less helps a whole dashboard fit the 6" screen.
     * Edges and the gap between side-by-side sections scale with it.
     */
    static final int GAP_DP = 6;

    static View build(Lv.Host h, JSONObject view, List<Cards.Card> out, Map<String, JSONObject> popups) {
        Context c = h.ctx();
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, GAP_DP);
        root.setPadding(pad, pad, pad, Ui.dp(c, 24));
        int widthDp = h.widthDp() - 2 * GAP_DP;

        JSONObject header = view.optJSONObject("header");
        if (header != null && header.optJSONObject("card") != null) {
            Cards.Card hc = Cards.create(header.optJSONObject("card"), h);
            out.add(hc);
            root.addView(hc.view(), matchWrap(c, 0));
        }
        JSONArray badges = view.optJSONArray("badges");
        if (badges != null && badges.length() > 0) {
            Badges b = new Badges(badges, h);
            out.add(b);
            root.addView(b.view(), matchWrap(c, 0));
        }

        String type = view.optString("type", "masonry");
        if ("sections".equals(type)) {
            sections(h, view, root, widthDp, out, popups);
        } else if ("panel".equals(type)) {
            List<JSONObject> cards = extract(view.optJSONArray("cards"), popups, false);
            if (!cards.isEmpty()) {
                Cards.Card card = Cards.create(cards.get(0), h);
                out.add(card);
                root.addView(card.view(), matchWrap(c, 0));
            }
        } else if ("sidebar".equals(type) && widthDp >= 760) {
            List<JSONObject> main = new ArrayList<JSONObject>(), side = new ArrayList<JSONObject>();
            for (JSONObject cc : extract(view.optJSONArray("cards"), popups, false)) {
                JSONObject vl = cc.optJSONObject("view_layout");
                (vl != null && "sidebar".equals(vl.optString("position")) ? side : main).add(cc);
            }
            LinearLayout cols = new LinearLayout(c);
            cols.setOrientation(LinearLayout.HORIZONTAL);
            cols.addView(column(h, main, out), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f));
            LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            sl.leftMargin = Ui.dp(c, GAP_DP);
            cols.addView(column(h, side, out), sl);
            root.addView(cols);
        } else {
            masonry(h, view, root, widthDp, extract(view.optJSONArray("cards"), popups, false), out);
        }
        return root;
    }

    static LinearLayout.LayoutParams matchWrap(Context c, int topDp) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l.topMargin = Ui.dp(c, topDp);
        return l;
    }

    // ------------------------------------------------------------------ pop-ups

    /**
     * Removes Bubble pop-ups from a card list. A vertical-stack whose first card is a pop-up is a
     * pop-up; in a section, a standalone pop-up takes the cards that follow it.
     */
    static List<JSONObject> extract(JSONArray cards, Map<String, JSONObject> popups, boolean section) {
        List<JSONObject> out = new ArrayList<JSONObject>();
        if (cards == null) return out;
        JSONObject open = null;
        JSONArray openCards = null;
        for (int i = 0; i < cards.length(); i++) {
            JSONObject cc = cards.optJSONObject(i);
            if (cc == null) continue;
            JSONArray inner = cc.optJSONArray("cards");
            if ("vertical-stack".equals(cc.optString("type")) && inner != null && inner.length() > 0
                    && Bubble.isPopup(inner.optJSONObject(0))) {
                JSONArray rest = new JSONArray();
                for (int j = 1; j < inner.length(); j++) rest.put(inner.opt(j));
                register(popups, inner.optJSONObject(0), rest);
                continue;
            }
            if (Bubble.isPopup(cc)) {
                openCards = cc.optJSONArray("cards") != null ? cc.optJSONArray("cards") : new JSONArray();
                open = cc;
                register(popups, cc, openCards);
                if (!section) open = null;
                continue;
            }
            if (open != null) {
                openCards.put(cc);
                continue;
            }
            out.add(cc);
        }
        return out;
    }

    private static void register(Map<String, JSONObject> popups, JSONObject header, JSONArray cards) {
        String hash = header.optString("hash", "");
        if (hash.length() == 0) return;
        if (!hash.startsWith("#")) hash = "#" + hash;
        try {
            popups.put(hash, new JSONObject().put("header", header).put("cards", cards));
        } catch (JSONException ignored) {}
    }

    // ------------------------------------------------------------------ sections

    private static void sections(Lv.Host h, JSONObject view, LinearLayout root, int widthDp,
                                 List<Cards.Card> out, Map<String, JSONObject> popups) {
        Context c = h.ctx();
        int gapDp = 2 * GAP_DP;
        int maxCols = Math.max(1, view.optInt("max_columns", 4));
        int n = Math.max(1, Math.min(maxCols, (widthDp + gapDp) / (MIN_SECTION_DP + gapDp)));
        JSONArray secs = view.optJSONArray("sections");
        if (secs == null) return;
        int colDp = Math.min(MAX_SECTION_DP, (widthDp - gapDp * (n - 1)) / n);

        LinearLayout row = null;
        int used = n;
        for (int i = 0; i < secs.length(); i++) {
            JSONObject s = secs.optJSONObject(i);
            if (s == null) continue;
            int span = Math.max(1, Math.min(n, s.optInt("column_span", 1)));
            if (used + span > n) {
                row = new LinearLayout(c);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_HORIZONTAL);
                root.addView(row, matchWrap(c, root.getChildCount() > 0 ? 2 * GAP_DP : 0));
                used = 0;
            }
            Section sec = new Section(s, h, extract(s.optJSONArray("cards"), popups, true));
            out.add(sec);
            int w = Ui.dp(c, colDp * span + gapDp * (span - 1));
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (used > 0) l.leftMargin = Ui.dp(c, gapDp);
            row.addView(sec.view(), l);
            used += span;
        }
    }

    /** One section: an optional title and a 12-column grid of cards. */
    static final class Section extends Cards.Card {
        private final List<Cards.Card> kids = new ArrayList<Cards.Card>();

        Section(JSONObject cfg, Lv.Host h, List<JSONObject> cards) {
            super(cfg, h);
            for (JSONObject cc : cards) kids.add(Cards.create(cc, h));
        }

        @Override boolean framed() { return false; }

        @Override List<Cards.Card> children() { return kids; }

        @Override View build() {
            LinearLayout col = col();
            String title = cfg.optString("title", "");
            if (title.length() > 0) {
                TextView t = line(20, true);
                t.setText(title);
                t.setPadding(dp(4), dp(8), 0, dp(6));
                col.addView(t);
            }
            SectionGrid g = new SectionGrid(c);
            for (Cards.Card k : kids) {
                int[] size = k.grid();
                g.addView(k.view(), new SectionGrid.LP(size[0], size[1]));
            }
            col.addView(g, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return col;
        }

        @Override void needs(Lv.Needs n) {
            super.needs(n);
            for (Cards.Card k : kids) k.needs(n);
        }
    }

    /**
     * HA's section grid: 12 columns, 56dp rows, GAP_DP gaps, cards placed in order and packed
     * densely (a later small card fills an earlier gap, like CSS grid-auto-flow: dense).
     */
    static final class SectionGrid extends ViewGroup {
        static final class LP extends ViewGroup.LayoutParams {
            final int cols, rows;
            int x, y, w, hgt;

            LP(int cols, int rows) {
                super(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                this.cols = cols;
                this.rows = rows;
            }
        }

        private final int rowH, gap;

        SectionGrid(Context c) {
            super(c);
            rowH = Ui.dp(c, 56);
            gap = Ui.dp(c, GAP_DP);
        }

        /**
         * Like HA's CSS grid (grid-auto-rows: minmax(56px, auto); dense flow): a row is at least
         * 56dp and grows to fit any auto-height card in it; cards with a row count span that many rows.
         */
        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int width = MeasureSpec.getSize(wSpec);
            float cell = (width - gap * 11) / 12f;
            List<boolean[]> occ = new ArrayList<boolean[]>();
            List<View> kids = new ArrayList<View>();
            int rowCount = 0;
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                LP lp = (LP) child.getLayoutParams();
                int cols = Math.max(1, Math.min(12, lp.cols));
                lp.w = Math.round(cell * cols + gap * (cols - 1));
                int span = Math.max(1, lp.rows);
                int[] pos = place(occ, cols, span);
                lp.y = pos[0]; // row index for now
                lp.x = Math.round(pos[1] * (cell + gap));
                rowCount = Math.max(rowCount, pos[0] + span);
                kids.add(child);
            }
            int[] rowH = new int[rowCount];
            java.util.Arrays.fill(rowH, rowH.length == 0 ? 0 : this.rowH);
            for (View child : kids) {
                LP lp = (LP) child.getLayoutParams();
                if (lp.rows > 0) continue;
                child.measure(MeasureSpec.makeMeasureSpec(lp.w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                rowH[lp.y] = Math.max(rowH[lp.y], child.getMeasuredHeight());
            }
            int[] top = new int[rowCount + 1];
            for (int r = 0; r < rowCount; r++) top[r + 1] = top[r] + rowH[r] + gap;
            for (View child : kids) {
                LP lp = (LP) child.getLayoutParams();
                int first = lp.y, span = Math.max(1, lp.rows);
                lp.hgt = top[first + span] - top[first] - gap;
                lp.y = top[first];
                child.measure(MeasureSpec.makeMeasureSpec(lp.w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(lp.hgt, MeasureSpec.EXACTLY));
            }
            setMeasuredDimension(width, rowCount == 0 ? 0 : top[rowCount] - gap);
        }

        private static int[] place(List<boolean[]> occ, int cols, int rows) {
            for (int r = 0; ; r++) {
                for (int col = 0; col + cols <= 12; col++) {
                    if (free(occ, r, col, cols, rows)) {
                        for (int y = r; y < r + rows; y++) {
                            while (occ.size() <= y) occ.add(new boolean[12]);
                            for (int x = col; x < col + cols; x++) occ.get(y)[x] = true;
                        }
                        return new int[]{r, col};
                    }
                }
            }
        }

        private static boolean free(List<boolean[]> occ, int r, int col, int cols, int rows) {
            for (int y = r; y < r + rows; y++) {
                if (y >= occ.size()) continue;
                for (int x = col; x < col + cols; x++) if (occ.get(y)[x]) return false;
            }
            return true;
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (child.getVisibility() == GONE) continue;
                LP lp = (LP) child.getLayoutParams();
                child.layout(lp.x, lp.y, lp.x + lp.w, lp.y + lp.hgt);
            }
        }

        @Override
        protected boolean checkLayoutParams(ViewGroup.LayoutParams p) { return p instanceof LP; }
    }

    // ------------------------------------------------------------------ masonry

    private static void masonry(Lv.Host h, JSONObject view, LinearLayout root, int widthDp,
                                List<JSONObject> cardCfgs, List<Cards.Card> out) {
        Context c = h.ctx();
        int maxCols = Math.max(1, view.optInt("max_columns", 4));
        int n = Math.max(1, Math.min(maxCols, widthDp / 300));
        int gapPx = Ui.dp(c, GAP_DP);
        int colPx = (Ui.dp(c, widthDp) - gapPx * (n - 1)) / n;
        LinearLayout cols = new LinearLayout(c);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout[] col = new LinearLayout[n];
        int[] heights = new int[n];
        for (int i = 0; i < n; i++) {
            col[i] = new LinearLayout(c);
            col[i].setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) l.leftMargin = gapPx;
            cols.addView(col[i], l);
        }
        for (JSONObject cc : cardCfgs) {
            Cards.Card card = Cards.create(cc, h);
            out.add(card);
            View v = card.view();
            v.measure(View.MeasureSpec.makeMeasureSpec(colPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            int best = 0;
            for (int i = 1; i < n; i++) if (heights[i] < heights[best]) best = i;
            col[best].addView(v, matchWrap(c, heights[best] > 0 ? GAP_DP : 0));
            heights[best] += v.getMeasuredHeight() + gapPx;
        }
        root.addView(cols, matchWrap(c, root.getChildCount() > 0 ? GAP_DP : 0));
    }

    private static View column(Lv.Host h, List<JSONObject> cardCfgs, List<Cards.Card> out) {
        Context c = h.ctx();
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);
        for (JSONObject cc : cardCfgs) {
            Cards.Card card = Cards.create(cc, h);
            out.add(card);
            col.addView(card.view(), matchWrap(c, col.getChildCount() > 0 ? GAP_DP : 0));
        }
        return col;
    }

    // ------------------------------------------------------------------ view badges

    /** The pills at the top of a view (2024.8+ badges, or plain entity ids). */
    static final class Badges extends Cards.Card {
        private final JSONArray list;
        private final List<Object[]> items = new ArrayList<Object[]>(); // {cfg, pill, icon, text}

        Badges(JSONArray list, Lv.Host h) {
            super(new JSONObject(), h);
            this.list = list;
        }

        @Override boolean framed() { return false; }

        @Override View build() {
            LinearLayout r = row();
            r.setGravity(Gravity.CENTER);
            for (int i = 0; i < list.length(); i++) {
                Object o = list.opt(i);
                JSONObject bc = o instanceof JSONObject ? (JSONObject) o : Lv.data(null, "entity", String.valueOf(o));
                LinearLayout p = row();
                p.setBackgroundDrawable(Widgets.pill(c, false, 18));
                p.setPadding(dp(8), 0, dp(12), 0);
                Widgets.IconView iv = icon();
                p.addView(iv, lp(dp(20), dp(20)));
                TextView t = line(14, false);
                LinearLayout.LayoutParams tl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tl.leftMargin = dp(5);
                p.addView(t, tl);
                LinearLayout.LayoutParams pl = lp(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
                pl.setMargins(dp(3), dp(2), dp(3), dp(6));
                r.addView(p, pl);
                final String id = bc.optString("entity", "");
                final JSONObject tap = bc.optJSONObject("tap_action");
                p.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View v) { h.action(tap, id, "more-info"); }
                });
                items.add(new Object[]{bc, p, iv, t});
            }
            HorizontalScrollView sv = new HorizontalScrollView(c);
            sv.setHorizontalScrollBarEnabled(false);
            sv.setFillViewport(true);
            sv.addView(r);
            return sv;
        }

        @Override void needs(Lv.Needs n) {
            for (Object[] it : items) {
                JSONObject bc = (JSONObject) it[0];
                n.entity(bc.optString("entity", ""));
                Lv.conditionEntities(bc.optJSONArray("visibility"), n);
            }
        }

        @Override void update() {
            for (Object[] it : items) {
                JSONObject bc = (JSONObject) it[0];
                Entity e = h.state(bc.optString("entity", ""));
                String ic = bc.optString("icon", "");
                ((Widgets.IconView) it[2]).set(ic.length() > 0 ? ic : Icons.forEntity(e), Color.BLACK, Widgets.IconView.PLAIN);
                StringBuilder sb = new StringBuilder();
                if (bc.optBoolean("show_name", false)) sb.append(Lv.name(h, bc, e));
                if (e != null && bc.optBoolean("show_state", true)) {
                    if (sb.length() > 0) sb.append(" ");
                    sb.append(Cards.stateContent(h, bc, e));
                }
                Lv.set((TextView) it[3], sb.toString());
                JSONArray vis = bc.optJSONArray("visibility");
                Lv.visible((View) it[1], vis == null || Lv.all(h, vis));
            }
        }
    }
}
