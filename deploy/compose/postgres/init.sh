#!/usr/bin/env bash
set -euo pipefail

for service in commerce charging mediation billing insight; do
  psql --no-psqlrc --set ON_ERROR_STOP=1 --username postgres --dbname postgres \
    --set service="$service" \
    --set owner="${service}_owner" --set owner_file="/run/secrets/postgres_${service}_owner" \
    --set app="${service}_app" --set app_file="/run/secrets/postgres_${service}_app" <<'SQL'
\set owner_password `cat :owner_file`
\set app_password `cat :app_file`
create role :"owner" login password :'owner_password' nosuperuser nocreatedb nocreaterole nobypassrls;
create role :"app" login password :'app_password' nosuperuser nocreatedb nocreaterole nobypassrls;
alter role :"app" set idle_in_transaction_session_timeout = '60s';
alter role :"app" set transaction_timeout = '15min';
create database :"service" owner :"owner";
revoke all on database :"service" from public;
grant connect on database :"service" to :"app";
\connect :"service"
revoke all on schema public from public;
grant usage on schema public to :"app";
SQL
done
