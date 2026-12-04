# Track and Tap validation

Historical validation recorded on November 30, 2026. The shared game implementation, portable TCP protocol, desktop packaging, and Swift interoperability checks pass. Android debug packaging and Android emulator runtime checks are also verified. Physical device behavior, desktop layout, rotation and accessibility still require the checks listed below.

## Repository consolidation: December 4, 2026

The native Swift app now lives in `ios/` and the Kotlin Android project in `android/`, within one repository. Paths in the historical records below are relative to `android/` unless stated otherwise. The native Swift source-check script and harness are now `ios/validation/check-swift.sh` and `ios/build/SwiftLANHarness` from the repository root.

The optional Kotlin iOS launcher, iOS source set, and Kotlin iOS compilation targets were removed. There are two mobile apps: native Swift iOS and Kotlin Android. Kotlin's desktop target and its rules, protocol, network, and Swift interoperability tests remain. The consolidation preserves the existing network behavior and limitations.

The November 30 results below are historical evidence. Checks of the relocated tree are recorded separately below; commands are in the [repository README](../../README.md).

## Relocation validation: December 4, 2026

| Check | Result | Evidence and scope |
| --- | --- | --- |
| Native Swift sources and harness | Passed | Relocated `ios/validation/check-swift.sh` compiled the app sources and `SwiftLANHarness` |
| Native iOS simulator build for testing | Passed | `xcodebuild build-for-testing` compiled the native app and test targets for a generic iOS simulator; tests were not executed |
| Android debug APK | Passed | Relocated `:androidApp:assembleDebug` completed successfully |
| Kotlin rules, protocol, networking, and Swift interoperability | Passed | 15 tests; zero failures, errors, or skips: 5 `HostGameTest`, 3 `ProtocolTest`, 5 `NetworkIntegrationTest`, and 2 `SwiftInteropTest` cases |

The Swift source check used the script's default Command Line Tools compiler and macOS 26.5 SDK. The native simulator build used `DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer`, the `trackAndTap` scheme, `-sdk iphonesimulator`, the generic simulator destination, `ios/build/DerivedData`, and `CODE_SIGNING_ALLOWED=NO`.

The combined Android build and Kotlin test invocation used JDK 21 through `JAVA_HOME`, the relocated Swift harness through `TRACK_AND_TAP_SWIFT_HARNESS`, and the following command from the repository root:

```sh
./android/gradlew -p android --offline --no-daemon \
  :androidApp:assembleDebug :app:desktopTest --rerun-tasks
```

Gradle reported `BUILD SUCCESSFUL` in 28 seconds with 56 tasks. The test counts above were verified from the generated XML reports. The [repository README](../../README.md) records this Mac's toolchain paths. No global developer-tool settings were changed. Physical-device and simulator runtime testing were not repeated for this directory consolidation.

## Historical completed checks

| Check | Result | Evidence and scope |
| --- | --- | --- |
| Shared game rules | Passed | 5 `HostGameTest` cases |
| JSON protocol | Passed | 3 `ProtocolTest` cases |
| TCP sessions | Passed | 5 `NetworkIntegrationTest` cases using real loopback sockets |
| Swift and Kotlin interoperability | Passed | 2 `SwiftInteropTest` cases using the actual Swift app connector |
| Android debug APK build in VS Code | Passed | `:androidApp:assembleDebug` completed with `BUILD SUCCESSFUL in 10s`; shared Android code and launcher compiled |
| Android APK signature and manifest | Passed | `apksigner verify --verbose` succeeds with APK Signature Scheme v2; `aapt dump badging` confirms package and launcher |
| Android emulator startup and portrait screens | Passed | APK installed and launched from VS Code on the API 36 ARM64 Pixel 6a virtual phone; main, host, guest and confirmation screens inspected |
| Android host with simultaneous Swift guests | Passed | Two Swift clients received identical life changes, reset and disconnection state |
| Android guest with Swift host and concurrent peer | Passed | Android taps, host state and the other Swift guest converged to the same totals |
| Android emulator automatic discovery | Passed | Android discovered the Swift Bonjour service and joined it from the nearby games list |
| Android emulator host-loss recovery | Passed | Guest returned to the join screen with a visible disconnect message and no life controls |
| Android emulator crash check | Passed | Android crash log buffer remained empty and app process stayed alive after the session checks |
| Desktop application compilation | Passed | `:app:compileKotlinDesktop` |
| Native desktop application packaging | Passed | `:app:createDistributable`; generated `app/build/compose/binaries/main/app/TrackAndTap.app` |
| iOS simulator Kotlin compilation (removed target) | Historical pass | `:app:compileKotlinIosSimulatorArm64`; no longer part of this project |
| iOS device Kotlin compilation (removed target) | Historical pass | `:app:compileKotlinIosArm64`; no longer part of this project |
| Swift app sources and interoperability harness | Passed | Native Swift app source-check script compiled the app sources and `SwiftLANHarness`; now under `../ios/` |
| Original Swift iOS simulator application build | Passed | Full simulator application build completed after the user accepted the Xcode license |
| Kotlin iOS simulator application build (removed app) | Historical pass | Complete arm64 simulator app built after excluding x86_64 and giving the Swift launcher its own module name |
| Kotlin iOS launcher project syntax (removed app) | Historical pass | `plutil -lint` validated the former Info.plist and Xcode project |

The November 30 desktop test run completed **15 tests with zero failures, zero errors, and zero skips**: 5 game rule tests, 3 protocol tests, 5 network integration tests, and 2 Swift interoperability tests.

The TCP checks cover concurrent changes from four clients, duplicate and unauthorized requests, a fifth guest, late joining, malformed messages, seat release, host loss, leaving and hosting again on the same port, and rejecting an unexpected host session change. Cross-language checks cover a Kotlin host with Swift and Kotlin guests connected together, plus a Swift host with simultaneous Kotlin guests. These establish protocol compatibility over TCP; they do not establish physical Android or iOS device behavior.

## Android build evidence

The Android build was run in the user's VS Code integrated terminal with JDK 21. Its log is `build/android-vscode-build.log`. The project uses the locally installed SDK at `/Users/nephi/Library/Android/sdk`, configured through ignored `local.properties`. The installed command-line tools archive was checked against Google's published SHA-256 before installation. The SDK and its license were approved by the user.

The Compose Android dependencies require compile SDK 37. Both Android modules now compile against API 37, using the stable SDK package `platforms;android-37.0` revision 2 and Build Tools 36.0.0.

| APK property | Verified value |
| --- | --- |
| Artifact | `androidApp/build/outputs/apk/debug/androidApp-debug.apk` |
| Size | Approximately 12 MiB |
| Application ID | `com.trackandtap.android` |
| Version | 1.0.0 (code 1) |
| Minimum Android API | 24 |
| Target Android API | 36 |
| Compile Android API | 37 |
| Launcher | `com.trackandtap.android.MainActivity` |
| Signing | Debug APK; v2 signature verifies successfully |
| SHA-256 | `88e848b1febd0632665f4f0a07c8980a3ccaf5f410779660861f1b0efdf610f3` |

APK compilation, packaging, signature verification and manifest inspection were followed by the emulator runtime checks below. Physical phone testing remains pending.

## Android emulator runtime checks

The APK ran on AVD `TrackAndTap_API36_ARM64`: Pixel 6a, Android 16/API 36 plain AOSP ARM64 image revision 2, Android Emulator 37.3.10, 2 GiB RAM and a 2 GiB data partition. Cameras and microphone input were disabled. The emulator and APK were launched from VS Code's integrated terminal. The app was inspected and operated through its visible emulator window.

The Swift peers used the real Swift app connector compiled into the macOS `SwiftLANHarness` validation executable.

| Scenario | Observed result |
| --- | --- |
| Android startup | Main menu appeared with Create/Join controls; the host lobby initially disabled Start until guests joined |
| Android host, two Swift guests | Each guest received a distinct seat; their requested changes produced `[38, 37, 40, 40]` |
| Android host life controls | Plus/minus taps produced `[39, 36, 40, 40]`; both Swift peers logged the same revision 7 snapshot |
| Android reset | Confirmation restored all totals to 40 and returned everyone to the lobby, retaining both connected peers at revision 8 |
| Android host leave | Confirmation returned Android to the main menu and both Swift peers reported host disconnection |
| Android automatic discovery | Nearby games listed the Swift host; selecting it connected Android and assigned Player 2 |
| Swift host, Android guest and simultaneous Swift guest | Swift requested -3 for its seat; Android tapped +1, -1, -1 for its seat. Both Swift logs converged to `[37, 39, 40, 40]` at revision 7 while Android displayed 39 |
| Swift host stopped | Android returned to Join with a visible host-disconnected error; health controls were no longer shown |
| Final state | Android returned to the main menu; app process remained alive and the Android crash log buffer was empty |

Runtime evidence is under `build/`: `android-host-swift-guest-a.log`, `android-host-swift-guest-b.log`, `swift-host-android-guest.log`, and `swift-host-concurrent-guest.log`. Snapshot assertions against these logs passed. Temporary Swift processes and the test-only ADB port forward were stopped after verification. The emulator was left open at the end of that validation session; its current state has not been rechecked.

## Pending checks

| Check | Current result | Required next step |
| --- | --- | --- |
| Signed iOS device application | Unverified | Configure a signing team, build, and run on a physical iOS device |
| Desktop visual layout | Unverified | Inspect the desktop app; Android portrait screens were checked in the emulator |
| Physical device interoperability | Unverified | Test Android and iOS devices together with hosting in both directions and simultaneous guests |
| Automatic discovery on physical phones | Unverified | Android emulator discovery of the Swift host passed; verify Android/iOS physical phones and desktop mDNS on Wi-Fi |
| Rotation and accessibility | Unverified | Check portrait/landscape layout, large and negative totals, text scaling, and screen reader controls on devices |

At the time of the historical validation, both iOS simulator variants built and Android emulator runtime checks passed. The Kotlin iOS variant has since been removed; the native Swift app is the current iOS app. Signed iOS device builds and physical phone testing remain unverified. The user accepted the Xcode license during that validation session.

The removed Kotlin launcher had a minimum iOS version of 18.5 and emitted nonfatal native framework symbol/dSYM path warnings. Those requirements and warnings do not describe the current native Swift app, whose deployment target is iOS 26.4.

## Network conditions

The current host transport requires an **IPv4-capable local network**. All participating devices must share a network that permits direct device-to-device TCP traffic on port 47652. Discovery is optional; users can enter the host’s IPv4 address manually when multicast discovery is unavailable.

Existing Swift app installations using MultipeerConnectivity require an update to the migrated Swift app before joining Kotlin clients. Keep the host in the foreground; background hosting, internet play, and host migration are not implemented.

See [the README](../README.md) for build commands and the optional Swift harness test setup, and [the protocol](protocol.md) for the wire contract.
