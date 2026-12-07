#!/usr/bin/env bash
set -euo pipefail

JAVA_VERSION="$(java -version 2>&1 | head -n 1)"
if [[ "$JAVA_VERSION" != *'"25'* ]]; then
  echo "This project uses Fabric Loom 1.19.7, which requires JDK 25 to run Gradle." >&2
  exit 1
fi

if ! command -v gradle >/dev/null 2>&1; then
  echo "Gradle 9.9.3 was not found. Install Gradle and add it to PATH." >&2
  exit 1
fi

gradle --no-daemon clean build
echo "Build complete. The remapped mod JAR is in build/libs/"
