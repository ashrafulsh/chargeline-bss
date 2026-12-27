#!/usr/bin/env bash
set -euo pipefail
shopt -s inherit_errexit

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
secrets=${CHARGELINE_SECRETS_DIR:-$root/.local/secrets}
port=${CHARGELINE_NCHF:-https://localhost:21003}
identity=${CHARGELINE_KEYCLOAK:-http://127.0.0.1:21016}
client=${NETSIM_CLIENT:-smf-larkfield}
mib=1048576
notify=${NETSIM_NOTIFY:-http://sandbox:21007/smf/notify?client=netsim}

usage() {
  echo "usage: load/netsim/session.sh <tobias|ilse|phone number> s2 | roaming | open [<rating group>] | again | update <used> | release [<used>] | sms | sms-again
  <used> is in MiB, or in bytes with a B behind it: 9 or 5120000B" >&2
  exit 64
}

token() {
  curl --silent --fail-with-body --data-urlencode "client_secret@$secrets/$client.password" \
    --data "grant_type=client_credentials&client_id=$client" \
    "$identity/realms/chargeline/protocol/openid-connect/token" | jq --raw-output .access_token
}

subscriber() {
  local number=$1
  case "$number" in
    tobias) number=+9995550101 ;;
    ilse) number=+9995550102 ;;
  esac
  docker exec -i "${CHARGELINE_POSTGRES_CONTAINER:-chargeline-bss-postgres-1}" \
    psql --username postgres --dbname charging --no-psqlrc --tuples-only --no-align --set "number=$number" \
    <<<"select supi from charged_subscription where msisdn = :'number' and state <> 'TERMINATED'"
}

send() {
  local path=$1
  jq . <<<"$report"
  curl --silent --show-error --http2 --cacert "$secrets/ca.pem" --cert "$secrets/$client.pem" --key "$secrets/$client.key" \
    --header "Authorization: Bearer $access" --header "Content-Type: application/json" --data @- \
    --dump-header "$state/headers" --output "$state/body" --write-out 'HTTP %{http_version} %{http_code}\n' "$port$path" <<<"$report"
  jq . "$state/body" 2>/dev/null || true
  : >"$state/body"
}

build() {
  local sequence=$1 used=${2:-} asks=$3
  report=$(jq --null-input --compact-output \
    --arg supi "$supi" --arg now "$(date --utc +%Y-%m-%dT%H:%M:%SZ)" --argjson charging "$charging" --arg notify "$notify" \
    --argjson sequence "$sequence" --argjson used "${used:-null}" --argjson asks "$asks" --argjson group "$group" '
    {subscriberIdentifier: $supi, invocationTimeStamp: $now, invocationSequenceNumber: $sequence,
     nfConsumerIdentification: {nodeFunctionality: "SMF"},
     pDUSessionChargingInformation: {chargingId: $charging},
     multipleUnitUsage: [{ratingGroup: $group}
       + (if $asks then {requestedUnit: {}} else {} end)
       + (if $used then {usedUnitContainer: [{localSequenceNumber: $sequence, totalVolume: $used}]} else {} end)]}
    + (if $sequence == 1 and $notify != "" then {notifyUri: $notify} else {} end)')
}

keep() {
  jq --null-input --arg session "$session" --argjson charging "$charging" --argjson sequence "$sequence" \
    --argjson last "$report" --arg call "$call" --argjson group "$group" '$ARGS.named' >"$state/session.json"
}

resume() {
  [ -s "$state/session.json" ] || { echo "no session is open for $who" >&2; exit 1; }
  session=$(jq --raw-output .session "$state/session.json")
  charging=$(jq .charging "$state/session.json")
  sequence=$(jq .sequence "$state/session.json")
  group=$(jq '.group // 10' "$state/session.json")
  report=$(jq --compact-output .last "$state/session.json")
  call=$(jq --raw-output .call "$state/session.json")
}

bytes() {
  case "$1" in
    *B) echo "${1%B}" ;;
    *) echo "$(($1 * mib))" ;;
  esac
}

open() {
  group=${1:-10}
  charging=$((RANDOM * 32768 + RANDOM))
  sequence=1
  build 1 "" true
  send /nchf-convergedcharging/v3/chargingdata
  session=$(sed -n 's#^[Ll]ocation: .*/\([0-9a-f-]*\).*#\1#p' "$state/headers")
  [ -n "$session" ] || exit 1
  call=create
  keep
}

message() {
  report=$1
  jq --null-input --argjson last "$report" '$ARGS.named' >"$state/message.json"
  send /nchf-convergedcharging/v3/chargingdata
}

sms() {
  jq --null-input --compact-output --arg supi "$supi" --arg now "$(date --utc +%Y-%m-%dT%H:%M:%SZ)" \
    --argjson charging "$((RANDOM * 32768 + RANDOM))" '
    {subscriberIdentifier: $supi, invocationTimeStamp: $now, invocationSequenceNumber: 0,
     oneTimeEvent: true, oneTimeEventType: "IEC", chargingId: $charging,
     nfConsumerIdentification: {nodeFunctionality: "SMSF"},
     multipleUnitUsage: [{ratingGroup: 40, usedUnitContainer: [
       {localSequenceNumber: 1, triggerTimestamp: $now, serviceSpecificUnits: 1}]}]}'
}

sms_again() {
  [ -s "$state/message.json" ] || { echo "no message was sent for $who" >&2; exit 1; }
  jq --compact-output --arg now "$(date --utc +%Y-%m-%dT%H:%M:%SZ)" \
    '.last + {invocationTimeStamp: $now, retransmissionIndicator: true}' "$state/message.json"
}

report_use() {
  call=$1
  sequence=$((sequence + 1))
  build "$sequence" "$2" "$3"
  keep
  send "/nchf-convergedcharging/v3/chargingdata/$session/$call"
}

[ $# -ge 2 ] || usage
who=$1
state=$root/.local/netsim/${who#+}
mkdir -p "$state"
access=$(token)
supi=$(subscriber "$who")
[ -n "$supi" ] || { echo "there is no line $who" >&2; exit 1; }

case "$2" in
  open) open "${3:-10}" ;;
  update) [ $# -eq 3 ] || usage; resume; report_use update "$(bytes "$3")" true ;;
  release) resume; report_use release "$(bytes "${3:-0}")" false ;;
  again) resume; [ "$call" != create ] || { echo "only an update or a release is sent again here" >&2; exit 1; }
    send "/nchf-convergedcharging/v3/chargingdata/$session/$call" ;;
  roaming)
    open 20
    sleep "${NETSIM_PAUSE:-1}"
    report_use update 2048000000 true
    sleep "${NETSIM_PAUSE:-1}"
    report_use update 506880000 true
    ;;
  sms) message "$(sms)" ;;
  sms-again) message "$(sms_again)" ;;
  s2)
    open
    sleep "${NETSIM_PAUSE:-1}"
    report_use update $((9 * mib)) true
    sleep "${NETSIM_PAUSE:-1}"
    report_use update $((10 * mib)) true
    sleep "${NETSIM_PAUSE:-1}"
    report_use release $((10 * mib)) false
    ;;
  *) usage ;;
esac
