#!/usr/bin/env sh
# Lightweight Gradle 8.7 bootstrapper. Downloads Gradle on first run.
set -eu
APP_HOME=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
GRADLE_VERSION=8.7
GRADLE_HOME_DIR="${GRADLE_USER_HOME:-$HOME/.gradle}/manual/gradle-$GRADLE_VERSION"
GRADLE_BIN="$GRADLE_HOME_DIR/bin/gradle"
if [ ! -x "$GRADLE_BIN" ]; then
  mkdir -p "$(dirname "$GRADLE_HOME_DIR")"
  ZIP_FILE="${TMPDIR:-/tmp}/gradle-$GRADLE_VERSION-bin.zip"
  URL="https://services.gradle.org/distributions/gradle-$GRADLE_VERSION-bin.zip"
  if command -v curl >/dev/null 2>&1; then
    curl -fL "$URL" -o "$ZIP_FILE"
  elif command -v wget >/dev/null 2>&1; then
    wget -O "$ZIP_FILE" "$URL"
  else
    echo "curl or wget is required to download Gradle $GRADLE_VERSION." >&2
    exit 1
  fi
  TMP_UNZIP="${TMPDIR:-/tmp}/gradle-unpack-$$"
  mkdir -p "$TMP_UNZIP"
  if command -v unzip >/dev/null 2>&1; then
    unzip -q "$ZIP_FILE" -d "$TMP_UNZIP"
  else
    echo "unzip is required to unpack Gradle." >&2
    exit 1
  fi
  rm -rf "$GRADLE_HOME_DIR"
  mkdir -p "$(dirname "$GRADLE_HOME_DIR")"
  mv "$TMP_UNZIP/gradle-$GRADLE_VERSION" "$GRADLE_HOME_DIR"
  rm -rf "$TMP_UNZIP" "$ZIP_FILE"
fi
exec "$GRADLE_BIN" -p "$APP_HOME" "$@"
