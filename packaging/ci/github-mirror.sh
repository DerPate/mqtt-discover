#!/usr/bin/env sh
# Pushes one ref spec from the job's checkout to the GitHub mirror, without force: the mirror only ever fast-forwards.
# The token goes into an HTTP header, not the URL, so it never appears in git's output or the remote URL.
# Usage: GITHUB_TOKEN=… GITHUB_REPO=owner/name packaging/ci/github-mirror.sh <commit>:refs/heads/main
set -eu
auth=$(printf 'x-access-token:%s' "$GITHUB_TOKEN" | base64 | tr -d '\n')
git -c http.extraHeader="Authorization: Basic $auth" push "https://github.com/$GITHUB_REPO.git" "$1"
