package dev.fingerpoint.probe;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.File;

/** Small settings store: which model, how fast to speak, how big a crop. */
public final class Prefs {
    private static final String FILE = "fingerpoint";
    public static final String MODEL_FAST = "256m";
    public static final String MODEL_ACCURATE = "500m";

    private Prefs() {}

    public static SharedPreferences get(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static String model(Context c) {
        return get(c).getString("model", MODEL_FAST);
    }

    public static void setModel(Context c, String id) {
        get(c).edit().putString("model", id).apply();
    }

    public static float rate(Context c) {
        return get(c).getFloat("rate", 1.15f);
    }

    public static void setRate(Context c, float r) {
        get(c).edit().putFloat("rate", r).apply();
    }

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

    public static File modelDir(Context c) {
        File d = new File(c.getExternalFilesDir(null), "models");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** File names and download URLs for each model choice. */
    public static String[] files(Context c, String id) {
        File d = modelDir(c);
        if (MODEL_ACCURATE.equals(id)) {
            return new String[]{
                    new File(d, "smolvlm-500m-q8.gguf").getAbsolutePath(),
                    new File(d, "mmproj-500m-q8.gguf").getAbsolutePath()
            };
        }
        return new String[]{
                new File(d, "smolvlm-256m-q8.gguf").getAbsolutePath(),
                new File(d, "mmproj-256m-q8.gguf").getAbsolutePath()
        };
    }

    public static String[] urls(String id) {
        if (MODEL_ACCURATE.equals(id)) {
            return new String[]{
                    "https://huggingface.co/ggml-org/SmolVLM-500M-Instruct-GGUF/resolve/main/SmolVLM-500M-Instruct-Q8_0.gguf",
                    "https://huggingface.co/ggml-org/SmolVLM-500M-Instruct-GGUF/resolve/main/mmproj-SmolVLM-500M-Instruct-Q8_0.gguf"
            };
        }
        return new String[]{
                "https://huggingface.co/ggml-org/SmolVLM-256M-Instruct-GGUF/resolve/main/SmolVLM-256M-Instruct-Q8_0.gguf",
                "https://huggingface.co/ggml-org/SmolVLM-256M-Instruct-GGUF/resolve/main/mmproj-SmolVLM-256M-Instruct-Q8_0.gguf"
        };
    }

    public static long[] sizes(String id) {
        if (MODEL_ACCURATE.equals(id)) return new long[]{436806912L, 108783360L};
        return new long[]{175054528L, 103769856L};
    }

    public static boolean modelsPresent(Context c) {
        for (String f : files(c, model(c))) {
            File file = new File(f);
            if (!file.exists() || file.length() < 1024 * 1024) return false;
        }
        return true;
    }
}
