package org.einkdash.ha;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Picks the apps for the app drawer. One page at a time with Previous/Next (and the volume keys)
 * instead of a scrolling list: scrolling is unreliable and smears on e-ink.
 * In: EXTRA_APPS (chosen keys). Out: EXTRA_APPS.
 */
public class AppPickerActivity extends Activity {
    static final String EXTRA_APPS = "apps";
    private static final int ROW_DP = 60;

    private List<AppDrawerActivity.App> all;
    private ArrayList<String> chosen;
    private int page, perPage;
    private LinearLayout rows;
    private TextView pageLabel, count;
    private TextView prev, next;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ArrayList<String> in = saved != null ? saved.getStringArrayList(EXTRA_APPS)
                : getIntent().getStringArrayListExtra(EXTRA_APPS);
        chosen = in != null ? in : new ArrayList<String>();
        page = saved != null ? saved.getInt("page") : 0;
        all = AppDrawerActivity.launchable(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        int pad = Ui.dp(this, 12);
        root.setPadding(pad, pad, pad, pad);

        // Header: Cancel · title · Done (like Settings).
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView cancel = Forms.button(this, "Cancel", false);
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); }
        });
        head.addView(cancel, new LinearLayout.LayoutParams(Ui.dp(this, 110), Ui.dp(this, 48)));
        TextView title = Forms.text(this, "Apps in the drawer", 20, true, Color.BLACK);
        title.setGravity(Gravity.CENTER);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView done = Forms.button(this, "Done", true);
        done.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setResult(RESULT_OK, new Intent().putStringArrayListExtra(EXTRA_APPS, chosen));
                finish();
            }
        });
        head.addView(done, new LinearLayout.LayoutParams(Ui.dp(this, 110), Ui.dp(this, 48)));
        root.addView(head);

        count = Forms.hint(this, "");
        count.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        root.addView(count);

        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        root.addView(rows, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Footer: ‹ Previous · page x of y · Next ›
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        prev = Forms.button(this, "‹ Previous", false);
        next = Forms.button(this, "Next ›", false);
        pageLabel = Forms.text(this, "", 16, false, Color.BLACK);
        pageLabel.setGravity(Gravity.CENTER);
        prev.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { turn(-1); }
        });
        next.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { turn(1); }
        });
        foot.addView(prev, new LinearLayout.LayoutParams(Ui.dp(this, 140), Ui.dp(this, 52)));
        foot.addView(pageLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        foot.addView(next, new LinearLayout.LayoutParams(Ui.dp(this, 140), Ui.dp(this, 52)));
        LinearLayout.LayoutParams fl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        fl.topMargin = Ui.dp(this, 8);
        root.addView(foot, fl);
        setContentView(root);

        // As many rows per page as fit (header, count line and footer take about 190 dp).
        int heightDp = getResources().getConfiguration().screenHeightDp;
        perPage = Math.max(4, (heightDp - 190) / ROW_DP);
        show();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putStringArrayList(EXTRA_APPS, chosen);
        out.putInt("page", page);
    }

    private int pages() { return Math.max(1, (all.size() + perPage - 1) / perPage); }

    private void turn(int dir) {
        int p = Math.max(0, Math.min(pages() - 1, page + dir));
        if (p == page) return;
        page = p;
        show();
    }

    private void show() {
        page = Math.max(0, Math.min(pages() - 1, page));
        rows.removeAllViews();
        if (all.isEmpty()) {
            rows.addView(Forms.text(this, "No other apps found.", 17, false, Color.BLACK));
        }
        int from = page * perPage, to = Math.min(all.size(), from + perPage);
        for (int i = from; i < to; i++) rows.addView(row(all.get(i)),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, ROW_DP)));
        pageLabel.setText("Page " + (page + 1) + " of " + pages());
        prev.setEnabled(page > 0);
        next.setEnabled(page < pages() - 1);
        prev.setAlpha(page > 0 ? 1f : 0.35f);
        next.setAlpha(page < pages() - 1 ? 1f : 0.35f);
        updateCount();
    }

    private void updateCount() {
        int n = 0;
        for (AppDrawerActivity.App a : all) if (chosen.contains(a.key)) n++;
        count.setText(n == 0 ? "Tap the apps to show in the drawer." : n + " chosen. Tap an app to add or remove it.");
    }

    private View row(final AppDrawerActivity.App app) {
        final LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        try {
            Drawable d = getPackageManager().getActivityIcon(app.component);
            icon.setImageDrawable(d);
        } catch (PackageManager.NameNotFoundException ignored) {}
        r.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)));
        TextView label = Forms.text(this, app.label, 18, false, Color.BLACK);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 8), 0);
        r.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView mark = Forms.text(this, "", 15, true, Color.BLACK);
        mark.setGravity(Gravity.CENTER);
        r.addView(mark, new LinearLayout.LayoutParams(Ui.dp(this, 68), Ui.dp(this, 38)));
        setMark(mark, chosen.contains(app.key));
        r.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                boolean on = !chosen.contains(app.key);
                if (on) chosen.add(app.key);
                else chosen.remove(app.key);
                setMark(mark, on);
                updateCount();
            }
        });
        // A thin line under each row.
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        View line = new View(this);
        line.setBackgroundColor(0xFFBBBBBB);
        wrap.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1)));
        return wrap;
    }

    /** The same ON/OFF pill as Settings' switches. */
    private void setMark(TextView mark, boolean on) {
        mark.setText(on ? "ON" : "OFF");
        mark.setTextColor(on ? Color.WHITE : Color.BLACK);
        mark.setBackgroundDrawable(Widgets.pill(this, on, 19));
    }

    /** Volume (page) keys turn the pages. */
    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int dir = DashboardActivity.keyDirection(keyCode);
        if (dir == 0) return super.onKeyDown(keyCode, event);
        if (event.getRepeatCount() == 0) turn(dir);
        return true;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (DashboardActivity.keyDirection(keyCode) != 0) return true;
        return super.onKeyUp(keyCode, event);
    }
}
