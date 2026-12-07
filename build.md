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
5. Commit the changed source, archives, `catalog.json` and `SHA256SUMS` together.
6. Push to `main`; catalogue download URLs resolve against `main`, so verify the remote commit.

Keep all signing material outside the repository. Do not commit keys, passwords, keystores or
generated signing intermediates.
EOF