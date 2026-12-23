#!/usr/bin/env bash
set -euo pipefail

stack="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/stack.sh"
gib=$((1024 * 1024 * 1024))
enough=$((16 * gib))
small=$((5 * gib))

expect_refusal() {
  local expected=$1 output status=0
  shift
  output=$(env "$@" "$stack" check core 2>&1) || status=$?
  [ "$status" -eq 2 ] || { echo "FAIL $expected: exit $status, expected 2: $output"; exit 1; }
  for part in "$expected" "measured:" "fix:"; do
    grep -qF "$part" <<<"$output" || { echo "FAIL $expected: \"$part\" is missing in: $output"; exit 1; }
  done
  echo "PASS refuses: $expected"
}

expect_refusal "6.5 GiB of Docker memory" CHARGELINE_DOCKER_MEMORY=$small CHARGELINE_HOST_MEMORY=$enough
expect_refusal "4.0 GiB of free memory" CHARGELINE_DOCKER_MEMORY=$enough CHARGELINE_HOST_MEMORY=$((3 * gib)) CHARGELINE_DOCKER_HELD=0
expect_refusal "2.0 GiB of free memory" CHARGELINE_DOCKER_MEMORY=$enough CHARGELINE_HOST_MEMORY=$gib CHARGELINE_DOCKER_HELD=$enough

python3 -c 'import socket, time
s = socket.socket()
s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
s.bind(("127.0.0.1", 21039))
s.listen()
time.sleep(60)' &
listener=$!
trap 'kill "$listener" 2>/dev/null || true' EXIT
until grep -q '127.0.0.1:21039 ' < <(ss -Hltn); do sleep 0.1; done
expect_refusal "a port between 21000 and 21040 is taken" CHARGELINE_DOCKER_MEMORY=$enough CHARGELINE_HOST_MEMORY=$enough
kill -0 "$listener" || { echo "FAIL the other program was stopped"; exit 1; }
echo "PASS the program on the port is untouched"
