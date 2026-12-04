# Track and Tap

The Kotlin/Compose Android app, with a desktop target for development and interoperability tests. The separate native Swift iOS app lives in [`../ios`](../ios). One host manages four life totals, starting at 40. Up to four guests can join the same table from any supported platform and control their own assigned seat.

Commands in this file run from the `android/` directory. See the [repository README](../README.md) for commands from the repository root and this Mac's `JAVA_HOME`/`DEVELOPER_DIR` setup. The former Kotlin iOS launcher and iOS targets have been removed; the two mobile apps are Swift iOS and Kotlin Android.

## Play together

1. Connect every device to the same Wi-Fi network. Allow local network access on iOS and allow the desktop app through the firewall when prompted.
2. Enter a name and choose **Create game** on one device. The host is a table controller; it does not consume a player seat.
3. On the other devices, choose **Join game** and select the discovered table. If discovery is unavailable, enter the host lobby’s IP address and port, such as `192.168.1.23:47652`.
4. The host can change seat assignments in the lobby, then start the game. The host controls all four life totals; each guest controls its own total.
5. **Reset life** returns all totals to 40 and brings everyone back to the lobby. **Leave** disconnects a guest; leaving as host ends the session for everyone.

The current host transport requires an IPv4-capable local network. Keep the host app in the foreground. This is a local Wi-Fi application: internet play, host migration, and background hosting are not implemented. Wi-Fi networks with client isolation can block device-to-device connections. Manual entry can work when Bonjour/mDNS discovery is blocked but direct TCP is allowed.

The companion Swift app in `../ios` has been migrated to the same portable protocol. Existing installations that still use Apple MultipeerConnectivity must be rebuilt and updated before they can join mixed iOS/Android sessions.

## Project layout

| Location | Purpose |
| --- | --- |
| `app/src/commonMain` | Shared Compose screens, game rules, JSON protocol, TCP session management |
| `app/src/androidMain` | Android NSD service discovery |
| `app/src/desktopMain` | Desktop launcher and JmDNS discovery |
| `app/src/commonTest` | Game rules and protocol tests |
| `app/src/desktopTest` | Real TCP multi-client integration tests |
| `androidApp` | Android application launcher |

The network protocol is documented in [docs/protocol.md](docs/protocol.md). Completed and pending checks are recorded in [docs/validation.md](docs/validation.md).

## Development requirements

- JDK 21 and the checked-in Gradle wrapper. Set `JAVA_HOME` to the JDK 21 home for terminal builds and select JDK 21 as Android Studio's Gradle JDK. A Gradle-managed JDK can be under `$HOME/.gradle/jdks/.../Contents/Home` even when it is not registered with `/usr/libexec/java_home`.
- Android: Android SDK platform 37.0, SDK Build Tools 36.0.0, and a device or emulator running Android 7.0/API 24 or later. Set `ANDROID_HOME` or create an untracked `local.properties` with `sdk.dir=/absolute/path/to/Android/sdk`.
- Desktop: a 64-bit system supported by Compose Multiplatform and JDK 21. Native installers must be produced on their target operating system.

The pinned build uses Kotlin 2.4.21, Compose Multiplatform 1.12.2, Android Gradle Plugin 9.3.1, and Gradle 9.7.0. The shared Android library uses the dedicated `com.android.kotlin.multiplatform.library` plugin; the Android application lives in a separate module.

## Run desktop

```sh
./gradlew :app:run -PskipAndroid=true
```

`-PskipAndroid=true` omits the Android launcher for desktop development and tests. The shared module still declares its Android target.

Create a native desktop installer on the current operating system:

```sh
./gradlew :app:packageDistributionForCurrentOS -PskipAndroid=true
```

## Build Android

In VS Code or Android Studio, open this `android/` directory. Run the following command in its integrated terminal with JDK 21 configured, or select the `androidApp` module in Android Studio:

```sh
./gradlew :androidApp:assembleDebug
```

The debug APK is produced at `androidApp/build/outputs/apk/debug/androidApp-debug.apk`. The build requires the SDK package `platforms;android-37.0`; the app targets API 36 and supports devices from API 24. The local SDK path is stored in ignored `local.properties`. On an emulator, a host running on the same development computer can be reached at `10.0.2.2:47652`; physical phones use the computer’s LAN address.

## Run Android in the emulator from VS Code

This Mac has the ARM64 virtual phone `TrackAndTap_API36_ARM64` installed. If it is already running, use the install/start commands below. To start it from a VS Code terminal:

```sh
tracktap_sdk="$HOME/Library/Android/sdk"
"$tracktap_sdk/emulator/emulator" -avd TrackAndTap_API36_ARM64 -no-snapshot -no-audio &
```

After the virtual phone has booted, install and launch the debug APK from the project directory:

```sh
tracktap_sdk="$HOME/Library/Android/sdk"
"$tracktap_sdk/platform-tools/adb" -e install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
"$tracktap_sdk/platform-tools/adb" -e shell am start -W -n com.trackandtap.android/.MainActivity
```

The `-e` option selects the emulator; specify a serial with `-s` if multiple emulators are running. Startup, portrait controls, automatic host discovery and live networking with the Swift connector have been checked in this virtual phone. See [validation details](docs/validation.md).

## Native iOS app

Open `../ios/trackAndTap.xcodeproj` in Xcode and run the **trackAndTap** scheme. The native Swift app builds independently of Gradle. Its current deployment target is iOS 26.4. See the [repository README](../README.md) for requirements and simulator build commands.

## Validate changes

Run shared rules/protocol tests and real TCP multi-client tests on the JVM:

```sh
./gradlew :app:desktopTest -PskipAndroid=true
```

The integration tests exercise simultaneous changes from four portable clients, duplicate requests, unauthorized seat changes, excess guests, late joining, malformed input, seat release, and host disconnects. They use loopback TCP and do not depend on service discovery.

Before shipping, verify on actual devices:

- Host on Android and join from iOS, then host on iOS and join from Android. Include at least two guests editing life simultaneously.
- Confirm every device converges to the same four totals, and each guest can edit only its assigned seat.
- Test automatic discovery and manual IP entry, seat reassignment, reset, a fifth guest, host loss, and leaving/rejoining.
- Rotate phones and check large life totals with accessibility text settings.

## Swift interoperability checks

On macOS, compile the companion Swift app sources and its command-line harness:

```sh
sh ../ios/validation/check-swift.sh
```

The script accepts `SWIFT_COMPILER` and `SWIFT_SDK` overrides when the compiler or macOS SDK lives elsewhere. Set `DEVELOPER_DIR` to the full Xcode developer directory if the global selection points at Command Line Tools; the [repository README](../README.md) shows an `xcrun` invocation for these overrides. Run the opt-in cross-language tests with the harness path:

```sh
TRACK_AND_TAP_SWIFT_HARNESS="$PWD/../ios/build/SwiftLANHarness" \
  ./gradlew :app:desktopTest -PskipAndroid=true --rerun-tasks
```

These tests use the actual Swift app connector. One checks a Kotlin host with Swift and Kotlin guests connected together; the other checks a Swift host with simultaneous Kotlin guests. Without the environment variable, these two cases are skipped.

Local Wi-Fi traffic uses unencrypted TCP and requires no account. Use a trusted network; this application does not provide authentication or internet-facing hosting.
