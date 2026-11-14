#!/usr/bin/env bash
set -euo pipefail

usage() {
    printf 'Usage: %s [--dry-run] [user@host] [remote-path]\n' "$0"
    printf 'Defaults: root@dominikbreu.de /var/www/mqttdiscover\n'
}

if [[ "${1:-}" == --help || "${1:-}" == -h ]]; then
    usage
    exit 0
fi

dry_run_args=()
if [[ "${1:-}" == --dry-run ]]; then
    dry_run_args=(--dry-run)
    shift
fi
if (( $# > 2 )); then
    usage >&2
    exit 2
fi

deploy_target="${1:-root@dominikbreu.de}"
deploy_directory="${2:-/var/www/mqttdiscover}"
deploy_directory="${deploy_directory%/}"

# --delete must stay inside this site's dedicated folder, never the shared web root.
if [[ "$deploy_target" == -* || "$deploy_directory" != /* || "${deploy_directory##*/}" != mqttdiscover ]]; then
    printf 'Use a host and an absolute remote directory ending in /mqttdiscover.\n' >&2
    exit 2
fi
case "$deploy_directory/" in
    */../*|*/./*)
        printf 'The remote directory must not contain . or .. path segments.\n' >&2
        exit 2
        ;;
esac

cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
printf 'Building and checking MQTT Discover website...\n'
npm run build
npm test

printf 'Synchronizing dist/ to %s:%s/\n' "$deploy_target" "$deploy_directory"
rsync --archive --verbose --compress --delete --protect-args "${dry_run_args[@]}" -- \
    dist/ "$deploy_target:$deploy_directory/"

if (( ${#dry_run_args[@]} )); then
    printf 'Dry run complete; no remote files changed.\n'
else
    printf 'Website files synchronized.\n'
fi
