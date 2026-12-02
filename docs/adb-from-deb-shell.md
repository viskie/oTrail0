# ADB from the Debian shell

Status: **partially working** — a modern `adb` client now runs inside the Debian
shell and can pair over loopback. The pairing handshake with a phone has not
been exercised yet (see *Open items*).

Written 2026-12-01 against commit `4d2a774`.

## The setup

The Debian shell is a PRoot guest started by
`app/src/main/java/in/otrail/InlineShellWidget.java`:

```
proot --kill-on-exit --link2symlink -0 -r <rootfs> \
      -b /dev -b /proc -b /sys -b /system -b /vendor -b /apex \
      -b <dataDir>:/app-data -b <mod1>:/god-data -b <mod3>:/shell-data \
      -b <externalFilesDir>:/external-app ...
      /usr/bin/script -qfec "/usr/bin/bash --noprofile --norc -i"
```

Consequences that matter for ADB:

* The guest is **fake root** (`-0`), so it cannot use the host's adbd or
  anything that needs real root.
* The guest **shares the phone's network namespace**. `127.0.0.1` inside the
  shell is the phone's own loopback, which is exactly how Shizuku talks to
  adbd.
* The guest has **no `/dev/bus`**, so USB-attached ADB is impossible from
  inside the shell, regardless of USB debugging being enabled.
* `/system` is bound, so binaries that use the Android bionic loader
  (`/system/bin/linker64`) can run even though the guest is glibc.

## What is installed

### `adb` (Debian, old but functional)

`adb 1.0.41 / 29.0.6-debian` from bookworm. Starts a server, talks to
devices, but has **no `adb pair`** — it predates wireless pairing.

### `adb37` (Android-tools 37, recommended)

```sh
/usr/local/bin/adb37 version
```

A 60-byte wrapper that execs `/data/data/com.termux/files/usr/bin/adb`
(Termux `android-tools 37.0.0p1-3`, bionic build). Its Termux dependencies
(`libc++`, `abseil-cpp`, `protobuf`, `brotli`, `lz4`, `zstd`, `pcre2`,
`libandroid-support`, …) were extracted with `dpkg-deb -x` into
`/data/data/com.termux/files/usr`, so no Termux install is required.

It prints, on every call:

```
WARNING: linker: Warning: failed to find generated linker configuration from "/linkerconfig/ld.config.txt"
```

This is harmless: `/linkerconfig/ld.config.txt` does not exist on the device
and cannot be created without real root. `adb37` still runs and supports
`pair`.

### Not used: trixie `adb`

Debian trixie's `adb 1:34.0.5-12` requires `libc6 >= 2.38` and
`libstdc++6 >= 13.1`; the guest is glibc 2.36, so installing it would drag in
a new glibc and `base-files`. Only a dry run was done — the system was not
changed.

## Path A — wireless debugging over loopback (primary)

Requires Android 11+ and Wireless debugging enabled on the phone
(Settings → Developer options → Wireless debugging). The guest reaches the
phone on `127.0.0.1`, so no network routing is involved.

1. On the phone open *Wireless debugging → Pair device with pairing code*.
   It shows a host/port and a 6-digit code, e.g. `192.168.1.5:37123`.
2. Pair **using the loopback address**, not the LAN one:

```sh
adb37 pair 127.0.0.1:<pairing-port> <6-digit-code>
```

3. Connect using the port shown on the main Wireless debugging screen
   (the pairing port and the connect port are different):

```sh
adb37 connect 127.0.0.1:<connect-port>
adb37 devices -l
```

Keys are generated on first use in `/root/.android/`. Once paired, the phone
remembers the guest's key, so later sessions only need `adb37 connect`.

## Path B — enable TCP from a laptop, then connect from the guest

If pairing is awkward, use any machine that can already see the phone:

```sh
# on the laptop, phone attached by USB
adb tcpip 5555
```

Then in the Debian shell:

```sh
adb37 connect 127.0.0.1:5555
```

`adbd` listens on the phone's loopback as well, so the guest can reach it
without knowing the phone's IP. Reset with `adb usb` from the laptop when
done.

## Path C — reuse a host adb server through a reverse tunnel

Keeps one adb server (the laptop's) as the source of truth:

```sh
# on the laptop
adb reverse tcp:5037 tcp:5037
```

```sh
# in the Debian shell
adb37 -H 127.0.0.1:5037 devices
```

Only works while the laptop is attached and the reverse tunnel is alive.

## Diagnostics and gotchas

* `/proc/net/tcp` is **permission denied** inside the guest (SELinux), so you
  cannot enumerate listeners that way. A python thread scan of
  `127.0.0.1:30000-50000`, `5555` and `5037` works.
* `adb mdns check` reports *mdns is not supported by this version of adb* in
  the Debian build; `adb37` is the one to use for mDNS-style discovery.
* `sys.usb.state=adb` and `init.svc.adbd=running` only tell you USB debugging
  is on; they do **not** mean a TCP listener exists. `service.adb.tcp.port`
  and `persist.adb.tcp.port` stay empty until `adb tcpip` is used.
* `ro.adb.secure=1`: the first connection always needs the RSA key
  authorisation prompt, so the phone screen must be unlocked.
* The shell's terminal broker needs its temp dir
  (`/data/user/0/in.otrail/cache`) to exist; if it is missing the shell fails
  with *"The temp directory … could not be written (ENOENT)"*.

## Open items

* The `pair` → `connect` handshake has **not** been run end to end; a pairing
  port and code are still needed to confirm it.
* `adb37` and its Termux prefix live only inside this guest. Nothing is
  bootstrapped by `shellSetup`, and no wrapper ships in the repo.
* If this becomes a supported workflow, add the install of `adb37` (Termux
  `android-tools` extraction) to the Debian shell setup, and consider a
  `otrail-adb` wrapper alongside `otrail-screen`.
