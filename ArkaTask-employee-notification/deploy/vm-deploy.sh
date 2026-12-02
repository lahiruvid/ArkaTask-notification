#!/usr/bin/env bash
# Runs on the VM as the deploy user, from /opt/arkatasks, after GitHub Actions copied the
# bundle and wrote .env (chmod 600). GH_TOKEN and GH_USER arrive as environment variables
# for this one run (read from SSH stdin, never written to disk) to pull the private image
# from GHCR; the login is removed again when the script ends.
set -euo pipefail
cd "$(dirname "$0")/.."

log() { printf '[deploy] %s\n' "$*"; }

[ -f .env ] || { echo "::error::.env is missing" >&2; exit 1; }
chmod 600 .env

# TLS: Cloudflare Origin certificate if the workflow wrote one, else a self-signed one
# (fine behind Cloudflare SSL mode "Full"; browsers calling the VM directly will refuse it).
CERT_DIR="$(grep -E '^TLS_CERT_DIR=' .env | cut -d= -f2- || true)"
CERT_DIR="${CERT_DIR:-./certs}"
mkdir -p "$CERT_DIR"
if [ ! -s "$CERT_DIR/tls.crt" ] || [ ! -s "$CERT_DIR/tls.key" ]; then
  log "no certificate found: creating a self-signed one"
  openssl req -x509 -newkey rsa:2048 -nodes -days 825 -subj "/CN=arkatasks-api" \
    -keyout "$CERT_DIR/tls.key" -out "$CERT_DIR/tls.crt" 2>/dev/null
fi
chmod 600 "$CERT_DIR/tls.key"

if [ -n "${GH_TOKEN:-}" ]; then
  printf '%s' "$GH_TOKEN" | docker login ghcr.io -u "${GH_USER:-github}" --password-stdin >/dev/null
fi
trap 'docker logout ghcr.io >/dev/null 2>&1 || true' EXIT

log "pulling images"
docker compose pull --quiet
log "starting containers"
docker compose up -d --remove-orphans --wait --wait-timeout 300

log "health check"
for _ in $(seq 1 20); do
  if curl -fsk https://127.0.0.1/actuator/health >/dev/null; then
    log "healthy"
    docker image prune -f --filter "until=168h" >/dev/null || true
    docker compose ps --format 'table {{.Name}}\t{{.Status}}'
    exit 0
  fi
  sleep 3
done
docker compose ps
docker compose logs --tail=80 app
echo "::error::API did not become healthy" >&2
exit 1
