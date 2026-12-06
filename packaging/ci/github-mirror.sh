#!/usr/bin/env sh
# Pushes one ref spec from the job's checkout to the GitHub mirror, without force: the mirror only ever fast-forwards.
# The token goes into an HTTP header, not the URL, so it never appears in git's output or the remote URL.
# The push is retried (GITHUB_ATTEMPTS, default 5, waiting 10, 20, 30 … seconds) so a passing GitHub error does not
# fail the job; pushing a ref the mirror already has succeeds, so a retry after a push that did land is harmless.
# Usage: GITHUB_TOKEN=… GITHUB_REPO=owner/name packaging/ci/github-mirror.sh <commit>:refs/heads/main
set -eu
auth=$(printf 'x-access-token:%s' "$GITHUB_TOKEN" | base64 | tr -d '\n')
attempts=${GITHUB_ATTEMPTS:-5}
retry_seconds=${GITHUB_RETRY_SECONDS:-10}
n=1
until git -c http.extraHeader="Authorization: Basic $auth" push "https://github.com/$GITHUB_REPO.git" "$1"; do
    if [ "$n" -ge "$attempts" ]; then
        echo "giving up after $n attempts to push $1" >&2
        exit 1
    fi
    wait=$((n * retry_seconds))
    echo "push attempt $n failed; retrying in $wait s" >&2
    sleep "$wait"
    n=$((n + 1))
done
