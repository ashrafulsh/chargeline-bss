#!/usr/bin/env bash
set -euo pipefail

secrets="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/secrets.sh"
CHARGELINE_SECRETS_DIR=$(mktemp -d)/secrets
export CHARGELINE_SECRETS_DIR

fingerprint() {
  (cd "$CHARGELINE_SECRETS_DIR" && sha256sum -- *)
}

mkdir "$CHARGELINE_SECRETS_DIR"
touch "$CHARGELINE_SECRETS_DIR/redis_password" "$CHARGELINE_SECRETS_DIR/ca.key"
"$secrets" init >/dev/null
first=$(fingerprint)
"$secrets" init >/dev/null
[ "$first" = "$(fingerprint)" ] || { echo "FAIL a second init changed a secret"; exit 1; }
echo "PASS a second init changes nothing"

for name in postgres_superuser postgres_billing_app keycloak_admin redis_password; do
  length=$(wc -c <"$CHARGELINE_SECRETS_DIR/$name")
  [ "$length" -eq 32 ] || { echo "FAIL $name has $length characters, expected 32"; exit 1; }
done
echo "PASS passwords have 32 characters"

grep -qxE '[0-9a-f]{64}' "$CHARGELINE_SECRETS_DIR/customer_master_key" ||
  { echo "FAIL the master key is not 64 hexadecimal digits"; exit 1; }
echo "PASS the master key has 256 bits"

[ "$(stat -c %a "$CHARGELINE_SECRETS_DIR")" = 700 ] || { echo "FAIL the folder is open to others"; exit 1; }
[ "$(stat -c %a "$CHARGELINE_SECRETS_DIR/ca.key")" = 600 ] || { echo "FAIL the authority key is open to others"; exit 1; }
grep -q CA:TRUE < <(openssl x509 -in "$CHARGELINE_SECRETS_DIR/ca.pem" -noout -ext basicConstraints) ||
  { echo "FAIL the authority cannot sign"; exit 1; }
echo "PASS the folder is private and the authority can sign"

"$secrets" network smf-one
authority="$CHARGELINE_SECRETS_DIR/ca.pem"
openssl verify -CAfile "$authority" -purpose sslserver "$CHARGELINE_SECRETS_DIR/network-port.pem" >/dev/null ||
  { echo "FAIL the port has no certificate for a server"; exit 1; }
openssl verify -CAfile "$authority" -purpose sslclient "$CHARGELINE_SECRETS_DIR/smf-one.pem" >/dev/null ||
  { echo "FAIL a network client has no certificate for a client"; exit 1; }
if openssl verify -CAfile "$authority" -purpose sslserver "$CHARGELINE_SECRETS_DIR/smf-one.pem" >/dev/null 2>&1; then
  echo "FAIL a network client can pretend to be the port"
  exit 1
fi
if "$secrets" network "../outside" 2>/dev/null; then
  echo "FAIL a network client may be named like a path"
  exit 1
fi
echo "PASS the port and a network client have certificates for their own use"

grep -q "Keycloak administration" < <("$secrets" show) || { echo "FAIL show prints no login"; exit 1; }
echo "PASS show prints the demo logins"
