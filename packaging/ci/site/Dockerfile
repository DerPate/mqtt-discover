# syntax=docker/dockerfile:1
# Image for the Release job's website steps (.onedev-buildspec.yml), pushed to the OneDev built-in registry by the
# "CI image" job. Build context is the repository root:
#   docker build -f packaging/ci/site/Dockerfile -t <server>/mqtt-discover/ci:site-2 .
# Bump the tag in the buildspec whenever this file changes.
#
# The same image runs two steps that must stay apart: "website" builds the site with npm and holds no secret;
# "deploy website" only runs rsync with the deploy key (site/README.md, "Automatic deployment").
FROM node:26.12.1-bookworm-slim

# rsync and openssh-client: site/deploy.sh --no-build. ca-certificates: the release data reads the GitHub API.
RUN apt-get update \
    && apt-get install -y --no-install-recommends rsync openssh-client ca-certificates \
    && rm -rf /var/lib/apt/lists/*

ENV LANG=C.UTF-8 \
    npm_config_cache=/opt/npm-cache

# Warm the npm cache with the locked dependencies, so the job installs with --offline and downloads nothing.
COPY site/package.json site/package-lock.json /tmp/site/
RUN cd /tmp/site && npm ci --ignore-scripts && cd / && rm -rf /tmp/site
