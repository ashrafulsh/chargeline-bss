#!/usr/bin/env bash
set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
cd "$root"
logs=$root/target/check
fast=false
hygiene=false
web=false
module=

while [ $# -gt 0 ]; do
  case "$1" in
    --fast) fast=true ;;
    --hygiene) hygiene=true ;;
    --web) web=true ;;
    --module) module=${2:?name a module}; shift ;;
    *) echo "usage: scripts/check.sh [--fast] [--hygiene] [--web] [--module <name>]" >&2; exit 64 ;;
  esac
  shift
done

image() {
  sed -n "s/^$1_IMAGE=//p" deploy/compose/images.env
}

no_comments() {
  scripts/verify-no-comments.py --self-test && scripts/verify-no-comments.py
}

documents_are_not_ignored() {
  local hidden
  hidden=$(git status --ignored --porcelain --untracked-files=all | sed -n 's/^!! //p' |
    grep -E '^(docs|site|screenshots)/.*|^[^/]+\.md$' || true)
  [ -z "$hidden" ] || { printf 'ignored by git, but meant to be published:\n%s\n' "$hidden"; return 1; }
}

local_word_list() {
  local list=.local/refused-words.txt
  [ -f "$list" ] || { echo "no local word list, nothing to compare"; return 0; }
  ! git grep -I --untracked -niwFf "$list" -- ':!package-lock.json' ':!*/package-lock.json' ':!THIRD_PARTY_NOTICES'
}

event_schemas() {
  scripts/check-event-schemas.py --self-test && scripts/check-event-schemas.py
}

library_tables() {
  ! git grep --untracked -nE 'outbox_event|inbox_message' -- 'services/*/src/main'
}

shell_lint() {
  local files
  mapfile -t files < <(git ls-files --cached --others --exclude-standard '*.sh')
  docker run --rm --volume "$root:/repo:ro" --workdir /repo "$(image SHELLCHECK)" --exclude=SC2329 "${files[@]}"
}

script_tests() {
  local test
  scripts/notices.sh --self-test
  for test in scripts/tests/*.sh; do "$test"; done
}

java_format() {
  ./mvnw -q spotless:check
}

node_modules() {
  [ "$1/node_modules/.package-lock.json" -nt "$1/package-lock.json" ] || npm --prefix "$1" ci --ignore-scripts --no-fund
}

web_tests() {
  node_modules web
  node_modules e2e
  npm --prefix web run generate
  npm --prefix web run types
  npm --prefix e2e run types
  npm --prefix web run lint
  (cd e2e && ../web/node_modules/.bin/eslint --max-warnings 0 .)
  npm --prefix web test -- --coverage
  (cd web && node_modules/.bin/vite build --outDir ../target/pages --emptyOutDir --logLevel warn && node guards/check.ts ../target/pages)
  scripts/gallery.sh
}

java_tests() {
  local options=()
  [ -z "$module" ] || options+=(-pl ":$module" -am)
  if $fast; then
    options+=(-DskipITs -Djacoco.skip)
  fi
  ./mvnw "${options[@]}" -DexcludedGroups=undisturbed verify
  $fast || ./mvnw "${options[@]}" -Dgroups=undisturbed -Djacoco.skip verify
}

free=${CHARGELINE_HOST_MEMORY:-$(($(awk '/^MemAvailable/ { print $2 }' /proc/meminfo) * 1024))}
if ! $hygiene && ! $web && [ "$free" -lt $((3 * 1024 * 1024 * 1024)) ]; then
  echo "cannot start: the tests need 3 GiB of free memory, measured $((free / 1048576)) MiB; stop the stack or close other programs" >&2
  exit 2
fi

mkdir -p "$logs"
groups=()
$hygiene || $web || groups+=(java_tests)
$hygiene || [ -n "$module" ] || groups+=(web_tests)
$web || [ -n "$module" ] || groups+=(no_comments documents_are_not_ignored local_word_list event_schemas library_tables shell_lint script_tests java_format)

[ "${#groups[@]}" -gt 0 ] || { echo "these options together select no check" >&2; exit 64; }

declare -A running
for group in "${groups[@]}"; do
  "$group" >"$logs/$group.log" 2>&1 &
  running[$group]=$!
done

failed=0
for group in "${groups[@]}"; do
  if wait "${running[$group]}"; then
    echo "PASS $group"
  else
    failed=1
    echo "FAIL $group (log: target/check/$group.log)"
    tail -n 40 "$logs/$group.log"
  fi
done

[ ! -f "$logs/web_tests.log" ] || $hygiene || [ -n "$module" ] || grep -aoE 'Tests +.*(passed|failed).*' "$logs/web_tests.log" | sed 's/^/web: /' || true
$hygiene || $web || awk -F'[:,]' '
  /^\[(INFO|WARNING|ERROR)\] Tests run: [0-9]+, Failures: [0-9]+, Errors: [0-9]+, Skipped: [0-9]+$/ { run += $2; bad += $4 + $6; skipped += $8 }
  END { printf "tests: %d run, %d failed, %d skipped\n", run, bad, skipped }' "$logs/java_tests.log"
exit "$failed"
