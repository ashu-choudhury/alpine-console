package dev.fingerpoint.probe;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.graphics.Bitmap;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.accessibility.AccessibilityEvent;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * The whole screen reader in one service.
 *
 * It takes the screenshot, receives the touch, crops, asks the model and speaks. It never
 * reads a node, never asks for a role, never looks at the tree: the accessibility framework
 * is used for input and for the screen image only.
 *
 * Thermal rules, in order of how much they matter:
 *  - inference only when the finger has stopped, or on lift, never while it moves
 *  - one screenshot per gesture, then crop from that cached frame
 *  - description cached per region for the life of the frame
 *  - a frame that has not changed costs nothing at all
 *
 * Change detection is the frame hash alone. Accessibility events were tried and removed:
 * a content-changed event says a window changed, not that a pixel inside a game did, and
 * for the apps this exists to serve it fires never or uselessly.
 */
public class ProbeService extends AccessibilityService {

    /** Floor between model calls. Rapid touches coalesce instead of queueing up work. */
    private static final long MIN_INFER_INTERVAL_MS = 600;
    static final String TAG = "Fingerpoint";

    /** Finger must be still this long before we spend a model call. */
    static final long SETTLE_MS = 280;
    /** Frames older than this are refreshed before a description. */
    static final long FRAME_MAX_AGE_MS = 1500;

    private static volatile ProbeService INSTANCE;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor();
    private final ExecutorService shots = Executors.newSingleThreadExecutor();
    private final RegionCache cache = new RegionCache(80);
    private final Stats stats = new Stats();

    private Speaker speaker;
    private FrameGrab grab;
    private Engine engine;

    private volatile float fx = -1, fy = -1;
    private volatile boolean busy;
    private volatile boolean pending;
    private volatile float pendX, pendY;
    private volatile Runnable pendDone;
    private volatile boolean forceCapture = true;
    private Runnable settleTask;
    private long lastInferAt;
    private int coalesced;
    private boolean inspectMode = true;

    // self test state
    private int testIndex, testTotal;
    private Consumer<String> testDone;

    public static ProbeService get() { return INSTANCE; }

    @Override
    public void onServiceConnected() {
        INSTANCE = this;
        speaker = new Speaker(this);
        grab = new FrameGrab(this, shots);
        applyServiceInfo();
        buildEngine();
        Log.i(TAG, "connected, engine=" + (engine == null ? "none" : engine.name()));
    }

    private void applyServiceInfo() {
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) return;
            info.flags |= AccessibilityServiceInfo.FLAG_SEND_MOTION_EVENTS;
            if (inspectMode) {
                info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
            } else {
                info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE;
            }
            if (Build.VERSION.SDK_INT >= 34) {
                try {
                    info.setMotionEventSources(InputDevice.SOURCE_TOUCHSCREEN);
                } catch (Throwable ignored) {
                }
            }
            setServiceInfo(info);
        } catch (Throwable t) {
            Log.w(TAG, "service info update failed", t);
        }
    }

    /** Turning reading off gives the game its single taps back. */
    public void setInspectMode(boolean on) {
        inspectMode = on;
        applyServiceInfo();
        if (!on) {
            cancelSettle();
            pending = false;
            pendDone = null;
            cache.clear();
            if (engine instanceof CactusEngine) ((CactusEngine) engine).unload();
        }
        if (speaker != null) speaker.say(on ? "Reading on." : "Reading paused. Single taps work normally.");
    }

    public boolean isInspectMode() { return inspectMode; }

    private void buildEngine() {
        // Cactus init hits the network and the disk, so it never runs on the main thread.
        bg.execute(() -> {
            final CactusEngine c = new CactusEngine(this);
            c.start();
            final boolean ok = c.ready();
            final String err = c.lastError();
            ui.post(() -> {
                engine = ok ? c : new PixelEngine();
                if (speaker != null) {
                    speaker.say(ok
                            ? "Fingerpoint ready. Mirage."
                            : "Fingerpoint ready, but Mirage is not available"
                              + (err == null ? "" : ": " + err) + ". Reading pixel summaries instead.");
                }
            });
        });
    }

    /** Download and load the model. Spoken progress, because he cannot read a spinner. */
    public void prepareModel(final Consumer<String> cb) {
        if (speaker != null) speaker.say("Preparing Mirage. This downloads about twenty megabytes.");
        bg.execute(() -> {
            final CactusEngine c = new CactusEngine(this);
            c.start();
            final boolean ok = c.ready();
            final String err = c.lastError();
            ui.post(() -> {
                if (ok) {
                    engine = c;
                    cache.clear();
                }
                String msg = ok ? "Mirage ready." : "Mirage not ready. " + (err == null ? "Unknown reason." : err);
                speak(msg);
                if (cb != null) cb.accept(msg);
            });
        });
    }

    public String engineName() {
        return engine == null ? "no engine" : engine.name();
    }

    public void reloadEngine() {
        if (engine != null) engine.stop();
        buildEngine();
        cache.clear();
        if (speaker != null) speaker.say("Engine reloaded. " + engineName() + ".");
    }

    /** Required by the framework. Nothing here reads the event: change detection is the
     *  frame hash, and that is the only mechanism. */
    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override
    public void onInterrupt() {}

    @Override
    public void onMotionEvent(MotionEvent event) {
        float x = event.getX();
        float y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                fx = x; fy = y;
                forceCapture = true;
                cancelSettle();
                // Grab a frame now so it is ready when the finger stops.
                ensureFrame(null);
                break;
            case MotionEvent.ACTION_MOVE:
                fx = x; fy = y;
                scheduleSettle();
                break;
            case MotionEvent.ACTION_UP:
                fx = x; fy = y;
                cancelSettle();
                requestDescribe(x, y, null);
                break;
            case MotionEvent.ACTION_CANCEL:
                cancelSettle();
                break;
            default:
                break;
        }
    }

    private void scheduleSettle() {
        cancelSettle();
        settleTask = () -> requestDescribe(fx, fy, null);
        ui.postDelayed(settleTask, SETTLE_MS);
    }

    private void cancelSettle() {
        if (settleTask != null) {
            ui.removeCallbacks(settleTask);
            settleTask = null;
        }
    }

    private void ensureFrame(final FrameGrab.Callback cb) {
        Bitmap f = grab.frame();
        boolean stale = f == null
                || forceCapture
                || (SystemClock.uptimeMillis() - grab.frameTimestamp() / 1_000_000L) > FRAME_MAX_AGE_MS;
        if (!stale) {
            if (cb != null) cb.onFrame(f, 0);
            return;
        }
        long t0 = SystemClock.uptimeMillis();
        grab.capture((frame, err) -> {
            stats.recordCapture(SystemClock.uptimeMillis() - t0);
            if (frame != null) forceCapture = false;
            if (cb != null) cb.onFrame(frame, err);
        });
    }

    private void requestDescribe(final float x, final float y, final Runnable onDone) {
        if (engine == null) { if (onDone != null) onDone.run(); return; }
        if (busy) {
            if (!pending) stats.coalesced++;
            pending = true; pendX = x; pendY = y; pendDone = onDone;
            return;
        }
        long since = SystemClock.uptimeMillis() - lastInferAt;
        if (since < MIN_INFER_INTERVAL_MS) {
            stats.coalesced++;
            ui.postDelayed(() -> requestDescribe(x, y, onDone), MIN_INFER_INTERVAL_MS - since);
            return;
        }
        ensureFrame((frame, err) -> {
            if (frame == null) {
                speak(captureError(err));
                if (onDone != null) onDone.run();
                return;
            }
            runDescribe(x, y, onDone);
        });
    }

    private void runDescribe(final float x, final float y, final Runnable onDone) {
        final long hash = grab.frameHash();
        final String key = RegionCache.key(hash, x, y);
        String hit = cache.get(key);
        if (hit != null) {
            stats.cacheHits++;
            speak(hit);
            if (onDone != null) onDone.run();
            return;
        }
        final Bitmap crop = grab.crop(x, y, Prefs.cropWidthPx(this), Prefs.cropHeightPx(this));
        if (crop == null) {
            if (onDone != null) onDone.run();
            return;
        }
        busy = true;
        lastInferAt = SystemClock.uptimeMillis();
        bg.execute(() -> {
            long t0 = SystemClock.uptimeMillis();
            String out = engine.describe(crop);
            long ms = SystemClock.uptimeMillis() - t0;
            crop.recycle();
            stats.recordInference(ms, out != null);
            ui.post(() -> {
                busy = false;
                if (plausible(out)) {
                    cache.put(key, out);
                    speak(out);
                } else {
                    stats.failures++;
                    if (engine instanceof CactusEngine && !engine.ready()) {
                        speak(((CactusEngine) engine).spokenState());
                    } else {
                        speak("Nothing recognisable there.");
                    }
                }
                if (onDone != null) onDone.run();
                if (pending) {
                    pending = false;
                    Runnable d = pendDone;
                    pendDone = null;
                    requestDescribe(pendX, pendY, d);
                }
            });
        });
    }

    private String captureError(int code) {
        if (code == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW)
            return "The screen is locked or protected, so I cannot read it.";
        if (code == ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS)
            return "I lost permission to read the screen. Turn the screen reader back on in settings.";
        if (code == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT)
            return "Too soon. Try again.";
        if (code == ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY)
            return "The screen is not available right now.";
        return "I could not capture the screen.";
    }

    /** Reject empty, punctuation-only and degenerate output rather than speaking it. */
    static boolean plausible(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.length() < 3) return false;
        boolean hasLetter = false;
        for (int i = 0; i < t.length(); i++) if (Character.isLetter(t.charAt(i))) { hasLetter = true; break; }
        if (!hasLetter) return false;
        char first = t.charAt(0);
        int same = 0;
        for (int i = 0; i < t.length(); i++) if (t.charAt(i) == first) same++;
        return same < t.length() * 0.6;
    }

    private void speak(String text) {
        if (speaker != null) speaker.say(text);
    }

    public void describeCenter() {
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;
        requestDescribe(w / 2f, h / 2f, null);
    }

    /** Nine points across the screen, to measure latency, cache hits and heat in one go. */
    public void selfTest(Consumer<String> done) {
        if (busy) { done.accept("busy"); return; }
        stats.reset();
        stats.engineState = engineName();
        cache.clear();
        testIndex = 0;
        testTotal = 9;
        testDone = done;
        speak("Self test starting.");
        stepTest();
    }

    private void stepTest() {
        if (testIndex >= testTotal) {
            Consumer<String> d = testDone;
            testDone = null;
            if (d != null) d.accept(stats.summary());
            return;
        }
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;
        int col = testIndex % 3;
        int row = testIndex / 3;
        float x = w * (0.2f + 0.3f * col);
        float y = h * (0.2f + 0.3f * row);
        requestDescribe(x, y, () -> {
            testIndex++;
            ui.postDelayed(this::stepTest, 300);
        });
    }

    public Stats stats() { return stats; }

    @Override
    public boolean onUnbind(Intent intent) {
        shutdown();
        return super.onUnbind(intent);
    }

    private void shutdown() {
        cancelSettle();
        pending = false;
        pendDone = null;
        if (engine != null) engine.stop();
        if (speaker != null) speaker.shutdown();
        bg.shutdownNow();
        shots.shutdownNow();
    }

    public void onDestroy() {
        INSTANCE = null;
        shutdown();
        super.onDestroy();
    }

    /** Counters and timings, so the phone's own behaviour can be reported instead of guessed. */
    public static final class Stats {
        public int describes, cacheHits, inferences, failures;
        public String engineState = "unknown";
        public int coalesced;
        public long lastInferMs, totalInferMs, maxInferMs, totalCaptureMs;
        public int captures;

        synchronized void recordInference(long ms, boolean ok) {
            describes++;
            if (ok) {
                inferences++;
                lastInferMs = ms;
                totalInferMs += ms;
                if (ms > maxInferMs) maxInferMs = ms;
            }
        }

        synchronized void recordCapture(long ms) {
            captures++;
            totalCaptureMs += ms;
        }

        synchronized void reset() {
            describes = cacheHits = inferences = failures = 0;
            lastInferMs = totalInferMs = maxInferMs = totalCaptureMs = 0;
            captures = 0;
            coalesced = 0;
            engineState = "unknown";
        }

        public synchronized String summary() {
            long used = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024);
            long avg = inferences > 0 ? totalInferMs / inferences : 0;
            long avgCap = captures > 0 ? totalCaptureMs / captures : 0;
            return "engine " + engineState + ". "
                    + "captures " + captures + ". "
                    + "points " + describes
                    + ", model calls " + inferences
                    + ", failures " + failures
                    + ", cache hits " + cacheHits
                    + ", coalesced " + coalesced
                    + ", average model " + avg + " ms"
                    + ", worst " + maxInferMs + " ms"
                    + ", average capture " + avgCap + " ms"
                    + ", memory " + used + " MB";
        }
    }
}
