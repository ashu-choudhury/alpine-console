package dev.ashu.alpineconsole;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** The QEMU command line for the Alpine guest. */
final class QemuArgs {

    private QemuArgs() {}

    static String[] build(Context context, File dir) {
        String base = dir.getAbsolutePath();
        int[] sizing = sizing(context);

        List<String> a = new ArrayList<>();
        a.add("qemu-system-x86_64");
        // Firmware and keymap directory. QEMU reads bios-256k.bin from here.
        a.add("-L");
        a.add(base);
        a.add("-cpu");
        a.add("max");
        a.add("-smp");
        a.add("2");
        // Software emulation only. There is no KVM for an unrooted app.
        a.add("-accel");
        a.add("tcg,tb-size=" + sizing[0]);
        a.add("-m");
        a.add(String.valueOf(sizing[1]));
        a.add("-nodefaults");
        a.add("-drive");
        a.add("file=" + base + "/alpine.qcow2,format=qcow2,if=none,index=1,id=hd0,cache=writeback");
        a.add("-device");
        a.add("virtio-scsi-pci,id=virtio-scsi-pci0");
        a.add("-device");
        a.add("scsi-hd,bus=virtio-scsi-pci0.0,id=scsi-hd0,drive=hd0");
        // Boot the kernel directly. No bootloader, no install step, and the
        // console is ours to set on the command line.
        a.add("-kernel");
        a.add(base + "/vmlinuz-virt");
        a.add("-initrd");
        a.add(base + "/initramfs-virt");
        a.add("-append");
        a.add("root=/dev/sda rootfstype=ext4 rootwait rw console=ttyS0,115200");
        a.add("-object");
        a.add("rng-random,filename=/dev/urandom,id=rng0");
        a.add("-device");
        a.add("virtio-rng-pci,rng=rng0");
        a.add("-netdev");
        a.add("user,id=vmnic0");
        a.add("-device");
        a.add("virtio-net-pci,netdev=vmnic0,id=virtio-net-pci0");
        a.add("-nographic");
        a.add("-parallel");
        a.add("none");
        a.add("-chardev");
        a.add("stdio,id=serial0,mux=off,signal=off");
        a.add("-serial");
        a.add("chardev:serial0");
        return a.toArray(new String[0]);
    }

    static String[] env(Context context, File dir) {
        List<String> e = new ArrayList<>();
        e.add("HOME=" + dir.getAbsolutePath());
        e.add("TMPDIR=" + context.getCacheDir().getAbsolutePath());
        e.add("LANG=en_US.UTF-8");
        e.add("PATH=/system/bin");
        for (String key : new String[]{"ANDROID_ROOT", "ANDROID_DATA", "ANDROID_ART_ROOT",
                "ANDROID_I18N_ROOT", "ANDROID_RUNTIME_ROOT", "ANDROID_TZDATA_ROOT"}) {
            String value = System.getenv(key);
            if (value != null) e.add(key + "=" + value);
        }
        return e.toArray(new String[0]);
    }

    /** Returns {tcg buffer MiB, guest RAM MiB}. */
    private static int[] sizing(Context context) {
        ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        long totalMb = 2048;
        if (am != null) {
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(info);
            totalMb = info.totalMem / (1024 * 1024);
        }
        int ram = (int) Math.max(256, Math.min(2047, totalMb / 4));
        int tb = Math.max(64, Math.min(256, ram / 2));
        return new int[]{tb, ram};
    }
}
