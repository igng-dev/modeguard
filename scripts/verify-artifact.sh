#!/bin/sh
set -eu

BASE_DIR=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
TARGET_DIR="$BASE_DIR/target"
PROJECT_VERSION=$(sed -n 's/^[[:space:]]*<version>\([^<]*\)<\/version>[[:space:]]*$/\1/p' "$BASE_DIR/pom.xml" | head -n 1)
PROJECT_API_VERSION=$(sed -n 's/^[[:space:]]*<modeguard\.api\.version>\([^<]*\)<\/modeguard\.api\.version>[[:space:]]*$/\1/p' "$BASE_DIR/pom.xml" | head -n 1)
EXPECTED_ARTIFACT="$TARGET_DIR/ModeGuard-$PROJECT_VERSION.jar"
TEMP_DIR=$(mktemp -d "${TMPDIR:-/tmp}/modeguard-artifact.XXXXXX")
trap 'rm -rf "$TEMP_DIR"' EXIT HUP INT TERM

if [ ! -f "$EXPECTED_ARTIFACT" ]; then
    echo "missing expected artifact: $EXPECTED_ARTIFACT" >&2
    exit 1
fi

artifact_count=$(find "$TARGET_DIR" -maxdepth 1 -type f -name 'ModeGuard-*.jar' | wc -l)
if [ "$artifact_count" -ne 1 ]; then
    echo "expected exactly one ModeGuard release JAR, found $artifact_count" >&2
    find "$TARGET_DIR" -maxdepth 1 -type f -name 'ModeGuard-*.jar' -print >&2
    exit 1
fi

plugin_version=$(unzip -p "$EXPECTED_ARTIFACT" plugin.yml \
    | sed -n 's/^version:[[:space:]]*//p' | tr -d '\r' | head -n 1)
manifest_version=$(unzip -p "$EXPECTED_ARTIFACT" META-INF/MANIFEST.MF \
    | sed -n 's/^Implementation-Version:[[:space:]]*//p' | tr -d '\r' | head -n 1)
manifest_api_version=$(unzip -p "$EXPECTED_ARTIFACT" META-INF/MANIFEST.MF \
    | sed -n 's/^Build-Target-API:[[:space:]]*//p' | tr -d '\r' | head -n 1)

if [ "$plugin_version" != "$PROJECT_VERSION" ]; then
    echo "plugin.yml version $plugin_version does not match POM $PROJECT_VERSION" >&2
    exit 1
fi
if [ "$manifest_version" != "$PROJECT_VERSION" ]; then
    echo "manifest version $manifest_version does not match POM $PROJECT_VERSION" >&2
    exit 1
fi
if [ "$manifest_api_version" != "$PROJECT_API_VERSION" ]; then
    echo "manifest target API $manifest_api_version does not match POM $PROJECT_API_VERSION" >&2
    exit 1
fi

find "$TARGET_DIR/classes" -type f -name '*.class' -printf '%P\n' | sort > "$TEMP_DIR/classes.expected"
jar tf "$EXPECTED_ARTIFACT" | awk '/\.class$/ { print }' | sort > "$TEMP_DIR/classes.actual"
if ! diff -u "$TEMP_DIR/classes.expected" "$TEMP_DIR/classes.actual"; then
    echo "artifact class set differs from target/classes" >&2
    exit 1
fi

for resource in config.yml plugin.yml; do
    unzip -p "$EXPECTED_ARTIFACT" "$resource" > "$TEMP_DIR/$resource.actual"
    if ! cmp -s "$TARGET_DIR/classes/$resource" "$TEMP_DIR/$resource.actual"; then
        echo "artifact $resource differs from target/classes/$resource" >&2
        exit 1
    fi
done
unzip -p "$EXPECTED_ARTIFACT" META-INF/LICENSE > "$TEMP_DIR/LICENSE.actual"
if ! cmp -s "$BASE_DIR/LICENSE" "$TEMP_DIR/LICENSE.actual"; then
    echo "artifact license differs from source LICENSE" >&2
    exit 1
fi

if [ "${1:-}" = "--write-sha256" ]; then
    # 只记录文件名，使 JAR 和校验文件一起移动到发布目录后仍可直接校验。
    (cd "$TARGET_DIR" && sha256sum "$(basename "$EXPECTED_ARTIFACT")") \
        > "$EXPECTED_ARTIFACT.sha256"
fi

echo "PASS: $EXPECTED_ARTIFACT"
echo "SHA-256: $(sha256sum "$EXPECTED_ARTIFACT" | awk '{print $1}')"
