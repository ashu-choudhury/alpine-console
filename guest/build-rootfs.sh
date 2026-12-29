#!/bin/sh
# Build a bootable Alpine ext4 image for Alpine Console.
#
# Produces $OUT/alpine-root.img, a plain ext4 filesystem (no partition table)
# that is meant to be attached to QEMU as /dev/sda and booted with the kernel
# and initramfs taken from the matching Alpine virt ISO.
#
# Needs: curl, tar, mke2fs (e2fsprogs). Root, or user namespaces.
set -eu

ALPINE_BRANCH=${ALPINE_BRANCH:-v3.22}
ALPINE_VER=${ALPINE_VER:-3.22.1}
MIRROR=${MIRROR:-https://dl-cdn.alpinelinux.org/alpine}
OUT=${OUT:-$PWD/out}
IMG_SIZE=${IMG_SIZE:-1536M}

HERE=$(cd "$(dirname "$0")" && pwd)

if [ "$(id -u)" -ne 0 ]; then
	# Unprivileged: re-run inside a user namespace, where we are root and can
	# chroot and chown. The files we create stay owned by the real user.
	if unshare -r true 2>/dev/null; then
		exec unshare -r --mount --fork env OUT="$OUT" ALPINE_BRANCH="$ALPINE_BRANCH" \
			ALPINE_VER="$ALPINE_VER" MIRROR="$MIRROR" IMG_SIZE="$IMG_SIZE" \
			sh "$0" "$@"
	fi
	echo "error: need root or user namespaces" >&2
	exit 1
fi

ROOT=$OUT/rootfs
IMG=$OUT/alpine-root.img
TARBALL=alpine-minirootfs-$ALPINE_VER-x86_64.tar.gz

mkdir -p "$OUT"
rm -rf "$ROOT"
mkdir -p "$ROOT"

echo "==> fetching $TARBALL"
if [ ! -f "$OUT/$TARBALL" ]; then
	curl -fsSL "$MIRROR/$ALPINE_BRANCH/releases/x86_64/$TARBALL" -o "$OUT/$TARBALL"
fi
tar -xzf "$OUT/$TARBALL" --no-same-owner -C "$ROOT"

cp /etc/resolv.conf "$ROOT/etc/resolv.conf"
cp "$HERE/configure-rootfs.sh" "$ROOT/configure-rootfs.sh"
mkdir -p "$ROOT/proc" "$ROOT/dev" "$ROOT/sys" "$ROOT/run"
mount -t proc proc "$ROOT/proc" 2>/dev/null || true

echo "==> configuring rootfs"
ALPINE_BRANCH="$ALPINE_BRANCH" chroot "$ROOT" /bin/sh -c \
	"ALPINE_BRANCH=$ALPINE_BRANCH /bin/sh /configure-rootfs.sh" 2>&1 \
	|| echo "warn: configure script reported a failure"

cp "$ROOT/boot/vmlinuz-virt" "$OUT/vmlinuz-virt" 2>/dev/null || true
cp "$ROOT/boot/initramfs-virt" "$OUT/initramfs-virt" 2>/dev/null || true
ls -l "$OUT"/vmlinuz-virt "$OUT"/initramfs-virt 2>/dev/null || echo "warn: no kernel extracted"

# mkinitfs writes the initramfs 0600. Anything that consumes these artifacts
# may not be running as root, so make them readable here rather than making
# every caller remember to chmod them.
chmod a+r "$OUT/vmlinuz-virt" "$OUT/initramfs-virt" 2>/dev/null || true

umount "$ROOT/proc" 2>/dev/null || true
rm -f "$ROOT/configure-rootfs.sh"
rm -rf "$ROOT/proc" "$ROOT/sys" "$ROOT/run"
mkdir -p "$ROOT/proc" "$ROOT/sys" "$ROOT/run"

# Ownership inside the image must be root:root, not the build user.
chown -R 0:0 "$ROOT"

echo "==> building $IMG ($IMG_SIZE)"
rm -f "$IMG"
mke2fs -q -t ext4 -F -L alpine -m 0 -d "$ROOT" "$IMG" "$IMG_SIZE"
chmod a+r "$IMG"

echo "==> result"
ls -l "$IMG"
echo "used: $(du -sh "$ROOT" | cut -f1) in $(du -sh --apparent-size "$IMG" | cut -f1) image"
