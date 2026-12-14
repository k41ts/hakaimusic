#!/usr/bin/env bash
# Publishes the current commit as a GitHub release that installed apps update to.
#
#   scripts/release.sh            build, then publish v1.0.<commit count>
#   scripts/release.sh --dry-run  build and show what would be published
#
# The APK is the debug build, signed with this computer's debug key (~/.android/debug.keystore),
# because that is what is installed on the phones today. Android installs an update only when it is
# signed with the same key as the app already there: build releases on this computer, and keep a
# copy of that keystore somewhere safe. A build signed with any other key cannot update them.
set -euo pipefail

cd "$(dirname "$0")/.."

dry_run=false
[[ "${1:-}" == "--dry-run" ]] && dry_run=true

if [[ -n "$(git status --porcelain)" ]]; then
  echo "Commit or stash your changes first: a release has to match a commit." >&2
  exit 1
fi
git fetch -q origin
if [[ "$(git rev-parse HEAD)" != "$(git rev-parse '@{u}')" ]]; then
  echo "Push this branch first, so the release tag points at a commit GitHub has." >&2
  exit 1
fi

code="$(git rev-list --count HEAD)"
version="1.0.${code}"
tag="v${version}"
if gh release view "$tag" >/dev/null 2>&1; then
  echo "$tag is already published. Make a new commit to release again." >&2
  exit 1
fi

./gradlew :app:assembleDebug --console=plain -q

out="build/release"
mkdir -p "$out"
apk="${out}/hakaimusic-${version}-debug.apk"
cp app/build/outputs/apk/debug/app-debug.apk "$apk"

previous="$(git describe --tags --abbrev=0 --match 'v1.0.*' 2>/dev/null || true)"
if [[ -n "$previous" ]]; then
  notes="$(git log "${previous}..HEAD" --no-merges --format='- %s')"
else
  notes="$(git log -10 --no-merges --format='- %s')"
fi

echo "Release ${tag} ($(du -h "$apk" | cut -f1))"
echo "$notes"
if $dry_run; then
  echo "(dry run: nothing published)"
  exit 0
fi

gh release create "$tag" "$apk" \
  --target "$(git rev-parse HEAD)" \
  --title "HakaiMusic ${version}" \
  --notes "$notes"
git fetch -q --tags origin
echo "Published. Installed apps offer it the next time they open, or from Settings > App updates."
