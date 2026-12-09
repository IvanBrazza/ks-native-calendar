#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
ROOT="$PWD"
# Pass an existing checkout as the first argument to build offline.
# The second argument selects an installed Android platform (35 in CI).
TEMP=""
if [[ $# -ge 1 ]]; then
  SDK=$(cd "$1" && pwd)
else
  TEMP=$(mktemp -d)
  trap 'rm -rf "$TEMP"' EXIT
  git clone --depth 1 https://github.com/jxlarrea/kiosk-satellite-plugins.git "$TEMP/upstream"
  SDK="$TEMP/upstream"
fi
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"; if [[ -n "$TEMP" ]]; then rm -rf "$TEMP"; fi' EXIT
cp -R "$SDK/sdk" "$SDK/tools" "$WORK/"
cp -R "$ROOT/src" "$ROOT/assets" "$ROOT/LICENSE" "$ROOT/kiosk-satellite-plugin.json" "$WORK/"
ARGS=(--android-platform "${2:-35}")
if [[ $# -ge 3 ]]; then
  ARGS+=(--version "$3")
fi
(cd "$WORK" && python3 tools/build.py "${ARGS[@]}")
mkdir -p "$ROOT/dist"
cp -R "$WORK/dist/." "$ROOT/dist/"
echo "Install the ZIP inside $ROOT/dist using Plugin Manager > Developer Tools > Install from ZIP."
