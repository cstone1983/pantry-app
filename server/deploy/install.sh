#!/usr/bin/env bash
# Installs or updates the pantry server on this machine. Safe to run again.
#   sudo server/deploy/install.sh <lan-ip> <allowed-user> <off-contact-email>
# It touches only pantry's own files: /opt/pantry (this checkout), /srv/pantry, /etc/pantry,
# the pantry-* systemd units and the PANTRY-* firewall chain.
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "run as root" >&2; exit 1; }
LAN_IP=${1:?lan ip}; USERS=${2:?allowed users}; CONTACT=${3:?contact email}
HERE=$(cd "$(dirname "$0")/.." && pwd)
cd "$HERE"

if [ ! -f .env ]; then
  umask 077
  cat > .env <<ENV
PANTRY_DB_PASSWORD=$(openssl rand -hex 24)
PANTRY_DATA_DIR=/srv/pantry
PANTRY_BIND=$LAN_IP
PANTRY_SETUP_BIND=$LAN_IP
PANTRY_SETUP_HOSTS=$LAN_IP:8091
PANTRY_OIDC_ISSUER=https://auth.stoneyshome.com/application/o/pantry/
PANTRY_OIDC_AUDIENCE=pantry-app
PANTRY_ALLOWED_USERS=$USERS
PANTRY_OFF_CONTACT=$CONTACT
ENV
  echo "wrote $HERE/.env"
fi
chmod 600 .env

install -d -m 755 /srv/pantry
install -d -m 700 /srv/pantry/postgres /srv/pantry/backups
install -d -m 750 -o 10001 -g 10001 /srv/pantry/files
install -d -m 700 /etc/pantry
if [ ! -s /etc/pantry/backup.pass ]; then
  (umask 077; openssl rand -base64 32 > /etc/pantry/backup.pass)
  echo "made /etc/pantry/backup.pass (keep a copy off this machine)"
fi

install -m 755 deploy/pantry-firewall /usr/local/sbin/pantry-firewall
for unit in pantry-firewall.service pantry-backup.service pantry-backup.timer; do
  sed "s#@DIR@#$HERE#g" "deploy/$unit" > "/etc/systemd/system/$unit"
done
systemctl daemon-reload
systemctl enable --now pantry-firewall.service pantry-backup.timer

docker compose build --pull api
docker compose up -d
for _ in $(seq 1 30); do
  if curl -fsS "http://$LAN_IP:8090/health" >/dev/null 2>&1; then break; fi
  sleep 2
done
curl -sS "http://$LAN_IP:8090/health"; echo
