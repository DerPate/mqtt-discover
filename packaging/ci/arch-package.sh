#!/usr/bin/env sh
# Builds the Arch package from the checked-out commit inside the arch CI image (packaging/ci/arch/Dockerfile).
# Runs as root; makepkg runs as the unprivileged builder user, as it requires.
# Output: build/release/mqtt-discover-*.pkg.tar.zst
set -eu
REPO=$(pwd)

# Preinstalled in the CI image; plain archlinux needs the install.
pacman -T base-devel git jdk25-openjdk >/dev/null 2>&1 || pacman -Syu --noconfirm --needed base-devel git jdk25-openjdk >/dev/null
archlinux-java set java-25-openjdk
id builder >/dev/null 2>&1 || useradd -m builder
# makepkg clones this root-owned checkout as builder.
git config --system --add safe.directory '*'
COMMIT=$(git rev-parse HEAD)

# The PKGBUILD finds the repository relative to its own directory; in a copy, point source= at the checkout instead.
WORK=$(mktemp -d)
sed "s|^source=.*|source=(\"\$pkgname::git+file://$REPO#commit=$COMMIT\")|" packaging/arch/PKGBUILD > "$WORK/PKGBUILD"
chown -R builder "$WORK"
# The image's Gradle home (/opt/gradle-home, owned by builder) is already warm.
su builder -c "cd '$WORK' && makepkg --noconfirm"

mkdir -p build/release
for pkg in "$WORK"/mqtt-discover-*.pkg.tar.zst; do
    case "$pkg" in
        *-debug-*) ;;
        *) cp "$pkg" build/release/ ;;
    esac
done
ls -l build/release/*.pkg.tar.zst
