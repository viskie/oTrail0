# oTraiL build, signing and catalogue publishing

## Environment

- JDK 21 (`JAVA_HOME`, e.g. `/tmp/jdk21`).
- Android SDK platform 37 / build-tools 36.0.0 (`ANDROID_HOME`, e.g. `/tmp/android-sdk`).
- Gradle wrapper 9.6.0; AGP 9.4.0.
- On this ARM64 host the x86_64 `aapt2` binaries need `qemu-x86_64-static`; wrap the cached
  build-tools and Gradle-transform `aapt2` executables if they fail with "Illegal instruction".

## Host

Build the host first so module compilers see current host classes:

```
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

APK signing for release uses `~/.local/share/otrail/otrail-release.p12`; its password is in
`~/.local/share/otrail/apk-signing-password`. Debug builds use the default debug keystore.

## Module signing material (never commit)

All signing material lives outside the repository under `~/.local/share/otrail/`:

- `module-signing.pem` — private key used to sign `modules/releases/catalog.json` and every
  module archive entry. Its public key is published in
  `modules/src/main/java/in/otrail/ModuleTrust.java` as `ModuleTrust.PUBLIC_KEY`.
- `module-signing-public.pem` — matching public key.
- `otrail-release.p12` — APK signing keystore, password in `apk-signing-password`.
- `god-install-password` — shared password used to derive `installSalt`/`installHash` for GOD
  and Debian Shell releases (PBKDF2WithHmacSHA256, 120000 iterations, 256 bits).
- `apk-signing-password` — password for `otrail-release.p12`.

Verify a catalogue with:

```
openssl dgst -sha256 -verify <(openssl pkey -in ~/.local/share/otrail/module-signing.pem -pubout) \
  -signature <sig> <payload>
```

## Building modules

KB and other small modules:

```
python3 scripts/build-module.py kb 1.0.0
```

GOD and Debian Shell (Debian Shell is `mod3`, built from `modules/mod1`):

```
python3 scripts/build-god.py package          # GOD + Debian Shell
python3 scripts/build-god.py package-debian    # Debian Shell only
```

Each build updates `modules/releases/catalog.json`, `modules/releases/SHA256SUMS` and writes a
new immutable `*.oTrail0` archive.

## Publishing

1. Build host first.
2. Run the module build commands sequentially (they update the same signed catalogue).
3. Verify the catalogue signature against `ModuleTrust.PUBLIC_KEY`.
4. Check each new archive hash, size and internal `module.json`.
5. Bump the version first: host `versionCode`/`versionName` in `app/build.gradle` (never reuse a number),
   and module `version` in its source + archive name. Every update must bump its version.
6. Commit the changed source, archives, `catalog.json` and `SHA256SUMS` together.
6. Push to `main`; catalogue download URLs resolve against `main`, so verify the remote commit.

## In-app update procedure

The host checks `releases/latest.json` (prefix `UpdateManifest.PREFIX`) via `AppUpdater`:

1. `AppUpdater.check(context, manual, callback)` fetches `latest.json`, parses it with `UpdateManifest`,
   and compares `versionCode` to the installed package (`AppUpdater.installed`).
2. If newer, it notifies (daily job `UpdateCheckService`, channel `updates`) and offers download.
3. `AppUpdater.download` streams the APK to `files/updates/candidate.part`, verifies size + SHA-256
   from `latest.json`, then `verifyPackage` checks package name, versionCode and signing certificate
   against the installed app.
4. On success the APK is moved to `files/updates/verified.apk`; `AppUpdater.install` launches the
   package installer (requires `REQUEST_INSTALL_PACKAGES`).
5. For imported phone builds, `prepareBuiltApk` validates the same identity/signing rules before
   copying to `verified.apk`.

`latest.json` must contain `versionCode`, `versionName`, `url` (raw GitHub APK URL), `size` (bytes)
and `sha256` (lowercase hex). Regenerate `releases/SHA256SUMS` whenever the APK changes.

## Where to find keys and secrets

All signing material lives outside the repository under `~/.local/share/otrail/` (never commit):

- `module-signing.pem` — private key for catalogue + module archives; public key in
  `modules/src/main/java/in/otrail/ModuleTrust.java` (`ModuleTrust.PUBLIC_KEY`).
- `module-signing-public.pem` — matching public key.
- `otrail-release.p12` — APK signing keystore (password in `apk-signing-password`).
- `god-install-password` — shared password for GOD/Debian Shell install hash derivation.
- `apk-signing-password` — password for `otrail-release.p12`.

Environment variables used by builds:

- `JAVA_HOME` (e.g. `/tmp/jdk21`), `ANDROID_HOME` (e.g. `/tmp/android-sdk`), `PATH` (JDK bin).
- aapt2 override: `-Pandroid.aapt2FromMavenOverride=/tmp/aapt2-wrap/aapt2` on ARM64 hosts.

## Keyboard / stock IME note

The KB module is an in-app keyboard: `KeyboardHost.attach(activity, editText)` disables the stock
soft keyboard for that field and renders the KB module below it. This does not stop Android's stock
keyboard globally; to use KB system-wide, enable "oTraiL KB" in Android keyboard settings (the
module's own screen opens `Settings.ACTION_INPUT_METHOD_SETTINGS`). The app UI only shrinks for the
stock IME when a field still has `showSoftInputOnFocus` enabled; fields using `attach` do not.

Keep all signing material outside the repository. Do not commit keys, passwords, keystores or
generated signing intermediates.
EOF
For the ARM64 native bridge and preview catalogue, follow the [Device Shell build guide](docs/device-shell.md).
