# Attribution

This project is GPL-3.0. It reuses, unmodified, work from:

- **QEMU** (GPL-2.0), via Alpine Linux's `qemu-system-x86_64` package, patched by
  the NeoTTY project to run as a JNI shared library instead of an executable.
- **NeoTTY** by LukeXeon, https://github.com/LukeXeon/neotty (GPL-3.0), for that
  patch set, the JNI bridge (`app/neotty/termlib/JNI.java`), the firmware blobs
  and the QEMU command line this app starts from.
- **vmConsole** by sylirre, https://github.com/sylirre/vmConsole (GPL-3.0), the
  project NeoTTY derives from.
- **Termux**, https://github.com/termux/termux-app (GPL-3.0), for the original
  pseudoterminal JNI layer.

The console UI, the ANSI line parser and the guest build scripts are written for
this project.
