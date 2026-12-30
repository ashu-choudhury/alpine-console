package dev.fingerpoint.probe;

import android.content.Context;
import android.content.SharedPreferences;

/** Settings that survive a restart. Model handling lives in CactusEngine now. */
public final class Prefs {
    private static final String FILE = "fingerpoint";

    private Prefs() {}

    public static SharedPreferences get(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static float rate(Context c) {
        return get(c).getFloat("rate", 1.15f);
    }

    public static void setRate(Context c, float r) {
        get(c).edit().putFloat("rate", r).apply();
    }

    /** Crop around the finger. Tight crops are the biggest lever on both heat and latency. */
    public static int cropWidthPx(Context c) {
        return get(c).getInt("crop_w", 420);
    }

    public static int cropHeightPx(Context c) {
        return get(c).getInt("crop_h", 260);
    }

    public static int threads(Context c) {
        int n = Runtime.getRuntime().availableProcessors();
        return Math.max(2, Math.min(4, n - 1));
    }
}
