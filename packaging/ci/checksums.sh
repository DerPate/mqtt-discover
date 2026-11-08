#!/usr/bin/env sh
# Writes SHA256SUMS and index.html (the downloads page published as the project site) for the files in a release
# directory. Usage: packaging/ci/checksums.sh build/release
set -eu
cd "$1"
rm -f SHA256SUMS index.html
sha256sum -- * > SHA256SUMS
cat SHA256SUMS

describe() {
    case "$1" in
        *.AppImage) echo "Linux x86_64, single file: make it executable and run it" ;;
        *-linux-*.tar.gz) echo "Linux x86_64, app directory with its own Java runtime: unpack and run mqtt-discover/bin/mqtt-discover" ;;
        *-windows-*.zip) echo "Windows x64, app directory with its own Java runtime: unpack and run mqtt-discover.exe" ;;
        *.msi) echo "Windows x64 installer, per user" ;;
        *.deb) echo "Debian, Ubuntu: sudo apt install ./FILE" ;;
        *.rpm) echo "Fedora, RHEL, openSUSE: sudo dnf install ./FILE" ;;
        *.pkg.tar.zst) echo "Arch Linux, needs a Java 25 runtime: sudo pacman -U FILE" ;;
        *) echo "" ;;
    esac
}

{
    cat <<'HTML'
<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>MQTT Discover downloads</title>
<style>
body { font-family: system-ui, sans-serif; max-width: 60rem; margin: 2rem auto; padding: 0 1rem; color: #1b1b1b; background: #fff; }
table { border-collapse: collapse; width: 100%; }
th, td { text-align: left; padding: .4rem .6rem; border-bottom: 1px solid #ddd; vertical-align: top; }
code { font-size: .8rem; word-break: break-all; }
@media (prefers-color-scheme: dark) { body { color: #e6e6e6; background: #161616; } th, td { border-color: #333; } a { color: #8ab4f8; } }
</style>
</head>
<body>
<h1>MQTT Discover downloads</h1>
<p>Built by the latest run of the OneDev Release job (a <code>v*</code> tag, or started by hand). Checksums: <a href="SHA256SUMS">SHA256SUMS</a>.</p>
<table>
<thead><tr><th>File</th><th>Size</th><th>For</th><th>SHA-256</th></tr></thead>
<tbody>
HTML
    while read -r sum name; do
        size=$(du -h -- "$name" | cut -f1)
        what=$(describe "$name" | sed "s|FILE|$name|")
        printf '<tr><td><a href="%s">%s</a></td><td>%s</td><td>%s</td><td><code>%s</code></td></tr>\n' \
            "$name" "$name" "$size" "$what" "$sum"
    done < SHA256SUMS
    cat <<'HTML'
</tbody>
</table>
</body>
</html>
HTML
} > index.html
