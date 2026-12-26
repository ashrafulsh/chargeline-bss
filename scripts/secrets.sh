#!/usr/bin/env bash
set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
secrets_dir=${CHARGELINE_SECRETS_DIR:-$root/.local/secrets}

password_names=(
  postgres_superuser
  postgres_{commerce,charging,mediation,billing,insight}_{owner,app}
  rabbitmq_password redis_password keycloak_admin keycloak_gateway_client keycloak_users_client keycloak_commerce_client cursor_key audit_key elasticsearch_password grafana_admin
)

write_once() {
  local name=$1 content=$2
  [ -s "$secrets_dir/$name" ] || printf '%s' "$content" >"$secrets_dir/$name"
}

write_derived() {
  printf '%s' "$2" >"$secrets_dir/$1"
}

create_authority() {
  [ -s "$secrets_dir/ca.key" ] && [ -s "$secrets_dir/ca.pem" ] && return
  openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -days 825 \
    -subj "/CN=Chargeline local authority" \
    -addext "keyUsage=critical,keyCertSign,cRLSign" \
    -keyout "$secrets_dir/ca.key" -out "$secrets_dir/ca.pem" 2>/dev/null
  chmod 600 "$secrets_dir/ca.key"
}

issue() {
  local name=$1 use=$2 extra=${3:-}
  [ -s "$secrets_dir/$name.key" ] && [ -s "$secrets_dir/$name.pem" ] && return
  openssl req -new -newkey ec -pkeyopt ec_paramgen_curve:P-256 -nodes -subj "/CN=$name" \
    -keyout "$secrets_dir/$name.key" -out "$secrets_dir/$name.csr" 2>/dev/null
  openssl x509 -req -in "$secrets_dir/$name.csr" -CA "$secrets_dir/ca.pem" -CAkey "$secrets_dir/ca.key" \
    -set_serial "0x$(openssl rand -hex 16)" -days 800 -out "$secrets_dir/$name.pem" \
    -extfile <(printf 'basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature\nextendedKeyUsage=%s\n%s\n' "$use" "$extra") 2>/dev/null
  rm "$secrets_dir/$name.csr"
  if [ "$use" = serverAuth ]; then chmod 644 "$secrets_dir/$name.key"; else chmod 600 "$secrets_dir/$name.key"; fi
}

network_client() {
  [[ $1 =~ ^[a-z][a-z0-9-]{2,59}$ ]] || { echo "a network client has 3 to 60 small letters, digits and -" >&2; exit 64; }
  init >/dev/null
  issue "$1" clientAuth
  write_once "$1.password" "$(openssl rand -hex 16)"
}

init() {
  umask 022
  mkdir -p "$secrets_dir"
  chmod 700 "$secrets_dir"
  local name password
  for name in "${password_names[@]}"; do
    password=$(openssl rand -hex 16)
    write_once "$name" "$password"
  done
  write_once customer_master_key "$(openssl rand -hex 32)"
  write_once charging_master_key "$(openssl rand -hex 32)"
  write_derived rabbitmq_conf "default_user = chargeline
default_pass = $(<"$secrets_dir/rabbitmq_password")
"
  write_derived redis_conf "requirepass $(<"$secrets_dir/redis_password")
save \"\"
appendonly no
maxmemory 96mb
maxmemory-policy volatile-ttl
"
  create_authority
  issue network-port serverAuth "subjectAltName=DNS:localhost,DNS:charging,IP:127.0.0.1"
  echo "secrets are ready in $secrets_dir"
}

show() {
  [ -d "$secrets_dir" ] || { echo "no secrets yet: run scripts/secrets.sh init" >&2; exit 1; }
  printf '%-26s %-12s %s\n' "Keycloak administration" admin "$(<"$secrets_dir/keycloak_admin")"
  printf '%-26s %-12s %s\n' "RabbitMQ management" chargeline "$(<"$secrets_dir/rabbitmq_password")"
  printf '%-26s %-12s %s\n' "Grafana" admin "$(<"$secrets_dir/grafana_admin")"
  CHARGELINE_SECRETS_DIR=$secrets_dir "$root/scripts/identity.py" show
}

case "${1:-}" in
  init) init ;;
  show) show ;;
  network) [ $# -eq 2 ] || exit 64; network_client "$2" ;;
  *) echo "usage: scripts/secrets.sh init | show | network <client>" >&2; exit 64 ;;
esac
