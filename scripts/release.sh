#!/usr/bin/env bash
# Download the verified main artifact. Publishing always requires an explicit flag.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
repo=Nagatatz/intellij-haskell-modern
if [[ $# -gt 1 || ($# -eq 1 && $1 != --publish) ]]; then
  echo 'Usage: scripts/release.sh [--publish]' >&2
  exit 2
fi
[[ -z $(git status --porcelain) ]] || { echo 'Use a clean checkout.' >&2; exit 1; }
sha=$(git rev-parse HEAD)
check_main() {
  [[ $(gh api "repos/$repo/commits/main" --jq .sha) == "$sha" ]] ||
    { echo 'HEAD is not the current main commit.' >&2; exit 1; }
}
check_main
version=$(awk '$1 == "version" && $2 == "=" {print $3}' gradle.properties)
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
tag="v$version"
archive="intellij-haskell-modern-$version.zip"
notes="docs/releases/$tag.md"
grep -Fxq "## Haskell Modern $version" "$notes"
grep -Fq "$archive" "$notes"
grep -Fq "/releases/tag/$tag)" README.md
grep -Fq "$archive" README.md
grep -Fq "## [$version] - " CHANGELOG.md
run=$(gh api "repos/$repo/actions/workflows/verify.yml/runs?branch=main&event=push&head_sha=$sha&per_page=1" \
  --jq '.workflow_runs[0] | select(.conclusion == "success") | .id')
[[ $run =~ ^[0-9]+$ ]] || { echo 'No successful main verification for this SHA.' >&2; exit 1; }

tmp=$(mktemp -d)
trap 'rm -r -- "$tmp"' EXIT
gh run download "$run" --repo "$repo" --name "plugin-$sha" --dir "$tmp"
cp "$tmp/$archive.sha256" "$tmp/expected"
python3 -B - "$tmp" "$version" <<'PY'
from pathlib import Path
import sys
from scripts.verify_zip import verify
print(verify(Path(sys.argv[1]), sys.argv[2], compiled=None), end="")
PY
cmp "$tmp/expected" "$tmp/$archive.sha256"
(cd "$tmp" && sha256sum -c "$archive.sha256")
echo "Verified $tag at $sha from https://github.com/$repo/actions/runs/$run"
if [[ ${1:-} != --publish ]]; then exit 0; fi

check_main
refs=$(gh api "repos/$repo/git/matching-refs/tags/$tag" --jq '.[].ref')
if grep -Fxq "refs/tags/$tag" <<< "$refs"; then
  echo "Refusing to overwrite existing $tag." >&2
  exit 1
fi
cat "$notes" > "$tmp/notes"
printf '\n[Source](https://github.com/%s/commit/%s) · [Verification](https://github.com/%s/actions/runs/%s)\n' \
  "$repo" "$sha" "$repo" "$run" >> "$tmp/notes"
gh release create "$tag" --repo "$repo" --target "$sha" --title "Haskell Modern $version" \
  --prerelease --notes-file "$tmp/notes" "$tmp/$archive" "$tmp/$archive.sha256"
[[ $(gh api "repos/$repo/commits/$tag" --jq .sha) == "$sha" ]]
gh release download "$tag" --repo "$repo" --dir "$tmp/published"
cmp "$tmp/$archive" "$tmp/published/$archive"
cmp "$tmp/expected" "$tmp/published/$archive.sha256"
(cd "$tmp/published" && sha256sum -c "$archive.sha256")
