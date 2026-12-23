#!/usr/bin/env bash
set -euo pipefail
shopt -s inherit_errexit

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
cd "$root"
generated=target/notices/java.txt

generate() {
  ./mvnw -q license:aggregate-add-third-party \
    -Dlicense.outputDirectory="$root/target/notices" -Dlicense.thirdPartyFilename=java.txt \
    -Dlicense.excludedScopes=test -Dlicense.excludedGroups='dev\.chargeline' -Dlicense.useMissingFile=false
  echo "Chargeline BSS uses the following libraries, the shared test tools included. Each keeps its own licence."
  echo
  echo "Java"
  echo
  sed -nE 's/^ +(\(.*)$/  \1/p' "$generated" | LC_ALL=C sort -f
  echo
  echo "Web pages"
  echo
  python3 - web/package-lock.json <<'PYTHON'
import json
import sys

with open(sys.argv[1], encoding="utf-8") as lock:
    packages = json.load(lock)["packages"]
for path, package in sorted(packages.items()):
    if path and not package.get("dev"):
        name = path.rpartition("node_modules/")[2]
        print(f"  ({package.get('license', 'GPL or unknown')}) {name} (npm:{name}:{package['version']} - no url)")
PYTHON
  echo
  echo "Fonts"
  echo
  echo "  (OFL-1.1) IBM Plex Sans, IBM Plex Sans Condensed (web/src/ui/fonts/OFL.txt - https://github.com/IBM/plex)"
}

refuse_copyleft() {
  local offending
  offending=$(sed -E 's/^( *(\(([^()]|\([^()]*\))*\) )+).*\(([^ ]+) - .*$/\1 \4/' <<<"$1" |
    grep -E '\(.*(GNU|GPL|Affero|General Public)' | grep -vP '^(?!.* AND ).*\(.*\b(Apache|EPL|Eclipse|EDL|BSD|MIT|CDDL|MPL|Mozilla)\b' || true)
  [ -z "$offending" ] || { printf 'copyleft library without a decision record:\n%s\n' "$offending" >&2; exit 1; }
}

self_test() {
  local line
  (refuse_copyleft '  (EPL-2.0) (LGPL-2.1-only) dual (a:dual:1 - no url)') ||
    { echo "FAIL a dual licence with a permissive choice was refused"; exit 1; }
  for line in \
    '  (GNU Affero General Public License v3) (Commercial) strict (a:strict:1 - no url)' \
    '  (The GNU General Public License, v2 with Universal FOSS Exception) connector (a:connector:1 - no url)' \
    '  (Lesser General Public License (LGPL)) nested (a:nested:1 - no url)' \
    '  (MIT AND GPL-3.0-only) both apply (npm:both:1 - no url)' \
    '  (LGPL-2.1-only) named after a licence (MIT edition) (a:named:1 - no url)'; do
    ! (refuse_copyleft "$line") 2>/dev/null || { echo "FAIL accepted: $line"; exit 1; }
  done
  echo "PASS copyleft is refused, a permissive choice is accepted"
}

[ "${1:-}" != --self-test ] || { self_test; exit; }
notices=$(generate)
refuse_copyleft "$notices"
case "${1:-write}" in
  write) printf '%s\n' "$notices" >THIRD_PARTY_NOTICES ;;
  --check) diff -u THIRD_PARTY_NOTICES <(printf '%s\n' "$notices") || { echo "run scripts/notices.sh" >&2; exit 1; } ;;
  *) echo "usage: scripts/notices.sh [--check | --self-test]" >&2; exit 64 ;;
esac
