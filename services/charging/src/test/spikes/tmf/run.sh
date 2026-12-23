#!/usr/bin/env bash
set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/../../../../../.." && pwd)
files=$root/.local/tmf
mkdir -p "$files"

fetch() {
  [ -f "$files/$1" ] || {
    curl --fail --silent --show-error --output "$files/$1.part" "https://raw.githubusercontent.com/tmforum-apis/$2"
    mv "$files/$1.part" "$files/$1"
  }
  echo "$3  $files/$1" | sha256sum --check --quiet
}

fetch TMF622.yaml TMF622_ProductOrder/a3825f95248eb04fb1c7e2321305bc99631168a4/TMF622-ProductOrdering-v5.0.0.oas.yaml \
  833d15f23c6e79c43594e68a236821669f1257426dedf51111e98fccdf30a3ba
fetch TMF678.yaml TMF678_CustomerBill/6d1628e7ac15f077083216f9bccd469e9f1af74f/TMF678-CustomerBill-v5.0.0.oas.yaml \
  661587c5d236e364199218046a6db4266c639ca443b9a4f312ab89f2c8c6c181

"$root/mvnw" --file "$root/services/charging/src/test/spikes/tmf/pom.xml" test
