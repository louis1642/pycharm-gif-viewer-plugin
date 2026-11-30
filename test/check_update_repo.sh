#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Luigi Catello
# Reads the published update repository with the IDE's own repository client, in a throwaway headless IDE
# (macOS), and checks that it offers this plugin, optionally at a given version.
#   test/check_update_repo.sh [expected-version] [repository-url]
set -euo pipefail

cd "$(dirname "$0")/.."
source test/sandbox.sh
run_sandbox_ide gifviewer-check-repo "$@" | grep -E '^(repository|offers|REPOSITORY|ERROR)'
