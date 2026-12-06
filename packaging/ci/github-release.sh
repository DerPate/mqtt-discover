#!/usr/bin/env sh
# Attaches the files in a release directory to the GitHub release of a tag on the mirror, creating the release if the
# Windows workflow has not done so yet. Reruns replace assets of the same name.
# Every GitHub call is retried (GITHUB_ATTEMPTS, default 5, waiting 10, 20, 30 … seconds), so a passing GitHub error
# such as HTTP 500 does not fail the release; each attempt starts over from looking up what is already there.
# Usage: GITHUB_TOKEN=… GITHUB_REPO=owner/name packaging/ci/github-release.sh v1.2.3 build/release [file…]
# Without file arguments every file in the directory is attached.
set -eu
tag=$1
dir=$2
shift 2
api="${GITHUB_API_URL:-https://api.github.com}/repos/$GITHUB_REPO"
uploads="${GITHUB_UPLOADS_URL:-https://uploads.github.com}/repos/$GITHUB_REPO"
attempts=${GITHUB_ATTEMPTS:-5}
retry_seconds=${GITHUB_RETRY_SECONDS:-10}

gh_api() {
    curl -fsS -H "Authorization: Bearer $GITHUB_TOKEN" -H 'Accept: application/vnd.github+json' \
        -H 'X-GitHub-Api-Version: 2022-11-28' "$@"
}

# Runs "$@" until it succeeds, at most $attempts times. Commands run in a condition, where set -e does not apply,
# so the functions below return their first failure explicitly.
retry() {
    n=1
    until "$@"; do
        if [ "$n" -ge "$attempts" ]; then
            echo "giving up after $n attempts: $*" >&2
            return 1
        fi
        wait=$((n * retry_seconds))
        echo "attempt $n failed: $*; retrying in $wait s" >&2
        sleep "$wait"
        n=$((n + 1))
    done
}

release_id() {
    gh_api "$api/releases/tags/$tag" | jq -er .id
}

# Prints the release id, creating the release when it does not exist. The Windows workflow may create it at the same
# moment; then the POST fails and the second lookup succeeds.
find_or_create_release() {
    release_id 2>/dev/null && return 0
    body=$(jq -n --arg t "$tag" '{tag_name: $t, name: $t, prerelease: ($t | test("-"))}')
    gh_api -X POST -d "$body" "$api/releases" | jq -er .id || release_id
}

# Replaces the asset of this name. An upload that failed half-way may have left an asset behind, so every attempt
# looks again and deletes what it finds.
attach() {
    assets=$(gh_api "$api/releases/$id/assets?per_page=100") || return 1
    existing=$(printf '%s' "$assets" | jq -r --arg n "$1" '.[] | select(.name == $n) | .id') || return 1
    if [ -n "$existing" ]; then
        gh_api -X DELETE "$api/releases/assets/$existing" || return 1
    fi
    gh_api -X POST -H 'Content-Type: application/octet-stream' --data-binary "@$1" \
        "$uploads/releases/$id/assets?name=$1" > /dev/null
}

id=$(retry find_or_create_release)

cd "$dir"
[ $# -gt 0 ] || set -- *
for name in "$@"; do
    retry attach "$name"
    echo "attached $name"
done
