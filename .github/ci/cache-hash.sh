#!/usr/bin/env sh
# Computes deterministic SHA-256 hashes for CI cache layers.
# Used by both .github/ci/Dockerfile (to record pre-baked cache state)
# and .github/workflows/ci.yml (to skip actions/cache when the image is up to date).

set -eu

layer="${1:-}"

hash_files() {
  # Hash file paths and contents deterministically in sorted order.
  while IFS= read -r file; do
    [ -f "$file" ] || continue
    sha256sum "$file"
  done | sha256sum | awk '{print $1}'
}

case "$layer" in
  toolchain)
    {
      printf '%s\n' "kotlin"
      printf '%s\n' "config/common.module-template.yaml"
    } | LC_ALL=C sort | hash_files
    ;;
  deps)
    {
      printf '%s\n' "libs.versions.toml"
      printf '%s\n' "project.yaml"
      find config -maxdepth 1 -name '*.yaml' -type f 2>/dev/null || true
      find . \
        -path './.git' -prune -o \
        -path './build' -prune -o \
        -name 'module.yaml' -type f -print 2>/dev/null | sed 's|^\./||'
    } | LC_ALL=C sort -u | hash_files
    ;;
  *)
    echo "Usage: $0 <toolchain|deps>" >&2
    exit 1
    ;;
esac
