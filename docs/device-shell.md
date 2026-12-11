# Device Shell release candidate

Install the signed base APK over oTraiL 0.5.10 and refresh Extension modules. Activate KB, Debian Shell 2.2.0 and Device Shell 1.0.0. Activate FILES 1.4.0 for folder actions and TP 1.4.0 for the landscape editor keyboard.

In Debian Shell, choose **+ TAB → Android Device Shell** to run Android's own sh as the app UID. Debian Bash uses GOD's existing image. The PTY carries shell input and interrupts. Only an explicit execution capsule selects an android, deb or gpu destination. The module registers GPU commands and ships the vector-add shader. Its bounded local client talks to a same-UID service, which runs the host Vulkan executable off the UI thread. The native bridge reports hardware availability and checks the result against a CPU reference.

In **TP → CFG**, enable **Floating keyboard in landscape** and apply. Drag **Move keyboard** to position the active KB over the editor or terminal. The setting and last position persist. New Debian sessions in TP, the shell manager and the compact map shell bind two folders at startup. Use `/mnt/app-data` for oTraiL's data directory. With all-files access, `/mnt/phone` opens shared phone storage. With ordinary app permissions, it opens oTraiL's external files directory when mounted. Existing processes keep the paths they started with.

## Build

Use Linux, JDK 17, Android SDK platform android-37.0, build-tools 36.0.0 and NDK r27d. Set ANDROID_HOME, JAVA_HOME and ANDROID_NDK_HOME. The signed module packager needs the existing catalogue signing key. Start from the previous catalogue when reproducing this release.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
python3 scripts/test-device-shell.py
stage=$(mktemp -d)
git show 7ff85d4:modules/releases/catalog.json > "$stage/catalog.json"
for spec in 'device 1.0.0' 'shell-manager 2.2.0' 'files 1.4.0' 'docs 1.4.0'; do
  python3 scripts/build-module.py $spec --ref refs/tags/v0.5.11-rc.1 --output-dir "$stage" || exit 1
done
```

## Verification

The host harness covers PTY input, interrupts, exit status and cleanup, command discovery, socket protocol and capsule execution. Android compilation and JVM unit tests are separate checks. Physical GPU computation, Android permission dialogs, keyboard positioning and in-place upgrade still need a stock unrooted ARM64 phone.

On the phone, install with `adb install -r`. Disable GOD, open an Android tab, and run `id`, `tty`, `stty size`, and `help --all --no-color`. Compare names with the device's Toybox list. Use FILES to open a folder with spaces or a quote, insert its path, then deny storage access and verify the tab still accepts input. Interrupt a running command, resize and close a tab and check its exit status. Enable GOD, reopen Debian Bash, and check existing files and both /mnt paths. Run `gpu info`, `gpu selftest` and `gpu run vector-add 64` in each backend and through a capsule. Record the physical device, driver, numerical result, module versions and any unavailable capabilities. Disable Device Shell and check the unavailable-module message. Test the minimum-host rejection on an older base.
