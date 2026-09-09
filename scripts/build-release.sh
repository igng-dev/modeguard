#!/bin/sh
set -eu

BASE_DIR=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
"$BASE_DIR/mvnw" -B -ntp clean verify
"$BASE_DIR/scripts/verify-artifact.sh" --write-sha256
