#!/usr/bin/env bash
set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
project=chargeline-bss
modules=(services/{gateway,commerce,charging,mediation,billing,insight} sandbox)
gib=$((1024 * 1024 * 1024))

compose() {
  local version
  version=$(sha256sum "$root/deploy/compose/images.env" | cut -c1-12)
  IMAGES_VERSION=$version docker compose --project-name "$project" --env-file "$root/deploy/compose/images.env" \
    --file "$root/deploy/compose/compose.yaml" "$@"
}

refuse() {
  printf 'cannot start: %s\n  measured: %s\n  fix: %s\n' "$1" "$2" "$3" >&2
  exit 2
}

in_gib() {
  awk -v bytes="$1" 'BEGIN { printf "%.1f GiB", bytes / 1073741824 }'
}

check_docker_memory() {
  local needed=$1 measured
  measured=${CHARGELINE_DOCKER_MEMORY:-$(docker info --format '{{.MemTotal}}')}
  [ "$measured" -ge "$needed" ] ||
    refuse "this profile needs $(in_gib "$needed") of Docker memory" "$(in_gib "$measured")" \
      "Docker Desktop, Settings, Resources, Memory: 10 GiB, then Apply and restart"
}

held_by_docker_vm() {
  ps -eo rss=,args= | awk '/[q]emu-system.*docker/ { total += $1 } END { printf "%d", total * 1024 }'
}

check_host_memory() {
  local profile_size=$1 needed=$((4 * gib)) measured held
  measured=${CHARGELINE_HOST_MEMORY:-$(($(awk '/^MemAvailable/ { print $2 }' /proc/meminfo) * 1024))}
  held=${CHARGELINE_DOCKER_HELD:-$(held_by_docker_vm)}
  [ "$held" -lt "$profile_size" ] || needed=$((2 * gib))
  [ "$measured" -ge "$needed" ] ||
    refuse "the machine needs $(in_gib "$needed") of free memory" "$(in_gib "$measured")" "close other heavy programs"
}

check_ports() {
  local own busy
  own=$(docker ps --filter "label=com.docker.compose.project=$project" --format '{{.Ports}}' |
    grep -oE '127\.0\.0\.1:[0-9]+(-[0-9]+)?' | cut -d: -f2 | awk -F- '{ for (port = $1; port <= $NF; port++) print port }' || true)
  busy=$(ss -Hltn | awk '{ print $4 }' | grep -oE '[0-9]+$' | sort -u |
    awk '$1 >= 21000 && $1 <= 21040' | grep -vxF -e "${own:-none}" | paste -sd' ' || true)
  [ -z "$busy" ] || refuse "a port between 21000 and 21040 is taken" "$busy" "stop the program that listens there"
}

wait_for_demo() {
  local filled=0 waited=0
  while [ "$filled" != 2 ]; do
    [ "$waited" -lt 180 ] || { echo "the demo lines are not there after 3 minutes, see scripts/stack.sh logs commerce" >&2; exit 1; }
    filled=$(compose exec -T postgres psql -U postgres -d commerce -Atc 'select count(distinct tenant_id) from msisdn')
    [ "$filled" = 2 ] || { sleep 2; waited=$((waited + 2)); }
  done
}

check_ground() {
  local needed
  case "$1" in
    core) needed=$((13 * gib / 2)) ;;
    full) needed=$((19 * gib / 2)) ;;
    *) usage ;;
  esac
  check_docker_memory "$needed"
  check_host_memory "$needed"
  check_ports
}

build_pages() {
  local version
  version=$(node --version 2>/dev/null || echo none)
  [[ $version == v24.* ]] || refuse "the web pages are built with Node 24" "$version" "install Node 24"
  (
    cd "$root/web"
    [ node_modules/.package-lock.json -nt package-lock.json ] || npm ci --ignore-scripts --no-fund
    npm run --silent build
  )
}

build_jars() {
  (cd "$root" && ./mvnw -q package -DskipTests)
}

build_images() {
  local jre module job jobs=()
  jre=$(sed -n 's/^JRE_IMAGE=//p' "$root/deploy/compose/images.env")
  for module in "${modules[@]}"; do
    docker build --quiet --build-arg "JRE_IMAGE=$jre" --build-arg "MODULE=$module" \
      --tag "chargeline/$(basename "$module"):local" --file "$root/deploy/Dockerfile" "$root" >/dev/null &
    jobs+=($!)
  done
  for job in "${jobs[@]}"; do
    wait "$job"
  done
}

up() {
  check_ground "$1"
  "$root/scripts/secrets.sh" init
  mkdir -p "$root/.local/audit-anchors"
  chmod 1777 "$root/.local/audit-anchors"
  [ "$2" = --no-build ] || { build_pages; build_jars; build_images; }
  [ "$1" != full ] || export TELEMETRY_ENABLED=true
  compose --profile "$1" up --detach --wait --wait-timeout 300
  "$root/scripts/tenant.sh" demo
  wait_for_demo
}

usage() {
  echo "usage: scripts/stack.sh up core|full [--no-build] | check core|full | build | images | down | status | logs <service> [lines|all]" >&2
  exit 64
}

case "${1:-}" in
  up) up "${2:-}" "${3:-}" ;;
  check) check_ground "${2:-}" ;;
  build) build_pages; build_jars; build_images ;;
  images) build_images ;;
  down) compose --profile full down ;;
  status) compose --profile full ps ;;
  logs) compose --profile full logs --no-color --tail "${3:-200}" "${2:?name a service}" ;;
  *) usage ;;
esac
