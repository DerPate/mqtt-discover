// Exact filenames checked against the public SHA256SUMS on 2026-11-14.
// This is an artifact snapshot, not a second source for the app's version.
export const downloadDirectory = 'https://git.dominikbreu.dev/mqtt-discover/~sites/public/';
export const packages = [
  {
    platform: 'Linux · x86_64',
    format: 'AppImage',
    description: 'A single portable file with its own Java runtime. Make it executable, then run it.',
    file: 'mqtt-discover-0.1.0-x86_64.AppImage',
    label: 'Download AppImage',
  },
  {
    platform: 'Debian · Ubuntu',
    format: 'DEB',
    description: 'A native package with its own Java runtime and a desktop menu entry.',
    file: 'mqtt-discover_0.1.0-1_amd64.deb',
    label: 'Download DEB',
  },
  {
    platform: 'Fedora · RPM-based Linux',
    format: 'RPM',
    description: 'A native package with its own Java runtime. See the installation guide for your package manager.',
    file: 'mqtt-discover-0.1.0-1.x86_64.rpm',
    label: 'Download RPM',
  },
  {
    platform: 'Arch Linux · x86_64',
    format: 'Arch package',
    description: 'A native package using system Java 25. Install a compatible Java runtime before the package.',
    file: 'mqtt-discover-0.1.0.r141.gb28f359-1-x86_64.pkg.tar.zst',
    label: 'Download Arch package',
  },
  {
    platform: 'Linux · x86_64',
    format: 'Portable archive',
    description: 'Unpack the application directory and run its launcher. Java is included.',
    file: 'mqtt-discover-0.1.0-linux-x64.tar.gz',
    label: 'Download tar.gz',
  },
];
