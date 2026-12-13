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
# makepkg refuses to build when a depends or makedepends entry is missing (it runs as builder, without -s), and the
# image only has what the PKGBUILD needed when the image was built. Install whatever it lists now and is missing.
DEPS=$(su builder -c "cd '$WORK' && makepkg --printsrcinfo" | sed -n 's/^\t\(make\)\{0,1\}depends = //p')
# shellcheck disable=SC2086 # one word per dependency
MISSING=$(pacman -T $DEPS || true)
if [ -n "$MISSING" ]; then
    echo "Installing dependencies missing from the image:" $MISSING
    # shellcheck disable=SC2086
    pacman -Syu --noconfirm --needed $(printf '%s\n' $MISSING | sed 's/[<>=].*//') >/dev/null
fi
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
