#!/usr/bin/env bash
set -euo pipefail

check=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/check.sh
status=0
output=$(CHARGELINE_HOST_MEMORY=$((2 * 1024 * 1024 * 1024)) "$check" 2>&1) || status=$?
[ "$status" -eq 2 ] || { echo "FAIL low memory: exit $status, expected 2: $output"; exit 1; }
grep -qF "measured 2048 MiB" <<<"$output" || { echo "FAIL the measured value is missing in: $output"; exit 1; }
status=0
"$check" --hygiene --web >/dev/null 2>&1 || status=$?
[ "$status" -eq 64 ] || { echo "FAIL options that select no check: exit $status, expected 64"; exit 1; }
echo "PASS refuses to test on a machine that is short of memory"
