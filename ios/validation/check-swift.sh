#!/bin/sh
set -eu
project_dir=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
compiler=${SWIFT_COMPILER:-/Library/Developer/CommandLineTools/usr/bin/swiftc}
sdk=${SWIFT_SDK:-/Library/Developer/CommandLineTools/SDKs/MacOSX26.5.sdk}
mkdir -p "$project_dir/build"
"$compiler" -sdk "$sdk" -swift-version 5 -default-isolation MainActor -parse-as-library -emit-module -module-name trackAndTap "$project_dir"/trackAndTap/*.swift -emit-module-path "$project_dir/build/trackAndTap.swiftmodule"
"$compiler" -sdk "$sdk" -swift-version 5 -parse-as-library "$project_dir/trackAndTap/GameState.swift" "$project_dir/trackAndTap/GameProtocol.swift" "$project_dir/trackAndTap/MultipeerConnector.swift" "$project_dir/trackAndTap/MultipeerConnector+Delegates.swift.swift" "$project_dir/validation/SwiftLANHarness.swift" -o "$project_dir/build/SwiftLANHarness"
printf 'Swift app sources compiled; live harness: %s/build/SwiftLANHarness\n' "$project_dir"
