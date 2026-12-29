/*
 * Native methods for creating and managing pseudoterminal subprocesses.
 *
 * The package name is deliberate. libqemu-jni.so exports
 * Java_app_neotty_termlib_JNI_*, so this class has to live at this exact path
 * for JNI to bind. It is the unmodified bridge from NeoTTY (GPL-3.0), which is
 * itself derived from Termux's terminal library.
 */
package app.neotty.termlib;

public final class JNI {

    static {
        System.loadLibrary("qemu-jni");
    }

    /**
     * Start QEMU on a pseudoterminal. The returned descriptor is the pty
     * master; QEMU's serial console is the slave side.
     */
    public static native int createSubprocess(String[] args, String[] envVars, int[] processId, int rows, int columns);

    public static native void setPtyWindowSize(int fd, int rows, int cols);

    public static native void setPtyUTF8Mode(int fd, boolean utf8Mode);

    public static native int waitFor(int processId);

    public static native void close(int fileDescriptor);
}
