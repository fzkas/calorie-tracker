#!/usr/bin/env bash
# Publishes a new version as a GitHub release that the app's update check finds.
#
# Usage: scripts/release.sh 0.2.0 ["What changed, shown in the app"]
#
# What it does, in order (it stops at the first problem):
#   1. checks: version is higher than the current one (or equal, if it was never released), no uncommitted changes, `gh` is logged in,
#      the repository has a GitHub remote called origin;
#   2. writes the version (and the repository name, for the update check) to android/version.properties;
#   3. runs the Rust tests and builds the release APK (signed with ~/.android/debug.keystore, like every
#      build, so it installs over the app on your phone and keeps the data);
#   4. commits "Release vX", tags it vX, pushes, and creates the GitHub release with the APK attached.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
PROPS="android/version.properties"

VERSION="${1:-}"
NOTES="${2:-}"
die() {
    echo "release: $*" >&2
    exit 1
}
[[ "$VERSION" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || die "usage: scripts/release.sh X.Y.Z [notes]"

prop() { grep "^$1=" "$PROPS" | cut -d= -f2-; }
CURRENT="$(prop versionName)"
CODE="$(prop versionCode)"
newer="$(printf '%s\n%s\n' "$CURRENT" "$VERSION" | sort -V | tail -1)"
# The current version itself may be released once (the very first release); the tag check below stops repeats.
[[ "$newer" == "$VERSION" ]] || die "$VERSION is lower than $CURRENT"

[[ -z "$(git status --porcelain)" ]] || die "commit or stash your changes first"
command -v gh >/dev/null || die "the GitHub CLI (gh) is not installed"
gh auth status >/dev/null 2>&1 || die "run 'gh auth login' first"
git remote get-url origin >/dev/null 2>&1 || die "no 'origin' remote: create the GitHub repository first"
REPO="$(gh repo view --json nameWithOwner -q .nameWithOwner)" || die "origin is not a GitHub repository"
git rev-parse "v$VERSION" >/dev/null 2>&1 && die "tag v$VERSION already exists"
[[ -f "$HOME/.android/debug.keystore" ]] || die "~/.android/debug.keystore is missing (build a debug APK once)"

echo "==> Releasing $VERSION (was $CURRENT) to $REPO"
sed -i "s/^versionName=.*/versionName=$VERSION/; s/^versionCode=.*/versionCode=$((CODE + 1))/; s|^updateRepo=.*|updateRepo=$REPO|" "$PROPS"

echo "==> Tests"
# shellcheck disable=SC1091
. "$HOME/.cargo/env"
if ! cargo test -q; then
    git checkout -- "$PROPS"
    die "tests failed; nothing was released"
fi

echo "==> Building the release APK"
if ! scripts/build-android.sh release; then
    git checkout -- "$PROPS"
    die "build failed; nothing was released"
fi
APK="calorie-tracker-$VERSION.apk"
cp android/app/build/outputs/apk/release/app-release.apk "$ROOT/target/$APK"

echo "==> Commit, tag, push"
git add "$PROPS"
git commit -q -m "Release v$VERSION"
git tag -a "v$VERSION" -m "v$VERSION"
git push -q origin HEAD "v$VERSION"

echo "==> GitHub release"
if [[ -n "$NOTES" ]]; then
    gh release create "v$VERSION" "$ROOT/target/$APK" --title "$VERSION" --notes "$NOTES"
else
    gh release create "v$VERSION" "$ROOT/target/$APK" --title "$VERSION" --generate-notes
fi
echo "==> Done: https://github.com/$REPO/releases/tag/v$VERSION"
echo "    Phones with the app find it at the next daily check (or Settings → Updates → Check now)."
