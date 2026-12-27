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
Usage: packaging/linux/package.sh [options]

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

case "$ARCH" in
  x86_64|amd64)
    ARCH="x86_64"
    NFPM_ARCH="amd64"
    ;;
  aarch64|arm64)
    ARCH="aarch64"
    NFPM_ARCH="arm64"
    ;;
  *)
    NFPM_ARCH="$ARCH"
    ;;
esac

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
STAGE="$WORK_DIR/stage"

install -Dm755 "$GUI_BIN" "$STAGE/usr/bin/guitarcraft"
install -Dm755 "$CLI_BIN" "$STAGE/usr/bin/guitarcraft-cli"
install -Dm644 "$SCRIPT_DIR/com.guitarcraft.app.desktop" "$STAGE/usr/share/applications/com.guitarcraft.app.desktop"
install -Dm644 "$SCRIPT_DIR/com.guitarcraft.app.mime.xml" "$STAGE/usr/share/mime/packages/com.guitarcraft.app.mime.xml"

DATE="$(date -u +%Y-%m-%d)"
mkdir -p "$STAGE/usr/share/metainfo"
sed -e "s|@VERSION@|${VERSION}|g" -e "s|@DATE@|${DATE}|g" \
  "$SCRIPT_DIR/com.guitarcraft.app.metainfo.xml.in" \
  > "$STAGE/usr/share/metainfo/com.guitarcraft.app.metainfo.xml"
chmod 0644 "$STAGE/usr/share/metainfo/com.guitarcraft.app.metainfo.xml"

while IFS= read -r -d '' icon_file; do
  rel="${icon_file#"$REPO_ROOT/assets/app-icon/hicolor/"}"
  install -Dm644 "$icon_file" "$STAGE/usr/share/icons/hicolor/$rel"
done < <(find "$REPO_ROOT/assets/app-icon/hicolor" -type f \( -name '*.png' -o -name '*.svg' \) -print0)

for doc in NOTICE LICENSE-MIT LICENSE-APACHE ATTRIBUTION.md THIRD_PARTY_NOTICES.md README.md licenses/MPL-2.0.txt licenses/Fonts-and-icons.txt; do
  install -Dm644 "$REPO_ROOT/$doc" "$STAGE/usr/share/doc/guitarcraft/$doc"
done

# Smoke tests on staged CLI binary
if version_out="$("$STAGE/usr/bin/guitarcraft-cli" --version 2>&1)"; then
  test -n "$version_out"
else
  rc=$?
  if [ "$rc" -ne 2 ]; then
    echo "guitarcraft-cli --version failed with exit code $rc: $version_out" >&2
    exit "$rc"
  fi
  commands_json="$("$STAGE/usr/bin/guitarcraft-cli" commands)"
  test -n "$commands_json"
fi

info_json="$("$STAGE/usr/bin/guitarcraft-cli" info "$REPO_ROOT/composeApp/src/desktopMain/resources/sample.gp")"
if [ -z "$info_json" ] || ! printf '%s' "$info_json" | grep -q '{'; then
  echo "Smoke test failed: expected non-empty JSON from guitarcraft-cli info" >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
OUT_DIR="$(cd "$OUT_DIR" && pwd)"

TARBALL="$OUT_DIR/guitarcraft-${VERSION}-linux-${ARCH}.tar.gz"
# Owned by root, so that extracting into / as root does not hand /usr to the build user.
tar -C "$STAGE" --owner=0 --group=0 --numeric-owner -czf "$TARBALL" usr
echo "Created $TARBALL"

if command -v nfpm >/dev/null 2>&1; then
  export VERSION NFPM_ARCH
  # The packages require the glibc the binaries were linked against (weak references are optional).
  GLIBC="$(objdump -T "$GUI_BIN" "$CLI_BIN" | awk '$2 != "w"' | grep -o 'GLIBC_[0-9.]*' | cut -d_ -f2 | sort -uV | tail -n 1)"
  [ -n "$GLIBC" ] || { echo "Failed to read the required glibc version" >&2; exit 1; }
  NFPM_CFG="$WORK_DIR/nfpm.yaml"
  sed -e "s|\${STAGE}|${STAGE}|g" -e "s|\${GLIBC}|${GLIBC}|g" "$SCRIPT_DIR/nfpm.yaml" > "$NFPM_CFG"
  # The in-app updater looks for the same architecture name as in the tarball.
  DEB_PKG="$OUT_DIR/guitarcraft-${VERSION}-linux-${ARCH}.deb"
  RPM_PKG="$OUT_DIR/guitarcraft-${VERSION}-linux-${ARCH}.rpm"
  (cd "$REPO_ROOT" && nfpm package -f "$NFPM_CFG" -p deb -t "$DEB_PKG")
  (cd "$REPO_ROOT" && nfpm package -f "$NFPM_CFG" -p rpm -t "$RPM_PKG")
  echo "Created $DEB_PKG and $RPM_PKG"
else
  echo "nfpm not found in PATH; skipping .deb and .rpm packaging"
fi
