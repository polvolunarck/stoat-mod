#!/usr/bin/env bash
set -euo pipefail

if [ $# -lt 1 ]; then
  echo "Usage: $0 <path-to-for-android>" >&2
  exit 1
fi
TARGET="$1"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MOD_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"

if ! git -C "$TARGET" rev-parse --git-dir >/dev/null 2>&1; then
  echo "Error: $TARGET is not a git repo" >&2
  exit 1
fi

echo "Copying overlay into $TARGET ..."
cp -a "$MOD_ROOT/overlay/." "$TARGET/"

echo "Applying patches/hooks.patch ..."
if ! (cd "$TARGET" && git apply --3way "$MOD_ROOT/patches/hooks.patch"); then
  echo "Apply failed (conflicts). Conflicted files:" >&2
  (cd "$TARGET" && git diff --name-only --diff-filter=U >&2) || true
  exit 1
fi

echo "Installing Karma icon ..."
for d in mdpi hdpi xhdpi xxhdpi xxxhdpi; do
  base64 -d "$MOD_ROOT/assets/karma-$d.b64" > "$TARGET/app/src/main/res/mipmap-$d/ic_launcher.webp"
  base64 -d "$MOD_ROOT/assets/karma-$d.b64" > "$TARGET/app/src/main/res/mipmap-$d/ic_launcher_round.webp"
done
rm -f "$TARGET/app/src/main/res/drawable/ic_launcher_foreground.xml"
base64 -d "$MOD_ROOT/assets/karma-foreground.b64" > "$TARGET/app/src/main/res/drawable/ic_launcher_foreground.png"

echo "Setting versionCode from run number ..."
# versionCode cresce a cada build: sem isto toda atualização tinha o
# mesmo código e o app não detectava que foi atualizado (push parava).
VC=$((2000000 + ${GITHUB_RUN_NUMBER:-0}))
sed -i -E "s/versionCode = [0-9]+/versionCode = $VC/" "$TARGET/app/build.gradle.kts"
# versionName visível com o build: sem isto o app mostra só a versão
# do Stoat (v2.0.2) e não dá pra saber qual build está instalada.
sed -i -E "s/versionName = \"([0-9.]+)\"/versionName = \"\\1-karma.${GITHUB_RUN_NUMBER:-0}\"/" "$TARGET/app/build.gradle.kts"
grep -n "versionName" "$TARGET/app/build.gradle.kts" | head -1
grep -n "versionCode" "$TARGET/app/build.gradle.kts"

echo "Done."
