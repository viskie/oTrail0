# Working on oTrail

Fetch `origin/main` before changing a module. Check `git status --short --branch` and use a separate worktree for a release if the current checkout contains other work.

## Where changes belong

- The host APK lives in `app/`. Android system roles, exported components, permission declarations and resources must be registered here. Downloaded DEX modules cannot add manifest components to an installed APK.
- `modules/api/` defines the interface exposed to downloaded code. The host-side loader, catalogue verification, module activity and workspace are in `modules/src/main/java/in/otrail/`.
- `modules/modN/src/` contains independently released UI and logic. Look up module IDs, entry classes and minimum compatible hosts in `scripts/build-module.py`. Set a new minimum host when a module calls a newly added host API.
- `UiConfig.java` and `AppStyle.java` define shared visual tokens. `ModuleAppearance` applies module button accents. TP, Debian Shell and Browser use the host purple button style. GOD and BTKEYBOARD retain their module controls. Preserve workspace input dispatch, HID queue ordering and user data when changing adjacent features.
- Android owns runtime grants and default roles. Check the current grant before asking, deliver results to the module that requested them, and keep incoming call and message handlers functional when a module screen is closed.

## Build and verify

Set `ANDROID_HOME` to the Android SDK and `JAVA_HOME` to JDK 17. Run `./gradlew :app:assembleDebug :app:testDebugUnitTest`. Once dependencies are cached, add `--offline`. Host JVM tests do not exercise Telecom, carrier delivery, a WebView login or Bluetooth hardware. Record exactly which paths were tested.

## Publish

1. Build the host first so the module compiler has the current host classes. Run `python3 scripts/build-module.py MODULE VERSION` for each changed module, sequentially since each command updates the same signed catalogue. Use a fresh version and the existing trusted signer.
2. Verify the catalogue against `ModuleTrust.PUBLIC_KEY`, then check each new archive's hash, size and internal manifest. Preserve historical catalogue and checksum entries even in sparse checkouts.
3. For a host update, bump the code and name in `app/build.gradle`, copy the APK into `releases/` and update `latest.json`, `SHA256SUMS` and the release notes. Compare its APK signer with the prior published APK.
4. Publish module archives and their catalogue together. Verify the remote commit on `main`, since catalogue download URLs resolve there. Keep signing material outside the repository.
