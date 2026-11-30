#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Luigi Catello
# End-to-end check in a throwaway, headless IDE instance with fresh config/system/plugin dirs
# (your real IDE settings and plugins are never touched).
#   test/run_selftest.sh <animated.gif> <different-animated.gif> [out-dir]
set -euo pipefail

cd "$(dirname "$0")/.."
GIF_A="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
GIF_B="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")"
OUT="${3:-build/selftest}"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"

source test/sandbox.sh

set +e
run_sandbox_ide gifviewer-selftest "$GIF_A" "$GIF_B" "$OUT" \
  | tee "$OUT/raw.log" | grep -E '^(PASS|FAIL|SELFTEST|starter|providers|frame after|after overwrite|final status|update source|layout check|snapshot|status was|IDE did not exit|THREAD|[a-zA-Z.]+(Exception|Error))'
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
