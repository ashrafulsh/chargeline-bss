#!/usr/bin/env bash
set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
cd "$root"
modules=(gateway commerce charging mediation billing insight sandbox)
socket=()

image() {
  sed -n "s/^$1_IMAGE=//p" deploy/compose/images.env
}

trivy() {
  docker run --rm --volume "$root:/repo:ro" --volume chargeline-bss-trivy:/root/.cache "${socket[@]}" \
    --workdir /repo "$(image TRIVY)" "$@"
}

secrets() {
  docker run --rm --volume "$root:/repo:ro" --workdir /repo "$(image GITLEAKS)" git --redact --no-banner .
}

code() {
  docker run --rm --volume "$root:/repo:ro" --workdir /repo "$(image SEMGREP)" \
    semgrep scan --metrics=off --error --severity ERROR --severity WARNING \
    --config p/java --config p/typescript --config p/dockerfile --config p/github-actions --config p/secrets \
    .
}

files() {
  local folder skipped=(--skip-dirs .local --skip-dirs '**/target' --skip-dirs '**/node_modules')
  while read -r folder; do
    skipped+=(--skip-dirs "${folder%/}")
  done < <(grep -E '^[^#].*/$' .git/info/exclude || true)
  trivy filesystem --scanners vuln,misconfig,secret --severity HIGH,CRITICAL --exit-code 1 --no-progress \
    --ignorefile .trivyignore.yaml --skip-files '**/pom.xml' "${skipped[@]}" .
}

images() {
  local module failed=0 socket=(--volume /var/run/docker.sock:/var/run/docker.sock)
  for module in "${modules[@]}"; do
    trivy image --scanners vuln --severity HIGH,CRITICAL --exit-code 1 --no-progress \
      --ignorefile .trivyignore.yaml "chargeline/$module:local" || failed=1
  done
  return "$failed"
}

case "${1:-}" in
  secrets | code | files | images) "$1" ;;
  *) echo "usage: scripts/scan.sh secrets|code|files|images" >&2; exit 64 ;;
esac
