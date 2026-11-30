#!/usr/bin/env bash
set -euo pipefail

if [ $# -lt 2 ]; then
  echo "Usage: $0 <path-to-for-android> <base-commit>" >&2
  exit 1
fi
TARGET="$1"
BASE="$2"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MOD_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

if [ ! -d "$TARGET/.git" ]; then
  echo "Error: $TARGET is not a git repo" >&2
  exit 1
fi

cd "$TARGET"
git fetch origin 2>/dev/null || true

echo "Refreshing overlay from $BASE..HEAD ..."
rm -rf "$MOD_ROOT/overlay"
mkdir -p "$MOD_ROOT/overlay"

for f in $(git diff --name-only --diff-filter=A "$BASE"..HEAD); do
  mkdir -p "$MOD_ROOT/overlay/$(dirname "$f")"
  cp "$TARGET/$f" "$MOD_ROOT/overlay/$f"
done

# copy icons (modified)
mkdir -p "$MOD_ROOT/overlay/app/src/main/res/drawable" "$MOD_ROOT/overlay/app/src/main/res/values"
if [ -f "$TARGET/app/src/main/res/drawable/ic_launcher_foreground.xml" ]; then
  cp "$TARGET/app/src/main/res/drawable/ic_launcher_foreground.xml" "$MOD_ROOT/overlay/app/src/main/res/drawable/"
fi
if [ -f "$TARGET/app/src/main/res/values/ic_launcher_background.xml" ]; then
  cp "$TARGET/app/src/main/res/values/ic_launcher_background.xml" "$MOD_ROOT/overlay/app/src/main/res/values/"
fi
for d in "$TARGET"/app/src/main/res/mipmap-*; do
  [ -d "$d" ] || continue
  base="$(basename "$d")"
  mkdir -p "$MOD_ROOT/overlay/app/src/main/res/$base"
  cp "$d"/ic_launcher*.webp "$MOD_ROOT/overlay/app/src/main/res/$base/" 2>/dev/null || true
done

mkdir -p "$MOD_ROOT/patches"
git diff --full-index "$BASE"..HEAD --diff-filter=M -- . ':(exclude)app/src/main/res/mipmap-*' ':(exclude)app/src/main/res/drawable/ic_launcher_foreground.xml' ':(exclude)app/src/main/res/values/ic_launcher_background.xml' > "$MOD_ROOT/patches/hooks.patch"

echo "$BASE" > "$MOD_ROOT/UPSTREAM_TESTED"
echo "Refreshed. UPSTREAM_TESTED=$BASE"
