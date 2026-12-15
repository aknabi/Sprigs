#!/usr/bin/env bash
# Fresh dedicated Ubuntu 24.04 host. Run by the Droplet helper after upload.
set -euo pipefail
cd /opt/sprigs
umask 077
sha256sum -c relay.sha256
if ! docker compose version >/dev/null 2>&1 || ! command -v gpg >/dev/null || ! command -v python3 >/dev/null; then
    export DEBIAN_FRONTEND=noninteractive
    apt-get update
    apt-get install -y docker.io docker-compose-v2 gnupg python3 unattended-upgrades
fi
systemctl enable --now docker.service apt-daily-upgrade.timer
if [[ ! -d integrations ]]; then mkdir -m 0711 integrations; fi
case ${1:-install} in
    prepare) bash sprigs prepare;;
    install) bash sprigs update --https;;
    *) exit 2;;
esac
