#!/usr/bin/env bash
# Applies the changes for Android to the submodules (laf, laf/clip).
# It's called by build.sh, and does nothing if they are already applied.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"

apply() {
  local dir="$ROOT/$1" patch="$ROOT/android/patches/$2"
  if git -C "$dir" apply --check --reverse "$patch" 2>/dev/null; then
    return
  fi
  echo "Applying $2"
  git -C "$dir" apply "$patch"
}

apply laf laf.patch
apply laf/clip laf-clip.patch
