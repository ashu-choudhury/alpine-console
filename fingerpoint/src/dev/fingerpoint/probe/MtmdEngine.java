package dev.fingerpoint.probe;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Runs SmolVLM through the llama.cpp Android binary that ships inside this APK.
 *
 * The binary lives in the app's native library directory, which is the only place Android
 * lets us execute from. The model is loaded fresh for each request and the process exits
 * immediately afterwards, so nothing is left running between touches: no background thread,
 * no warm weights, no idle battery drain. The cost is a model load per request.
 */
public final class MtmdEngine implements Engine {
    private static final String TAG = "Fingerpoint";

    private static final String PROMPT =
            "You are reading a small region of a phone screen for a blind user. "
            + "If there is text, read it exactly. Otherwise say in under 10 words what the object is. "
            + "Answer only, no preamble.";

    private final Context ctx;
    private final String cliPath;
    private final String modelPath;
    private final String mmprojPath;
    private final int threads;
    private final File jpg;
    private volatile boolean ready;

    public MtmdEngine(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        String libDir = ctx.getApplicationInfo().nativeLibraryDir;
        this.cliPath = libDir + "/libmtmdcli.so";
        String[] f = Prefs.files(ctx, Prefs.model(ctx));
        this.modelPath = f[0];
        this.mmprojPath = f[1];
        this.threads = Prefs.threads(ctx);
        this.jpg = new File(ctx.getCacheDir(), "fingerpoint-crop.jpg");
    }

    @Override public String name() { return "SmolVLM via llama.cpp"; }
    @Override public boolean ready() { return ready; }

    @Override
    public void start() {
        File cli = new File(cliPath);
        boolean ok = cli.exists();
        if (ok) cli.setExecutable(true, false);
        ok = ok && new File(modelPath).exists() && new File(mmprojPath).exists();
        if (!ok) Log.i(TAG, "model not ready: cli=" + cli.exists() + " model=" + new File(modelPath).exists());
        ready = ok;
    }

    @Override
    public void stop() { ready = false; }

    @Override
    public String describe(Bitmap crop) {
        if (!ready || crop == null) return null;
        long t0 = SystemClock.uptimeMillis();
        try (FileOutputStream out = new FileOutputStream(jpg)) {
            crop.compress(Bitmap.CompressFormat.JPEG, 85, out);
        } catch (Throwable t) {
            Log.w(TAG, "crop write failed", t);
            return null;
        }

        List<String> cmd = new ArrayList<>();
        cmd.add(cliPath);
        cmd.add("-m"); cmd.add(modelPath);
        cmd.add("--mmproj"); cmd.add(mmprojPath);
        cmd.add("--image"); cmd.add(jpg.getAbsolutePath());
        cmd.add("-p"); cmd.add(PROMPT);
        cmd.add("-n"); cmd.add("40");
        cmd.add("--temp"); cmd.add("0");
        cmd.add("-t"); cmd.add(String.valueOf(threads));
        cmd.add("--no-warmup");

        Process p = null;
        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            pb.environment().put("LD_LIBRARY_PATH", ctx.getApplicationInfo().nativeLibraryDir);
            p = pb.start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line).append(' ');
            }
            if (!p.waitFor(120, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                Log.w(TAG, "inference timed out");
                return null;
            }
            long ms = SystemClock.uptimeMillis() - t0;
            String text = tidy(sb.toString());
            Log.i(TAG, "infer " + ms + "ms -> " + text);
            if (text.isEmpty()) return null;
            return text;
        } catch (Throwable t) {
            Log.w(TAG, "inference failed", t);
            if (p != null) p.destroyForcibly();
            return null;
        }
    }

    /** Collapse whitespace, drop obvious non-answers. */
    static String tidy(String raw) {
        if (raw == null) return "";
        String s = raw.replace('\u0000', ' ').replaceAll("\\s+", " ").trim();
        if (s.length() > 220) s = s.substring(0, 220);
        String lower = s.toLowerCase();
        if (lower.isEmpty() || lower.equals("none") || lower.contains("i cannot see")) return "";
        // Models sometimes prefix with their own label; strip a leading "answer:".
        if (lower.startsWith("answer:")) s = s.substring(7).trim();
        return s;
    }
}
