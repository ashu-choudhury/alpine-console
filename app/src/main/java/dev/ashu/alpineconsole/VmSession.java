package dev.ashu.alpineconsole;

import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

import app.neotty.termlib.JNI;

/** One running QEMU, reached through the pty its serial console is attached to. */
final class VmSession {

    private int fd = -1;
    private ParcelFileDescriptor pfd;
    private FileInputStream in;
    private FileOutputStream out;

    void start(String[] argv, String[] env) throws IOException {
        int[] pid = new int[1];
        fd = JNI.createSubprocess(argv, env, pid, 24, 80);
        if (fd < 0) {
            throw new IOException("the native bridge returned descriptor " + fd);
        }
        pfd = ParcelFileDescriptor.adoptFd(fd);
        in = new ParcelFileDescriptor.AutoCloseInputStream(pfd);
        out = new FileOutputStream(pfd.getFileDescriptor());
    }

    int read(byte[] buffer) throws IOException {
        return in == null ? -1 : in.read(buffer);
    }

    void write(byte[] bytes) {
        if (out == null) return;
        try {
            out.write(bytes);
            out.flush();
        } catch (IOException ignored) {
            // The guest went away. The reader loop reports that on its own.
        }
    }

    void close() {
        try {
            if (in != null) in.close();
        } catch (IOException ignored) {
        }
        try {
            if (out != null) out.close();
        } catch (IOException ignored) {
        }
        if (fd >= 0) {
            try {
                JNI.close(fd);
            } catch (Throwable ignored) {
            }
            fd = -1;
        }
    }
}
