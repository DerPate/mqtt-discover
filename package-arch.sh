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

# One run at a time: the PKGBUILD rewrite below must not race another run's restore.
mkdir -p "$root/build"
lock="$root/build/package-arch.lock"
mkdir "$lock" 2>/dev/null || { echo "package-arch.sh is already running (remove $lock if it is not)." >&2; exit 1; }

# makepkg rewrites only the pkgver= line of the PKGBUILD. Put back the value it had before this run, and nothing
# else, however the build ends: other uncommitted or concurrent edits of the file stay as they are.
pkgfile="$pkgdir/PKGBUILD"
before=$(grep '^pkgver=' "$pkgfile" | head -n 1)
restore() {
    status=$?
    trap - EXIT INT TERM HUP
    after=$(grep '^pkgver=' "$pkgfile" | head -n 1 || true)
    if [ -n "$before" ] && [ "$after" != "$before" ]; then
        tmp="$pkgfile.package-arch.$$"
        if awk -v line="$before" 'BEGIN { done = 0 } /^pkgver=/ && !done { print line; done = 1; next } { print }' "$pkgfile" > "$tmp"; then
            cat "$tmp" > "$pkgfile" && rm -f "$tmp"
        else
            rm -f "$tmp"
            echo "Could not restore $before in packaging/arch/PKGBUILD; please fix it by hand." >&2
        fi
    fi
    rmdir "$lock" 2>/dev/null || true
    exit "$status"
}
trap restore EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
trap 'exit 129' HUP

cd "$pkgdir"
makepkg -f "$@"

mkdir -p "$root/build/release"
pkg=$(makepkg --packagelist | head -n 1)
cp "$pkg" "$root/build/release/"
echo "Package: build/release/$(basename "$pkg")"
