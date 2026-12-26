#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"

VERSION=""
OUT_DIR="$REPO_ROOT/dist"
ARCH="$(uname -m)"
SKIP_BUILD=0

usage() {
  cat <<'EOF'
Usage: packaging/macos/package.sh [options]

Options:
  --version <ver>   Package version (defaults to [workspace.package] version in rust/Cargo.toml)
  --out-dir <dir>   Output directory (default: dist)
  --arch <arch>     Target architecture (default: uname -m)
  --skip-build      Reuse existing release binaries without running cargo build
  -h, --help        Show this help message
EOF
}

while [ "$#" -gt 0 ]; do
  case "$1" in
    --version)
      VERSION="${2:?--version requires a value}"
      shift 2
      ;;
    --out-dir)
      OUT_DIR="${2:?--out-dir requires a value}"
      shift 2
      ;;
    --arch)
      ARCH="${2:?--arch requires a value}"
      shift 2
      ;;
    --skip-build)
      SKIP_BUILD=1
      shift
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      usage >&2
      exit 2
      ;;
  esac
done

if [ -z "$VERSION" ]; then
  VERSION="$(awk '
    /^\[workspace\.package\]/ { in_pkg=1; next }
    /^\[/ { in_pkg=0 }
    in_pkg && /^version[[:space:]]*=/ {
      gsub(/.*=[[:space:]]*"|".*/, "", $0)
      print $0
      exit
    }
  ' "$REPO_ROOT/rust/Cargo.toml")"
fi
VERSION="${VERSION#v}"
if [ -z "$VERSION" ]; then
  echo "Failed to determine version from rust/Cargo.toml" >&2
  exit 1
fi

SHORT_VERSION="${VERSION%%[-+]*}"
BUILD_SHA="$(git -C "$REPO_ROOT" rev-parse --short HEAD 2>/dev/null || echo unknown)"

if [ "$SKIP_BUILD" -eq 0 ]; then
  cargo build --manifest-path "$REPO_ROOT/rust/Cargo.toml" --release --locked -p guitarcraft -p guitarcraft-cli
fi

TARGET_DIR="${CARGO_TARGET_DIR:-$REPO_ROOT/rust/target}/release"
GUI_BIN="$TARGET_DIR/guitarcraft"
CLI_BIN="$TARGET_DIR/guitarcraft-cli"

if [ ! -x "$GUI_BIN" ] || [ ! -x "$CLI_BIN" ]; then
  echo "Missing release binary in $TARGET_DIR (expected guitarcraft and guitarcraft-cli)" >&2
  exit 1
fi

WORK_DIR="$(mktemp -d)"
trap 'rm -rf "$WORK_DIR"' EXIT

DMG_ROOT="$WORK_DIR/dmg"
APP_BUNDLE="$DMG_ROOT/GuitarCraft.app"
mkdir -p "$APP_BUNDLE/Contents/MacOS" "$APP_BUNDLE/Contents/Resources"

cp "$GUI_BIN" "$APP_BUNDLE/Contents/MacOS/GuitarCraft"
cp "$CLI_BIN" "$APP_BUNDLE/Contents/MacOS/guitarcraft-cli"
chmod 0755 "$APP_BUNDLE/Contents/MacOS/GuitarCraft" "$APP_BUNDLE/Contents/MacOS/guitarcraft-cli"

cp "$REPO_ROOT/assets/app-icon/guitarcraft.icns" "$APP_BUNDLE/Contents/Resources/GuitarCraft.icns"
for doc in NOTICE LICENSE-MIT LICENSE-APACHE ATTRIBUTION.md THIRD_PARTY_NOTICES.md licenses/MPL-2.0.txt licenses/Fonts-and-icons.txt; do
  mkdir -p "$(dirname "$APP_BUNDLE/Contents/Resources/$doc")"
  cp "$REPO_ROOT/$doc" "$APP_BUNDLE/Contents/Resources/$doc"
done

sed \
  -e "s|@VERSION@|${VERSION}|g" \
  -e "s|@SHORT_VERSION@|${SHORT_VERSION}|g" \
  -e "s|@BUILD_SHA@|${BUILD_SHA}|g" \
  "$SCRIPT_DIR/Info.plist.in" > "$APP_BUNDLE/Contents/Info.plist"

# Smoke tests on bundled CLI binary
if version_out="$("$APP_BUNDLE/Contents/MacOS/guitarcraft-cli" --version 2>&1)"; then
  test -n "$version_out"
else
  rc=$?
  if [ "$rc" -ne 2 ]; then
    echo "guitarcraft-cli --version failed with exit code $rc: $version_out" >&2
    exit "$rc"
  fi
  commands_json="$("$APP_BUNDLE/Contents/MacOS/guitarcraft-cli" commands)"
  test -n "$commands_json"
fi

info_json="$("$APP_BUNDLE/Contents/MacOS/guitarcraft-cli" info "$REPO_ROOT/composeApp/src/desktopMain/resources/sample.gp")"
if [ -z "$info_json" ] || ! printf '%s' "$info_json" | grep -q '{'; then
  echo "Smoke test failed: expected non-empty JSON from guitarcraft-cli info" >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
OUT_DIR="$(cd "$OUT_DIR" && pwd)"

DMG_PATH="$OUT_DIR/guitarcraft-${VERSION}-macos-${ARCH}.dmg"
hdiutil create -volname "GuitarCraft" -srcfolder "$DMG_ROOT" -ov -format UDZO "$DMG_PATH"
echo "Created $DMG_PATH"
