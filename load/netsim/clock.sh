#!/usr/bin/env bash
set -euo pipefail
shopt -s inherit_errexit

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
secrets=${CHARGELINE_SECRETS_DIR:-$root/.local/secrets}
identity=${CHARGELINE_KEYCLOAK:-http://127.0.0.1:21016}
service=${CHARGELINE_SERVICE:-http://127.0.0.1:21002}

[ $# -eq 1 ] || { echo "usage: load/netsim/clock.sh <time ahead, such as PT3911S or PT0S>" >&2; exit 64; }

tenant=$(docker exec "${CHARGELINE_POSTGRES_CONTAINER:-chargeline-bss-postgres-1}" \
  psql --username postgres --dbname charging --no-psqlrc --tuples-only --no-align --command "select id from tenant where slug = 'larkfield'")
access=$(curl --silent --fail-with-body --data-urlencode "client_secret@$secrets/keycloak_commerce_client" \
  --data "grant_type=client_credentials&client_id=chargeline-commerce" \
  "$identity/realms/chargeline/protocol/openid-connect/token" | jq --raw-output .access_token)
curl --silent --fail-with-body --request PUT --header "Authorization: Bearer $access" --header "Content-Type: application/json" \
  --data "$(jq --null-input --arg ahead "$1" '$ARGS.named')" "$service/internal/$tenant/test-clock" | jq .
