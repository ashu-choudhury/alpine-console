#!/bin/sh
# Configure an Alpine minirootfs in place so it boots headless over a serial
# console with a root shell and working networking.
#
# Runs inside a chroot as root. Used both by the local build and by CI.
set -eu

ALPINE_BRANCH=${ALPINE_BRANCH:-v3.22}

echo "==> installing base packages"
apk add --no-cache alpine-base openrc ifupdown-ng e2fsprogs linux-virt >/dev/null

echo "==> inittab"
cat > /etc/inittab <<'INITTAB'
# /etc/inittab

::sysinit:/sbin/openrc sysinit
::sysinit:/sbin/openrc boot
::wait:/sbin/openrc default

# Serial console. QEMU's serial port is the only console this VM has, so the
# shell lives here. This machine is local to the phone and has no other way in.
ttyS0::respawn:/bin/sh -l

# A virtual console is kept for completeness. Nothing ever displays it.
tty1::respawn:/sbin/getty 38400 tty1

::ctrlaltdel:/sbin/reboot
::shutdown:/sbin/openrc shutdown
INITTAB

echo "==> fstab"
cat > /etc/fstab <<'FSTAB'
# <device>	<mount>	<type>	<options>		<dump>	<pass>
/dev/sda	/	ext4	rw,relatime,errors=remount-ro	0 1
proc		/proc	proc	defaults		0 0
sysfs		/sys	sysfs	defaults		0 0
devpts		/dev/pts devpts	gid=5,mode=620		0 0
tmpfs		/run	tmpfs	defaults,noatime,mode=755	0 0
tmpfs		/tmp	tmpfs	defaults,noatime,mode=1777	0 0
FSTAB

echo "==> network"
cat > /etc/network/interfaces <<'INTERFACES'
auto lo
iface lo inet loopback

# QEMU user-mode networking: DHCP lease 10.0.2.15, gateway 10.0.2.2.
auto eth0
iface eth0 inet dhcp
INTERFACES

printf 'nameserver 10.0.2.3\nnameserver 1.1.1.1\n' > /etc/resolv.conf

echo "==> hostname"
printf 'alpine\n' > /etc/hostname
cat > /etc/hosts <<'HOSTS'
127.0.0.1	localhost alpine
::1		localhost
HOSTS

echo "==> apk repositories"
cat > /etc/apk/repositories <<REPOS
https://dl-cdn.alpinelinux.org/alpine/${ALPINE_BRANCH}/main
https://dl-cdn.alpinelinux.org/alpine/${ALPINE_BRANCH}/community
REPOS

echo "==> terminal environment"
mkdir -p /etc/profile.d
cat > /etc/profile.d/00-console.sh <<'PROFILE'
export TERM=vt100
export PAGER=cat
PROFILE

cat > /etc/profile.d/10-welcome.sh <<'WELCOME'
# A short orientation banner, printed once per interactive shell.
case $- in
	*i*)
		if [ -z "${CONSOLE_GREETED:-}" ]; then
			CONSOLE_GREETED=1
			export CONSOLE_GREETED
			cat /etc/motd 2>/dev/null || true
		fi
		;;
esac
WELCOME

cat > /etc/motd <<'MOTD'
Alpine Linux, running under QEMU software emulation.

You are root. The disk is persistent: anything you install or write here
survives closing and reopening the app.

  apk add <package>     install software
  apk update            refresh the package index
  df -h                 see how much disk is left
  poweroff              shut the machine down

Expect this machine to be slow. Every instruction is being translated in
software, so a build that takes a minute on a laptop can take ten here.
MOTD

echo "==> services"
for svc in devfs dmesg mdev hwdrivers sysfs; do
	[ -x "/etc/init.d/$svc" ] && rc-update add "$svc" sysinit >/dev/null 2>&1 || true
done
for svc in bootmisc hostname hwclock modules swap sysctl syslog; do
	[ -x "/etc/init.d/$svc" ] && rc-update add "$svc" boot >/dev/null 2>&1 || true
done
for svc in networking crond local; do
	[ -x "/etc/init.d/$svc" ] && rc-update add "$svc" default >/dev/null 2>&1 || true
done
for svc in killprocs mount-ro savecache; do
	[ -x "/etc/init.d/$svc" ] && rc-update add "$svc" shutdown >/dev/null 2>&1 || true
done

echo "==> root account"
# No password: the console is the only way in and it is already an open root
# shell by design. Locking it would only lock the user out of his own VM.
sed -i 's|^root:[^:]*:|root::|' /etc/shadow

echo "==> initramfs"
if [ ! -f /boot/initramfs-virt ] || [ ! -f /boot/vmlinuz-virt ]; then
	mkinitfs 2>&1 | tail -3 || true
fi
ls -l /boot/ 2>/dev/null || true

echo "==> done"
