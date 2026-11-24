#!/usr/bin/env sh
# Attaches the files in a release directory to the GitHub release of a tag on the mirror, creating the release if the
# Windows workflow has not done so yet. Reruns replace assets of the same name.
# Usage: GITHUB_TOKEN=… GITHUB_REPO=owner/name packaging/ci/github-release.sh v1.2.3 build/release [file…]
# Without file arguments every file in the directory is attached.
set -eu
tag=$1
dir=$2
shift 2
api="${GITHUB_API_URL:-https://api.github.com}/repos/$GITHUB_REPO"
uploads="${GITHUB_UPLOADS_URL:-https://uploads.github.com}/repos/$GITHUB_REPO"

gh_api() {
    curl -fsS -H "Authorization: Bearer $GITHUB_TOKEN" -H 'Accept: application/vnd.github+json' \
        -H 'X-GitHub-Api-Version: 2022-11-28' "$@"
}

release_id() {
    gh_api "$api/releases/tags/$tag" | jq -er .id
}

if ! id=$(release_id 2>/dev/null); then
    body=$(jq -n --arg t "$tag" '{tag_name: $t, name: $t, prerelease: ($t | test("-"))}')
    # The Windows workflow may create the release at the same moment; then the POST fails and the lookup succeeds.
    id=$(gh_api -X POST -d "$body" "$api/releases" | jq -er .id) || id=$(release_id)
fi

cd "$dir"
[ $# -gt 0 ] || set -- *
for name in "$@"; do
    existing=$(gh_api "$api/releases/$id/assets?per_page=100" | jq -r --arg n "$name" '.[] | select(.name == $n) | .id')
    if [ -n "$existing" ]; then
        gh_api -X DELETE "$api/releases/assets/$existing"
    fi
    gh_api -X POST -H 'Content-Type: application/octet-stream' --data-binary "@$name" \
        "$uploads/releases/$id/assets?name=$name" > /dev/null
    echo "attached $name"
done
