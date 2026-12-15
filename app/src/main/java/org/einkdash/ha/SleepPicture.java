package org.einkdash.ha;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.FileObserver;
import android.view.View;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Makes the dashboard the tablet's sleep picture on Boyue (Boeye) firmware, e.g. the Fidibook.
 *
 * Read from Boyue's own DreamSetting app (com.boyue.dreamsetting, ScreenService): the firmware shows
 * /data/misc/standby.png while asleep. DreamSetting writes it as a 1024x758 PNG (white background,
 * the portrait picture fitted and rotated 90 degrees into the panel's landscape layout) and makes it
 * world-writable (chmod 666), so this app can overwrite it. The original is /system/media/standby.png.
 *
 * DreamSetting re-saves its selected picture each time the screen turns on, which would undo ours.
 * So the file is watched: whenever its contents differ from our latest snapshot, ours is put back.
 * (Comparing contents, not timing: a write of theirs right after one of ours must not be missed,
 * and a half-written file, which the firmware shows as black, must be caught.)
 */
final class SleepPicture {
    static final File TARGET = new File("/data/misc/standby.png");
    static final File ORIGINAL = new File("/system/media/standby.png");
    private static final int W = 1024, H = 758;

    private static byte[] latest;           // last snapshot, PNG bytes
    private static File copy;               // the same, in our own storage (survives a restart)
    private static final Object IO = new Object(); // one writer at a time (ours)
    private static volatile long lastForeign; // when something else last wrote the file
    private static FileObserver watcher;    // static: must stay referenced to keep watching
    private static volatile boolean enabled;

    private SleepPicture() {}

    /** True on firmware with a writable sleep picture. */
    static boolean supported() {
        return TARGET.isFile() && TARGET.canWrite();
    }

    /** Turns guarding on or off. While on, any other write to the sleep picture is replaced by ours. */
    static synchronized void enable(Context c, boolean on) {
        enabled = on;
        if (copy == null) copy = new File(c.getFilesDir(), "sleep_picture.png");
        if (on && latest == null && copy.isFile()) latest = readAll(copy);
        if (on && watcher == null && supported()) {
            watcher = new FileObserver(TARGET.getPath(), FileObserver.CLOSE_WRITE | FileObserver.MODIFY) {
                public void onEvent(int event, String path) {
                    if ((event & FileObserver.MODIFY) != 0) {
                        if (!ownWrite) lastForeign = System.currentTimeMillis(); // someone is writing right now
                        return;
                    }
                    onTargetWritten();
                }
            };
            watcher.startWatching();
        } else if (!on && watcher != null) {
            watcher.stopWatching();
            watcher = null;
        }
    }

    private static volatile boolean ownWrite;

    /** The file was written: unless it now holds our picture, put ours back (on the watcher's thread). */
    private static void onTargetWritten() {
        if (!enabled || latest == null || ownWrite) return;
        try {
            Thread.sleep(300); // let the other writer finish (it chmods after writing)
        } catch (InterruptedException ignored) {}
        ensure();
    }

    /** When something other than this app last wrote the picture (0 = not since start). */
    static long lastForeignWrite() { return lastForeign; }

    /**
     * Makes sure the file holds our latest picture, rewriting it if not (checked by reading it back).
     * Returns true if it does now. Off the UI thread.
     */
    static boolean ensure() {
        byte[] png;
        synchronized (SleepPicture.class) {
            png = latest;
        }
        if (png == null || !supported()) return false;
        synchronized (IO) {
            for (int attempt = 0; attempt < 3; attempt++) {
                byte[] now = readAll(TARGET);
                if (now != null && java.util.Arrays.equals(now, png)) return true;
                writeOwn(png);
            }
            byte[] now = readAll(TARGET);
            return now != null && java.util.Arrays.equals(now, png);
        }
    }

    /** Draws what is on screen now into a bitmap in the sleep picture's layout. Call on the UI thread. */
    static Bitmap capture(Activity a, Overlay o) {
        View v = a.getWindow().getDecorView();
        return toPicture(v, v.getWidth(), v.getHeight(), rotation(a), o);
    }

    /** Draws extra things over the captured view (in its own coordinates), before rotation. */
    interface Overlay {
        void draw(Canvas c, View root);
    }

    /**
     * Lays out a view that isn't on screen (e.g. another dashboard view) at the screen's size and
     * draws it in the sleep picture's layout. Call on the UI thread.
     */
    static Bitmap render(Activity a, View v, Overlay o) {
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getMetrics(dm);
        int w = dm.widthPixels, h = dm.heightPixels;
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
        return toPicture(v, w, h, rotation(a), o);
    }

    /**
     * The same off-screen view as render(), but upright at screen size (not turned for the sleep
     * file): shown on screen during the brief automatic wake-ups. Null if it can't be drawn.
     */
    static Bitmap renderUpright(Activity a, View v, Overlay o) {
        android.util.DisplayMetrics dm = new android.util.DisplayMetrics();
        a.getWindowManager().getDefaultDisplay().getMetrics(dm);
        int w = dm.widthPixels, h = dm.heightPixels;
        if (w <= 0 || h <= 0) return null;
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        v.layout(0, 0, w, h);
        Bitmap b;
        try {
            b = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        } catch (OutOfMemoryError e) {
            return null;
        }
        Canvas cv = new Canvas(b);
        cv.drawColor(Color.WHITE);
        v.draw(cv);
        if (o != null) o.draw(cv, v);
        return b;
    }

    private static int rotation(Activity a) {
        return a.getWindowManager().getDefaultDisplay().getRotation() * 90;
    }

    private static Bitmap toPicture(View v, int vw, int vh, int rotation, Overlay o) {
        if (vw <= 0 || vh <= 0) return null;
        Bitmap screen;
        try {
            screen = Bitmap.createBitmap(vw, vh, Bitmap.Config.RGB_565);
        } catch (OutOfMemoryError e) {
            return null;
        }
        Canvas sc = new Canvas(screen);
        sc.drawColor(Color.WHITE);
        v.draw(sc);
        if (o != null) o.draw(sc, v);

        // Portrait (Boyue's case): rotate 90 degrees. Other display rotations add their own angle.
        Matrix m = new Matrix();
        m.setRotate(90 + rotation);
        RectF r = new RectF(0, 0, vw, vh);
        m.mapRect(r);
        m.postTranslate(-r.left, -r.top);
        float s = Math.min(W / r.width(), H / r.height());
        m.postScale(s, s);
        m.postTranslate((W - r.width() * s) / 2f, (H - r.height() * s) / 2f);

        Bitmap out;
        try {
            out = Bitmap.createBitmap(W, H, Bitmap.Config.RGB_565);
        } catch (OutOfMemoryError e) {
            screen.recycle();
            return null;
        }
        Canvas oc = new Canvas(out);
        oc.drawColor(Color.WHITE);
        oc.drawBitmap(screen, m, new Paint(Paint.FILTER_BITMAP_FLAG));
        screen.recycle();
        return out;
    }

    /** Compresses and writes the picture, and remembers it for the watcher (slow: call off the UI thread). */
    static boolean write(Bitmap b) {
        if (b == null) return false;
        if (mostlyDark(b)) { // a black frame (e.g. caught mid anti-ghosting flash): keep the last picture
            b.recycle();
            return false;
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream(128 * 1024);
        boolean ok = b.compress(Bitmap.CompressFormat.PNG, 100, bos);
        b.recycle();
        if (!ok) return false;
        byte[] png = bos.toByteArray();
        File keep;
        synchronized (SleepPicture.class) {
            latest = png;
            keep = copy;
        }
        if (keep != null) writeFile(keep, png);
        return ensure();
    }

    /** Writes the last picture again if something else replaced it. Off the UI thread. */
    static void rewrite() { ensure(); }

    private static void writeOwn(byte[] png) {
        ownWrite = true;
        try {
            writeFile(TARGET, png);
        } finally {
            ownWrite = false;
        }
    }

    /** True if nearly all of the picture is dark: the dashboard is drawn on white, so that's a bad frame. */
    private static boolean mostlyDark(Bitmap b) {
        int dark = 0, n = 0;
        for (int y = 8; y < b.getHeight(); y += 24) {
            for (int x = 8; x < b.getWidth(); x += 24) {
                int c = b.getPixel(x, y);
                if (Color.red(c) + Color.green(c) + Color.blue(c) < 120) dark++;
                n++;
            }
        }
        return n > 0 && dark > n * 0.9f;
    }

    private static boolean writeFile(File f, byte[] data) {
        OutputStream os = null;
        try {
            os = new FileOutputStream(f); // truncates; the target is world-writable
            os.write(data);
            os.flush();
            return true;
        } catch (IOException e) {
            return false;
        } finally {
            if (os != null) try { os.close(); } catch (IOException ignored) {}
        }
    }

    private static byte[] readAll(File f) {
        InputStream in = null;
        try {
            in = new FileInputStream(f);
            ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.max(1024, f.length()));
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        } catch (IOException e) {
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) {}
        }
    }

    /** Stops guarding and puts the tablet's original sleep picture back. */
    static void restoreOriginal(Context c) {
        enable(c, false);
        if (!supported() || !ORIGINAL.isFile()) return;
        byte[] png = readAll(ORIGINAL);
        if (png != null) writeFile(TARGET, png);
    }
}
