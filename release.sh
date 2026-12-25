#!/usr/bin/env bash
# Publish a new HiOS Helper release that installed apps pick up as a self-update.
#   ./release.sh 1.2.0 "What changed (shown in the app)"
# Bumps versionCode/versionName, runs tests, builds + verifies the signed APK, commits, tags,
# pushes, and creates a GitHub release with the APK and update.json attached.
set -euo pipefail
cd "$(dirname "$0")"

VER="${1:?usage: ./release.sh <version> [notes]}"
NOTES="${2:-}"
REPO="linkles-agent/hios-helper"
export JAVA_HOME=${JAVA_HOME:-/usr/lib/jvm/java-17-openjdk-amd64}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}
BT="$ANDROID_HOME/build-tools/35.0.0"

[[ "$VER" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "version must look like 1.2.3"; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "working tree not clean; commit first"; exit 1; }
git rev-parse -q --verify "refs/tags/v$VER" >/dev/null && { echo "tag v$VER exists"; exit 1; }
[ -f keystore.properties ] || { echo "keystore.properties missing (release key)"; exit 1; }

OLD=$(grep -oP 'versionCode = \K[0-9]+' app/build.gradle.kts)
CODE=$((OLD + 1))
sed -i -E "s/versionCode = [0-9]+/versionCode = $CODE/; s/versionName = \"[^\"]+\"/versionName = \"$VER\"/" app/build.gradle.kts

./gradlew --no-daemon -q testDebugUnitTest assembleRelease

APK="dist/HiOS-Helper-$VER.apk"
mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk "$APK"
"$BT/apksigner" verify "$APK"
BADGE=$("$BT/aapt" dump badging "$APK" | head -1)
grep -q "versionCode='$CODE'" <<<"$BADGE" || { echo "APK version mismatch: $BADGE"; exit 1; }

SHA=$(sha256sum "$APK" | cut -d' ' -f1)
SIZE=$(stat -c%s "$APK")
python3 - "$VER" "$CODE" "$SHA" "$SIZE" "$NOTES" "$REPO" > dist/update.json <<'EOF'
import json, sys
ver, code, sha, size, notes, repo = sys.argv[1:]
print(json.dumps({
    "versionCode": int(code), "versionName": ver,
    "apk": f"https://github.com/{repo}/releases/download/v{ver}/HiOS-Helper-{ver}.apk",
    "sha256": sha, "size": int(size), "notes": notes,
}, indent=2))
EOF

git add app/build.gradle.kts
git commit -qm "Release $VER"
git tag -a "v$VER" -m "HiOS Helper $VER"
git push -q origin HEAD "v$VER"
gh release create "v$VER" "$APK" dist/update.json --repo "$REPO" --title "HiOS Helper $VER" \
  --notes "${NOTES:-HiOS Helper $VER}"$'\n\n'"SHA-256: \`$SHA\`"
echo "Released $VER (versionCode $CODE): https://github.com/$REPO/releases/tag/v$VER"
