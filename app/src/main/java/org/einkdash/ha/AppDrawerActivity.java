package org.einkdash.ha;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;

/**
 * The in-app app drawer: the apps chosen in Settings, as big tiles in the dashboard's style.
 * Opened from the apps button in the dashboard's top bar; Back (or the dashboard button, or a
 * dashboard picked from the name button) returns to the dashboards.
 */
public class AppDrawerActivity extends Activity {
    /** Result extra: the dashboard to show when the drawer closes (-1 = the last one). */
    static final String EXTRA_DASHBOARD = "dashboard";
    static final float BAR = LovelaceScreen.BAR;

    private Prefs prefs;
    private TextView clock;
    private LinearLayout grid;
    private Widgets.IconView light;
    private boolean lightOff;
    private final Handler ui = new Handler();

    /** One launchable app. */
    static final class App {
        final String key; // "package/activity"
        final String label;
        final ComponentName component;

        App(String key, String label, ComponentName component) {
            this.key = key;
            this.label = label;
            this.component = component;
        }
    }

    /** All apps with a launcher icon (this one left out), sorted by name. */
    static List<App> launchable(Context c) {
        PackageManager pm = c.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<App> out = new ArrayList<App>();
        for (ResolveInfo ri : pm.queryIntentActivities(main, 0)) {
            ActivityInfo ai = ri.activityInfo;
            if (ai == null || c.getPackageName().equals(ai.packageName)) continue;
            CharSequence l = ri.loadLabel(pm);
            out.add(new App(ai.packageName + "/" + ai.name, l == null ? ai.packageName : l.toString(),
                    new ComponentName(ai.packageName, ai.name)));
        }
        Collections.sort(out, new Comparator<App>() {
            public int compare(App a, App b) { return a.label.compareToIgnoreCase(b.label); }
        });
        return out;
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = new Prefs(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);
        root.addView(buildBar());
        View line = new View(this);
        line.setBackgroundColor(Color.BLACK);
        root.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 1.5f)));
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        int p = Ui.dp(this, 10);
        grid.setPadding(p, p, p, Ui.dp(this, 24));
        scroll.addView(grid);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
    }

    @Override
    protected void onResume() {
        super.onResume();
        FrontLight.followSystem(this);
        lightOff = FrontLight.isOff(this);
        updateLight();
        tick.run();
        buildGrid(); // apps may have been installed or removed meanwhile
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(tick);
    }

    // ------------------------------------------------------------------ top bar

    private View buildBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(Ui.dp(this, 6 * BAR), 0, Ui.dp(this, 4 * BAR), 0);
        bar.setMinimumHeight(Ui.dp(this, 44 * BAR));

        TextView name = new TextView(this);
        name.setText("Apps");
        name.setTextColor(Color.WHITE);
        name.setBackgroundDrawable(Widgets.pill(this, true, 14 * BAR));
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15 * BAR);
        name.setSingleLine(true);
        name.setPadding(Ui.dp(this, 12 * BAR), Ui.dp(this, 5 * BAR), Ui.dp(this, 12 * BAR), Ui.dp(this, 5 * BAR));
        name.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { chooseDashboard(); }
        });
        android.widget.FrameLayout slot = new android.widget.FrameLayout(this);
        slot.addView(name, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.LEFT | Gravity.CENTER_VERTICAL));
        bar.addView(slot, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        clock = new TextView(this);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20 * BAR);
        clock.setTypeface(Typeface.DEFAULT_BOLD);
        clock.setTextColor(Color.BLACK);
        clock.setSingleLine(true);
        clock.setPadding(Ui.dp(this, 10 * BAR), 0, Ui.dp(this, 2 * BAR), 0);
        bar.addView(clock);

        light = button(bar, "mdi:lightbulb-on-outline");
        light.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                lightOff = !lightOff;
                String problem = FrontLight.set(AppDrawerActivity.this, lightOff, prefs.lightLowPercent());
                updateLight();
                if (problem != null) Toast.makeText(AppDrawerActivity.this, problem, Toast.LENGTH_LONG).show();
            }
        });
        button(bar, "mdi:cellphone-cog").setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { launch(new Intent(android.provider.Settings.ACTION_SETTINGS)); }
        });
        button(bar, "mdi:view-dashboard-outline").setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { finish(); overridePendingTransition(0, 0); }
        });
        button(bar, "mdi:cog").setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(AppDrawerActivity.this, SettingsActivity.class));
                overridePendingTransition(0, 0);
            }
        });
        return bar;
    }

    private Widgets.IconView button(LinearLayout bar, String icon) {
        Widgets.IconView b = new Widgets.IconView(this);
        b.set(icon, Color.BLACK, Widgets.IconView.CIRCLE_OUTLINE);
        int size = Ui.dp(this, 36 * BAR);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(size, size);
        l.leftMargin = Ui.dp(this, 4 * BAR);
        bar.addView(b, l);
        return b;
    }

    private void updateLight() {
        light.set(lightOff ? "mdi:lightbulb-off-outline" : "mdi:lightbulb-on-outline", Color.BLACK,
                Widgets.IconView.CIRCLE_OUTLINE);
    }

    private final Runnable tick = new Runnable() {
        public void run() {
            String t = android.text.format.DateFormat.getTimeFormat(AppDrawerActivity.this).format(new Date());
            if (!t.contentEquals(clock.getText())) clock.setText(t);
            long ms = System.currentTimeMillis();
            ui.postDelayed(this, 60000 - (ms % 60000) + 200);
        }
    };

    /** The name button: go to one of the dashboards. */
    private void chooseDashboard() {
        final List<Prefs.Dash> dashes = prefs.useDashboard() ? prefs.dashboards() : new ArrayList<Prefs.Dash>();
        String[] items = new String[dashes.size() + 1];
        for (int i = 0; i < dashes.size(); i++) items[i] = "    " + dashes.get(i).title;
        items[dashes.size()] = "✓ Apps";
        AlertDialog d = new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_LIGHT)
                .setTitle("Go to")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        if (which < dashes.size()) close(which);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
        Ui.noDim(d);
    }

    /** Back to the dashboard screen, showing dashboard (or tile page) index; -1 = the last one. */
    private void close(int dashboard) {
        setResult(RESULT_OK, new Intent().putExtra(EXTRA_DASHBOARD, dashboard));
        finish();
        overridePendingTransition(0, 0);
    }

    // ------------------------------------------------------------------ the apps

    private void buildGrid() {
        grid.removeAllViews();
        List<String> keys = prefs.apps();
        List<App> all = launchable(this);
        List<App> chosen = new ArrayList<App>();
        for (String k : keys) {
            for (App a : all) {
                if (a.key.equals(k)) {
                    chosen.add(a);
                    break;
                }
            }
        }
        if (chosen.isEmpty()) {
            TextView t = Forms.text(this, keys.isEmpty() ? "No apps chosen yet." : "The chosen apps aren't installed any more.",
                    18, false, Color.BLACK);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, Ui.dp(this, 60), 0, Ui.dp(this, 16));
            grid.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            TextView b = Forms.button(this, "Choose apps in Settings", false);
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    startActivity(new Intent(AppDrawerActivity.this, SettingsActivity.class));
                    overridePendingTransition(0, 0);
                }
            });
            grid.addView(b, Forms.fill(this, 0));
            return;
        }
        int widthDp = getResources().getConfiguration().screenWidthDp;
        int cols = Math.max(2, Math.min(6, (widthDp - 20) / 170));
        LinearLayout row = null;
        for (int i = 0; i < chosen.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                rl.bottomMargin = Ui.dp(this, 10);
                grid.addView(row, rl);
            }
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, Ui.dp(this, 128), 1f);
            if (i % cols != 0) tl.leftMargin = Ui.dp(this, 10);
            row.addView(tile(chosen.get(i)), tl);
        }
        // Keep the last row's tiles the same width as the others.
        int rest = chosen.size() % cols;
        if (rest != 0) {
            for (int i = rest; i < cols; i++) {
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, Ui.dp(this, 128), 1f);
                tl.leftMargin = Ui.dp(this, 10);
                row.addView(new View(this), tl);
            }
        }
    }

    private View tile(final App app) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setBackgroundDrawable(Widgets.cardBackground(this, true, false));
        int p = Ui.dp(this, 8);
        t.setPadding(p, p, p, p);
        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        try {
            Drawable d = getPackageManager().getActivityIcon(app.component);
            icon.setImageDrawable(d);
        } catch (PackageManager.NameNotFoundException ignored) {}
        int is = Ui.dp(this, 56);
        t.addView(icon, new LinearLayout.LayoutParams(is, is));
        TextView label = Forms.text(this, app.label, 16, true, Color.BLACK);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(2);
        label.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        ll.topMargin = Ui.dp(this, 6);
        t.addView(label, ll);
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                launch(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(app.component)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
            }
        });
        return t;
    }

    private void launch(Intent i) {
        try {
            startActivity(i);
            overridePendingTransition(0, 0);
        } catch (Exception e) { // uninstalled meanwhile, or not allowed
            Toast.makeText(this, "Can't open that app", Toast.LENGTH_SHORT).show();
        }
    }
}
