# E-Ink HA: a Home Assistant dashboard for old e-ink tablets

A small native Android app (under 1 MB) that turns an Android 4.2+ e-ink tablet into a Home Assistant wall panel.
It does not use a WebView: the Home Assistant web frontend cannot run in Android 4.2's browser engine.
Instead it talks to Home Assistant's APIs directly and draws everything itself in black and white.

There are two modes:

- **Copy Home Assistant dashboards** (recommended): pick one or more of your HA dashboards and the app draws them card by card,
  in the same layout as HA, with the same icons. Edits you make in HA show up automatically.
  With several dashboards, the tablet's **volume buttons** switch between them.
  See [Copying a dashboard](#copying-a-dashboard).
- **Entities I choose here:** a simple grid of tiles for hand-picked entities, described below.

In the entity-list mode:

- **Tiles:** a tile shows an entity's name, its value with unit, and one detail line.
  Tiles that are "on" (open, playing, heating, home…) are drawn inverted, white on black.
- **Tap** toggles lights, switches, fans, covers and input booleans. It also runs scripts and scenes,
  presses buttons, and plays or pauses media players. Locks ask before unlocking.
- **Long-press** (or tap a read-only tile such as a sensor) opens a detail view with all attributes and controls:
  - lights: brightness levels
  - thermostats: target temperature +/- and HVAC modes
  - covers: open, stop and close
  - media players: previous, next and volume
  - select lists and numbers
  - fans, vacuums and timers
- **Built for e-ink:**
  - no animations and no scrolling: tiles are split into pages with Prev/Next buttons
  - pure black on white
  - a tile is only redrawn when its text actually changes
  - an optional "anti-ghosting" full refresh every N minutes, which briefly flashes the screen black.
    Tapping the clock does the same once.
- Polls every 30 s (adjustable) only while the dashboard is on screen. Shows "Offline" and keeps the last values if HA can't be reached.
- Optional: keep the screen on, and act as the home screen so the tablet boots straight into the dashboard.

## 1. Build

`EinkHA.apk` is already built in this folder. To rebuild after changing the code:

```bash
./build.sh
```

The build needs only the JDK and the Android SDK that are already on this Mac. It does not use Gradle or Android Studio.
The signing key is created once in `keystore/einkha.jks`. Keep it: future builds must be signed with the same key to install as updates.

## 2. Install on the tablet

1. On the tablet, turn on Developer options: Settings > About tablet > tap **Build number** 7 times.
   Then go to Settings > Developer options and turn on **USB debugging**.
2. Connect the tablet by USB and accept the prompt on its screen.
3. Install the app:

```bash
adb install -r EinkHA.apk
```

(Without adb, you can copy the APK to the tablet and open it there instead. You'll need to allow "Unknown sources" in Settings > Security first.)

## 3. Connect to Home Assistant

1. In Home Assistant, open your profile (bottom-left) > **Security** > **Long-lived access tokens** > **Create token**.
   Copy the token.
2. Typing that long token on an e-ink keyboard is painful, so send it from the Mac instead.
   Use your HA's **local IP and port**, with `http`:

```bash
adb shell am start -n org.einkdash.ha/.SettingsActivity --es url http://192.168.1.10:8123 --es token PASTE_TOKEN_HERE
```

   The settings screen opens with both fields filled in. Nothing is stored until you press **Save**.
   Settings has five tabs under Cancel/Save: **Connect** (address, token, HTTPS), **Display** (dashboards or entities,
   text size, update interval, anti-ghosting), **Power** (front light, keep screen on, sleep on battery),
   **Sleep** (the dashboard as the sleep picture) and **Apps** (home screen, app drawer). Each fits on one screen.
   As an alternative, put the token in a text file and press **Load token from ha_token.txt** in Settings:

```bash
adb push token.txt /sdcard/ha_token.txt
```

3. Settings checks the connection by itself. The top of the screen should show a check mark and "Connected to <your home>".
   If you change the address or token, tap **Test** again.
4. Under **What to show**, pick one:
   - **Copy Home Assistant dashboards**, then press **Choose dashboards**, tick one or more, and press **Import**.
     See [Copying a dashboard](#copying-a-dashboard) and [Several dashboards](#several-dashboards) below.
   - **Chosen entities**, then press **Choose entities** and tick what you want.
     Use the search box or the domain dropdown to narrow the list.
     Then press **Arrange** to set the order with Up/Down, and press **Done**.
5. Under **Screen**, tap a text size, how often to update, and the anti-ghosting refresh. Then press **Save** at the top right.

Settings is laid out for a small (6") e-ink screen:
- **Save** and **Cancel** stay at the top, so they're always visible.
- Every choice is a tap: segmented buttons, ON/OFF switches and − / + steppers. You never type a number.
- The token is hidden until you tap **Show**.
- Options for the other mode are hidden (the grid size only appears for "Chosen entities").
- **Cancel** asks before throwing away changes.

### Copying a dashboard

The app reads the dashboard's config from Home Assistant, the same way HA's own frontend does, and draws each card natively:

- **Layout:** sections views use HA's 12-column grid, with each card's `grid_options` (columns and rows) and dense packing.
  Sections sit side by side when the screen is wide enough, as in HA (usually 2 columns in landscape, 1 in portrait).
  Masonry, panel and sidebar views are supported too.
  View tabs appear in the top bar when there are several views.
  On narrow screens (portrait on a 6" tablet) the tabs are replaced by one black button showing the dashboard and view
  names. Tap it to pick a view, or "Other dashboard…".
  On narrow screens (portrait on a 6" tablet) the "Updated…" text is replaced by a small icon that appears only while
  refreshing (hourglass) or when something's wrong (!). Tap it to read the message.
  Swipe to scroll a long view.
- **HA cards:**
  - tile, with features:
    - toggle, cover open/close, position and brightness sliders
    - cover favorite positions: one button per favorite saved in HA (for example 25% / 50% / 75%), the current one highlighted.
      Covers with no favorites saved get HA's defaults, 0% / 25% / 75% / 100%
    - target temperature/humidity, HVAC modes, presets, fan speed, select options, numeric input
    - vacuum, lock, valve, counter and media controls
  - heading (with badges), sensor (with its line graph), gauge, weather forecast (current conditions and forecast), clock (digital and analog)
  - entities, glance, button, entity, markdown (templates rendered by HA; headings, tables with column alignment, lists), thermostat, humidifier, light, media control
  - picture, picture-entity, picture-glance, picture-elements (images in greyscale), history and statistics graphs
    (statistics-graph with `chart_type: bar` draws bars from HA's long-term statistics, e.g. energy per day)
  - vertical/horizontal stacks, grid, conditional, area
  - view badges, and `visibility` conditions on cards, sections and badges
- **Custom cards:**
  - **Bubble Card:** buttons (switch, slider, state, name), sub-buttons, separators, horizontal button stacks, cover, media player, climate, select.
    **Pop-ups** open as a dialog when a button navigates to their `#hash`.
  - **Mushroom:** entity, light, cover, fan, climate, media player, number, select, lock, person, vacuum, humidifier, plus **template**, title and chips cards.
    Jinja templates are rendered by HA.
  - button-card, mini-graph-card (line or `show: {graph: bar}`), auto-entities, stack-in-card, layout-card and card-mod's mod-card.
    Unknown custom cards fall back to a plain view of their entities, or a small "not supported" label.
- **Actions:** `tap_action`, `hold_action` and `icon_tap_action` work: toggle, more-info (the app's detail view), perform-action/call-service,
  navigate (to other views or Bubble pop-ups) and confirmations.
- **HA details used:** display precision, the temperature unit and favorite cover positions come from HA's registries, as in HA itself.
- **Updates:**
  - States refresh every 30 s by default (Settings > Display > **Update every**).
  - Graphs refresh every 5 minutes and forecasts every 30 minutes.
  - The dashboard layout is re-read on open and every 10 minutes, so edits in HA appear on their own.
  - The last copy is kept, so the tablet still shows the layout if HA is down when it starts.

**What can't match exactly:**
- The look is black and white, with the system font. Colors, themes and animations are not reproduced, and `card_mod` styling mostly isn't either, with these exceptions:
  - Sensor cards follow card_mod font sizes and centering.
  - Every card follows the `ha-card` background, border and border-radius.
  - Markdown cards follow simple CSS rules for `h1`–`h6`, `p`, `table`, `tr`, `th` and `td`, including `:nth-child(n)`, `:first-child` and `:last-child`: color, font-size, font-weight, monospace, text-align, text-transform, width %, padding, margin, background and solid/double/dashed/dotted borders.
  The e-ink panel shows card_mod colors as shades of gray.
- Cards that need a full web browser don't work: maps, iframes, energy, calendar, to-do, logbook, and custom cards' JavaScript (`[[[ ... ]]]` templates in button-card).
- Rendering Jinja templates uses HA's `/api/template` endpoint, which needs an **admin** user's token. With a non-admin token, template text stays empty.
- A clock card with `show_seconds: true` redraws its digits every second. That works on most e-ink screens, but turn seconds off in HA if yours flickers.

If HA says the dashboard is **auto-generated**, the app can't copy it, because HA builds that layout on the fly.
This is the case for the default "Overview" until you edit it.
In HA, open that dashboard, click the pencil (Edit dashboard) and choose **Take control**. Or make a new dashboard just for the tablet.
A dedicated dashboard is a good idea anyway: a few cards with large, important entities read best on e-ink.

### Several dashboards

Tick several dashboards in **Choose dashboards**. They are kept in the order HA's sidebar lists them.

- **Volume Down** shows the next dashboard and **Volume Up** the previous one. It wraps around at the ends.
  Page-turn buttons that send Page Up/Down keys work the same way.
- The current dashboard's name is shown at the left of the top bar. Tap it to pick one from a list.
- The tablet's **battery** is shown under the clock: its level as a filled battery and a percentage, with a bolt while charging.
  It's read once a minute with the clock, so it's also in the sleep picture.
- The app reopens on the dashboard you last looked at.
- With a single dashboard that has several views, the volume buttons switch views instead.
  In the entity-list mode they turn pages.
  When there's nothing to switch, they change the volume as usual.
- Each dashboard is saved on the tablet, so switching is instant. A fresh copy is then fetched from HA.

### Front light and tablet settings

The top bar has two buttons for the tablet itself:

- **Bulb:** switches the front light between **low** and **off**.
  The icon shows the current state, crossed out when off.
  Choose how bright "low" is in Settings > Power > **Front light when on**: tap - or + to change it in 1% steps, from 1% to 50% (default 1%).
  Each tap changes the light right away, so you can find the dimmest level that still glows.
  On the Fidibook (Rockchip `rk28_bl` light, inverted driver scale), 1% still glows.
  To see what the driver actually received, run `adb shell cat /sys/class/backlight/rk28_bl/brightness`. It reads 255 minus the level.
- **Phone with a gear:** opens Android's own Settings (Wi-Fi, sleep, brightness...). Press Back to return.

How the light is switched:
- The app sets Android's system brightness, using the `WRITE_SETTINGS` permission (Onyx documents the same permission for its front-light control).
  The setting stays after you leave the app.
- When turning the light off, it also sets the app window's brightness to 0, which takes effect immediately.
  When turning it on, the window goes back to following the system level.
- If the tablet lets apps write the light's driver file, it writes that too.

Whether "off" is *fully* dark depends on the tablet's firmware. E-ink firmwares (Onyx included) usually switch the light off at 0, but stock Android keeps a faint minimum.
If your tablet refuses the change, the app says so, and the light then only changes while the app is open.

### Dashboard as screensaver

Settings > Power > **Keep screen on** has three choices: **Never**, **On charger** (default) and **Always**.
With "On charger", the tablet doesn't sleep while charging with the dashboard open: the live, updating dashboard is the screensaver.
On battery it sleeps normally to save power.
Android 4.2's own Daydream screensaver also only runs while charging, so this covers the same case more simply.

**Sleep on battery after** (Settings > Power: Never, 1, 5 or 15 min) puts the tablet to sleep after that long
without a touch, while on battery. It's the biggest battery saver: Android can't suspend the processor while the screen is
on, so an awake tablet drains even with the light off and nothing changing. Measured on a Fidibook, the dashboard kept awake
on battery used about 7.5% an hour (empty in about 13 hours), with the app itself using almost no CPU. It works even when
"Keep screen on" is Always or the tablet's own screen timeout is "never", and it never applies on the charger.
With **Dashboard as sleep picture** on, the dashboard stays on the e-ink while the tablet sleeps. Choosing a time asks once
for the same "Lock the screen" permission as the option below.

On battery the tablet sleeps and shows its sleep picture. On Boyue-based tablets (such as the Fidibook), turn on Settings > Sleep >
**Dashboard as sleep picture**. While the dashboard is open, the app saves what's on screen as the sleep picture (a few seconds
after it changes, at most every 30 s), so the sleeping tablet shows the dashboard as it last looked.
- The tablet's own **DreamSetting** service re-saves its picture each time the screen turns on. The app watches the file,
  and whenever something else writes it, puts the latest dashboard snapshot back within a second (even while the screen is off).
- **Shows:** below the option, choose what the picture shows. The default is "What's on screen". You can also pick any view of
  your chosen dashboards, for example "Overview › Gauges". That view is drawn off-screen, so the sleep picture can differ from what you were looking at.
- **While the screen is off**, the app wakes the processor (not the screen) once a minute, fetches fresh values, and redraws the picture,
  including the clock and battery in its top bar. **Update the sleep picture every** (1, 2, 5 or 15 min) makes that less often,
  which saves battery; the clock in the picture then shows the time of the last update. Each wake-up starts only as early
  before the minute as fetching has recently taken (2.5 to 10 s), so the processor is awake as briefly as possible.
  The Fidibook's firmware only draws its sleep picture as it falls asleep, so on its own the new picture shows only at the next sleep.
- **Show each update while asleep** (below "Shows:") fixes that: after each redraw the app wakes the tablet for about 2 seconds,
  with the front light held off, and puts it straight back to sleep, so the firmware draws the new picture. The screen flashes
  twice per update and the battery runs down faster. This only happens while "Dashboard as sleep picture" is on; when you wake the
  tablet yourself, the light is back to your own level and the wake-ups stop until it sleeps again.
  Turning the option on asks once for Android's "device administrator" permission (only "Lock the screen"), which an app needs to
  turn the screen off. While it's granted, Android won't uninstall the app: switch the option OFF, set "Sleep on battery after"
  to Never, and Save first (that hands the permission back), or remove it under Android Settings > Security > Device administrators.
- **Wi-Fi while asleep:** the app holds a Wi-Fi lock for as long as it runs. The Fidibook's firmware switches Wi-Fi off
  (and unloads its driver) whenever the screen is off and no app holds one, whatever the Wi-Fi sleep setting says, and
  then needs 5 to 25 s after a wake-up to reconnect. Keep the app running (e.g. as the home screen) to avoid that.
  Before each update it waits up to 20 s for the connection, asking Wi-Fi to reconnect if needed. Android's own
  Wi-Fi › Advanced › **Keep Wi-Fi on during sleep** should be set to **Always**. If it isn't, Settings shows a note with
  a button that opens that screen.
- Turning the option off puts the tablet's original picture back.
- How it works: Boyue's firmware shows `/data/misc/standby.png` while asleep. Its DreamSetting app writes that file as a
  1024×758 PNG (portrait picture rotated 90°) and makes it writable by all apps; this app writes the same format there.

### App drawer

Settings › **Apps** › **Show an app drawer** adds a page with the apps you pick under **Choose apps**, shown as big
tiles. **Choose apps** lists every app a page at a time: tap a row to switch it ON or OFF, and use **Next ›** /
**‹ Previous** or the volume keys to turn pages. Tap a tile in the drawer to open that app.

- **Opening it:** the **apps button** (a grid of squares) right after the clock in the top bar. The Chosen entities
  layout has the same button in its header. The volume keys don't go to the drawer: they keep switching dashboards.
- **Leaving it:** Back, the dashboard button in the drawer's top bar, or tap **Apps** there and pick a dashboard.
- **Its top bar:** the clock, the front light, Android settings, back to the dashboard, and this app's Settings.

Handy together with **Use as home screen**: the tablet then boots into the dashboard, and your other apps are one tap
away.

### Use it as the tablet's home screen (kiosk mode)

In Settings > Apps, switch **Use as home screen** ON and Save. Then press the tablet's Home button and choose **E-Ink HA** > **Always**.
To undo this, switch it OFF. Or go to Android Settings > Apps > E-Ink HA > **Clear defaults**.

## Notes and troubleshooting

- **Refreshes use one request.** Each refresh fetches every entity on screen and renders every card template in a
  single template request. This needs a token from an HA admin user, as templates always do. If HA refuses it, or one
  template in it fails, the app falls back to one request per item for 10 minutes and then tries again.

- **Use `http://` with the local IP address.**
  Android 4.2 has outdated root certificates and old TLS ciphers.
  So `https://` addresses usually fail, including Nabu Casa, DuckDNS and Let's Encrypt.
  The app turns on TLS 1.1/1.2 where the tablet supports it.
  For a self-signed certificate on your own network, there is an opt-in "Accept any HTTPS certificate" setting.
  It is insecure, so only use it on a network you trust.
- **"Offline: cannot connect":** check that the tablet is on the same Wi-Fi network and that the URL includes the port (`:8123`).
- **"invalid access token":** create a new long-lived token and send it again.
- **More than 25 entities:** the app then fetches all states in one request instead of one request per entity.
  That is slower on very large installs, so keep the dashboard focused.
- **Ghosting:** set Screen > "Full refresh against ghosting" to 15 or 30 minutes.
- **Icons:** Material Design Icons by Pictogrammers (Apache-2.0), drawn from vector paths so they work on Android 4.2.
  The license is in `app/src/main/assets/mdi-LICENSE.txt`. To update them, run `tools/make_icons.py` on a newer `@mdi/js` package.

## Project layout

```
app/src/main/AndroidManifest.xml
app/src/main/java/org/einkdash/ha/
  DashboardActivity.java   main screen: polling, service calls; entity-list mode (tile pages)
  LovelaceScreen.java      dashboard mode: top bar, view tabs, actions, Bubble pop-ups, templates/history/forecast fetching
  LvLayout.java            sections grid (12 columns), masonry/panel/sidebar views, view badges
  Cards.java               HA's built-in cards
  Features.java            tile features (toggle, sliders, target temperature, modes...)
  CustomCards.java, Bubble.java  Mushroom, Bubble Card, button-card, mini-graph-card, auto-entities...
  Lovelace.java, Lv.java   imported dashboard + registry details; shared helpers (conditions, names, grid options)
  Widgets.java, Icons.java, SvgPath.java  icons, sliders, graphs, gauge, analog clock (all custom-drawn)
  Tile.java                one tile; redraws only when its text changes
  DetailDialog.java        long-press view with attributes and domain controls
  SettingsActivity.java    settings screen, built in code for small e-ink screens (accepts url/token from adb)
  Forms.java               its tap-only controls: segmented choices, ON/OFF rows, - / + steppers, boxed fields
  EntityPickerActivity.java  choose and order entities
  Board.java               entity-list mode: the chosen entities
  HaSocket.java            minimal WebSocket client (login, dashboards, registries, forecasts)
  HaClient.java, Tls.java  REST API client (HttpURLConnection, org.json; no libraries)
  Fmt.java                 state formatting and tap behaviour per domain
  FrontLight.java          front light low/off (system brightness, window brightness, writable /sys files)
  SleepPicture.java        dashboard snapshot as the Boyue sleep picture (/data/misc/standby.png)
  SleepAlarm.java          once-a-minute wake-up (processor only) to refresh the sleep picture while the screen is off
  SleepWake.java           brief screen wake-up, light off, so the firmware draws the new sleep picture
  AppDrawerActivity.java   the in-app app drawer (apps chosen in Settings)
  SleepWifi.java           keeps Wi-Fi on while asleep and waits for it before each update
  SleepAdmin.java          device admin ("Lock the screen" only), to put the tablet back to sleep
  Entity.java, Prefs.java, Ui.java
app/src/main/res/          layouts, black/white drawables
build.sh                   aapt2 + javac + d8 + apksigner build
tools/make_icon.py         generates the launcher icon PNGs
tools/make_icons.py        converts @mdi/js into app/src/main/assets/mdi.txt
```

The app targets API 17 (Android 4.2) with no support libraries.
`build.sh` compiles against `platforms/android-17` when it is installed. That turns any accidental use of a newer API into a compile error.
