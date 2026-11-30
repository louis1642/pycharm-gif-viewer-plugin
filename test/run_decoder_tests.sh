#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Luigi Catello
# Decoder tests, no IDE window needed: generates synthetic GIFs covering every disposal method, frame offsets
# and transparency, then checks each (plus any GIFs passed as arguments) against Pillow, frame by frame.
#   test/run_decoder_tests.sh [extra.gif ...]
# Requires uv (Pillow and NumPy are fetched into a throwaway environment).
set -euo pipefail

cd "$(dirname "$0")/.."
IDE_HOME="${IDE_HOME:-/Applications/PyCharm.app}"
JAVA="$IDE_HOME/Contents/jbr/Contents/Home/bin/java"

./build.sh >/dev/null
WORK="$(mktemp -d "${TMPDIR:-/tmp}/gifviewer-decoder.XXXXXX")"
trap 'rm -rf "$WORK"' EXIT

uv run --quiet --with pillow python test/make_synthetic_gifs.py "$WORK/gifs" >/dev/null

failures=0
for gif in "$WORK"/gifs/*.gif "$@"; do
  out="$WORK/out/$(basename "$gif" .gif)-$RANDOM"
  if ! "$JAVA" -Djava.awt.headless=true -cp build/classes test/DumpFrames.java "$gif" "$out" >/dev/null; then
    echo "$(basename "$gif"): random-access seek differs from sequential decoding -> MISMATCH"
    failures=$((failures + 1))
    continue
  fi
  uv run --quiet --with pillow --with numpy python test/compare_frames.py "$gif" "$out" || failures=$((failures + 1))
done

if [[ $failures -eq 0 ]]; then echo "ALL DECODER TESTS PASSED"; else echo "$failures DECODER TEST(S) FAILED"; exit 1; fi
