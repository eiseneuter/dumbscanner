#!/bin/sh
# Baut DumbScanner.apk mit dem Android-SDK, JDK und Gradle, die Unity mitbringt.
set -e
cd "$(dirname "$0")"
A="$HOME/Unity/Hub/Editor/6000.6.10f1/Editor/Data/PlaybackEngines/AndroidPlayer"
export JAVA_HOME="$A/OpenJDK"

"$JAVA_HOME/bin/java" -cp "$A/Tools/gradle/lib/gradle-launcher-9.3.1.jar" \
    org.gradle.launcher.GradleMain --console=plain assembleRelease "$@"
cp app/build/outputs/apk/release/app-release.apk DumbScanner.apk
echo "Fertig: $(pwd)/DumbScanner.apk"
