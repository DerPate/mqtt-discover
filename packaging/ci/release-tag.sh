#!/usr/bin/env sh
# The Release job's first step: fails unless the job runs for a v* tag that matches version= in gradle.properties,
# so nothing is built or pushed to GitHub for a run started by hand or for a tag on the wrong commit.
# Usage: packaging/ci/release-tag.sh TAG [gradle.properties]
set -eu
tag=${1:-}
properties=${2:-gradle.properties}

case "$tag" in
    v*) ;;
    *) echo "The Release job runs only for a v* tag (docs/release/README.md); push a tag instead of starting it by hand." >&2
       exit 1 ;;
esac

version=$(sed -n 's/^version[[:space:]]*=[[:space:]]*//p' "$properties" | tr -d '\r' | sed 's/[[:space:]]*$//' | tail -n 1)
if [ -z "$version" ]; then
    echo "No version= in $properties." >&2
    exit 1
fi
if [ "$tag" != "v$version" ]; then
    echo "Tag $tag does not match version=$version in gradle.properties. Set version=${tag#v}, commit, and tag that commit; delete the tag $tag first (docs/release/README.md)." >&2
    exit 1
fi
echo "Releasing $version for tag $tag."
