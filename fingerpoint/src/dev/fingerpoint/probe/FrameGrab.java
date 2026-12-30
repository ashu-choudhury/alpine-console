package dev.fingerpoint.probe;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.graphics.ColorSpace;
import android.hardware.HardwareBuffer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;

import java.util.concurrent.ExecutorService;

/**
 * Owns the pixels. Screenshots come from the accessibility service, never MediaProjection,
 * so there is no consent dialog. Android rate limits those requests, so a frame is captured
 * once and then cropped repeatedly: the limit applies per capture, not per crop.
 */
public final class FrameGrab {
    private static final String TAG = "Fingerpoint";
    /** Gap enforced between captures. The platform rejects requests that come faster. */
    static final long MIN_INTERVAL_MS = 420;

    public interface Callback {
        /** frame is null on failure; errorCode is the platform error or 0. */
        void onFrame(Bitmap frame, int errorCode);
    }

    private final AccessibilityService svc;
    private final ExecutorService shotExecutor;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private volatile Bitmap frame;
    private volatile long frameTimestamp;
    private volatile long frameHash;
    private volatile long lastShotAt;
    private volatile int lastError;

    public FrameGrab(AccessibilityService svc, ExecutorService shotExecutor) {
        this.svc = svc;
        this.shotExecutor = shotExecutor;
    }

    public Bitmap frame() { return frame; }
    public long frameHash() { return frameHash; }
    public long frameTimestamp() { return frameTimestamp; }
    public int lastError() { return lastError; }

    public void invalidate() { frameHash = 0; }

    /** Capture, respecting the platform interval. cb always fires on the main thread. */
    public void capture(final Callback cb) {
        long now = SystemClock.uptimeMillis();
        long wait = MIN_INTERVAL_MS - (now - lastShotAt);
        if (wait > 0) {
            handler.postDelayed(() -> capture(cb), wait);
            return;
        }
        lastShotAt = now;
        try {
            svc.takeScreenshot(Display.DEFAULT_DISPLAY, shotExecutor,
                    new AccessibilityService.TakeScreenshotCallback() {
                @Override
                public void onSuccess(AccessibilityService.ScreenshotResult result) {
                    HardwareBuffer hb = result.getHardwareBuffer();
                    Bitmap soft = null;
                    try {
                        Bitmap hw = Bitmap.wrapHardwareBuffer(hb, result.getColorSpace());
                        if (hw != null) soft = hw.copy(Bitmap.Config.ARGB_8888, false);
                    } catch (Throwable t) {
                        Log.w(TAG, "wrap failed", t);
                    } finally {
                        try { hb.close(); } catch (Throwable ignored) {}
                    }
                    if (soft == null) {
                        lastError = -1;
                        cb.onFrame(null, -1);
                        return;
                    }
                    frame = soft;
                    frameTimestamp = result.getTimestamp();
                    frameHash = hashOf(soft);
                    lastError = 0;
                    cb.onFrame(soft, 0);
                }

                @Override
                public void onFailure(int errorCode) {
                    lastError = errorCode;
                    if (errorCode == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                        // We asked too soon. Wait out the interval rather than hammering it.
                        lastShotAt = SystemClock.uptimeMillis();
                        handler.postDelayed(() -> capture(cb), MIN_INTERVAL_MS);
                        return;
                    }
                    Log.w(TAG, "screenshot failed: " + errorCode);
                    cb.onFrame(null, errorCode);
                }
            });
        } catch (Throwable t) {
            Log.w(TAG, "takeScreenshot threw", t);
            lastError = -2;
            cb.onFrame(null, -2);
        }
    }

    /** Crop around a screen point, clamped to the frame. Returns null if there is no frame. */
    public Bitmap crop(float cx, float cy, int w, int h) {
        Bitmap f = frame;
        if (f == null) return null;
        int fw = f.getWidth(), fh = f.getHeight();
        int x = (int) (cx - w / 2f);
        int y = (int) (cy - h / 2f);
        if (x < 0) x = 0;
        if (y < 0) y = 0;
        if (x + w > fw) x = Math.max(0, fw - w);
        if (y + h > fh) y = Math.max(0, fh - h);
        int cw = Math.min(w, fw - x);
        int ch = Math.min(h, fh - y);
        if (cw < 8 || ch < 8) return null;
        try {
            return Bitmap.createBitmap(f, x, y, cw, ch);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Cheap dirty check: 32x32 grey average hash. A few microseconds against seconds of
     * inference, so it is always worth doing rather than trusting the accessibility events,
     * which games do not send.
     */
    public static long hashOf(Bitmap src) {
        try {
            Bitmap small = Bitmap.createScaledBitmap(src, 32, 32, true);
            int[] px = new int[32 * 32];
            small.getPixels(px, 0, 32, 0, 0, 32, 32);
            if (small != src) small.recycle();
            long sum = 0;
            int[] grey = new int[px.length];
            for (int i = 0; i < px.length; i++) {
                int p = px[i];
                int g = (((p >> 16) & 0xff) * 77 + ((p >> 8) & 0xff) * 150 + (p & 0xff) * 29) >> 8;
                grey[i] = g;
                sum += g;
            }
            long mean = sum / px.length;
            long hash = 0L;
            for (int i = 0; i < 64; i++) {
                if (grey[i] > mean) hash |= (1L << i);
            }
            return hash;
        } catch (Throwable t) {
            return 0L;
        }
    }
}
