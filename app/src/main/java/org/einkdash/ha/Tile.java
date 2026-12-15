package org.einkdash.ha;

import android.content.Context;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One dashboard tile. Only touches its views when the displayed text actually changes,
 *  so an unchanged entity never triggers an e-ink redraw. */
final class Tile {
    final String id;
    private final String nameOverride;
    final LinearLayout root;
    private final TextView name, value, sub;
    private final float scale;
    private final int pad;
    private String signature;

    Tile(Context c, String id, String nameOverride, float scale) {
        this.id = id;
        this.nameOverride = nameOverride == null ? "" : nameOverride;
        this.scale = scale;
        pad = Ui.dp(c, 6);

        root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setClickable(true);
        root.setLongClickable(true);

        name = Ui.text(c, "", 15 * scale, false);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);

        value = Ui.text(c, "", 30 * scale, true);
        value.setGravity(Gravity.CENTER);
        value.setMaxLines(2);
        value.setEllipsize(TextUtils.TruncateAt.END);

        sub = Ui.text(c, "", 13 * scale, false);
        sub.setGravity(Gravity.CENTER);
        sub.setSingleLine(true);
        sub.setEllipsize(TextUtils.TruncateAt.END);

        root.addView(name, fullWidth());
        root.addView(value, fullWidth());
        root.addView(sub, fullWidth());
    }

    private static LinearLayout.LayoutParams fullWidth() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    void render(Entity e) {
        String n = nameOverride.length() > 0 ? nameOverride : e == null ? id : e.name();
        String v = e == null ? "..." : Fmt.value(e);
        String u = e == null ? "" : Fmt.unit(e);
        String s = e == null ? "" : Fmt.sub(e);
        boolean active = e != null && Fmt.isActive(e);

        String sig = n + '\u0001' + v + '\u0001' + u + '\u0001' + s + '\u0001' + active;
        if (sig.equals(signature)) return;
        signature = sig;

        root.setBackgroundResource(active ? R.drawable.tile_active : R.drawable.tile);
        root.setPadding(pad, pad, pad, pad);
        int fg = active ? Color.WHITE : Color.BLACK;
        name.setTextColor(fg);
        value.setTextColor(fg);
        sub.setTextColor(fg);

        name.setText(n);

        int len = v.length();
        float size = len <= 5 ? 32 : len <= 8 ? 26 : len <= 14 ? 21 : 17;
        value.setTextSize(TypedValue.COMPLEX_UNIT_SP, size * scale);
        if (u.length() > 0) {
            SpannableStringBuilder sb = new SpannableStringBuilder(v);
            int start = sb.length();
            sb.append(u.startsWith("°") || u.equals("%") ? u : " " + u);
            sb.setSpan(new RelativeSizeSpan(0.55f), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            value.setText(sb);
        } else {
            value.setText(v);
        }

        sub.setText(s);
        sub.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
    }
}
