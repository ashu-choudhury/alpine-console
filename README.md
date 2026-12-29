# Alpine Console

An Android app that opens straight into a text console and boots Alpine Linux
under QEMU with software emulation only. No root, no KVM, no virtual screen.

Built for a blind user on TalkBack, so the console is not drawn: every line is a
real `TextView` in a `RecyclerView`, which the accessibility framework exposes as
ordinary text. Nothing is rendered to a canvas anywhere.

## What it does

- Boots a prebuilt Alpine guest from a persistent qcow2 disk. Installed packages
  and files survive closing the app.
- QEMU runs under TCG (`-accel tcg`), so it works on any arm64 phone.
- The guest kernel and initramfs boot directly with `console=ttyS0`, so the
  serial console is the only console and every byte the guest prints is text.
- Input is a real `EditText` with a send action, plus buttons for Ctrl (a latch
  that applies to the next character), Alt, Esc, Tab and the four arrows.
- ANSI escapes are consumed rather than printed: SGR colours become spans, a
  carriage return rewinds the line, cursor reports are answered.

## How the pieces fit

| Piece | Source |
| --- | --- |
| QEMU, patched to run as a JNI library | NeoTTY (`LukeXeon/neotty`), GPL-3.0, derived from Termux |
| Guest disk image, kernel, initramfs | built here in CI from Alpine's minirootfs |
| Console UI and ANSI parser | written for this app |

QEMU is a shared library, not an executable, which is the whole trick: Android
since 10 refuses to execute binaries from app data storage, so a JNI build
sidesteps that rule entirely. It runs in-process and its serial port is wired to
a pseudoterminal this app owns.

## Building

GitHub Actions does everything: builds the guest image, boots it headlessly to
prove it reaches a shell, converts it to qcow2, fetches the native library,
builds and signs the APK, and publishes it as a release.

Locally:

```sh
sh guest/build-rootfs.sh    # needs root or user namespaces
sh guest/test-boot.sh guest/out/alpine-root.img guest/out/vmlinuz-virt guest/out/initramfs-virt
```

## Licence

GPL-3.0, because it links a GPL QEMU build and reuses the NeoTTY JNI bridge.
See NOTICE.md.
