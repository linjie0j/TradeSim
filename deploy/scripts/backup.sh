#!/usr/bin/env bash
source "$(dirname -- "$0")/common.sh"
install -d -m 700 "$TRADESIM_BACKUP_DIR"
exec 8>"$TRADESIM_BACKUP_DIR/.backup.lock"
flock -n 8 || { echo 'Backup already running' >&2; exit 1; }
stamp=$(date -u +%Y%m%dT%H%M%SZ)
file="$TRADESIM_BACKUP_DIR/tradesim-${TRADESIM_DATABASE}-${stamp}.sql.gz"
test ! -e "$file"
partial="$file.partial"
trap 'rm -f -- "$partial"' EXIT
compose exec -T tradesim-mysql mysqldump --defaults-extra-file=/run/secrets/backup.cnf \
    --single-transaction --quick --no-tablespaces --set-gtid-purged=OFF --skip-lock-tables \
    --hex-blob --routines=false --events=false --triggers "$TRADESIM_DATABASE" | gzip -6 > "$partial"
gzip -t "$partial"
test -s "$partial"
mv -- "$partial" "$file"
(cd -- "$TRADESIM_BACKUP_DIR" && sha256sum "$(basename -- "$file")" > "$(basename -- "$file").sha256")
chmod 600 "$file" "$file.sha256"
printf '%s backup=%s bytes=%s\n' "$(date -u +%FT%TZ)" "$(basename -- "$file")" "$(stat -c %s "$file")" >> "$TRADESIM_BACKUP_DIR/backup.log"
python3 "$SCRIPT_DIR/retain-backups.py" "$TRADESIM_BACKUP_DIR" "$TRADESIM_DATABASE"
printf '%s\n' "$file"
