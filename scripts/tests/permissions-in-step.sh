#!/usr/bin/env bash
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
"$root/scripts/permissions.py" --check
echo "PASS the Java and the web list are made from the contract"

copy=$(mktemp -d)
trap 'rm -r "$copy"' EXIT
mkdir "$copy/scripts"
cp "$root/scripts/permissions.py" "$copy/scripts/"
(cd "$root" && cp --parents contracts/permissions.yaml web/src/session/permissions.ts \
  platform/platform-core/src/main/java/dev/chargeline/platform/core/Permission.java "$copy")

refuses() {
  if (cd "$copy" && scripts/permissions.py --check) >/dev/null 2>&1; then
    echo "FAIL $1 is not seen"
    exit 1
  fi
  echo "PASS $1 is seen"
  cp "$root/contracts/permissions.yaml" "$copy/contracts/"
}

sed -i 's/user.manage: { tenant: \[/&agent, /' "$copy/contracts/permissions.yaml"
refuses "a role added to the contract only"
echo "  user.manage: { tenant: [agent] }" >>"$copy/contracts/permissions.yaml"
refuses "a permission written twice"
echo "  user.look: { everybody: [agent] }" >>"$copy/contracts/permissions.yaml"
refuses "an unknown scope"
