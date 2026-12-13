# syntax=docker/dockerfile:1
# Image for the Release job's Arch package step (packaging/ci/arch-package.sh), pushed to the OneDev built-in registry
# by the "CI image" job. Build context is the repository root:
#   docker build -f packaging/ci/arch/Dockerfile -t <server>/mqtt-discover/ci:arch-2 .
# Bump the tag in the buildspec whenever this file changes.
FROM archlinux:latest

# The depends and makedepends of packaging/arch/PKGBUILD (arch-package.sh installs any added since), plus base-devel
# for makepkg and procps for pkill.
RUN pacman -Syu --noconfirm --needed base-devel git jdk25-openjdk hicolor-icon-theme xorg-xrdb procps-ng \
    && archlinux-java set java-25-openjdk \
    && useradd -m builder \
    && git config --system --add safe.directory '*' \
    && rm -rf /var/cache/pacman/pkg/*

ENV LANG=C.UTF-8 \
    GRADLE_USER_HOME=/opt/gradle-home

# Warm the Gradle home with what the PKGBUILD's build() resolves (stageArch), as builder, who runs makepkg.
COPY --chown=builder . /tmp/src
RUN install -d -o builder /opt/gradle-home \
    && su builder -c 'cd /tmp/src && ./gradlew --no-daemon --console=plain --max-workers=2 stageArch' \
    && rm -rf /tmp/src /opt/gradle-home/daemon /opt/gradle-home/.tmp /home/builder/.kotlin
