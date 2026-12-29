package dev.ashu.alpineconsole;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * A text console onto an Alpine Linux guest running under QEMU software
 * emulation. Everything the guest prints arrives as ordinary text lines, and
 * everything typed goes back to the guest's serial port.
 */
public class MainActivity extends Activity implements AnsiText.Sink {

    private static final String[] ASSETS = {
            "bios-256k.bin", "kvmvapic.bin", "efi-virtio.rom",
            "vmlinuz-virt", "initramfs-virt", "alpine.qcow2"
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Object partialLock = new Object();

    private RecyclerView console;
    private ConsoleAdapter adapter;
    private LinearLayoutManager layout;
    private EditText input;

    private AnsiText ansi;
    private VmSession session;
    private PowerManager.WakeLock wakeLock;

    private CharSequence pendingPartial = "";
    private boolean partialScheduled;
    private CharSequence lastLine = "";
    private Runnable announceTask;

    private boolean ctrlLatched;
    private boolean altLatched;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        console = findViewById(R.id.console);
        input = findViewById(R.id.input);

        adapter = new ConsoleAdapter();
        layout = new LinearLayoutManager(this);
        layout.setStackFromEnd(false);
        console.setLayoutManager(layout);
        console.setAdapter(adapter);

        ansi = new AnsiText(this);

        wireKeys();
        wireInput();
        acquireWakeLock();

        ui.postDelayed(this::boot, 200);
    }

    // ---- console plumbing -------------------------------------------------

    @Override
    public void onLine(CharSequence line) {
        final CharSequence text = line == null ? "" : trimTrailing(line.toString());
        ui.post(() -> {
            boolean atBottom = isAtBottom();
            adapter.commitLine(text);
            if (atBottom) scrollToBottom();
            if (text.length() > 0) announce(text);
        });
    }

    @Override
    public void onPartial(CharSequence line) {
        synchronized (partialLock) {
            pendingPartial = line == null ? "" : line;
            if (partialScheduled) return;
            partialScheduled = true;
        }
        ui.postDelayed(this::flushPartial, 40);
    }

    @Override
    public void onReply(byte[] bytes) {
        if (session != null) session.write(bytes);
    }

    private void flushPartial() {
        CharSequence value;
        synchronized (partialLock) {
            value = pendingPartial;
            partialScheduled = false;
        }
        boolean atBottom = isAtBottom();
        adapter.setPartial(value);
        if (atBottom) scrollToBottom();
    }

    /** Drop trailing spaces only. Leading indentation is meaningful output. */
    private static String trimTrailing(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == ' ') end--;
        return value.substring(0, end);
    }

    private boolean isAtBottom() {
        if (adapter.getItemCount() == 0) return true;
        int last = layout.findLastVisibleItemPosition();
        return last >= adapter.getItemCount() - 2;
    }

    private void scrollToBottom() {
        console.scrollToPosition(adapter.getItemCount() - 1);
    }

    /**
     * Speak a finished line. Bursts are coalesced: only the newest line is
     * announced, and only after the output has been quiet for a moment, so a
     * flood of build output cannot swamp the screen reader.
     */
    private void announce(CharSequence text) {
        lastLine = text;
        if (announceTask != null) ui.removeCallbacks(announceTask);
        announceTask = () -> {
            if (lastLine.length() > 0) {
                console.announceForAccessibility(lastLine);
            }
        };
        ui.postDelayed(announceTask, 500);
    }

    private void say(String text) {
        ui.post(() -> {
            adapter.commitLine(text);
            scrollToBottom();
            console.announceForAccessibility(text);
        });
    }

    // ---- input ------------------------------------------------------------

    private void wireInput() {
        Button send = findViewById(R.id.send);
        send.setOnClickListener(v -> sendTyped());

        input.setOnEditorActionListener((v, actionId, event) -> {
            sendTyped();
            return true;
        });

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                if (!ctrlLatched || s.length() == 0) return;
                // The control latch applies to the very next character typed.
                char c = s.charAt(0);
                ctrlLatched = false;
                updateLatchLabels();
                s.delete(0, 1);
                int code = Character.toUpperCase(c) & 0x1f;
                write(new byte[]{(byte) code});
            }
        });
    }

    private void sendTyped() {
        String text = input.getText().toString();
        if (text.isEmpty()) {
            write(new byte[]{'\r'});
            return;
        }
        input.setText("");
        if (altLatched) {
            altLatched = false;
            updateLatchLabels();
            write(new byte[]{0x1b});
        }
        write(text.getBytes(StandardCharsets.UTF_8));
        write(new byte[]{'\r'});
    }

    private void write(byte[] bytes) {
        if (session != null) session.write(bytes);
    }

    private void wireKeys() {
        findViewById(R.id.key_ctrl).setOnClickListener(v -> {
            ctrlLatched = !ctrlLatched;
            altLatched = false;
            updateLatchLabels();
        });
        findViewById(R.id.key_alt).setOnClickListener(v -> {
            altLatched = !altLatched;
            ctrlLatched = false;
            updateLatchLabels();
        });
        findViewById(R.id.key_esc).setOnClickListener(v -> write(new byte[]{0x1b}));
        findViewById(R.id.key_tab).setOnClickListener(v -> write(new byte[]{'\t'}));
        findViewById(R.id.key_up).setOnClickListener(v -> write(seq("A")));
        findViewById(R.id.key_down).setOnClickListener(v -> write(seq("B")));
        findViewById(R.id.key_right).setOnClickListener(v -> write(seq("C")));
        findViewById(R.id.key_left).setOnClickListener(v -> write(seq("D")));
        updateLatchLabels();
    }

    private static byte[] seq(String tail) {
        return ("\u001b[" + tail).getBytes(StandardCharsets.UTF_8);
    }

    private void updateLatchLabels() {
        Button ctrl = findViewById(R.id.key_ctrl);
        Button alt = findViewById(R.id.key_alt);
        ctrl.setText(ctrlLatched ? "Ctrl *" : "Ctrl");
        alt.setText(altLatched ? "Alt *" : "Alt");
        ctrl.setContentDescription(ctrlLatched
                ? "Control is latched. It applies to the next character you type. Activate to cancel."
                : "Control latch. Applies to the next character you type.");
        alt.setContentDescription(altLatched
                ? "Alt is latched. It applies to the next line you send. Activate to cancel."
                : "Alt latch. Prefixes the next line you send with escape.");
    }

    // ---- start up ---------------------------------------------------------

    private void boot() {
        say("Starting Alpine. This takes a minute on first launch while the disk image is copied.");
        new Thread(() -> {
            try {
                File dir = prepare();
                session = new VmSession();
                session.start(QemuArgs.build(this, dir), QemuArgs.env(this, dir));

                byte[] buffer = new byte[8192];
                int read;
                while ((read = session.read(buffer)) > 0) {
                    ansi.feed(buffer, read);
                }
                say("The machine stopped.");
            } catch (Throwable t) {
                say("Could not start the machine: " + t);
            }
        }, "qemu-console").start();
    }

    /** Copy the runtime files out of the APK once, and reuse them after that. */
    private File prepare() throws IOException {
        File dir = new File(getFilesDir(), "vm");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IOException("cannot create " + dir);
        }
        for (String name : ASSETS) {
            File out = new File(dir, name);
            if (out.length() > 0) continue;
            say("Copying " + name);
            try (InputStream in = getAssets().open(name);
                 FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buffer = new byte[65536];
                int read;
                while ((read = in.read(buffer)) > 0) fos.write(buffer, 0, read);
            }
        }
        return dir;
    }

    // ---- lifecycle --------------------------------------------------------

    private void acquireWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm == null) return;
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "alpineconsole:vm");
        wakeLock.setReferenceCounted(false);
        wakeLock.acquire();
    }

    @Override
    protected void onDestroy() {
        if (session != null) {
            session.close();
            session = null;
        }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        // Leaving the app should not silently kill the machine mid-command.
        moveTaskToBack(true);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && input != null && input.getText().length() == 0) {
            View v = findViewById(R.id.input);
            if (v != null) v.requestFocus();
        }
    }
}
