#!/usr/bin/env bash
source "$(dirname -- "$0")/common.sh"
service=${1:-tradesim-backend}
lines=${2:-100}
since=${3:-1h}
case "$service" in tradesim-backend|tradesim-nginx|tradesim-mysql) ;; *) exit 2 ;; esac
[[ "$lines" =~ ^[0-9]{1,4}$ && "$since" =~ ^[0-9]{1,5}[smh]$ ]] || exit 2
compose logs --no-color --tail "$lines" --since "$since" "$service" 2>&1 | python3 "$SCRIPT_DIR/redact-log.py"
