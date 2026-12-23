#!/usr/bin/env bash
set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)

case "${1:-} $#" in
  "commerce 2" | "charging 2" | "mediation 2" | "billing 2" | "insight 2") ;;
  *)
    echo "usage: scripts/verify-audit.sh commerce|charging|mediation|billing|insight <slug of the operator>" >&2
    exit 64
    ;;
esac

exec "$root/scripts/verify_audit.py" "$1" "$2" \
  "${CHARGELINE_POSTGRES_CONTAINER:-chargeline-bss-postgres-1}" "${CHARGELINE_AUDIT_ANCHORS:-$root/.local/audit-anchors}"
