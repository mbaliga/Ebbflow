#!/bin/bash
# Builds the shared engine for Apple and writes ios/Ebbflow.xcodeproj. Needs Xcode 26.4 or later, a JDK 17+ and XcodeGen.
set -euo pipefail
cd "$(dirname "$0")/.."
if [ -d ../core-rhythm/src/commonMain ]; then ../gradlew -p core assembleEbbflowCoreReleaseXCFramework --console=plain; fi
xcodegen generate --quiet
