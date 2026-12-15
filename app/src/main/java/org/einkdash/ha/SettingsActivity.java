package org.einkdash.ha;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/**
 * Settings, laid out for a small (6", ~570x770dp) e-ink screen: Save/Cancel always visible at the
 * top, everything chosen by tapping (no typing numbers), black-and-white controls, and a live
 * connection status.
 *
 * The URL and token can be sent from a computer, so they don't have to be typed on the tablet:
 *   adb shell am start -n org.einkdash.ha/.SettingsActivity --es url http://192.168.1.10:8123 --es token XXXX
 * They are only stored when the user presses Save.
 */
public class SettingsActivity extends Activity {
    private static final int PICK = 1;
    private static final int[] INTERVALS = {10, 30, 60, 300};
    private static final String[] INTERVAL_LABELS = {"10 s", "30 s", "1 min", "5 min"};
    private static final int[] FLASHES = {0, 15, 30, 60};
    private static final String[] FLASH_LABELS = {"Off", "15 min", "30 min", "1 hour"};
    private static final float[] SCALES = {0.8f, 1f, 1.25f};

    private final Handler ui = new Handler();
    private Prefs prefs;

    private EditText url, token;
    private TextView tokenToggle, statusText, dashSummary, entitySummary, message, connNote;
    private Widgets.IconView statusIcon;
    private Forms.Segmented source, textSize, interval, flash;
    private Forms.Stepper lightLow;
    private Forms.Toggle home, insecure, sleepPicture, sleepWake, appDrawer;
    private ArrayList<String> apps = new ArrayList<String>(); // drawer apps, "package/activity"
    private TextView appsButton;
    private LinearLayout appsGroup;
    private Forms.Segmented keepOn, batterySleep, sleepEvery;
    private static final int[] BATTERY_SLEEPS = {0, 1, 5, 15};  // minutes; 0 = never
    private static final int[] SLEEP_EVERYS = {1, 2, 5, 15};    // minutes
    private int adminFor;                // which control asked for the screen-off permission
    private LinearLayout sleepEveryBox;
    private Forms.Stepper columns, rows;
    private LinearLayout dashGroup, entityGroup;

    private ArrayList<String> selected = new ArrayList<String>();
    private List<Prefs.Dash> dashes = new ArrayList<Prefs.Dash>();
    private String sleepSource = "";     // "" = what's on screen, else "<dashboard path>|<view index>"
    private TextView sleepSourceButton;
    private LinearLayout wifiNote;
    private boolean dirty, tokenShown, restoring;
    private int testGen;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = new Prefs(this);
        setContentView(build());

        restoring = true;
        if (saved == null) {
            url.setText(prefs.url());
            token.setText(prefs.token());
            insecure.setChecked(prefs.insecureSsl());
            keepOn.select(prefs.keepMode());
            batterySleep.select(Forms.nearest(BATTERY_SLEEPS, prefs.batterySleepMinutes()));
            if (BATTERY_SLEEPS[batterySleep.selected()] > 0 && !SleepAdmin.isActive(this)) batterySleep.select(0);
            sleepEvery.select(Forms.nearest(SLEEP_EVERYS, prefs.sleepEveryMinutes()));
            home.setChecked(prefs.homeLauncher());
            sleepPicture.setChecked(prefs.sleepPicture());
            sleepWake.setChecked(prefs.sleepWake() && SleepAdmin.isActive(this));
            appDrawer.setChecked(prefs.appDrawer());
            apps = new ArrayList<String>(prefs.apps());
            sleepSource = prefs.sleepSource();
            textSize.select(nearestScale(prefs.textScale()));
            interval.select(Forms.nearest(INTERVALS, prefs.intervalSec()));
            flash.select(Forms.nearest(FLASHES, prefs.flashMinutes()));
            lightLow.setValue(prefs.lightLowPercent());
            columns.setValue(prefs.columns());
            rows.setValue(prefs.rows());
            selected = new ArrayList<String>(prefs.entities());
            dashes = prefs.dashboards();
            source.select(prefs.useDashboard() || !prefs.isConfigured() ? 0 : 1);
        } else {
            url.setText(saved.getString("url", ""));
            token.setText(saved.getString("token", ""));
            insecure.setChecked(saved.getBoolean("insecure"));
            keepOn.select(saved.getInt("keepOn"));
            batterySleep.select(saved.getInt("batterySleep"));
            sleepEvery.select(saved.getInt("sleepEvery"));
            home.setChecked(saved.getBoolean("home"));
            sleepPicture.setChecked(saved.getBoolean("sleepPicture"));
            appDrawer.setChecked(saved.getBoolean("appDrawer"));
            ArrayList<String> a = saved.getStringArrayList("apps");
            if (a != null) apps = a;
            sleepWake.setChecked(saved.getBoolean("sleepWake") && SleepAdmin.isActive(this));
            sleepSource = saved.getString("sleepSource", "");
            textSize.select(saved.getInt("textSize"));
            interval.select(saved.getInt("interval"));
            flash.select(saved.getInt("flash"));
            lightLow.setValue(saved.getInt("lightLow"));
            columns.setValue(saved.getInt("columns"));
            rows.setValue(saved.getInt("rows"));
            ArrayList<String> sel = saved.getStringArrayList("selected");
            if (sel != null) selected = sel;
            dashes = Prefs.parseDashboards(saved.getString("dashes", ""));
            source.select(saved.getInt("source"));
            tokenShown = saved.getBoolean("tokenShown");
            dirty = saved.getBoolean("dirty");
        }
        restoring = false;
        showTab(saved != null ? saved.getInt("tab", TAB_DISPLAY) : prefs.isConfigured() ? TAB_DISPLAY : TAB_CONNECT);
        setTokenShown(tokenShown);
        refreshSourceViews();
        refreshSleepSource();
        refreshApps();

        boolean fromAdb = saved == null && applyIntentExtras(getIntent());
        if (fieldsFilled()) testConnection();
        else setStatus("mdi:help-circle-outline", "Enter the address and token below.");
        if (fromAdb) dirty = true;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (applyIntentExtras(intent)) {
            dirty = true;
            testConnection();
        }
    }

    /** Pre-fills URL/token sent with adb; returns true if anything was received. */
    private boolean applyIntentExtras(Intent i) {
        if (i == null) return false;
        String u = i.getStringExtra("url");
        String t = i.getStringExtra("token");
        if (u != null) url.setText(u);
        if (t != null) token.setText(t);
        if (u != null || t != null) {
            showConnNote("Address and token received. Press Save to keep them.");
            return true;
        }
        return false;
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("url", url.getText().toString());
        out.putString("token", token.getText().toString());
        out.putBoolean("insecure", insecure.isChecked());
        out.putInt("keepOn", keepOn.selected());
        out.putInt("batterySleep", batterySleep.selected());
        out.putInt("sleepEvery", sleepEvery.selected());
        out.putBoolean("home", home.isChecked());
        out.putBoolean("sleepPicture", sleepPicture.isChecked());
        out.putBoolean("appDrawer", appDrawer.isChecked());
        out.putStringArrayList("apps", apps);
        out.putBoolean("sleepWake", sleepWake.isChecked());
        out.putString("sleepSource", sleepSource);
        out.putInt("textSize", textSize.selected());
        out.putInt("interval", interval.selected());
        out.putInt("flash", flash.selected());
        out.putInt("lightLow", lightLow.value());
        out.putInt("columns", columns.value());
        out.putInt("rows", rows.value());
        out.putStringArrayList("selected", selected);
        out.putString("dashes", Prefs.dashboardsJson(dashes));
        out.putInt("source", source.selected());
        out.putBoolean("tokenShown", tokenShown);
        out.putBoolean("dirty", dirty);
        out.putInt("tab", tabs.selected());
    }

    // ================================================================== layout

    // Tabs: each page fits a 6" screen, so most settings are one tap away with no scrolling.
    private static final String[] TAB_NAMES = {"Connect", "Display", "Power", "Sleep", "Apps"};
    private static final int TAB_CONNECT = 0, TAB_DISPLAY = 1, TAB_POWER = 2, TAB_SLEEP = 3, TAB_APPS = 4;
    private final LinearLayout[] pages = new LinearLayout[TAB_NAMES.length];
    private Forms.Segmented tabs;
    private ScrollView scroll;

    private View build() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.WHITE);

        // Header: Cancel / title / Save, always visible.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(this, 8);
        header.setPadding(p, p, p, Ui.dp(this, 6));
        TextView cancel = Forms.button(this, "Cancel", false);
        TextView title = Forms.text(this, "Settings", 21, true, Color.BLACK);
        title.setGravity(Gravity.CENTER);
        TextView save = Forms.button(this, "Save", true);
        header.addView(cancel, new LinearLayout.LayoutParams(Ui.dp(this, 104), Ui.dp(this, 46)));
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(save, new LinearLayout.LayoutParams(Ui.dp(this, 104), Ui.dp(this, 46)));
        root.addView(header);
        cancel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { cancel(); }
        });
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { save(); }
        });

        // The tab bar, under the header.
        tabs = new Forms.Segmented(this, TAB_NAMES);
        tabs.setPadding(p, 0, p, Ui.dp(this, 8));
        tabs.setListener(new Forms.OnChange() {
            public void changed() { showTab(tabs.selected()); }
        });
        root.addView(tabs, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        View rule = new View(this);
        rule.setBackgroundColor(Color.BLACK);
        root.addView(rule, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 2)));

        scroll = new ScrollView(this);
        scroll.setVerticalFadingEdgeEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        FrameLayout center = new FrameLayout(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 24));
        int maxWidth = Math.min(Ui.dp(this, 640), getResources().getDisplayMetrics().widthPixels);
        center.addView(form, new FrameLayout.LayoutParams(maxWidth, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        scroll.addView(center);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        for (int i = 0; i < pages.length; i++) {
            pages[i] = new LinearLayout(this);
            pages[i].setOrientation(LinearLayout.VERTICAL);
            form.addView(pages[i], Forms.fill(this, 0));
        }

        buildConnection(pages[TAB_CONNECT]);
        buildSource(pages[TAB_DISPLAY]);
        buildScreen(pages[TAB_DISPLAY], pages[TAB_POWER]);
        buildDevice(pages[TAB_SLEEP], pages[TAB_APPS]);
        buildDrawer(pages[TAB_APPS]);
        return root;
    }

    private void showTab(int index) {
        if (tabs.selected() != index) tabs.select(index);
        for (int i = 0; i < pages.length; i++) pages[i].setVisibility(i == index ? View.VISIBLE : View.GONE);
        scroll.scrollTo(0, 0);
        // A text field keeps the keyboard up across tabs otherwise.
        View f = getCurrentFocus();
        if (f != null && pages[TAB_CONNECT].indexOfChild(f) < 0) {
            android.view.inputmethod.InputMethodManager im =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(f.getWindowToken(), 0);
            f.clearFocus();
        }
    }

    private final Forms.OnChange markDirty = new Forms.OnChange() {
        public void changed() { if (!restoring) dirty = true; }
    };

    private void buildConnection(LinearLayout form) {
        LinearLayout status = new LinearLayout(this);
        status.setOrientation(LinearLayout.HORIZONTAL);
        status.setGravity(Gravity.CENTER_VERTICAL);
        status.setPadding(0, Ui.dp(this, 6), 0, 0);
        statusIcon = new Widgets.IconView(this);
        status.addView(statusIcon, new LinearLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28)));
        statusText = Forms.text(this, "", 15, false, Color.BLACK);
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sl.leftMargin = Ui.dp(this, 10);
        sl.rightMargin = Ui.dp(this, 10);
        status.addView(statusText, sl);
        TextView test = Forms.button(this, "Test", false);
        status.addView(test, new LinearLayout.LayoutParams(Ui.dp(this, 84), Ui.dp(this, 44)));
        form.addView(status);
        connNote = note();
        form.addView(connNote, Forms.fill(this, 8));
        test.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { testConnection(); }
        });

        form.addView(Forms.label(this, "Address"));
        url = Forms.field(this, "http://192.168.1.10:8123", Forms.URI);
        form.addView(url);
        form.addView(Forms.hint(this, "The local http:// address. Android 4.2 can't open most https:// addresses."));

        form.addView(Forms.label(this, "Access token"));
        LinearLayout tokenRow = new LinearLayout(this);
        tokenRow.setOrientation(LinearLayout.HORIZONTAL);
        token = Forms.field(this, "Long-lived access token", Forms.SECRET);
        tokenRow.addView(token, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tokenToggle = Forms.button(this, "Show", false);
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(Ui.dp(this, 80), Ui.dp(this, 46));
        tl.leftMargin = Ui.dp(this, 8);
        tokenRow.addView(tokenToggle, tl);
        form.addView(tokenRow);
        tokenToggle.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { setTokenShown(!tokenShown); }
        });
        TextView load = Forms.button(this, "Load token from ha_token.txt", false);
        form.addView(load, Forms.fill(this, 8));
        load.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { loadTokenFile(); }
        });
        form.addView(Forms.hint(this, "Create one in HA: your profile › Security › Long-lived access tokens. Instead of "
                + "typing it, put it in ha_token.txt on the tablet, or send it from a computer with adb (see README)."));

        insecure = new Forms.Toggle(this, "Accept any HTTPS certificate",
                "Insecure. Only for an https:// address with a self-signed certificate on your own network.");
        insecure.setListener(new Forms.OnChange() {
            public void changed() {
                markDirty.changed();
                testGen++;
                setStatus("mdi:help-circle-outline", "Changed. Tap Test to check the connection.");
            }
        });
        form.addView(insecure, Forms.fill(this, 6));

        String version = "";
        try {
            version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException ignored) {}
        TextView about = Forms.hint(this, "E-Ink HA " + version);
        about.setPadding(0, Ui.dp(this, 14), 0, 0);
        about.setGravity(Gravity.CENTER);
        form.addView(about, Forms.fill(this, 0));

        TextWatcher connectionEdited = new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                if (restoring) return;
                dirty = true;
                testGen++; // ignore a test that was running for the old values
                setStatus("mdi:help-circle-outline", "Changed. Tap Test to check the connection.");
            }
        };
        url.addTextChangedListener(connectionEdited);
        token.addTextChangedListener(connectionEdited);
    }

    private void buildSource(LinearLayout form) {
        source = new Forms.Segmented(this, new String[]{"HA dashboards", "Chosen entities"});
        form.addView(Forms.row(this, "Show", source, 0.75f));
        source.setListener(new Forms.OnChange() {
            public void changed() {
                markDirty.changed();
                refreshSourceViews();
            }
        });

        dashGroup = new LinearLayout(this);
        dashGroup.setOrientation(LinearLayout.VERTICAL);
        dashSummary = Forms.text(this, "", 16, false, Color.BLACK);
        dashSummary.setPadding(0, Ui.dp(this, 10), 0, 0);
        dashGroup.addView(dashSummary);
        TextView chooseDash = Forms.button(this, "Choose dashboards", false);
        dashGroup.addView(chooseDash, Forms.fill(this, 8));
        dashGroup.addView(Forms.hint(this, "With several, the volume buttons switch between them, or tap the "
                + "dashboard name at the top."));
        form.addView(dashGroup);
        chooseDash.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickDashboards(); }
        });

        entityGroup = new LinearLayout(this);
        entityGroup.setOrientation(LinearLayout.VERTICAL);
        entitySummary = Forms.text(this, "", 16, false, Color.BLACK);
        entitySummary.setPadding(0, Ui.dp(this, 10), 0, 0);
        entityGroup.addView(entitySummary);
        TextView chooseEntities = Forms.button(this, "Choose entities", false);
        entityGroup.addView(chooseEntities, Forms.fill(this, 8));
        columns = new Forms.Stepper(this, "Columns", 1, 6);
        rows = new Forms.Stepper(this, "Rows per page", 1, 8);
        columns.setListener(markDirty);
        rows.setListener(markDirty);
        entityGroup.addView(columns, Forms.fill(this, 2));
        entityGroup.addView(rows, Forms.fill(this, 0));
        form.addView(entityGroup);
        chooseEntities.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openPicker(); }
        });

        message = note();
        form.addView(message, Forms.fill(this, 10));
    }

    private void buildDrawer(LinearLayout form) {
        appDrawer = new Forms.Toggle(this, "Show an app drawer",
                "A page with the apps you choose, as big tiles, opened from the apps button in the top bar.");
        appDrawer.setListener(new Forms.OnChange() {
            public void changed() {
                markDirty.changed();
                refreshApps();
            }
        });
        form.addView(appDrawer, Forms.fill(this, 6));
        appsGroup = new LinearLayout(this);
        appsGroup.setOrientation(LinearLayout.VERTICAL);
        appsButton = Forms.button(this, "", false);
        appsButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { pickApps(); }
        });
        appsGroup.addView(appsButton, Forms.fill(this, 6));
        form.addView(appsGroup);
    }

    private void refreshApps() {
        if (appsButton == null) return;
        appsButton.setText(apps.isEmpty() ? "Choose apps" : "Choose apps (" + apps.size() + " chosen)");
        appsGroup.setVisibility(appDrawer.isChecked() ? View.VISIBLE : View.GONE);
    }

    private static final int APPS = 8;

    /** A paged, full-screen list of every app with a launcher icon (the drawer shows them by name). */
    private void pickApps() {
        Intent i = new Intent(this, AppPickerActivity.class);
        i.putStringArrayListExtra(AppPickerActivity.EXTRA_APPS, apps);
        startActivityForResult(i, APPS);
        overridePendingTransition(0, 0);
    }

    /** Display: how the dashboard looks and updates. Power: the light, staying awake and sleeping. */
    private void buildScreen(LinearLayout display, LinearLayout power) {
        textSize = new Forms.Segmented(this, new String[]{"Small", "Normal", "Large"});
        textSize.setListener(markDirty);
        display.addView(Forms.row(this, "Text size", textSize, 0.66f), Forms.fill(this, 6));

        interval = new Forms.Segmented(this, INTERVAL_LABELS);
        interval.setListener(markDirty);
        display.addView(Forms.row(this, "Update every", interval, 0.66f));
        display.addView(Forms.hint(this, "How often new values are fetched while the dashboard is on screen."));

        flash = new Forms.Segmented(this, FLASH_LABELS);
        flash.setListener(markDirty);
        display.addView(Forms.row(this, "Anti-ghosting flash", flash, 0.66f));
        display.addView(Forms.hint(this, "Flashes the screen black to clear e-ink ghosting. Tapping the clock does it once."));

        lightLow = new Forms.Stepper(this, "Front light when on", 1, 50, "%");
        lightLow.setListener(new Forms.OnChange() {
            public void changed() {
                markDirty.changed();
                // Try it right away, so the dimmest level that still glows is easy to find.
                String problem = FrontLight.set(SettingsActivity.this, false, lightLow.value());
                if (problem != null) Toast.makeText(SettingsActivity.this, problem, Toast.LENGTH_LONG).show();
            }
        });
        power.addView(lightLow, Forms.fill(this, 4));
        power.addView(Forms.hint(this, "Changes right away, in 1% steps. The bulb button in the top bar switches "
                + "between this level and off."));

        keepOn = new Forms.Segmented(this, new String[]{"Never", "On charger", "Always"});
        keepOn.setListener(markDirty);
        power.addView(Forms.row(this, "Keep screen on", keepOn, 0.66f), Forms.fill(this, 6));
        power.addView(Forms.hint(this, "Keeps the live dashboard on screen instead of letting the tablet sleep."));

        batterySleep = new Forms.Segmented(this, new String[]{"Never", "1 min", "5 min", "15 min"});
        batterySleep.setListener(new Forms.OnChange() {
            public void changed() {
                markDirty.changed();
                if (BATTERY_SLEEPS[batterySleep.selected()] > 0 && !SleepAdmin.isActive(SettingsActivity.this)) {
                    adminFor = 1;
                    askSleepAdmin();
                }
            }
        });
        power.addView(Forms.row(this, "Sleep on battery after", batterySleep, 0.66f), Forms.fill(this, 6));
        power.addView(Forms.hint(this, "No touch for this long on battery puts the tablet to sleep, even with \"Keep "
                + "screen on\". The biggest battery saver: awake, the tablet drains even with the light off. With "
                + "Sleep › Dashboard as sleep picture, the dashboard stays on screen. Asks once for permission to "
                + "turn the screen off."));
    }

    /** Sleep: the dashboard as the tablet's sleep picture. Apps: home screen (and the drawer, below it). */
    private void buildDevice(LinearLayout form, LinearLayout appsPage) {
        home = new Forms.Toggle(this, "Use as home screen",
                "After saving, press Home and choose E-Ink HA › Always. Back then stays on the dashboard.");
        home.setListener(markDirty);
        appsPage.addView(home, Forms.fill(this, 4));

        sleepPicture = new Forms.Toggle(this, "Dashboard as sleep picture",
                "The sleeping tablet shows the dashboard instead of its own picture. For Boyue-based tablets "
                        + "such as the Fidibook.");
        sleepPicture.setListener(new Forms.OnChange() {
            public void changed() {
                markDirty.changed();
                if (sleepPicture.isChecked() && !SleepPicture.supported()) {
                    sleepPicture.setChecked(false);
                    Toast.makeText(SettingsActivity.this, "This tablet doesn't have a sleep picture the app can change.",
                            Toast.LENGTH_LONG).show();
                }
                refreshSleepSource();
            }
        });
        form.addView(sleepPicture, Forms.fill(this, 4));
        sleepSourceButton = Forms.button(this, "", false);
        form.addView(sleepSourceButton, Forms.fill(this, 4));
        sleepSourceButton.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { chooseSleepSource(); }
        });
        sleepWake = new Forms.Toggle(this, "Show each update while asleep",
                "The tablet only draws its sleep picture as it falls asleep, so after each update the app wakes it "
                        + "for about 2 s with the light off. Uses more battery. Asks once for permission to turn "
                        + "the screen off.");
        sleepWake.setTag("sleepHint");
        sleepWake.setListener(new Forms.OnChange() {
            public void changed() {
                markDirty.changed();
                if (sleepWake.isChecked() && !SleepAdmin.isActive(SettingsActivity.this)) {
                    adminFor = 0;
                    askSleepAdmin();
                }
            }
        });
        form.addView(sleepWake, Forms.fill(this, 2));
        sleepEveryBox = new LinearLayout(this);
        sleepEveryBox.setOrientation(LinearLayout.VERTICAL);
        sleepEvery = new Forms.Segmented(this, new String[]{"1 min", "2 min", "5 min", "15 min"});
        sleepEvery.setListener(markDirty);
        sleepEveryBox.addView(Forms.row(this, "Update every", sleepEvery, 0.66f));
        sleepEveryBox.addView(Forms.hint(this, "Each update wakes the processor for a few seconds. Less often saves "
                + "battery; the clock in the picture then shows the time of the last update."));
        form.addView(sleepEveryBox);
        // Android's own "Keep Wi-Fi on during sleep": anything but Always cuts the minute updates off.
        wifiNote = new LinearLayout(this);
        wifiNote.setOrientation(LinearLayout.VERTICAL);
        int wp = Ui.dp(this, 10);
        wifiNote.setPadding(wp, wp, wp, wp);
        wifiNote.setBackgroundDrawable(Forms.box(this, false));
        wifiNote.addView(Forms.hint(this, "This tablet turns Wi-Fi off while it sleeps, so the sleep picture can't get "
                + "new values. In Wi-Fi › Advanced, set \"Keep Wi-Fi on during sleep\" to Always."));
        TextView openWifi = Forms.button(this, "Open Wi-Fi settings", false);
        openWifi.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openWifiSettings(); }
        });
        wifiNote.addView(openWifi, Forms.fill(this, 8));
        form.addView(wifiNote, Forms.fill(this, 10));
    }

    // ================================================================== state shown

    private void refreshSourceViews() {
        refreshSleepSource();
        boolean dash = source.selected() == 0;
        dashGroup.setVisibility(dash ? View.VISIBLE : View.GONE);
        entityGroup.setVisibility(dash ? View.GONE : View.VISIBLE);
        if (dashes.isEmpty()) {
            dashSummary.setText("No dashboard chosen yet.");
        } else {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < dashes.size(); i++) {
                if (i > 0) sb.append('\n');
                Lovelace lv = dashes.get(i).lovelace();
                sb.append(i + 1).append(".  ").append(dashes.get(i).title);
                if (lv != null) sb.append("   (").append(lv.viewCount()).append(lv.viewCount() == 1 ? " view)" : " views)");
            }
            dashSummary.setText(sb);
        }
        entitySummary.setText(selected.isEmpty() ? "No entity chosen yet."
                : selected.size() + (selected.size() == 1 ? " entity chosen." : " entities chosen."));
    }

    /** A boxed note, hidden while empty. */
    private TextView note() {
        TextView t = Forms.text(this, "", 15, false, Color.BLACK);
        t.setBackgroundDrawable(Forms.box(this, false));
        int p = Ui.dp(this, 12);
        t.setPadding(p, p, p, p);
        t.setVisibility(View.GONE);
        return t;
    }

    private static void show(TextView note, String s) {
        note.setText(s);
        note.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
    }

    /** Feedback about dashboards / entities. */
    private void showMessage(String s) { show(message, s); }

    // ---------------------------------------------------------------- what the sleep picture shows

    /** "Overview › Home" for a "<path>|<view>" key, or null if that dashboard/view isn't chosen any more. */
    private String sleepSourceLabel(String key) {
        if (key.length() == 0) return "What's on screen";
        int bar = key.lastIndexOf('|');
        if (bar < 0) return null;
        String path = key.substring(0, bar);
        for (Prefs.Dash d : dashes) {
            if (!d.path.equals(path)) continue;
            Lovelace lv = d.lovelace();
            try {
                int v = Integer.parseInt(key.substring(bar + 1));
                if (lv != null && v >= 0 && v < lv.viewCount()) return d.title + " \u203a " + lv.viewTitle(v);
            } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private void refreshSleepSource() {
        if (sleepSourceButton == null) return;
        boolean on = sleepPicture.isChecked();
        boolean dash = source.selected() == 0;
        String label = sleepSourceLabel(sleepSource);
        if (label == null) {
            sleepSource = "";
            label = sleepSourceLabel("");
        }
        sleepSourceButton.setText("Shows: " + label);
        sleepSourceButton.setVisibility(on && dash ? View.VISIBLE : View.GONE);
        View hint = ((View) sleepSourceButton.getParent()).findViewWithTag("sleepHint");
        if (hint != null) hint.setVisibility(on ? View.VISIBLE : View.GONE);
        if (sleepEveryBox != null) sleepEveryBox.setVisibility(on ? View.VISIBLE : View.GONE);
        if (wifiNote != null) wifiNote.setVisibility(on && SleepWifi.turnsOffInSleep(this) ? View.VISIBLE : View.GONE);
    }

    private void chooseSleepSource() {
        final List<String> keys = new ArrayList<String>();
        List<String> labels = new ArrayList<String>();
        keys.add("");
        labels.add("What's on screen");
        for (Prefs.Dash d : dashes) {
            Lovelace lv = d.lovelace();
            if (lv == null) continue;
            for (int v = 0; v < lv.viewCount(); v++) {
                keys.add(d.path + "|" + v);
                labels.add(d.title + " \u203a " + lv.viewTitle(v));
            }
        }
        String[] items = new String[labels.size()];
        for (int i = 0; i < items.length; i++) items[i] = (keys.get(i).equals(sleepSource) ? "\u2713 " : "    ") + labels.get(i);
        AlertDialog d = new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_LIGHT)
                .setTitle("Sleep picture shows")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        sleepSource = keys.get(which);
                        dirty = true;
                        refreshSleepSource();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
        Ui.noDim(d);
    }

    /** Feedback about the address and token. */
    private void showConnNote(String s) { show(connNote, s); }

    private void setStatus(String icon, String text) {
        statusIcon.set(icon, Color.BLACK, Widgets.IconView.PLAIN);
        statusText.setText(text);
    }

    private void setTokenShown(boolean shown) {
        tokenShown = shown;
        int sel = token.getSelectionEnd();
        token.setInputType(shown ? Forms.VISIBLE_SECRET : Forms.SECRET);
        // Set the masking last: making the field single-line would otherwise replace it.
        token.setTransformationMethod(shown ? null : android.text.method.PasswordTransformationMethod.getInstance());
        if (sel >= 0) token.setSelection(Math.min(sel, token.getText().length()));
        tokenToggle.setText(shown ? "Hide" : "Show");
    }

    private boolean fieldsFilled() {
        return HaClient.normalizeUrl(url.getText().toString()).length() > 0 && token.getText().toString().trim().length() > 0;
    }

    private boolean needFields() {
        if (fieldsFilled()) return true;
        Toast.makeText(this, "Enter the address and token first", Toast.LENGTH_SHORT).show();
        return false;
    }

    // ================================================================== connection

    private HaClient clientFromFields() {
        return new HaClient(url.getText().toString(), token.getText().toString(), insecure.isChecked());
    }

    private void testConnection() {
        if (!fieldsFilled()) {
            setStatus("mdi:alert-circle", "Enter the address and token first.");
            return;
        }
        final int gen = ++testGen;
        setStatus("mdi:timer-sand", "Connecting...");
        final HaClient client = clientFromFields();
        new Thread(new Runnable() {
            public void run() {
                String msg, icon;
                try {
                    JSONObject cfg = client.getConfig();
                    icon = "mdi:check-circle";
                    msg = "Connected to " + cfg.optString("location_name", "Home Assistant")
                            + " (HA " + cfg.optString("version", "?") + ")";
                } catch (Exception ex) {
                    icon = "mdi:alert-circle";
                    msg = "Can't connect: " + HaClient.describe(ex);
                }
                final String m = msg, i = icon;
                ui.post(new Runnable() {
                    public void run() {
                        if (!isFinishing() && gen == testGen) setStatus(i, m);
                    }
                });
            }
        }).start();
    }

    private void loadTokenFile() {
        File root = Environment.getExternalStorageDirectory();
        File[] candidates = {
                new File(root, "ha_token.txt"),
                new File(root, "Download/ha_token.txt"),
                new File(root, "download/ha_token.txt"),
        };
        for (File f : candidates) {
            if (!f.isFile()) continue;
            try {
                BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"));
                try {
                    String line = r.readLine();
                    if (line != null && line.trim().length() > 0) {
                        token.setText(line.trim());
                        showConnNote("Token loaded from " + f.getPath() + ". You can delete that file after saving.");
                        testConnection();
                        return;
                    }
                } finally {
                    r.close();
                }
            } catch (IOException ex) {
                showConnNote("Could not read " + f.getPath() + ": " + ex.getMessage());
                return;
            }
        }
        showConnNote("No ha_token.txt found in " + root.getPath() + " or its Download folder.");
    }

    // ================================================================== dashboards

    /** Lists HA's dashboards, then imports the ones ticked so problems show up right here. */
    private void pickDashboards() {
        if (!needFields()) return;
        final String u = url.getText().toString(), t = token.getText().toString();
        final boolean ins = insecure.isChecked();
        showMessage("Loading the dashboard list...");
        new Thread(new Runnable() {
            public void run() {
                List<HaSocket.Dashboard> list = null;
                String err = null;
                try {
                    HaSocket ws = HaSocket.open(u, t, ins);
                    try {
                        list = ws.dashboards();
                    } finally {
                        ws.close();
                    }
                } catch (Exception ex) {
                    err = HaClient.describe(ex);
                }
                final List<HaSocket.Dashboard> result = list;
                final String error = err;
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        if (error != null) {
                            showMessage("Could not load the dashboards: " + error);
                            return;
                        }
                        showMessage("");
                        showDashboardList(result, u, t, ins);
                    }
                });
            }
        }).start();
    }

    private void showDashboardList(final List<HaSocket.Dashboard> list, final String u, final String t, final boolean ins) {
        String[] names = new String[list.size()];
        final boolean[] checked = new boolean[list.size()];
        for (int i = 0; i < names.length; i++) {
            HaSocket.Dashboard d = list.get(i);
            names[i] = d.title;
            String path = d.urlPath == null ? "" : d.urlPath;
            for (Prefs.Dash have : dashes) if (have.path.equals(path)) checked[i] = true;
        }
        AlertDialog d = new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_LIGHT)
                .setTitle("Choose dashboards")
                .setMultiChoiceItems(names, checked, new DialogInterface.OnMultiChoiceClickListener() {
                    public void onClick(DialogInterface dialog, int which, boolean isChecked) { checked[which] = isChecked; }
                })
                .setPositiveButton("Import", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        List<HaSocket.Dashboard> chosen = new ArrayList<HaSocket.Dashboard>();
                        for (int i = 0; i < checked.length; i++) if (checked[i]) chosen.add(list.get(i));
                        importDashboards(chosen, u, t, ins);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
        Ui.noDim(d);
    }

    /** Imports each chosen dashboard; the ones HA can't provide are left out, with the reason shown. */
    private void importDashboards(final List<HaSocket.Dashboard> chosen, final String u, final String t, final boolean ins) {
        if (chosen.isEmpty()) {
            dashes = new ArrayList<Prefs.Dash>();
            dirty = true;
            showMessage("");
            refreshSourceViews();
            return;
        }
        showMessage("Importing " + chosen.size() + (chosen.size() == 1 ? " dashboard..." : " dashboards..."));
        new Thread(new Runnable() {
            public void run() {
                final List<Prefs.Dash> ok = new ArrayList<Prefs.Dash>();
                final StringBuilder errors = new StringBuilder();
                for (HaSocket.Dashboard dash : chosen) {
                    try {
                        Lovelace lv = HaSocket.importDashboard(u, t, ins, dash.urlPath);
                        ok.add(new Prefs.Dash(dash.urlPath, dash.title, lv.toJson()));
                    } catch (Exception ex) {
                        if (errors.length() > 0) errors.append("\n\n");
                        errors.append(dash.title).append(": ").append(HaClient.describe(ex));
                    }
                }
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing()) return;
                        if (!ok.isEmpty()) {
                            dashes = ok;
                            dirty = true;
                        }
                        showMessage(errors.length() == 0 ? "" : "Not imported:\n" + errors);
                        refreshSourceViews();
                    }
                });
            }
        }).start();
    }

    // ================================================================== entities

    private void openPicker() {
        if (!needFields()) return;
        Intent i = new Intent(this, EntityPickerActivity.class);
        i.putExtra("url", url.getText().toString());
        i.putExtra("token", token.getText().toString());
        i.putExtra("insecure", insecure.isChecked());
        i.putStringArrayListExtra("selected", selected);
        startActivityForResult(i, PICK);
        overridePendingTransition(0, 0);
    }

    /** Android's advanced Wi-Fi screen (has "Keep Wi-Fi on during sleep"), or Wi-Fi if it's missing. */
    private void openWifiSettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_WIFI_IP_SETTINGS));
        } catch (android.content.ActivityNotFoundException e) {
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_WIFI_SETTINGS));
            } catch (android.content.ActivityNotFoundException ignored) {}
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSleepSource(); // back from Wi-Fi settings: hide the note once it's set to Always
    }

    private static final int ADMIN = 7;

    /** Android's own screen: allow the app to turn the screen off (device admin, "force lock" only). */
    private void askSleepAdmin() {
        Intent i = new Intent(android.app.admin.DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN);
        i.putExtra(android.app.admin.DevicePolicyManager.EXTRA_DEVICE_ADMIN, SleepAdmin.component(this));
        i.putExtra(android.app.admin.DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "Lets E-Ink HA put the tablet to sleep: after a few minutes without a touch on battery, and after "
                        + "waking it for a moment to update the sleep picture.");
        try {
            startActivityForResult(i, ADMIN);
        } catch (android.content.ActivityNotFoundException e) {
            if (adminFor == 1) batterySleep.select(0);
            else sleepWake.setChecked(false);
            Toast.makeText(this, "This tablet doesn't let apps turn the screen off.", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == APPS) {
            if (resultCode == RESULT_OK && data != null) {
                ArrayList<String> out = data.getStringArrayListExtra(AppPickerActivity.EXTRA_APPS);
                if (out != null && !out.equals(apps)) {
                    apps = out;
                    dirty = true;
                }
                refreshApps();
            }
            return;
        }
        if (requestCode == ADMIN) {
            boolean ok = SleepAdmin.isActive(this);
            if (adminFor == 1) {
                if (!ok) {
                    batterySleep.select(0);
                    Toast.makeText(this, "Not allowed, so the app can't put the tablet to sleep.", Toast.LENGTH_LONG).show();
                }
            } else {
                sleepWake.setChecked(ok);
                if (!ok) Toast.makeText(this, "Not allowed, so the sleep picture updates only at the next sleep.",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (requestCode == PICK && resultCode == RESULT_OK && data != null) {
            ArrayList<String> s = data.getStringArrayListExtra("selected");
            if (s != null) {
                selected = s;
                dirty = true;
                refreshSourceViews();
            }
        }
    }

    // ================================================================== leaving

    @Override
    public void onBackPressed() {
        cancel();
    }

    /** Cancel asks first when something was changed, so a stray tap doesn't lose a pasted token. */
    private void cancel() {
        if (!dirty) {
            close();
            return;
        }
        AlertDialog d = new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_LIGHT)
                .setMessage("Discard your changes?")
                .setNegativeButton("Keep editing", null)
                .setPositiveButton("Discard", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) { close(); }
                })
                .show();
        Ui.noDim(d);
    }

    private void close() {
        finish();
        overridePendingTransition(0, 0);
    }

    private static int nearestScale(float s) {
        int best = 0;
        for (int i = 1; i < SCALES.length; i++) if (Math.abs(SCALES[i] - s) < Math.abs(SCALES[best] - s)) best = i;
        return best;
    }

    private void save() {
        String u = HaClient.normalizeUrl(url.getText().toString());
        if (u.length() == 0) {
            Toast.makeText(this, "Enter the Home Assistant address first", Toast.LENGTH_SHORT).show();
            showTab(TAB_CONNECT);
            return;
        }
        boolean dashMode = source.selected() == 0;
        if (prefs.sleepPicture() && !sleepPicture.isChecked()) SleepPicture.restoreOriginal(this);
        boolean asHome = home.isChecked();
        // Give the screen-off permission back when it's no longer used (lets the app be uninstalled normally).
        if (!(sleepPicture.isChecked() && sleepWake.isChecked()) && BATTERY_SLEEPS[batterySleep.selected()] == 0) {
            SleepAdmin.remove(this);
        }

        prefs.edit()
                .putString(Prefs.URL, u)
                .putString(Prefs.TOKEN, token.getText().toString().trim())
                .putBoolean(Prefs.INSECURE_SSL, insecure.isChecked())
                .putString(Prefs.ENTITIES, Prefs.join(selected))
                .putInt(Prefs.COLUMNS, columns.value())
                .putInt(Prefs.ROWS, rows.value())
                .putInt(Prefs.INTERVAL, INTERVALS[interval.selected()])
                .putInt(Prefs.FLASH, FLASHES[flash.selected()])
                .putFloat(Prefs.TEXT_SCALE, SCALES[textSize.selected()])
                .putInt(Prefs.LIGHT_LOW, lightLow.value())
                .putInt(Prefs.KEEP_MODE, keepOn.selected())
                .putInt(Prefs.BATTERY_SLEEP, BATTERY_SLEEPS[batterySleep.selected()])
                .putInt(Prefs.SLEEP_EVERY, SLEEP_EVERYS[sleepEvery.selected()])
                .putBoolean(Prefs.HOME, asHome)
                .putBoolean(Prefs.SLEEP_PICTURE, sleepPicture.isChecked())
                .putString(Prefs.SLEEP_SOURCE, sleepSource)
                .putBoolean(Prefs.APP_DRAWER, appDrawer.isChecked())
                .putString(Prefs.APPS, Prefs.join(apps))
                .putBoolean(Prefs.SLEEP_WAKE, sleepWake.isChecked())
                .putString(Prefs.SOURCE, dashMode ? Prefs.SOURCE_DASHBOARD : Prefs.SOURCE_ENTITIES)
                .putString(Prefs.DASHBOARDS, Prefs.dashboardsJson(dashes))
                .commit();

        getPackageManager().setComponentEnabledSetting(
                new ComponentName(this, getPackageName() + ".HomeAlias"),
                asHome ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP);

        // If we were started from adb (no dashboard underneath), bring the dashboard up.
        if (isTaskRoot()) startActivity(new Intent(this, DashboardActivity.class));
        close();
    }
}
