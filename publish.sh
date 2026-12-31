#!/usr/bin/env bash
# Build the current APK, stage it with a manifest, and push both to Vercel.
#
#   ./publish.sh "A kinder ending."
#
# The note is optional and shows up in the app's update check. versionCode
# and versionName are read from app/build.gradle.kts, so bump them there
# before publishing or phones will not see a new build.
#
# This publishes the *release* build. It is signed with the same debug key
# as every other build here, so it installs straight over the last one, and
# R8 takes it from 3.8 MB to about 0.7.
set -euo pipefail
cd "$(dirname "$0")"

NOTES="${1:-}"
GRADLE="${GRADLE:-$HOME/.gradle/wrapper/dists/gradle-8.7-bin/*/gradle-8.7/bin/gradle}"
GRADLE=$(ls -d $GRADLE 2>/dev/null | head -1)
[ -x "$GRADLE" ] || { echo "No gradle at $GRADLE — set GRADLE=/path/to/gradle" >&2; exit 1; }

CODE=$(grep -oE 'versionCode *= *[0-9]+' app/build.gradle.kts | grep -oE '[0-9]+')
NAME=$(grep -oE 'versionName *= *"[^"]+"' app/build.gradle.kts | sed 's/.*"\(.*\)"/\1/')
[ -n "$CODE" ] && [ -n "$NAME" ] || { echo "Could not read the version." >&2; exit 1; }

BASE="https://treasure-updates.vercel.app"
APK=app/build/outputs/apk/release/app-release.apk

echo "Building $NAME ($CODE)…"
"$GRADLE" :app:assembleRelease --console=plain -q

# Refuse to publish a manifest that points at a build nobody can install.
LIVE=$(curl -fsS --max-time 20 "$BASE/update.json" 2>/dev/null \
       | grep -oE '"versionCode" *: *[0-9]+' | grep -oE '[0-9]+' || echo 0)
if [ "$CODE" -le "$LIVE" ]; then
  echo "versionCode $CODE is not newer than the published $LIVE." >&2
  echo "Bump it in app/build.gradle.kts first." >&2
  exit 1
fi

cp "$APK" site/treasure.apk
python - "$CODE" "$NAME" "$NOTES" "$BASE" <<'PY'
import io, json, sys
code, name, notes, base = sys.argv[1:5]
io.open('site/update.json', 'w', encoding='utf8', newline='\n').write(
    json.dumps({"versionCode": int(code), "versionName": name,
                "notes": notes, "apkUrl": base + "/treasure.apk"},
               indent=2) + "\n")
PY

echo "Deploying…"
( cd site && vercel deploy --prod --yes >/dev/null )
sleep 3
echo
curl -fsS --max-time 25 "$BASE/update.json"
echo "Live at $BASE"
