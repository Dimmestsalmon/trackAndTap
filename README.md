# Track and Tap

One repository contains the two mobile apps:

| Directory | App and tools |
| --- | --- |
| `ios/` | Native Swift/SwiftUI iOS app and Xcode project |
| `android/` | Kotlin/Compose Android app, with a desktop target for development and interoperability tests |

The former Kotlin iOS launcher has been removed. The Kotlin project keeps its Android and desktop targets; the iOS app is built independently in Xcode.

## Requirements

- iOS: macOS and Xcode with the iOS SDK and simulator support for the project's iOS 26.4 deployment target. Configure your signing team in Xcode to run on a physical device.
- Android: JDK 21, Android SDK platform `platforms;android-37.0`, and Build Tools 36.0.0. Set `ANDROID_HOME` or put `sdk.dir=/absolute/path/to/Android/sdk` in ignored `android/local.properties`.
- Android devices: Android 7.0/API 24 or later. The app targets API 36 and compiles against API 37.

Set `JAVA_HOME` to your JDK 21 home before running Gradle, and select JDK 21 as Android Studio's Gradle JDK. A Gradle-managed installation can be under `$HOME/.gradle/jdks/.../Contents/Home` even when `/usr/libexec/java_home` does not list it.

For Apple commands, use the full Xcode developer directory. If the global selection points at Command Line Tools, set `DEVELOPER_DIR` to your installed Xcode application's `Contents/Developer` directory before invoking `xcodebuild` or `xcrun`. This does not require changing the global tool selection.

On this Mac, the installed toolchain can be selected for the current terminal session with:

```sh
export JAVA_HOME="$HOME/.gradle/jdks/eclipse_adoptium-21-aarch64-os_x.2/jdk-21.0.13.1+2/Contents/Home"
export DEVELOPER_DIR="/Applications/Xcode.app/Contents/Developer"
```

Use your own installation paths on another machine. These environment variables do not change the Mac's global tool selection.

All terminal commands below run from the repository root.

## Run iOS

Open `ios/trackAndTap.xcodeproj` in Xcode, select the **trackAndTap** scheme and a simulator or device, then Run. The Swift app does not require Gradle.

Build for the simulator without device signing:

```sh
xcodebuild -project ios/trackAndTap.xcodeproj \
  -scheme trackAndTap -configuration Debug -sdk iphonesimulator \
  -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath ios/build/DerivedData \
  CODE_SIGNING_ALLOWED=NO build
```

## Run Android

Open the `android/` directory in Android Studio, select the **androidApp** module and a device or emulator, then Run. To build the debug APK from the terminal:

```sh
./android/gradlew -p android :androidApp:assembleDebug
```

The APK is `android/androidApp/build/outputs/apk/debug/androidApp-debug.apk`. With one emulator running, install and launch it:

```sh
tracktap_sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
"$tracktap_sdk/platform-tools/adb" -e install -r android/androidApp/build/outputs/apk/debug/androidApp-debug.apk
"$tracktap_sdk/platform-tools/adb" -e shell am start -W -n com.trackandtap.android/.MainActivity
```

Use `-s SERIAL` instead of `-e` when selecting a specific physical device or emulator. See [Android development instructions](android/README.md) for emulator setup and desktop packaging.

## Validate both implementations

Run Kotlin rules/protocol and loopback network tests:

```sh
./android/gradlew -p android :app:desktopTest -PskipAndroid=true
```

For the two opt-in Swift/Kotlin interoperability tests, first compile the native Swift app sources and harness, then run with its path:

```sh
SWIFT_COMPILER="$(xcrun --find swiftc)" \
SWIFT_SDK="$(xcrun --sdk macosx --show-sdk-path)" \
  sh ios/validation/check-swift.sh
TRACK_AND_TAP_SWIFT_HARNESS="$PWD/ios/build/SwiftLANHarness" \
  ./android/gradlew -p android :app:desktopTest -PskipAndroid=true --rerun-tasks
```

The interoperability cases are skipped when the harness variable is unset. These checks exercise protocol compatibility; physical-device behavior still needs testing. See [validation records](android/docs/validation.md).

To run the Kotlin desktop client:

```sh
./android/gradlew -p android :app:run -PskipAndroid=true
```

## Current networking

One host coordinates up to four guests. All devices currently need an IPv4-capable local network that permits direct TCP connections on port 47652. Bonjour/mDNS discovery is optional; manual host-address entry can be used when discovery is blocked. Keep the host in the foreground.

This directory consolidation does not change connectivity: Google Nearby Connections, automatic session resumption, background hosting, host migration, and internet play are not implemented. Traffic uses unencrypted TCP and there is no account authentication; use a trusted network. Older Swift installations using MultipeerConnectivity need to be rebuilt with the current protocol before joining Android clients.

See [the protocol](android/docs/protocol.md) and [Android development instructions](android/README.md) for details.
