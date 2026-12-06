#!/usr/bin/env bash
# Builds and checks the website, then mirrors dist/ to the server over SSH with rsync.
# The server is not built in: see usage below and deploy.env.example.
set -euo pipefail

usage() {
    cat <<EOF
Usage: $0 [--host user@host] [--dir /path/to/mqttdiscover] [--dry-run] [--no-build] [--allow-root]

  --host user@host  SSH destination; an alias from ~/.ssh/config works too.
  --dir PATH        Absolute remote directory ending in /mqttdiscover (default: $default_directory).
  --dry-run         Build and check, then show what rsync would change without changing anything.
  --no-build        Mirror the existing dist/ without building or checking it. CI builds in an
                    earlier step that holds no deploy key.
  --allow-root      Permit a root@ destination; a dedicated deploy user is recommended.
  -h, --help        Show this help.

Each setting is taken from the option, else the environment (DEPLOY_HOST, DEPLOY_DIR),
else deploy.env next to this script (git-ignored; copy deploy.env.example).
EOF
}

fail() {
    printf '%s\n' "$1" >&2
    exit 2
}

default_directory=/var/www/mqttdiscover
config_file=deploy.env

# deploy.env holds KEY=value lines and is parsed, never sourced, so it cannot run commands.
file_host=
file_directory=
read_config() {
    local line key value number=0
    while IFS= read -r line || [[ -n "$line" ]]; do
        number=$((number + 1))
        line="${line%$'\r'}"
        [[ "$line" =~ ^[[:space:]]*(#|$) ]] && continue
        [[ "$line" =~ ^(DEPLOY_HOST|DEPLOY_DIR)=(.*)$ ]] ||
            fail "$config_file:$number: expected DEPLOY_HOST=… or DEPLOY_DIR=…"
        key="${BASH_REMATCH[1]}"
        value="${BASH_REMATCH[2]}"
        if [[ "$value" =~ ^\"(.*)\"$ || "$value" =~ ^\'(.*)\'$ ]]; then
            value="${BASH_REMATCH[1]}"
        fi
        case "$key" in
            DEPLOY_HOST) file_host="$value" ;;
            DEPLOY_DIR) file_directory="$value" ;;
        esac
    done < "$config_file"
}

host_option=
directory_option=
allow_root=false
build=true
dry_run_args=()
while (( $# )); do
    case "$1" in
        -h|--help) usage; exit 0 ;;
        --dry-run) dry_run_args=(--dry-run) ;;
        --allow-root) allow_root=true ;;
        --no-build) build=false ;;
        --host|--dir)
            (( $# >= 2 )) || fail "$1 needs a value."
            if [[ "$1" == --host ]]; then host_option="$2"; else directory_option="$2"; fi
            shift
            ;;
        --host=*) host_option="${1#*=}" ;;
        --dir=*) directory_option="${1#*=}" ;;
        *) usage >&2; exit 2 ;;
    esac
    shift
done

cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
if [[ -f "$config_file" ]]; then
    read_config
fi

deploy_target="${host_option:-${DEPLOY_HOST:-$file_host}}"
deploy_directory="${directory_option:-${DEPLOY_DIR:-${file_directory:-$default_directory}}}"
deploy_directory="${deploy_directory%/}"

[[ -n "$deploy_target" ]] ||
    fail "No deployment host. Pass --host user@host, set DEPLOY_HOST, or put DEPLOY_HOST=user@host in site/$config_file (see deploy.env.example)."
[[ "$deploy_target" != -* ]] || fail "The host must not start with -."
if [[ "$deploy_target" == root@* && "$allow_root" == false ]]; then
    fail "Refusing to deploy as root; use a dedicated deploy user, or pass --allow-root."
fi

# --delete must stay inside this site's dedicated folder, never the shared web root.
if [[ "$deploy_directory" != /* || "${deploy_directory##*/}" != mqttdiscover ]]; then
    fail "Use an absolute remote directory ending in /mqttdiscover."
fi
case "$deploy_directory/" in
    */../*|*/./*) fail "The remote directory must not contain . or .. path segments." ;;
esac

if [[ "$build" == true ]]; then
    printf 'Building and checking MQTT Discover website...\n'
    npm run build
    npm test
fi

printf 'Synchronizing dist/ to %s:%s/\n' "$deploy_target" "$deploy_directory"
# Fixed modes: --archive would otherwise copy the build's modes, and the CI container builds dist/ with umask 000,
# which left the server's directories world-writable. rsync applies --chmod on this side, so rrsync allows it.
# Directory times are not set: through rrsync (rsync 3.5) from CI, the server refused them with EPERM although the
# deploy user owns the directories, failing the deploy (exit 23) after every file had been transferred. Nothing
# reads them.
rsync --archive --verbose --compress --delete --omit-dir-times --chmod=D755,F644 "${dry_run_args[@]}" -- \
    dist/ "$deploy_target:$deploy_directory/"

if (( ${#dry_run_args[@]} )); then
    printf 'Dry run complete; no remote files changed.\n'
else
    printf 'Website files synchronized.\n'
fi
