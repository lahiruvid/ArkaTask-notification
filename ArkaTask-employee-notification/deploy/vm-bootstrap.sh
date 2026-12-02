#!/usr/bin/env bash
# One-time (and idempotent) setup of the Google Cloud e2-micro VM for ArkaTasks Lite.
# Runs as root: from the Terraform startup script, or `sudo bash vm-bootstrap.sh <deploy-user>`
# from the deploy workflow. Debian 12 or Ubuntu 22.04+/24.04.
#   - 1 GB swap (swappiness 10): the VM has only 1 GB of RAM
#   - Docker Engine + Compose plugin from Docker's apt repository
#   - small journald and Docker logs (30 GB standard disk, free tier)
#   - /opt/arkatasks owned by the deploy user, certs folder mode 700
set -euo pipefail

DEPLOY_USER="${1:-${DEPLOY_USER:-}}"
APP_DIR=/opt/arkatasks
MARKER=/var/lib/arkatasks-bootstrap.done

log() { printf '[bootstrap] %s\n' "$*"; }

# --- swap ------------------------------------------------------------------
if ! swapon --show=NAME --noheadings | grep -q '^/swapfile$'; then
  if [ ! -f /swapfile ]; then
    log "creating 1 GB swap file"
    fallocate -l 1G /swapfile || dd if=/dev/zero of=/swapfile bs=1M count=1024 status=none
    chmod 600 /swapfile
    mkswap /swapfile >/dev/null
  fi
  swapon /swapfile
fi
grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
cat > /etc/sysctl.d/90-arkatasks.conf <<'SYSCTL'
vm.swappiness = 10
vm.vfs_cache_pressure = 50
SYSCTL
sysctl --system >/dev/null

# --- logs: keep the disk small ---------------------------------------------
mkdir -p /etc/systemd/journald.conf.d
cat > /etc/systemd/journald.conf.d/90-arkatasks.conf <<'JOURNAL'
[Journal]
SystemMaxUse=100M
JOURNAL
systemctl restart systemd-journald || true

# --- Docker ----------------------------------------------------------------
if ! command -v docker >/dev/null 2>&1 || ! docker compose version >/dev/null 2>&1; then
  log "installing Docker Engine and the Compose plugin"
  export DEBIAN_FRONTEND=noninteractive
  apt-get update -qq
  apt-get install -y -qq ca-certificates curl gnupg openssl >/dev/null
  # shellcheck source=/dev/null
  . /etc/os-release
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL "https://download.docker.com/linux/${ID}/gpg" -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
  echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/${ID} ${VERSION_CODENAME} stable" \
    > /etc/apt/sources.list.d/docker.list
  apt-get update -qq
  apt-get install -y -qq docker-ce docker-ce-cli containerd.io docker-compose-plugin >/dev/null
fi
mkdir -p /etc/docker
if [ ! -f /etc/docker/daemon.json ]; then
  cat > /etc/docker/daemon.json <<'DAEMON'
{
  "log-driver": "json-file",
  "log-opts": { "max-size": "5m", "max-file": "2" },
  "live-restore": true
}
DAEMON
  systemctl restart docker
fi
systemctl enable --now docker >/dev/null

# --- app folder ------------------------------------------------------------
install -d -m 755 "$APP_DIR"
install -d -m 700 "$APP_DIR/certs"
if [ -n "$DEPLOY_USER" ] && id "$DEPLOY_USER" >/dev/null 2>&1; then
  usermod -aG docker "$DEPLOY_USER"
  chown "$DEPLOY_USER:$DEPLOY_USER" "$APP_DIR" "$APP_DIR/certs"
fi

touch "$MARKER"
log "done"
