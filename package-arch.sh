#!/bin/sh
# Builds the Arch Linux package from the project root and copies it to build/release/.
# Usage: ./package-arch.sh [makepkg options]   e.g. ./package-arch.sh -si to also install it
# makepkg builds the committed HEAD (PKGBUILD clones this repository), so uncommitted changes are not packaged.
set -eu

root=$(cd "$(dirname "$0")" && pwd)
pkgdir="$root/packaging/arch"

command -v makepkg >/dev/null 2>&1 || { echo "makepkg not found: this script needs Arch Linux (pacman)." >&2; exit 1; }

if [ -n "$(git -C "$root" status --porcelain --untracked-files=no)" ]; then
    echo "Warning: uncommitted changes are not packaged; makepkg builds $(git -C "$root" rev-parse --short HEAD)." >&2
fi

# makepkg rewrites pkgver= in the PKGBUILD; put the committed line back however the build ends.
trap 'git -C "$root" checkout --quiet -- packaging/arch/PKGBUILD' EXIT

cd "$pkgdir"
makepkg -f "$@"

mkdir -p "$root/build/release"
pkg=$(makepkg --packagelist | head -n 1)
cp "$pkg" "$root/build/release/"
echo "Package: build/release/$(basename "$pkg")"
