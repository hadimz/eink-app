package org.einkdash.ha;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

/** The full-screen dashboard: clock header, a page of tiles, and page buttons. */
public class DashboardActivity extends Activity {

    /** Above this many entities, one /api/states call is cheaper than one request each. */
    private static final int BULK_THRESHOLD = 25;

    private final Handler ui = new Handler();
    private final Map<String, Entity> states = new HashMap<String, Entity>();
    private final List<Tile> tiles = new ArrayList<Tile>();
    private List<String> ids = new ArrayList<String>();
    private Board board = new Board();
    private List<Screen> screens = new ArrayList<Screen>();
    private String layoutError;

    // Dashboard mode: an imported HA dashboard drawn card by card.
    private LovelaceScreen screen;
    private boolean dashboardMode;
    private int dashView;
    private List<Prefs.Dash> dashes = new ArrayList<Prefs.Dash>();
    private int dashIndex;
    private TextView headerStatus;

    /** How often an imported HA dashboard is re-read, to pick up edits made in HA. */
    private static final long LAYOUT_REFRESH_MS = 10 * 60000L;

    /** One screenful: part of a view, as heading rows (String) and tile rows (List of Item). */
    private static final class Screen {
        final int view;
        final String title;
        final List<Object> rows = new ArrayList<Object>();
        int part = 1, parts = 1;

        Screen(int view, String title) {
            this.view = view;
            this.title = title;
        }
    }

    private Prefs prefs;
    private ExecutorService io;
    private boolean resumed;
    private int pollGen;
    private int page;
    private long lastOk;
    private String lastError;
    private DetailDialog detail;

    private TextView clock, date, status, pageLabel;
    private LinearLayout grid, empty, footer;
    private Button prev, next;
    private View flash;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_dashboard);
        prefs = new Prefs(this);
        current = new java.lang.ref.WeakReference<DashboardActivity>(this);
        SleepWifi.hold(getApplicationContext()); // for as long as the app runs (see SleepWifi)
        registerReceiver(batteryReceiver, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        android.content.IntentFilter sf = new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF);
        sf.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screenReceiver, sf);

        clock = (TextView) findViewById(R.id.clock);
        date = (TextView) findViewById(R.id.date);
        status = (TextView) findViewById(R.id.status);
        headerStatus = status;
        screen = new LovelaceScreen(this, states);
        addClassicTabletButtons();
        ((android.widget.FrameLayout) findViewById(R.id.dashHost)).addView(screen.view());
        // Parse the icon table early, off the UI thread.
        final android.content.Context app = getApplicationContext();
        new Thread(new Runnable() {
            public void run() { Icons.load(app); }
        }).start();
        pageLabel = (TextView) findViewById(R.id.page);
        grid = (LinearLayout) findViewById(R.id.grid);
        empty = (LinearLayout) findViewById(R.id.empty);
        footer = (LinearLayout) findViewById(R.id.footer);
        prev = (Button) findViewById(R.id.prev);
        next = (Button) findViewById(R.id.next);
        flash = findViewById(R.id.flash);

        View.OnClickListener openSettings = new View.OnClickListener() {
            public void onClick(View v) { openSettings(); }
        };
        findViewById(R.id.settings).setOnClickListener(openSettings);
        findViewById(R.id.emptySettings).setOnClickListener(openSettings);
        findViewById(R.id.refresh).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                setStatus("Refreshing...");
                startPolling();
            }
        });
        clock.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { fullRefresh(); }
        });
        prev.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { page--; buildPage(); }
        });
        next.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { page++; buildPage(); }
        });
        pageLabel.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { chooseView(); }
        });

        if (saved != null) {
            page = saved.getInt("page", 0);
            dashView = saved.getInt("dashView", 0);
        }
        if (saved == null && !prefs.isConfigured()) openSettings();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("page", page);
        out.putInt("dashView", dashView);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        io = Executors.newSingleThreadExecutor();
        lastTouch = System.currentTimeMillis();
        ui.postDelayed(idleCheck, IDLE_CHECK_MS);

        // Follow the system brightness (it may have been changed elsewhere), and show the light's state.
        if (!SleepWake.active()) { // during our own brief wake-up the light is held off on purpose
            FrontLight.followSystem(this);
            lightOff = FrontLight.isOff(this);
            updateLightIcons(lightOff);
        }
        // Guard the sleep picture (keeps running while the screen is off, when Boyue's service rewrites it).
        SleepPicture.enable(getApplicationContext(), prefs.sleepPicture());
        if (!SleepWake.active()) SleepAlarm.stop(this);
        ensureSleepScreen();
        // Battery changes are a sticky broadcast: registering also delivers the current state at once.
        registerReceiver(powerReceiver, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));

        layoutError = null;
        dashes = prefs.dashboards();
        dashIndex = prefs.dashCurrent(dashes.size());
        Lovelace cached = prefs.useDashboard() && !dashes.isEmpty() ? dashes.get(dashIndex).lovelace() : null;
        if (cached != null) {
            showDashboard(cached);
        } else {
            setDashboardMode(false);
            setBoard(prefs.useDashboard() ? new Board() : Board.fromEntities(prefs.entities()));
        }
        clockTick.run();
        updateStatus();
        startPolling();
        if (prefs.useDashboard() && prefs.isConfigured()) {
            importLayoutIfStale();
            preloadOthers(false, 3000); // once this dashboard is on screen, build the others ahead
        }

        ui.removeCallbacks(flashTick);
        int m = prefs.flashMinutes();
        if (m > 0) ui.postDelayed(flashTick, m * 60000L);
        // Save a picture soon after opening too, not only when something changes: otherwise the first
        // sleep after changing Settings could show an old or empty file (which the tablet shows as black).
        scheduleSleepPicture();
        if (classicApps != null) {
            boolean apps = appDrawerEnabled();
            classicApps.setVisibility(apps ? View.VISIBLE : View.GONE);
            // Five buttons on a narrow screen: a little smaller, so the date still fits next to the clock.
            int size = Ui.dp(this, apps && getResources().getConfiguration().screenWidthDp < 700 ? 44 : 54);
            for (View b : classicButtons) {
                android.view.ViewGroup.LayoutParams l = b.getLayoutParams();
                if (l.width != size) {
                    l.width = size;
                    l.height = size;
                    b.setLayoutParams(l);
                }
            }
        }
        screen.setAppsButton(appDrawerEnabled());
        applyDrawerTarget();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        pollGen++;
        ui.removeCallbacksAndMessages(null);
        sleepPicturePending = false;
        flash.setVisibility(View.GONE);
        screen.closePopup();
        io.shutdownNow();
        unregisterReceiver(powerReceiver);
    }

    // ---------------------------------------------------------------- sleep picture

    private static final long SLEEP_PICTURE_MIN_GAP = 30000;
    private long lastSleepPicture;
    private boolean sleepPicturePending;

    /** A few seconds after the screen changes (at most every 30 s), save it as the sleep picture. */
    private void scheduleSleepPicture() {
        if (!prefs.sleepPicture() || sleepPicturePending) return;
        long wait = Math.max(3000, SLEEP_PICTURE_MIN_GAP - (System.currentTimeMillis() - lastSleepPicture));
        sleepPicturePending = true;
        ui.postDelayed(sleepPictureTask, wait);
    }

    private final Runnable sleepPictureTask = new Runnable() {
        public void run() {
            sleepPicturePending = false;
            if (!resumed || !prefs.sleepPicture()) return;
            lastSleepPicture = System.currentTimeMillis();
            final android.graphics.Bitmap b = drawSleepPicture();
            if (b == null) return;
            runIo(new Runnable() {
                public void run() { SleepPicture.write(b); }
            });
        }
    };

    /** Keeps the screen on per the setting: never, only while plugged in, or always. */
    private final android.content.BroadcastReceiver powerReceiver = new android.content.BroadcastReceiver() {
        public void onReceive(android.content.Context c, Intent i) {
            boolean plugged = i.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0;
            int mode = prefs.keepMode();
            boolean keep = mode == Prefs.KEEP_ALWAYS || (mode == Prefs.KEEP_CHARGING && plugged);
            if (keep) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    };

    // ---------------------------------------------------------------- dashboard mode

    private void setDashboardMode(boolean on) {
        dashboardMode = on;
        findViewById(R.id.classic).setVisibility(on ? View.GONE : View.VISIBLE);
        findViewById(R.id.dashHost).setVisibility(on ? View.VISIBLE : View.GONE);
        status = on ? screen.statusView() : headerStatus;
    }

    private void showDashboard(Lovelace lv) {
        setDashboardMode(true);
        screen.setDashboard(dashes.isEmpty() ? "" : dashes.get(dashIndex).title, dashes.size());
        screen.show(lv, dashView);
        dashView = screen.viewIndex();
        ids = new ArrayList<String>(screen.needs().entities);
        ensureSleepScreen(); // rebuilt only if its dashboard's layout changed
    }

    // ---------------------------------------------------------------- sleep picture: chosen view, screen off

    private static java.lang.ref.WeakReference<DashboardActivity> current;

    static DashboardActivity current() {
        java.lang.ref.WeakReference<DashboardActivity> r = current;
        DashboardActivity a = r == null ? null : r.get();
        return a == null || a.isFinishing() ? null : a;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        unregisterReceiver(screenReceiver);
        unregisterReceiver(batteryReceiver);
        if (current() == this) {
            current = null;
            SleepAlarm.stop(this);
            SleepWifi.release();
        }
    }

    /** A second, off-screen dashboard view, when the sleep picture should show a chosen view. */
    private LovelaceScreen sleepScreen;
    private String sleepScreenKey;
    private Lovelace sleepLv; // the layout sleepScreen was built from

    private void ensureSleepScreen() {
        String key = prefs.sleepPicture() && dashboardMode ? prefs.sleepSource() : "";
        if (key.equals(sleepScreenKey) && (key.length() == 0 || (sleepScreen != null && sleepLv == sleepLayout(key)))) return;
        sleepScreenKey = key;
        sleepScreen = null;
        sleepLv = null;
        int bar = key.lastIndexOf('|');
        if (bar < 0) return;
        String path = key.substring(0, bar);
        int view;
        try {
            view = Integer.parseInt(key.substring(bar + 1));
        } catch (NumberFormatException e) {
            return;
        }
        for (Prefs.Dash d : dashes) {
            if (!d.path.equals(path)) continue;
            Lovelace lv = d.lovelace();
            if (lv == null) return;
            sleepLv = lv;
            sleepScreen = new LovelaceScreen(this, states);
            sleepScreen.setDashboard(d.title, dashes.size());
            sleepScreen.show(lv, view);
            sleepScreen.setLightOff(lightOff);
            return;
        }
    }

    /** The (parsed, kept) layout of the dashboard a sleep source key points at, or null. */
    private Lovelace sleepLayout(String key) {
        int bar = key.lastIndexOf('|');
        if (bar < 0) return null;
        String path = key.substring(0, bar);
        for (Prefs.Dash d : dashes) if (d.path.equals(path)) return d.lovelace();
        return null;
    }

    /** Draws the sleep picture now: the chosen view (off-screen) or what's on screen. UI thread. */
    private android.graphics.Bitmap drawSleepPicture() {
        String time = setClock(); // the clock doesn't tick while the screen is off
        if (sleepScreen != null) {
            sleepScreen.setTime(time);
            sleepScreen.setBattery(batteryLevel, batteryCharging);
            sleepScreen.update();
            return SleepPicture.render(this, sleepScreen.view(), sleepScreen.labelOverlay);
        }
        return SleepPicture.capture(this, dashboardMode ? screen.labelOverlay : null);
    }

    /** Screen on/off: when it goes off, refresh the picture once a minute until it comes back on. */
    private final android.content.BroadcastReceiver screenReceiver = new android.content.BroadcastReceiver() {
        public void onReceive(android.content.Context c, Intent i) {
            if (SleepWake.active()) return; // our own wake-up: the next minute is already scheduled
            if (Intent.ACTION_SCREEN_ON.equals(i.getAction())) {
                SleepAlarm.stop(DashboardActivity.this);
            } else if (prefs.sleepPicture() && SleepPicture.supported()) {
                SleepAlarm.start(DashboardActivity.this);
            }
        }
    };

    /** Once a minute while the screen is off: fetch fresh values, redraw and save the sleep picture. */
    void sleepTick() {
        if (!prefs.sleepPicture() || !prefs.isConfigured()) {
            SleepAlarm.release();
            return;
        }
        final Lv.Needs needs = sleepScreen != null ? sleepScreen.needs() : dashboardMode ? screen.needs() : null;
        final List<String> want = needs != null ? new ArrayList<String>(needs.entities) : new ArrayList<String>(ids);
        final LovelaceScreen target = sleepScreen != null ? sleepScreen : screen;
        final HaClient client = HaClient.from(prefs);
        final String url = prefs.url(), token = prefs.token();
        final boolean insecure = prefs.insecureSsl();
        // Woken a few seconds before the minute: fetch now, draw when the new minute starts, so the
        // clock in the picture is right for the whole minute it's shown.
        final long drawAt = SleepAlarm.drawTime(System.currentTimeMillis());
        new Thread(new Runnable() {
            public void run() {
                final Map<String, Entity> got = new HashMap<String, Entity>();
                try {
                    long t0 = System.currentTimeMillis();
                    // Wi-Fi may need a few seconds to come back after the processor wakes.
                    SleepWifi.await(DashboardActivity.this, 20000);
                    boolean done = fetchStates(client, want, got, new LovelaceScreen[]{needs != null ? target : null},
                            new Lv.Needs[]{needs});
                    if (needs != null) target.fetchExtras(client, needs, url, token, insecure, !done);
                    SleepAlarm.noteFetch(System.currentTimeMillis() - t0); // wake only as early as needed
                } catch (Exception ignored) {
                    // Wi-Fi may be asleep: still redraw (the clock moves on), with the last values.
                }
                ui.postDelayed(new Runnable() {
                    public void run() {
                        states.putAll(got);
                        if (dashboardMode) screen.update();
                        else for (Tile t : tiles) t.render(states.get(t.id));
                        final android.graphics.Bitmap b = drawSleepPicture();
                        new Thread(new Runnable() {
                            public void run() {
                                if (b != null) SleepPicture.write(b);
                                ui.post(new Runnable() {
                                    public void run() { redrawAsleep(); }
                                });
                            }
                        }).start();
                    }
                }, Math.max(0, drawAt - System.currentTimeMillis()));
            }
        }).start();
    }

    /** Briefly wakes the tablet (light off) so the firmware draws the new picture, if that's turned on. */
    private void redrawAsleep() {
        Runnable done = new Runnable() {
            public void run() {
                hideWakeCover();
                SleepAlarm.release();
            }
        };
        if (SleepWake.wanted(this, prefs)) {
            showWakeCover();
            SleepWake.cycle(this, lightOff, done);
        } else {
            done.run();
        }
    }

    /**
     * During an automatic wake-up the screen should keep showing the sleep picture's view, not the
     * dashboard last on screen: when the sleep picture is a chosen view, an upright copy of it covers
     * the window until the tablet is asleep again. (A wake-up by the power button shows the
     * dashboard as you left it, with your light setting, as before.)
     */
    private android.widget.ImageView wakeCover;

    private void showWakeCover() {
        hideWakeCover();
        if (sleepScreen == null) return; // "What's on screen": the screen already is the picture
        android.graphics.Bitmap b = SleepPicture.renderUpright(this, sleepScreen.view(), sleepScreen.labelOverlay);
        if (b == null) return;
        wakeCover = new android.widget.ImageView(this);
        wakeCover.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
        wakeCover.setImageBitmap(b);
        wakeCover.setClickable(true); // nothing under it reacts to a touch meanwhile
        ((android.view.ViewGroup) getWindow().getDecorView()).addView(wakeCover,
                new android.widget.FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void hideWakeCover() {
        if (wakeCover == null) return;
        ((android.view.ViewGroup) getWindow().getDecorView()).removeView(wakeCover);
        android.graphics.drawable.Drawable d = wakeCover.getDrawable();
        wakeCover.setImageDrawable(null);
        if (d instanceof android.graphics.drawable.BitmapDrawable) ((android.graphics.drawable.BitmapDrawable) d).getBitmap().recycle();
        wakeCover = null;
    }

    /** The visible view changed (tab, navigate): poll what the new cards need right away. */
    void layoutChanged() {
        dashView = screen.viewIndex();
        ids = new ArrayList<String>(screen.needs().entities);
        startPolling();
    }

    void refreshNow() {
        setStatus("Refreshing...");
        if (dashboardMode) ids = new ArrayList<String>(screen.needs().entities);
        startPolling();
        if (dashboardMode) {
            importLayout(); // the refresh button also re-reads the layout from HA...
            preloadOthers(true, 2000); // ...and the other dashboards' layouts, building them ahead
        }
    }

    void openSettingsFromScreen() { openSettings(); }

    // ---------------------------------------------------------------- tablet controls

    private Widgets.IconView classicLight;
    private boolean lightOff;

    /** Front light: low <-> off. The state is remembered here too, in case the system setting can't be written. */
    void toggleFrontLight() {
        boolean off = !lightOff;
        lightOff = off;
        final int target = FrontLight.target(off, prefs.lightLowPercent());
        String problem = FrontLight.set(this, off, prefs.lightLowPercent());
        updateLightIcons(off); // the icon is the feedback; a toast would smear on e-ink
        if (problem != null) {
            Toast.makeText(this, problem, Toast.LENGTH_LONG).show();
            return;
        }
        // If something re-saved the old level right after (seen on newer Android), write it again.
        ui.postDelayed(new Runnable() {
            public void run() {
                int now = FrontLight.systemValue(DashboardActivity.this);
                if (now != -1 && now != target) FrontLight.writeSystem(DashboardActivity.this, target);
            }
        }, 600);
    }

    private void updateLightIcons(boolean off) {
        screen.setLightOff(off);
        if (classicLight != null) {
            classicLight.set(off ? "mdi:lightbulb-off-outline" : "mdi:lightbulb-on-outline", android.graphics.Color.BLACK,
                    Widgets.IconView.CIRCLE_OUTLINE);
        }
    }

    /** Android's own Settings (Wi-Fi, brightness, sleep...). */
    void openDeviceSettings() {
        try {
            startActivity(new Intent(android.provider.Settings.ACTION_SETTINGS));
            overridePendingTransition(0, 0);
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, "This tablet has no Settings app to open", Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * Entity-list mode's header gets the same round icon buttons as the dashboard bar
     * (light, device settings, refresh, app settings), which fit a 6" screen better than text buttons.
     */
    private void addClassicTabletButtons() {
        final View refresh = findViewById(R.id.refresh), settings = findViewById(R.id.settings);
        android.view.ViewGroup header = (android.view.ViewGroup) refresh.getParent();
        int at = header.indexOfChild(refresh);
        refresh.setVisibility(View.GONE);
        settings.setVisibility(View.GONE);
        classicLight = headerIcon(header, at, "mdi:lightbulb-on-outline");
        Widgets.IconView device = headerIcon(header, at + 1, "mdi:cellphone-cog");
        Widgets.IconView refreshIcon = headerIcon(header, at + 2, "mdi:refresh");
        Widgets.IconView settingsIcon = headerIcon(header, at + 3, "mdi:cog");
        classicApps = headerIcon(header, at, "mdi:apps");
        classicApps.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openAppDrawer(); }
        });
        classicLight.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleFrontLight(); }
        });
        device.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openDeviceSettings(); }
        });
        refreshIcon.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { refresh.performClick(); }
        });
        settingsIcon.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { settings.performClick(); }
        });
    }

    private final List<View> classicButtons = new ArrayList<View>();

    private Widgets.IconView headerIcon(android.view.ViewGroup header, int index, String icon) {
        Widgets.IconView b = new Widgets.IconView(this);
        classicButtons.add(b);
        b.set(icon, android.graphics.Color.BLACK, Widgets.IconView.CIRCLE_OUTLINE);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(Ui.dp(this, 54), Ui.dp(this, 54));
        l.leftMargin = Ui.dp(this, 6);
        header.addView(b, index, l);
        return b;
    }

    // ---------------------------------------------------------------- several dashboards, hardware keys

    /** Shows another of the chosen dashboards (its saved copy at once, then a fresh one from HA). */
    void selectDashboard(int index) {
        if (dashes.isEmpty()) return;
        int n = dashes.size();
        index = ((index % n) + n) % n;
        if (index == dashIndex && dashboardMode) return;
        dashIndex = index;
        dashView = 0;
        prefs.edit().putInt(Prefs.DASH_CURRENT, dashIndex).commit();
        screen.closePopup();
        Lovelace lv = dashes.get(dashIndex).lovelace();
        if (lv == null) return;
        showDashboard(lv);
        startPolling();
        importLayoutIfStale();
    }

    void chooseDashboard() {
        if (dashes.size() < 2) return;
        String[] titles = new String[dashes.size()];
        for (int i = 0; i < dashes.size(); i++) titles[i] = (i == dashIndex ? "\u2713 " : "    ") + dashes.get(i).title;
        AlertDialog d = new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_LIGHT)
                .setTitle("Dashboard")
                .setItems(titles, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) { selectDashboard(which); }
                })
                .setNegativeButton("Cancel", null)
                .show();
        Ui.noDim(d);
    }

    /** Volume (and page-turn) keys: Down = next, Up = previous. */
    static int keyDirection(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_PAGE_DOWN: return 1;
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_PAGE_UP: return -1;
            default: return 0;
        }
    }

    /** Several dashboards: switch dashboard. One dashboard: switch its view. Tile mode: switch page. */
    private boolean keysHaveAJob() {
        if (dashboardMode) return dashes.size() > 1 || screen.viewCount() > 1;
        return screens.size() > 1;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        int dir = keyDirection(keyCode);
        if (dir == 0 || !keysHaveAJob()) return super.onKeyDown(keyCode, event); // otherwise: normal volume
        if (event.getRepeatCount() == 0) {
            if (dashboardMode) {
                if (dashes.size() > 1) selectDashboard(dashIndex + dir);
                else screen.stepView(dir);
            } else {
                page = Math.max(0, Math.min(screens.size() - 1, page + dir));
                buildPage();
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- app drawer

    private static final int DRAWER = 41;
    private static final int NO_TARGET = Integer.MIN_VALUE;
    private int drawerTarget = NO_TARGET; // where to go when back from the drawer (0 = first, -1 = last)
    private Widgets.IconView classicApps;

    boolean appDrawerEnabled() { return prefs.appDrawer(); }

    void openAppDrawer() {
        screen.closePopup();
        startActivityForResult(new Intent(this, AppDrawerActivity.class), DRAWER);
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == DRAWER && resultCode == RESULT_OK && data != null) {
            drawerTarget = data.getIntExtra(AppDrawerActivity.EXTRA_DASHBOARD, NO_TARGET);
        }
    }

    /** After onResume: show the dashboard (or view, or tile page) the drawer asked for. */
    private void applyDrawerTarget() {
        int t = drawerTarget;
        drawerTarget = NO_TARGET;
        if (t == NO_TARGET) return;
        if (dashboardMode) {
            if (dashes.size() > 1) selectDashboard(t < 0 ? dashes.size() - 1 : t);
            else screen.showEdgeView(t < 0);
        } else if (!screens.isEmpty()) {
            page = t < 0 ? screens.size() - 1 : Math.min(t, screens.size() - 1);
            buildPage();
        }
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyDirection(keyCode) != 0 && keysHaveAJob()) return true; // no volume beep / volume panel
        return super.onKeyUp(keyCode, event);
    }

    void fullRefreshFromScreen() { fullRefresh(); }

    float textScale() { return prefs.textScale(); }

    @Override
    public void onBackPressed() {
        // When used as the home screen, Back should not leave the dashboard.
        if (!prefs.homeLauncher()) super.onBackPressed();
    }

    private void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
        overridePendingTransition(0, 0);
    }

    // ---------------------------------------------------------------- layout

    private void setBoard(Board b) {
        board = b;
        ids = b.entityIds();
        states.keySet().retainAll(new HashSet<String>(ids));
        buildPage();
    }

    /** Splits each view into screens of at most rows() tile rows. Headings and dividers are short,
     *  so they only cost a fraction of a row (tile rows shrink a little to make room). */
    private List<Screen> paginate() {
        int cols = prefs.columns(), maxRows = prefs.rows();
        boolean headings = maxRows >= 2;
        List<Screen> out = new ArrayList<Screen>();
        for (int vi = 0; vi < board.views.size(); vi++) {
            Board.View v = board.views.get(vi);
            List<Screen> mine = new ArrayList<Screen>();
            Screen cur = new Screen(vi, v.title);
            mine.add(cur);
            double used = 0;
            List<Board.Item> row = null;
            for (Board.Item it : v.items) {
                if (it.isHeading()) {
                    if (!headings) continue;
                    row = null;
                    double cost = it.heading.length() == 0 ? 0.1 : 0.25;
                    // Never leave a heading alone at the bottom of a screen.
                    if (used > 0 && used + cost + 1 > maxRows) {
                        cur = new Screen(vi, v.title);
                        mine.add(cur);
                        used = 0;
                    }
                    // A divider at the top of a screen is pointless.
                    if (used == 0 && it.heading.length() == 0) continue;
                    cur.rows.add(it.heading);
                    used += cost;
                } else {
                    if (row == null || row.size() >= cols) {
                        if (used + 1 > maxRows + 1e-9) {
                            cur = new Screen(vi, v.title);
                            mine.add(cur);
                            used = 0;
                        }
                        row = new ArrayList<Board.Item>();
                        cur.rows.add(row);
                        used += 1;
                    }
                    row.add(it);
                }
            }
            for (int i = 0; i < mine.size(); i++) {
                mine.get(i).part = i + 1;
                mine.get(i).parts = mine.size();
            }
            out.addAll(mine);
        }
        return out;
    }

    private void buildPage() {
        grid.removeAllViews();
        tiles.clear();

        if (ids.isEmpty() || !prefs.isConfigured()) {
            empty.setVisibility(View.VISIBLE);
            footer.setVisibility(View.GONE);
            screens = new ArrayList<Screen>();
            return;
        }
        empty.setVisibility(View.GONE);

        screens = paginate();
        page = Math.max(0, Math.min(page, screens.size() - 1));
        Screen screen = screens.get(page);
        int cols = prefs.columns(), maxRows = prefs.rows();
        int m = Ui.dp(this, 3);
        float scale = prefs.textScale();
        int tileRows = 0;

        for (Object r : screen.rows) {
            if ("".equals(r)) {
                View line = new View(this);
                line.setBackgroundColor(android.graphics.Color.BLACK);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 1));
                llp.setMargins(Ui.dp(this, 40), Ui.dp(this, 8), Ui.dp(this, 40), Ui.dp(this, 8));
                grid.addView(line, llp);
                continue;
            }
            if (r instanceof String) {
                TextView h = Ui.text(this, (String) r, 17 * scale, true);
                h.setSingleLine(true);
                h.setEllipsize(android.text.TextUtils.TruncateAt.END);
                h.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 1));
                grid.addView(h, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
                continue;
            }
            @SuppressWarnings("unchecked")
            List<Board.Item> items = (List<Board.Item>) r;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            grid.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            tileRows++;
            for (int c = 0; c < cols; c++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                lp.setMargins(m, m, m, m);
                if (c < items.size()) {
                    Board.Item it = items.get(c);
                    final Tile t = new Tile(this, it.entity, it.name, scale);
                    t.root.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View v) { onTileTap(t.id); }
                    });
                    t.root.setOnLongClickListener(new View.OnLongClickListener() {
                        public boolean onLongClick(View v) { showDetail(t.id); return true; }
                    });
                    t.render(states.get(t.id));
                    row.addView(t.root, lp);
                    tiles.add(t);
                } else {
                    row.addView(new View(this), lp);
                }
            }
        }
        // Keep tile size constant on a page that is not full.
        if (tileRows < maxRows) {
            grid.addView(new View(this), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, maxRows - tileRows));
        }

        if (screens.size() > 1) {
            footer.setVisibility(View.VISIBLE);
            String label;
            if (screen.title.length() == 0) {
                label = "Page " + (page + 1) + " of " + screens.size();
            } else {
                label = screen.title + (screen.parts > 1 ? " (" + screen.part + "/" + screen.parts + ")" : "");
            }
            pageLabel.setText(label);
            boolean multiView = board.views.size() > 1;
            pageLabel.setPaintFlags(multiView
                    ? pageLabel.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG
                    : pageLabel.getPaintFlags() & ~android.graphics.Paint.UNDERLINE_TEXT_FLAG);
            prev.setEnabled(page > 0);
            next.setEnabled(page < screens.size() - 1);
        } else {
            footer.setVisibility(View.GONE);
        }
    }

    /** Tap on the page label: jump straight to a view of an imported dashboard. */
    private void chooseView() {
        if (board.views.size() < 2) return;
        final String[] titles = new String[board.views.size()];
        for (int i = 0; i < titles.length; i++) titles[i] = board.views.get(i).title;
        AlertDialog d = new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_LIGHT)
                .setTitle("Go to view")
                .setItems(titles, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        for (int i = 0; i < screens.size(); i++) {
                            if (screens.get(i).view == which) {
                                page = i;
                                break;
                            }
                        }
                        buildPage();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
        Ui.noDim(d);
    }

    /** Re-reads the current HA dashboard; only rebuilds the screen if the layout actually changed. */
    /** When each dashboard's layout was last read from HA (kept while the app runs). */
    private static final Map<String, Long> importedAt = new HashMap<String, Long>();

    /**
     * Re-reads the layout only if it wasn't read in the last LAYOUT_REFRESH_MS: switching dashboards
     * or coming back to the app then doesn't download and parse the layout and registries again.
     */
    private void importLayoutIfStale() {
        if (dashes.isEmpty()) return;
        Long at = importedAt.get(dashes.get(dashIndex).path);
        if (at != null && System.currentTimeMillis() - at < LAYOUT_REFRESH_MS) {
            ui.removeCallbacks(layoutTick);
            ui.postDelayed(layoutTick, LAYOUT_REFRESH_MS - (System.currentTimeMillis() - at));
            return;
        }
        importLayout();
    }

    private void importLayout() {
        if (dashes.isEmpty()) return;
        final int index = dashIndex;
        final Prefs.Dash dash = dashes.get(index);
        final String url = prefs.url(), token = prefs.token(), path = dash.urlPath();
        final boolean insecure = prefs.insecureSsl();
        runIo(new Runnable() {
            public void run() {
                Lovelace lv = null;
                String err = null;
                try {
                    lv = HaSocket.importDashboard(url, token, insecure, path);
                } catch (Exception ex) {
                    err = HaClient.describe(ex);
                }
                final Lovelace result = lv;
                final String error = err;
                ui.post(new Runnable() {
                    public void run() {
                        if (!resumed || index != dashIndex) return; // switched away meanwhile
                        layoutError = error;
                        if (result != null) importedAt.put(dash.path, System.currentTimeMillis());
                        if (result != null) {
                            String json = result.toJson();
                            if (!json.equals(dash.config)) {
                                android.util.Log.i("EinkHA", "layout of \"" + dash.title + "\" changed in HA: rebuilding it");
                                dash.config = json;
                                prefs.saveDashConfig(dash.path, json);
                                dash.adopt(result); // the kept parse, so built views of it are reused
                                showDashboard(dash.lovelace());
                                startPolling();
                            }
                        }
                        updateStatus();
                        ui.removeCallbacks(layoutTick);
                        ui.postDelayed(layoutTick, LAYOUT_REFRESH_MS);
                    }
                });
            }
        });
    }

    private final Runnable layoutTick = new Runnable() {
        public void run() { importLayout(); }
    };

    // ---------------------------------------------------------------- building the other dashboards ahead

    private int preloadGen;
    private static final long PRELOAD_STEP_MS = 400; // between two views built ahead, so taps stay responsive

    /**
     * In the background, after delayMs: re-reads the other dashboards' layouts from HA (all of them
     * when forced, e.g. the refresh button; otherwise only those not read in the last 10 minutes),
     * builds each one's first view, one view at a time on the UI thread, and fetches their values in
     * one request. Switching to them is then instant. Stops when the app goes to the background.
     */
    private void preloadOthers(final boolean forceLayouts, long delayMs) {
        if (!dashboardMode && !prefs.useDashboard()) return;
        final int gen = ++preloadGen;
        screen.keepAtLeast(dashes.size() + 6);
        ui.postDelayed(new Runnable() {
            public void run() {
                if (!resumed || gen != preloadGen) return;
                // Not during the brief once-a-minute wake while asleep, nor with the screen off.
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
                if (SleepWake.active() || !pm.isScreenOn()) return;
                List<Prefs.Dash> others = new ArrayList<Prefs.Dash>();
                for (int i = 0; i < dashes.size(); i++) if (i != dashIndex) others.add(dashes.get(i));
                // Build from the saved copies first (quick), then re-read the layouts from HA and
                // rebuild only those that changed, then fetch everyone's values.
                buildNext(others, 0, forceLayouts, gen);
            }
        }, delayMs);
    }

    /** Re-reads the layouts one by one (where needed), rebuilding a changed one, then fetches values. */
    private void importNext(final List<Prefs.Dash> others, final int i, final boolean force, final int gen) {
        if (!resumed || gen != preloadGen) return;
        if (i >= others.size()) {
            fetchPreloaded(others, gen);
            return;
        }
        final Prefs.Dash d = others.get(i);
        Long at = importedAt.get(d.path);
        boolean fresh = at != null && System.currentTimeMillis() - at < LAYOUT_REFRESH_MS;
        if ((!force && fresh) || !prefs.isConfigured()) {
            importNext(others, i + 1, force, gen);
            return;
        }
        final String url = prefs.url(), token = prefs.token(), path = d.urlPath();
        final boolean insecure = prefs.insecureSsl();
        runIo(new Runnable() {
            public void run() {
                Lovelace lv = null;
                try {
                    lv = HaSocket.importDashboard(url, token, insecure, path);
                } catch (Exception ignored) {
                    // Offline or refused: build from the saved copy.
                }
                final Lovelace result = lv;
                ui.post(new Runnable() {
                    public void run() {
                        if (!resumed || gen != preloadGen) return;
                        if (result != null) {
                            importedAt.put(d.path, System.currentTimeMillis());
                            String json = result.toJson();
                            if (!json.equals(d.config)) {
                                android.util.Log.i("EinkHA", "layout of \"" + d.title + "\" changed in HA: rebuilding it");
                                d.config = json;
                                prefs.saveDashConfig(d.path, json);
                                d.adopt(result);
                                screen.prebuild(d.lovelace(), 0, d.title);
                            }
                        }
                        importNext(others, i + 1, force, gen);
                    }
                });
            }
        });
    }

    /** Builds the dashboards' first views from their saved copies, one at a time, then re-reads the layouts. */
    private void buildNext(final List<Prefs.Dash> others, final int i, final boolean force, final int gen) {
        if (!resumed || gen != preloadGen) return;
        if (i >= others.size()) {
            importNext(others, 0, force, gen);
            return;
        }
        Prefs.Dash d = others.get(i);
        Lovelace lv = d.lovelace();
        boolean built = lv != null && screen.prebuild(lv, 0, d.title);
        ui.postDelayed(new Runnable() {
            public void run() { buildNext(others, i + 1, force, gen); }
        }, built ? PRELOAD_STEP_MS : 0);
    }

    /** One request for everything the views built ahead show, so they open with current values. */
    private void fetchPreloaded(final List<Prefs.Dash> others, final int gen) {
        final List<Lovelace> lvs = new ArrayList<Lovelace>();
        final Lv.Needs all = new Lv.Needs();
        for (Prefs.Dash d : others) {
            Lovelace lv = d.lovelace();
            if (lv == null || !screen.isBuilt(lv, 0)) continue;
            lvs.add(lv);
            Lv.Needs n = screen.needsOf(lv, 0);
            all.entities.addAll(n.entities);
            all.templates.putAll(n.templates);
            all.history.putAll(n.history);
            all.forecasts.putAll(n.forecasts);
            all.statistics.addAll(n.statistics);
            all.images.addAll(n.images);
        }
        if (lvs.isEmpty() || !prefs.isConfigured()) return;
        final HaClient client = HaClient.from(prefs);
        final String url = prefs.url(), token = prefs.token();
        final boolean insecure = prefs.insecureSsl();
        final List<String> want = new ArrayList<String>(all.entities);
        runIo(new Runnable() {
            public void run() {
                final Map<String, Entity> got = new HashMap<String, Entity>();
                try {
                    boolean done = fetchStates(client, want, got, new LovelaceScreen[]{screen}, new Lv.Needs[]{all});
                    screen.fetchExtras(client, all, url, token, insecure, !done);
                } catch (Exception ignored) {
                    return; // offline: they'll get values when shown
                }
                ui.post(new Runnable() {
                    public void run() {
                        if (!resumed || gen != preloadGen) return;
                        for (Map.Entry<String, Entity> e : got.entrySet()) {
                            if (!states.containsKey(e.getKey()) || !ids.contains(e.getKey())) states.put(e.getKey(), e.getValue());
                        }
                        for (Lovelace lv : lvs) screen.refreshBuilt(lv, 0);
                    }
                });
            }
        });
    }

    private void renderTiles() {
        if (dashboardMode) screen.update();
        else for (Tile t : tiles) t.render(states.get(t.id));
        scheduleSleepPicture();
        if (detail != null) {
            Entity e = states.get(detail.id);
            if (e != null) detail.update(e);
        }
    }

    // ---------------------------------------------------------------- clock, status, anti-ghosting

    /** Sets the clock and date in both headers to now; returns the time text. */
    private String setClock() {
        Date now = new Date();
        String time = android.text.format.DateFormat.getTimeFormat(this).format(now);
        boolean narrow = getResources().getConfiguration().screenWidthDp < 700;
        String day = new SimpleDateFormat(narrow ? "EEE, d MMM" : "EEEE, d MMMM", Locale.getDefault()).format(now);
        if (!time.contentEquals(clock.getText())) clock.setText(time);
        screen.setTime(time);
        readBattery();
        screen.setBattery(batteryLevel, batteryCharging);
        if (!day.contentEquals(date.getText())) date.setText(day);
        return time;
    }

    // ---------------------------------------------------------------- sleep on battery

    /**
     * On battery, puts the tablet to sleep after Settings › Screen › "On battery, sleep after" minutes
     * without a touch. Measured on a Fidibook: kept awake (screen on, front light off) it drains about
     * 7.5% an hour even with the processor idle, because the system can't suspend while the screen is
     * on. Asleep, the dashboard stays on the e-ink as the sleep picture.
     */
    private long lastTouch;
    private static final long IDLE_CHECK_MS = 30000;

    @Override
    public void onUserInteraction() {
        super.onUserInteraction();
        lastTouch = System.currentTimeMillis();
    }

    private final Runnable idleCheck = new Runnable() {
        public void run() {
            if (!resumed) return;
            int m = prefs.batterySleepMinutes();
            boolean onBattery = batteryLevel >= 0 && !batteryCharging;
            if (m > 0 && onBattery && !SleepWake.active()
                    && System.currentTimeMillis() - lastTouch >= m * 60000L) {
                // The sleep picture is already current (saved within 30 s of each change), and the
                // first sleep update follows right after the screen goes off.
                SleepAdmin.sleepNow(DashboardActivity.this);
            }
            ui.postDelayed(this, IDLE_CHECK_MS);
        }
    };

    private int batteryLevel = -1;
    private boolean batteryCharging;

    /** Reads the battery from Android's last battery broadcast (for the once-a-minute clock tick). */
    private void readBattery() {
        try {
            applyBattery(registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)));
        } catch (RuntimeException ignored) {
            // no battery information: leave it as it was
        }
    }

    private void applyBattery(Intent b) {
        if (b == null) return;
        int level = b.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
        int scale = b.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100);
        batteryLevel = level < 0 || scale <= 0 ? -1 : Math.round(level * 100f / scale);
        // Plugged in, not the charging status: a full battery can still report "full" after unplugging.
        batteryCharging = b.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) != 0;
    }

    /** Plugging in, unplugging and level changes show at once, not at the next minute. */
    private final android.content.BroadcastReceiver batteryReceiver = new android.content.BroadcastReceiver() {
        public void onReceive(android.content.Context c, Intent i) {
            applyBattery(i);
            if (screen != null) screen.setBattery(batteryLevel, batteryCharging); // redraws only on a change
        }
    };

    private final Runnable clockTick = new Runnable() {
        public void run() {
            setClock();
            long ms = System.currentTimeMillis();
            ui.postDelayed(this, 60000 - (ms % 60000) + 200);
            // The "updated 3 min ago" style text is only refreshed with the clock, once a minute.
            if (lastError != null) updateStatus();
        }
    };

    private final Runnable flashTick = new Runnable() {
        public void run() {
            fullRefresh();
            int m = prefs.flashMinutes();
            if (m > 0) ui.postDelayed(this, m * 60000L);
        }
    };

    /** Flash the screen black for a moment so the e-ink controller does a full refresh. */
    private void fullRefresh() {
        flash.setVisibility(View.VISIBLE);
        ui.postDelayed(new Runnable() {
            public void run() { flash.setVisibility(View.GONE); }
        }, 350);
    }

    private void setStatus(String s) {
        if (!s.contentEquals(status.getText())) status.setText(s);
    }

    private String hhmm(long t) {
        return android.text.format.DateFormat.getTimeFormat(this).format(new Date(t));
    }

    private void updateStatus() {
        if (!prefs.isConfigured()) {
            setStatus("Not connected - open Settings");
        } else if (ids.isEmpty() && layoutError != null) {
            setStatus("Dashboard import failed: " + layoutError);
        } else if (lastError != null) {
            setStatus("Offline: " + lastError + (lastOk > 0 ? " (last update " + hhmm(lastOk) + ")" : ""));
        } else if (lastOk > 0) {
            setStatus("Updated " + hhmm(lastOk));
        } else {
            setStatus("Connecting...");
        }
    }

    // ---------------------------------------------------------------- polling

    private void runIo(Runnable r) {
        try {
            io.execute(r);
        } catch (RejectedExecutionException ignored) {
            // Activity is pausing.
        }
    }

    private void startPolling() {
        // Bumping the generation makes any already-scheduled poll a no-op.
        poll(++pollGen);
    }

    private void poll(final int gen) {
        if (!resumed || gen != pollGen) return;
        if ((ids.isEmpty() && !dashboardMode) || !prefs.isConfigured()) {
            updateStatus();
            return;
        }
        final Lv.Needs needs = dashboardMode ? screen.needs() : null;
        if (needs != null) ids = new ArrayList<String>(needs.entities);
        final List<String> want = new ArrayList<String>(ids);
        final LovelaceScreen sleepView = sleepScreen;
        final Lv.Needs sleepNeeds = sleepView != null ? sleepView.needs() : null;
        if (sleepNeeds != null) for (String id : sleepNeeds.entities) if (!want.contains(id)) want.add(id);
        final HaClient client = HaClient.from(prefs);
        final String url = prefs.url(), token = prefs.token();
        final boolean insecure = prefs.insecureSsl();
        runIo(new Runnable() {
            public void run() {
                final Map<String, Entity> got = new HashMap<String, Entity>();
                String err = null;
                boolean templatesDone = false;
                try {
                    templatesDone = fetchStates(client, want, got, new LovelaceScreen[]{needs != null ? screen : null, sleepView},
                            new Lv.Needs[]{needs, sleepNeeds});
                } catch (Exception ex) {
                    err = HaClient.describe(ex);
                }
                if (Thread.currentThread().isInterrupted()) return;
                if (needs != null && err == null && !Thread.currentThread().isInterrupted()) {
                    screen.fetchExtras(client, needs, url, token, insecure, !templatesDone);
                }
                if (sleepNeeds != null && err == null && !Thread.currentThread().isInterrupted()) {
                    sleepView.fetchExtras(client, sleepNeeds, url, token, insecure, !templatesDone);
                }
                final String error = err;
                ui.post(new Runnable() {
                    public void run() {
                        if (!resumed || gen != pollGen) return;
                        if (error == null) {
                            lastOk = System.currentTimeMillis();
                            lastError = null;
                        } else {
                            lastError = error;
                        }
                        states.putAll(got);
                        renderTiles();
                        updateStatus();
                        ui.postDelayed(new Runnable() {
                            public void run() { poll(gen); }
                        }, prefs.intervalSec() * 1000L);
                    }
                });
            }
        });
    }

    // ---------------------------------------------------------------- fetching

    /** The combined request failed (HA refused it, or a template in it failed): don't retry it until then. */
    private static volatile long batchOffUntil;
    private static final long BATCH_RETRY_MS = 10 * 60000L;

    /**
     * Background thread: fetches the states in want into got and, in the same single request where
     * possible, the templates of the given screens. Returns true if the templates were rendered too.
     * Throws on network errors.
     */
    private static boolean fetchStates(HaClient client, List<String> want, Map<String, Entity> got,
                                       LovelaceScreen[] screens, Lv.Needs[] needs) throws Exception {
        boolean templates = true;
        Map<String, Object[]> tpl = new HashMap<String, Object[]>();
        for (int i = 0; i < screens.length; i++) {
            if (screens[i] == null || needs[i] == null) continue;
            if (screens[i].templatesAllowed()) tpl.putAll(needs[i].templates);
            else templates = false;
        }
        boolean tryBatch = System.currentTimeMillis() >= batchOffUntil && (templates || tpl.isEmpty())
                && !(tpl.isEmpty() && want.isEmpty());
        if (tryBatch) {
            try {
                HaClient.Batch b = client.batch(want, tpl);
                got.putAll(b.states);
                for (String id : want) if (!got.containsKey(id)) got.put(id, Entity.missing(id));
                for (int i = 0; i < screens.length; i++) {
                    if (screens[i] != null && needs[i] != null) screens[i].putTemplates(b.templates, needs[i]);
                }
                return true;
            } catch (HaClient.HttpError e) {
                // Not an admin token, or one template failed: fall back to one request per item for a while.
                if (e.code == 401 || e.code == 403) {
                    for (LovelaceScreen s : screens) if (s != null) s.templatesRefused();
                }
                batchOffUntil = System.currentTimeMillis() + BATCH_RETRY_MS;
            } catch (org.json.JSONException e) {
                batchOffUntil = System.currentTimeMillis() + BATCH_RETRY_MS;
            }
        }
        if (want.size() > BULK_THRESHOLD) {
            Set<String> wanted = new HashSet<String>(want);
            for (Entity e : client.getStates()) if (wanted.contains(e.id)) got.put(e.id, e);
            for (String id : want) if (!got.containsKey(id)) got.put(id, Entity.missing(id));
        } else {
            for (String id : want) {
                if (Thread.currentThread().isInterrupted()) return false;
                Entity e = client.getState(id);
                got.put(id, e != null ? e : Entity.missing(id));
            }
        }
        return false;
    }

    private void refreshOne(final String id) {
        final HaClient client = HaClient.from(prefs);
        runIo(new Runnable() {
            public void run() {
                try {
                    final Entity e = client.getState(id);
                    if (e == null) return;
                    ui.post(new Runnable() {
                        public void run() {
                            if (!resumed) return;
                            states.put(e.id, e);
                            renderTiles();
                        }
                    });
                } catch (Exception ignored) {
                    // The regular poll will report connection problems.
                }
            }
        });
    }

    // ---------------------------------------------------------------- actions

    private void onTileTap(String id) {
        Entity e = states.get(id);
        if (e == null || Fmt.unavailable(e)) {
            showDetail(id);
            return;
        }
        final Fmt.Call c = Fmt.tapAction(e);
        if (c == null) {
            showDetail(id);
        } else if (c.confirm != null) {
            AlertDialog confirm = new AlertDialog.Builder(this, AlertDialog.THEME_HOLO_LIGHT)
                    .setMessage(c.confirm)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Yes", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int which) { call(c.domain, c.service, c.data); }
                    })
                    .show();
            Ui.noDim(confirm);
        } else {
            call(c.domain, c.service, c.data);
        }
    }

    void showDetail(String id) {
        Entity e = states.get(id);
        if (e == null) e = Entity.missing(id);
        detail = new DetailDialog(this, e);
        detail.show();
    }

    void detailClosed(DetailDialog d) {
        if (detail == d) detail = null;
    }

    /** Calls a service, applies the states HA returns, then re-reads the entity shortly after. */
    void call(final String domain, final String service, final JSONObject data) {
        final String entityId = data.optString("entity_id", "");
        final HaClient client = HaClient.from(prefs);
        setStatus("Sending " + domain + "." + service + "...");
        runIo(new Runnable() {
            public void run() {
                List<Entity> changed = null;
                String err = null;
                try {
                    changed = client.callService(domain, service, data);
                } catch (Exception ex) {
                    err = HaClient.describe(ex);
                }
                final List<Entity> result = changed;
                final String error = err;
                ui.post(new Runnable() {
                    public void run() {
                        if (!resumed) return;
                        if (error != null) {
                            Toast.makeText(DashboardActivity.this, "Failed: " + error, Toast.LENGTH_LONG).show();
                            updateStatus();
                            return;
                        }
                        for (Entity e : result) if (dashboardMode || ids.contains(e.id)) states.put(e.id, e);
                        renderTiles();
                        updateStatus();
                        if (dashboardMode) {
                            // Re-read everything in one request, templates included, so cards whose
                            // text depends on what was just set (e.g. a helper a markdown card reads)
                            // change too. Helpers change at once; devices may report a moment later.
                            boolean helper = entityId.startsWith("input_") || domain.startsWith("input_");
                            ui.postDelayed(new Runnable() {
                                public void run() { if (resumed) startPolling(); }
                            }, helper ? 300 : 1500);
                        } else if (entityId.length() > 0) {
                            // Some devices report their new state a moment later.
                            ui.postDelayed(new Runnable() {
                                public void run() { refreshOne(entityId); }
                            }, 1500);
                        }
                    }
                });
            }
        });
    }
}
