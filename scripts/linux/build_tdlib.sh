#!/usr/bin/env bash
set -euo pipefail

# Pinned to the exact commit of desktopApp/third_party/tdlib/tdjson.dll (TDLib 1.8.70).
TDLIB_COMMIT="23383aef218a3123f02b744bfa91bde21056a814"
TDLIB_VERSION="1.8.70"
CONTAINER_IMAGE="ubuntu:22.04"
MODE="container"
SCRATCH_DIR="/tmp/paperplay-tdlib-build"
JOBS="2"

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
OUT_DIR="$REPO_ROOT/desktopApp/third_party/tdlib"

usage() {
  cat <<EOF
Usage: $0 [--container | --local-test-only] [--out-dir DIR] [--scratch DIR] [--jobs N]

Builds libtdjson.so at pinned TDLib commit $TDLIB_COMMIT ($TDLIB_VERSION)
for PaperPlay Linux desktop (JSON interface only; no TD_ENABLE_JNI).

  --container        Build inside $CONTAINER_IMAGE via podman or docker (default, releasable; glibc <= 2.35).
  --local-test-only  Build on the host toolchain into --out-dir (for local testing only; NOT releasable).
  --out-dir DIR      Output directory for libtdjson.so (default: desktopApp/third_party/tdlib).
  --scratch DIR      Scratch directory outside the repo for TDLib sources/build.
  --jobs N           Parallel compiler jobs (default: 2; use 1 on 8 GB RAM hosts).
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --container) MODE="container"; shift ;;
    --local-test-only) MODE="local"; shift ;;
    --out-dir) OUT_DIR="$2"; shift 2 ;;
    --scratch) SCRATCH_DIR="$2"; shift 2 ;;
    --jobs) JOBS="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "Unknown argument: $1" >&2; usage; exit 1 ;;
  esac
done

run_build_steps() {
  local src_dir="$1"
  local build_dir="$2"
  local install_dir="$3"
  local jobs="$4"
  local link_flags="$5"
  local extra_cmake="$6"

  mkdir -p "$src_dir" "$build_dir" "$install_dir"
  if [[ ! -d "$src_dir/.git" ]]; then
    git init "$src_dir"
    git -C "$src_dir" remote add origin https://github.com/tdlib/td.git
  fi
  if ! git -C "$src_dir" cat-file -e "${TDLIB_COMMIT}^{commit}" 2>/dev/null; then
    git -C "$src_dir" fetch --depth 1 origin "$TDLIB_COMMIT"
  fi
  git -C "$src_dir" checkout --force "$TDLIB_COMMIT"

  # shellcheck disable=SC2086
  cmake -S "$src_dir" -B "$build_dir" \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_INSTALL_PREFIX="$install_dir" \
    -DTD_ENABLE_JNI=OFF \
    -DCMAKE_SHARED_LINKER_FLAGS="$link_flags" \
    $extra_cmake

  nice -n 15 ionice -c 3 cmake --build "$build_dir" --target tdjson -j "$jobs"

  local built_so
  built_so="$(find "$build_dir" -maxdepth 2 -name 'libtdjson.so*' -type f | head -n 1)"
  if [[ -z "$built_so" ]]; then
    echo "ERROR: libtdjson.so not found in $build_dir" >&2
    exit 1
  fi
  mkdir -p "$install_dir"
  cp -f "$built_so" "$install_dir/libtdjson.so"
  strip --strip-unneeded "$install_dir/libtdjson.so"
}

if [[ "$MODE" == "container" ]]; then
  RUNTIME=""
  if command -v podman >/dev/null 2>&1; then
    RUNTIME="podman"
  elif command -v docker >/dev/null 2>&1 && docker info >/dev/null 2>&1; then
    RUNTIME="docker"
  else
    echo "ERROR: Neither podman nor a running docker daemon is available for $CONTAINER_IMAGE build." >&2
    echo "Start docker/podman and re-run: bash scripts/linux/build_tdlib.sh" >&2
    exit 1
  fi

  mkdir -p "$OUT_DIR"
  "$RUNTIME" run --rm -i \
    -v "$OUT_DIR:/out:Z" \
    -e TDLIB_COMMIT="$TDLIB_COMMIT" \
    -e JOBS="$JOBS" \
    "$CONTAINER_IMAGE" bash -s <<'CONTAINER_EOF'
set -euo pipefail
export DEBIAN_FRONTEND=noninteractive
apt-get update
apt-get install -y --no-install-recommends \
  ca-certificates git build-essential cmake gperf libssl-dev zlib1g-dev binutils

mkdir -p /tmp/td-src /tmp/td-build
git init /tmp/td-src
git -C /tmp/td-src remote add origin https://github.com/tdlib/td.git
git -C /tmp/td-src fetch --depth 1 origin "$TDLIB_COMMIT"
git -C /tmp/td-src checkout --force "$TDLIB_COMMIT"

cmake -S /tmp/td-src -B /tmp/td-build \
  -DCMAKE_BUILD_TYPE=Release \
  -DTD_ENABLE_JNI=OFF \
  -DOPENSSL_USE_STATIC_LIBS=ON \
  -DZLIB_USE_STATIC_LIBS=ON \
  -DZLIB_LIBRARY=/usr/lib/x86_64-linux-gnu/libz.a \
  -DCMAKE_SHARED_LINKER_FLAGS="-static-libstdc++ -static-libgcc -Wl,--exclude-libs,ALL"

cmake --build /tmp/td-build --target tdjson -j "$JOBS"
cp -f /tmp/td-build/libtdjson.so /out/libtdjson.so
strip --strip-unneeded /out/libtdjson.so
CONTAINER_EOF

  STATUS="RELEASABLE_CONTAINER_BUILD"
else
  run_build_steps \
    "$SCRATCH_DIR/src" \
    "$SCRATCH_DIR/build" \
    "$OUT_DIR" \
    "$JOBS" \
    "-static-libstdc++ -static-libgcc -Wl,--exclude-libs,ALL" \
    ""
  STATUS="NOT_RELEASABLE_LOCAL_TEST_ONLY"
fi

SO_PATH="$OUT_DIR/libtdjson.so"
SHA256="$(sha256sum "$SO_PATH" | awk '{print $1}')"
SIZE_BYTES="$(stat -c '%s' "$SO_PATH")"
MAX_GLIBC="$(objdump -T "$SO_PATH" | grep -oE 'GLIBC_[0-9]+\.[0-9]+(\.[0-9]+)?' | sort -Vu | tail -n 1 || echo unknown)"
NEEDED="$(readelf -d "$SO_PATH" | awk '/NEEDED|RPATH|RUNPATH/ {print}' | tr '\n' ';')"

echo "Built: $SO_PATH ($SIZE_BYTES bytes)"
echo "SHA256: $SHA256"
echo "Highest GLIBC: $MAX_GLIBC"
readelf -d "$SO_PATH" | grep -E 'NEEDED|RPATH|RUNPATH' || true
ldd "$SO_PATH" || true

if [[ "$MODE" == "container" ]]; then
  cat > "$OUT_DIR/LINUX_BUILD.txt" <<EOF
status=$STATUS
tdlib_version=$TDLIB_VERSION
tdlib_commit=$TDLIB_COMMIT
container_image=$CONTAINER_IMAGE
compiler=gcc/g++ (Ubuntu 22.04)
flags=-DCMAKE_BUILD_TYPE=Release -DTD_ENABLE_JNI=OFF -DOPENSSL_USE_STATIC_LIBS=ON -DZLIB_USE_STATIC_LIBS=ON -DCMAKE_SHARED_LINKER_FLAGS="-static-libstdc++ -static-libgcc -Wl,--exclude-libs,ALL"
build_date=$(date -u +%Y-%m-%dT%H:%M:%SZ)
size_bytes=$SIZE_BYTES
highest_glibc=$MAX_GLIBC
sha256=$SHA256
elf_deps=$NEEDED
EOF
fi
