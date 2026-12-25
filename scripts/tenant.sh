#!/usr/bin/env bash
set -euo pipefail
shopt -s inherit_errexit

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
postgres=${CHARGELINE_POSTGRES_CONTAINER:-chargeline-bss-postgres-1}
databases=(commerce charging mediation billing insight)

usage() {
  echo "usage: scripts/tenant.sh create <slug> <name> <currency> <zone> <number prefix> | close <slug> | network <slug> <client> <notify address> | demo" >&2
  exit 64
}

sql() {
  local database=$1 statement=$2
  shift 2
  # shellcheck disable=SC2016
  docker exec -i "$postgres" sh -c '
    database=$1
    shift
    PGPASSWORD=$(cat "/run/secrets/postgres_${database}_owner") exec psql --no-psqlrc --quiet --tuples-only \
      --no-align --set ON_ERROR_STOP=1 --host 127.0.0.1 --username "${database}_owner" --dbname "$database" "$@"
  ' sh "$database" "$@" <<<"$statement"
}

ready_databases() {
  local database present
  for database in "${databases[@]}"; do
    present=$(sql "$database" "select to_regclass('tenant') is not null")
    if [ "$present" = t ]; then
      echo "$database"
    else
      echo "$database has no tables yet: start its service once and run this again" >&2
    fi
  done
}

known_id() {
  local slug=$1 database
  shift
  for database in "$@"; do
    sql "$database" "select id from tenant where slug = :'slug'" --set "slug=$slug"
  done | sort -u
}

store() {
  local slug=$1 name=$2 currency=$3 zone=$4 prefix=$5 ready id
  ready=$(ready_databases)
  mapfile -t ready <<<"$ready"
  [ -n "${ready[0]}" ] || { echo "no database has a tenant table" >&2; exit 1; }
  id=$(known_id "$slug" "${ready[@]}")
  [ "$(wc -l <<<"$id")" -eq 1 ] || { printf 'the databases disagree about the id of %s:\n%s\n' "$slug" "$id" >&2; exit 1; }
  [ -n "$id" ] || id=$(sql "${ready[0]}" "select uuidv7()")
  local database
  for database in "${ready[@]}"; do
    sql "$database" "
      insert into tenant (id, slug, name, currency, zone, number_prefix)
      select :'id'::uuid, :'slug', :'name', :'currency', (select name from pg_timezone_names where name = :'zone'), :'prefix'
      on conflict (id) do nothing" \
      --set "id=$id" --set "slug=$slug" --set "name=$name" --set "currency=$currency" \
      --set "zone=$zone" --set "prefix=$prefix"
  done
  echo "$id"
}

create() {
  local id
  id=$(store "$@")
  echo "$1 is $id"
  "$root/scripts/identity.py" admin "$1" "$id"
}

close() {
  local ready database
  ready=$(ready_databases)
  mapfile -t ready <<<"$ready"
  for database in "${ready[@]}"; do
    [ "$(sql "$database" "update tenant set status = 'CLOSED' where slug = :'slug' returning 'closed'" --set "slug=$1")" = closed ] ||
      { echo "$database knows no tenant $1" >&2; exit 1; }
  done
  echo "$1 is closed, its tokens get 403 from now on"
}

network() {
  local slug=$1 client=$2 notify=$3 stored
  [[ $notify =~ ^https?://[^/@]+/ ]] || { echo "the notify address needs a host and a path, such as http://smf.example/" >&2; exit 64; }
  "$root/scripts/secrets.sh" network "$client"
  stored=$(sql charging "
    insert into nf_registration
      (client_id, tenant_id, nf_name, node_functionality, cert_subject, notify_prefix)
    select :'client', id, name || ' SMF', 'SMF', 'CN=' || :'client', :'notify' from tenant where slug = :'slug'
    on conflict (client_id) do update set notify_prefix = excluded.notify_prefix
      where nf_registration.tenant_id = excluded.tenant_id
    returning 'stored'" --set "slug=$slug" --set "client=$client" --set "notify=$notify")
  [ "$stored" = stored ] || { echo "$slug is unknown to charging, or $client belongs to another tenant" >&2; exit 1; }
  "$root/scripts/identity.py" network "$client"
  echo "$client may charge for $slug"
}

demo() {
  local larkfield quillon
  larkfield=$(store larkfield "Larkfield Mobile" EUR Europe/Berlin LK)
  quillon=$(store quillon "Quillon Wireless" USD America/New_York QW)
  "$root/scripts/identity.py" demo "$larkfield" "$quillon"
  network larkfield smf-larkfield http://sandbox:21007/
  network quillon smf-quillon http://sandbox:21007/
}

case "${1:-}" in
  create) [ $# -eq 6 ] || usage; create "${@:2}" ;;
  close) [ $# -eq 2 ] || usage; close "$2" ;;
  network) [ $# -eq 4 ] || usage; network "${@:2}" ;;
  demo) demo ;;
  *) usage ;;
esac
