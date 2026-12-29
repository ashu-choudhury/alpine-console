#!/bin/sh
# Boot the built image headlessly and wait for a shell prompt on the serial
# console. Used to prove the guest actually starts before an APK is shipped.
#
# Usage: test-boot.sh <image> <vmlinuz> <initramfs> [seconds]
# Env:   QEMU (binary, default qemu-system-x86_64), QEMU_DATA_DIR (for -L)
set -eu

IMG=${1:?image}
KERNEL=${2:?kernel}
INITRD=${3:?initramfs}
LIMIT=${4:-120}
QEMU=${QEMU:-qemu-system-x86_64}
LOG=${LOG:-/tmp/boot.log}

rm -f "$LOG"

set -- -machine q35 -cpu max -smp 2 -accel tcg,tb-size=64 -m 512 \
	-nodefaults \
	-drive "file=$IMG,format=raw,if=none,index=1,id=hd0" \
	-device virtio-scsi-pci,id=virtio-scsi-pci0 \
	-device scsi-hd,bus=virtio-scsi-pci0.0,id=scsi-hd0,drive=hd0 \
	-kernel "$KERNEL" -initrd "$INITRD" \
	-append "root=/dev/sda rootfstype=ext4 rootwait rw console=ttyS0,115200" \
	-netdev user,id=n0 -device virtio-net-pci,netdev=n0 \
	-nographic -parallel none \
	-chardev stdio,id=serial0,mux=off,signal=off -serial chardev:serial0

if [ -n "${QEMU_DATA_DIR:-}" ]; then
	set -- -L "$QEMU_DATA_DIR" "$@"
fi

FIFO=$(mktemp -u)
mkfifo "$FIFO"
# Hold stdin open so QEMU does not see EOF and quit.
(sleep "$((LIMIT + 5))" > "$FIFO") &
HOLDER=$!

"$QEMU" "$@" < "$FIFO" > "$LOG" 2>&1 &
QPID=$!

found=0
i=0
while [ "$i" -lt "$LIMIT" ]; do
	if grep -q 'alpine:~#' "$LOG" 2>/dev/null; then
		found=$i
		break
	fi
	sleep 1
	i=$((i + 1))
done

kill "$QPID" 2>/dev/null || true
kill "$HOLDER" 2>/dev/null || true
rm -f "$FIFO"

if [ "$found" -gt 0 ] || grep -q 'alpine:~#' "$LOG" 2>/dev/null; then
	echo "PASS: guest reached a root shell after ${found}s"
	exit 0
fi

echo "FAIL: no shell prompt after ${LIMIT}s. Last console output:"
tail -c 4000 "$LOG"
exit 1
