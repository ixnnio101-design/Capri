#!/usr/bin/env bash
set -euo pipefail

if ! command -v gradle >/dev/null 2>&1; then
  echo "Gradle 9.9.3 was not found. Install Gradle and add it to PATH." >&2
  exit 1
fi

gradle --no-daemon clean build
echo "Build complete. The remapped mod JAR is in build/libs/"
