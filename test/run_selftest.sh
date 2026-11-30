#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Luigi Catello
# End-to-end check in a throwaway, headless IDE instance with fresh config/system/plugin dirs
# (your real IDE settings and plugins are never touched).
#   test/run_selftest.sh <animated.gif> <different-animated.gif> [out-dir]
set -euo pipefail

cd "$(dirname "$0")/.."
source scripts/ide-env.sh
LAUNCHER="$IDE_HOME/Contents/MacOS/pycharm"   # macOS launcher; this end-to-end test is macOS-only
[[ -x "$LAUNCHER" ]] || { echo "No IDE launcher at $LAUNCHER" >&2; exit 1; }
GIF_A="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
GIF_B="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")"
OUT="${3:-build/selftest}"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"

./build.sh >/dev/null
SANDBOX="$(mktemp -d "${TMPDIR:-/tmp}/gifviewer-sandbox.XXXXXX")"
trap 'rm -rf "$SANDBOX"' EXIT
mkdir -p "$SANDBOX"/{config,system,plugins,log,classes}

CLASSPATH="$(find "$IDE_LIB" -maxdepth 1 -name '*.jar' | tr '\n' ':')build/classes"
"$JAVAC" --release 21 -encoding UTF-8 -cp "$CLASSPATH" -d "$SANDBOX/classes" \
  $(find test/selftest/src -name '*.java')
cp -R test/selftest/resources/. "$SANDBOX/classes/"
(cd "$SANDBOX/classes" && zip -qr "$SANDBOX/plugins/gifviewer-selftest.jar" .)
cp build/distributions/pycharm-gif-viewer-*.jar "$SANDBOX/plugins/"

cat > "$SANDBOX/idea.properties" <<EOF
idea.config.path=$SANDBOX/config
idea.system.path=$SANDBOX/system
idea.plugins.path=$SANDBOX/plugins
idea.log.path=$SANDBOX/log
EOF

set +e
PYCHARM_PROPERTIES="$SANDBOX/idea.properties" "$LAUNCHER" gifviewer-selftest "$GIF_A" "$GIF_B" "$OUT" 2>&1 \
  | tee "$OUT/raw.log" | grep -E '^(PASS|FAIL|SELFTEST|starter|providers|frame after|after overwrite|final status|update source|snapshot|status was|IDE did not exit|THREAD|[a-zA-Z.]+(Exception|Error))'
set -e
cp "$SANDBOX/log/idea.log" "$OUT/idea.log"; grep -E " (ERROR|SEVERE) " "$OUT/idea.log" | grep -i -E "gifviewer|dev\.local" || true

status=0
grep -q '^SELFTEST PASSED' "$OUT/raw.log" || status=1

# The IDE has exited and saved its settings: the update configuration must survive a restart.
REPO_URL="$(grep -o 'https://[^"]*/updatePlugins\.xml' src/main/java/dev/local/gifviewer/UpdateSourceSetup.java | head -1)"
[[ -n "$REPO_URL" ]] || { echo "FAIL  could not read REPOSITORY_URL from UpdateSourceSetup.java"; exit 1; }
for file in updates.xml pluginUpdateSources.xml; do
  if grep -q -F "$REPO_URL" "$SANDBOX/config/options/$file" 2>/dev/null; then
    echo "PASS  saved on exit: $file contains the GitHub repository"
  else
    echo "FAIL  saved on exit: $file does not contain $REPO_URL"
    status=1
  fi
done
[[ $status -eq 0 ]] && echo "ALL SELFTEST CHECKS PASSED" || echo "SELFTEST CHECKS FAILED"
exit "$status"
