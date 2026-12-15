#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
cd "$REPO_ROOT"

: "${RUNNER_TEMP:?RUNNER_TEMP must be set}"
: "${GITHUB_RUN_NUMBER:?GITHUB_RUN_NUMBER must be set}"
: "${GITHUB_SHA:?GITHUB_SHA must be set}"
: "${GITHUB_STEP_SUMMARY:?GITHUB_STEP_SUMMARY must be set}"

BUILD_NUMBER="$GITHUB_RUN_NUMBER"
VERSION="${VERSION:-}"
if [[ "${GITHUB_REF_TYPE:-}" == tag ]]; then
    if [[ "${GITHUB_REF_NAME:-}" =~ ^ios-v([0-9]+\.[0-9]+\.[0-9]+)$ ]]; then
        VERSION="${BASH_REMATCH[1]}"
    else
        printf 'Unsupported iOS release tag: %s (expected ios-vX.Y.Z)\n' "${GITHUB_REF_NAME:-}" >&2
        exit 1
    fi
fi

SHORT_SHA="${GITHUB_SHA:0:7}"
PACKAGE_VERSION="${VERSION:-$SHORT_SHA}"
DERIVED_DATA="$RUNNER_TEMP/ipa-build"

XCODEBUILD_ARGS=(
    -project iosApp/CLHSPocket.xcodeproj \
    -scheme CLHSPocket \
    -configuration Release \
    -sdk iphoneos \
    -destination 'generic/platform=iOS' \
    -derivedDataPath "$DERIVED_DATA" \
    CODE_SIGN_IDENTITY=- \
    CODE_SIGN_STYLE=Manual \
    DEVELOPMENT_TEAM= \
    PROVISIONING_PROFILE_SPECIFIER= \
    AD_HOC_CODE_SIGNING_ALLOWED=YES \
    "CURRENT_PROJECT_VERSION=$BUILD_NUMBER"
)
if [[ -n "$VERSION" ]]; then
    XCODEBUILD_ARGS+=("MARKETING_VERSION=$VERSION")
fi
xcodebuild "${XCODEBUILD_ARGS[@]}" build

APP_PATH="$DERIVED_DATA/Build/Products/Release-iphoneos/CLHSPocket.app"
WIDGET_PATH="$APP_PATH/PlugIns/CLHSPocketWidgets.appex"
if [[ ! -d "$APP_PATH" ]]; then
    printf 'App bundle not found: %s\n' "$APP_PATH" >&2
    exit 1
fi
if [[ ! -d "$WIDGET_PATH" ]]; then
    printf 'Widget extension not found: %s\n' "$WIDGET_PATH" >&2
    exit 1
fi

check_arm64() {
    local bundle_path="$1"
    local executable_name executable_path architectures
    executable_name="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleExecutable' "$bundle_path/Info.plist")"
    executable_path="$bundle_path/$executable_name"
    if [[ ! -f "$executable_path" ]]; then
        printf 'Executable not found: %s\n' "$executable_path" >&2
        exit 1
    fi
    architectures="$(lipo -archs "$executable_path")"
    case " $architectures " in
        *" arm64 "*) ;;
        *)
            printf 'Expected arm64 in %s architectures, found: %s\n' "$bundle_path" "$architectures" >&2
            exit 1
            ;;
    esac
}

check_minimum_os() {
    local bundle_path="$1"
    local minimum_os
    minimum_os="$(/usr/libexec/PlistBuddy -c 'Print :MinimumOSVersion' "$bundle_path/Info.plist")"
    if [[ "$minimum_os" != 18.0 ]]; then
        printf 'Expected MinimumOSVersion 18.0 in %s, found: %s\n' "$bundle_path" "$minimum_os" >&2
        exit 1
    fi
}

check_arm64 "$APP_PATH"
check_arm64 "$WIDGET_PATH"
check_minimum_os "$APP_PATH"
check_minimum_os "$WIDGET_PATH"

APP_GROUP="$(/usr/libexec/PlistBuddy \
    -c 'Print :com.apple.security.application-groups:0' \
    iosApp/Sources/Platform/CLHSPocket.entitlements)"

check_app_group_entitlement() {
    local bundle_path="$1"
    local name="$2"
    local entitlements_path="$RUNNER_TEMP/${name}-entitlements.plist"
    if ! codesign -d --entitlements - --xml "$bundle_path" > "$entitlements_path" 2>/dev/null; then
        printf 'Unable to read signed entitlements from %s\n' "$bundle_path" >&2
        exit 1
    fi
    python3 - "$entitlements_path" "$APP_GROUP" "$bundle_path" <<'PY'
import plistlib
import sys

path, expected_group, bundle = sys.argv[1:]
with open(path, "rb") as entitlements_file:
    entitlements = plistlib.load(entitlements_file)
groups = entitlements.get("com.apple.security.application-groups", [])
if expected_group not in groups:
    raise SystemExit(f"{bundle} does not contain App Group {expected_group}; found {groups}")
print(f"{bundle} contains App Group {expected_group}")
PY
}

check_app_group_entitlement "$APP_PATH" app
check_app_group_entitlement "$WIDGET_PATH" widgets
codesign --verify --deep --strict "$APP_PATH"
codesign --verify --deep --strict "$WIDGET_PATH"

PACKAGE_DIR="$(mktemp -d "$RUNNER_TEMP/ipa-package.XXXXXX")"
mkdir -p "$PACKAGE_DIR/Payload"
ditto "$APP_PATH" "$PACKAGE_DIR/Payload/CLHSPocket.app"

IPA_PATH="$REPO_ROOT/CLHSPocket-${PACKAGE_VERSION}.ipa"
SHA_PATH="${IPA_PATH}.sha256"
(
    cd "$PACKAGE_DIR"
    zip -qry -X "$IPA_PATH" Payload
)
(
    cd "$REPO_ROOT"
    shasum -a 256 "$(basename "$IPA_PATH")" > "$(basename "$SHA_PATH")"
)
SHA256="$(awk '{print $1}' "$SHA_PATH")"

{
    printf '## iOS IPA\n\n'
    printf -- '- Version: %s\n' "$PACKAGE_VERSION"
    printf -- '- Build number: %s\n' "$BUILD_NUMBER"
    printf -- '- SHA-256: %s\n' "$SHA256"
} >> "$GITHUB_STEP_SUMMARY"

printf 'Created %s\nSHA-256 %s\n' "$IPA_PATH" "$SHA256"
