#!/usr/bin/env bash
source "$(dirname -- "$0")/common.sh"
backup=${1:?Pass an absolute backup path}
backup=$(realpath -- "$backup")
test "$(dirname -- "$backup")" = "$(realpath -- "$TRADESIM_BACKUP_DIR")"
[[ "$(basename -- "$backup")" =~ ^tradesim-${TRADESIM_DATABASE}-[0-9]{8}T[0-9]{6}Z\.sql\.gz$ ]] || exit 2
(cd -- "$TRADESIM_BACKUP_DIR" && sha256sum --check "$(basename -- "$backup").sha256")
gzip -t "$backup"
exec 7>"$TRADESIM_STATE_DIR/restore-check.lock"
flock -n 7 || exit 1
stamp=$(date -u +%Y%m%dT%H%M%SZ)
work="$TRADESIM_STATE_DIR/restore-check-$stamp"
install -d -m 700 "$work"
name="tradesim-restore-$stamp"
source_id=$(compose ps -q tradesim-mysql)
python3 "$SCRIPT_DIR/database-fingerprint.py" "$source_id" "$TRADESIM_DATABASE" > "$work/source-before.json"
python3 - "$work" <<'PY'
from pathlib import Path
import os,secrets,sys
p=Path(sys.argv[1]); password=secrets.token_hex(32)
(p/'password').write_text(password)
(p/'admin.cnf').write_text('[client]\nuser=root\npassword='+password+'\nprotocol=socket\n')
os.chmod(str(p/'password'),0o600); os.chmod(str(p/'admin.cnf'),0o600)
PY
cleanup() {
    if test "$(docker inspect -f '{{index .Config.Labels "com.tradesim.temporary"}}' "$name" 2>/dev/null || true)" = restore-check; then
        docker stop --time 45 "$name" >/dev/null || true
    fi
}
trap cleanup EXIT
docker run -d --name "$name" --label com.tradesim.temporary=restore-check --network none \
    --memory=512m --cpus=0.75 --pids-limit=128 --log-opt max-size=5m --log-opt max-file=2 \
    -e MYSQL_ROOT_PASSWORD_FILE=/run/secrets/password -e TZ=Asia/Shanghai \
    -v "$work/password:/run/secrets/password:ro" -v "$work/admin.cnf:/run/secrets/admin.cnf:ro" \
    -v "$work/data:/var/lib/mysql" "$MYSQL_IMAGE" --mysqlx=OFF --innodb-buffer-pool-size=64M \
    --innodb-redo-log-capacity=128M --max-connections=10 --performance-schema=OFF \
    --default-time-zone=+08:00 >/dev/null
deadline=$((SECONDS+240))
until docker exec "$name" mysql --defaults-extra-file=/run/secrets/admin.cnf -Nse 'SELECT 1' >/dev/null 2>&1; do
    test "$SECONDS" -lt "$deadline" || { echo 'Restore instance startup failed' >&2; exit 1; }
    sleep 2
done
docker exec "$name" mysql --defaults-extra-file=/run/secrets/admin.cnf -e 'CREATE DATABASE trade_sim_restore CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci'
gzip -dc "$backup" | docker exec -i "$name" mysql --defaults-extra-file=/run/secrets/admin.cnf trade_sim_restore
python3 "$SCRIPT_DIR/database-fingerprint.py" "$name" trade_sim_restore > "$work/restored.json"
python3 "$SCRIPT_DIR/database-fingerprint.py" "$source_id" "$TRADESIM_DATABASE" > "$work/source-after.json"
cmp "$work/source-before.json" "$work/source-after.json" || { echo 'Source changed during verification, retry in a quiet window' >&2; exit 1; }
cmp "$work/source-before.json" "$work/restored.json"
printf '%s PASS restored independently with equal schema, rows, checks, keys, funds and costs\n' "$(date -u +%FT%TZ)" | tee "$work/result.txt"
