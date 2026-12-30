package dev.fingerpoint.probe;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Setup and measurement. Everything here is also spoken, because the user is blind. */
public class MainActivity extends Activity {
    private static final String TAG = "Fingerpoint";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TextView status;
    private TextView progress;
    private Button prepareBtn, inspectToggle;
    private volatile boolean downloading;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        TextView title = new TextView(this);
        title.setText("Fingerpoint");
        title.setTextSize(26);
        root.addView(title);

        status = new TextView(this);
        status.setTextSize(17);
        status.setPadding(0, pad / 2, 0, pad);
        root.addView(status);

        addButton(root, "1. Turn on the screen reader", v -> {
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            say("Find Fingerpoint in the list and turn it on.");
        });

        prepareBtn = addButton(root, "2. Prepare the Mirage model, 21 MB", v -> {
            ProbeService s = ProbeService.get();
            if (s == null) { say("Screen reader is off."); return; }
            progress.setText("Preparing model\u2026");
            s.prepareModel(msg -> progress.setText(msg));
        });

        addButton(root, "3. Speak the middle of the screen", v -> {
            ProbeService s = ProbeService.get();
            if (s == null) { say("Screen reader is off."); return; }
            s.describeCenter();
        });

        addButton(root, "4. Run self test, nine points", v -> runSelfTest());

        inspectToggle = addButton(root, "5. Pause reading, let me play", v -> {
            ProbeService s = ProbeService.get();
            if (s == null) { say("Screen reader is off."); return; }
            s.setInspectMode(!s.isInspectMode());
            refresh();
        });

        addButton(root, "Slower speech", v -> {
            Prefs.setRate(this, Math.max(0.6f, Prefs.rate(this) - 0.15f));
            say("Speech rate " + Prefs.rate(this));
        });
        addButton(root, "Faster speech", v -> {
            Prefs.setRate(this, Math.min(2.0f, Prefs.rate(this) + 0.15f));
            say("Speech rate " + Prefs.rate(this));
        });

        progress = new TextView(this);
        progress.setTextSize(16);
        progress.setPadding(0, pad, 0, 0);
        root.addView(progress);

        setContentView(scroll);
    }

    private Button addButton(LinearLayout root, String label, android.view.View.OnClickListener l) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTextSize(18);
        btn.setAllCaps(false);
        btn.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = (int) (8 * getResources().getDisplayMetrics().density);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(l);
        root.addView(btn);
        return btn;
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private boolean serviceEnabled() {
        String flat = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (flat == null) return false;
        String me = new ComponentName(this, ProbeService.class).flattenToString();
        String meShort = new ComponentName(this, ProbeService.class).flattenToShortString();
        return flat.contains(me) || flat.contains(meShort);
    }

    private void refresh() {
        ProbeService s = ProbeService.get();
        boolean on = s != null || serviceEnabled();
        StringBuilder sb = new StringBuilder();
        sb.append(on ? "Screen reader: ON" : "Screen reader: OFF");
        if (s != null) {
            sb.append("\nEngine: ").append(s.engineName());
            sb.append("\nReading: ").append(s.isInspectMode() ? "on" : "paused");
        }
        sb.append("\nModel: Mirage, fetched and loaded by the Cactus runtime");
        sb.append("\nThermal: ").append(thermalName(thermal()));
        sb.append("\nBattery: ").append(battery()).append("%");
        sb.append("\nThreads: ").append(Prefs.threads(this));
        status.setText(sb.toString());
        if (inspectToggle != null) {
            inspectToggle.setText(s != null && !s.isInspectMode()
                    ? "5. Resume reading" : "5. Pause reading, let me play");
        }
    }

    private int thermal() {
        try {
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            return pm == null ? -1 : pm.getCurrentThermalStatus();
        } catch (Throwable t) {
            return -1;
        }
    }

    private static String thermalName(int s) {
        switch (s) {
            case PowerManager.THERMAL_STATUS_NONE: return "none";
            case PowerManager.THERMAL_STATUS_LIGHT: return "light";
            case PowerManager.THERMAL_STATUS_MODERATE: return "moderate";
            case PowerManager.THERMAL_STATUS_SEVERE: return "severe";
            case PowerManager.THERMAL_STATUS_CRITICAL: return "critical";
            case PowerManager.THERMAL_STATUS_EMERGENCY: return "emergency";
            case PowerManager.THERMAL_STATUS_SHUTDOWN: return "shutdown";
            default: return "unknown";
        }
    }

    private int battery() {
        try {
            BatteryManager bm = (BatteryManager) getSystemService(BATTERY_SERVICE);
            if (bm == null) return -1;
            return bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        } catch (Throwable t) {
            return -1;
        }
    }

    private void say(String s) {
        ProbeService svc = ProbeService.get();
        if (svc != null) return; // the service speaks for itself
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
        Log.i(TAG, s);
    }

    // ---- self test ------------------------------------------------------

    private void runSelfTest() {
        ProbeService s = ProbeService.get();
        if (s == null) { say("Turn the screen reader on first."); return; }
        final int thermalStart = thermal();
        final int batteryStart = battery();
        progress.setText("Self test running\u2026");
        s.selfTest(summary -> ui.post(() -> {
            int thermalEnd = thermal();
            int batteryEnd = battery();
            String line = summary
                    + ". Thermal " + thermalName(thermalStart) + " to " + thermalName(thermalEnd)
                    + ". Battery " + batteryStart + " to " + batteryEnd + " percent.";
            progress.setText(line);
            Log.i(TAG, "SELFTEST " + line);
            ProbeService svc = ProbeService.get();
            if (svc != null) {
                Toast.makeText(this, line, Toast.LENGTH_LONG).show();
            }
            refresh();
        }));
    }
}
