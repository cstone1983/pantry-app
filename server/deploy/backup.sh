#!/usr/bin/env bash
# Nightly encrypted dump of the pantry database plus its pictures, kept 14 days in
# /srv/pantry/backups, which the VM's own backup carries off the box. Lookup keys aren't
# included; after a restore, put them in again on the key page.
#   Passphrase: /etc/pantry/backup.pass (root only). Keep a copy off this machine.
#   Restore db: gpg -d pantry-db-DATE.sql.gz.gpg | gunzip | docker compose exec -T db psql -U pantry pantry
#   Pictures:   gpg -d pantry-images-DATE.tar.gz.gpg | tar -xz -C /srv/pantry/files
set -euo pipefail
cd "$(dirname "$0")/.."
DATA_DIR=$(sed -n 's/^PANTRY_DATA_DIR=//p' .env | tail -1); DATA_DIR=${DATA_DIR:-/srv/pantry}
OUT="$DATA_DIR/backups"
PASS=/etc/pantry/backup.pass
KEEP_DAYS=${KEEP_DAYS:-14}
[ -r "$PASS" ] || { echo "missing $PASS" >&2; exit 1; }
mkdir -p "$OUT"; chmod 700 "$OUT"
stamp=$(date +%Y%m%d-%H%M)
encrypt() { gpg --batch --yes --pinentry-mode loopback --passphrase-file "$PASS" --symmetric --cipher-algo AES256 -o "$1"; }
f="$OUT/pantry-db-$stamp.sql.gz.gpg"
docker compose exec -T db pg_dump -U pantry --clean --if-exists pantry | gzip -9 | encrypt "$f"
[ -s "$f" ] || { echo "database backup is empty" >&2; exit 1; }
g="$OUT/pantry-images-$stamp.tar.gz.gpg"
tar -C "$DATA_DIR/files" -cz images 2>/dev/null | encrypt "$g" || true
find "$OUT" -name 'pantry-*.gpg' -mtime +"$KEEP_DAYS" -delete
echo "wrote $f ($(du -h "$f" | cut -f1)) and $(basename "$g")"
