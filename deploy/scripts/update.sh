#!/usr/bin/env bash
source "$(dirname -- "$0")/common.sh"
target=${1:?Pass a reviewed target environment file}
test -r "$target" && test "$(stat -c %a "$target")" = 600
exec 9>"$TRADESIM_STATE_DIR/deploy.lock"
flock -n 9 || exit 1
python3 "$SCRIPT_DIR/verify-update.py" "$ENV_FILE" "$target"
TRADESIM_ENV_FILE="$target" bash -c 'source "$1/common.sh"; compose config --quiet; verify_images' bash "$SCRIPT_DIR"
verify_schema
"$SCRIPT_DIR/backup.sh"
history="$TRADESIM_STATE_DIR/history/$(date -u +%Y%m%dT%H%M%SZ)"
install -d -m 700 "$history"
cp -- "$ENV_FILE" "$history/compose.env"
cp -- "$DEPLOY_DIR/compose.yaml" "$history/compose.yaml"
compose ps --format json > "$history/before.json"
printf '%s\n' "$history" > "$TRADESIM_STATE_DIR/previous-release"
install -m 600 "$target" "$ENV_FILE.next"
mv -- "$ENV_FILE.next" "$ENV_FILE"
if ! TRADESIM_ENV_FILE="$ENV_FILE" bash -c 'source "$1/common.sh"; compose up -d --no-build --pull never; wait_healthy' bash "$SCRIPT_DIR"; then
    echo "Update failed. Preserved state at $history. Use rollback.sh after diagnosis." >&2
    exit 1
fi
"$SCRIPT_DIR/healthcheck.sh"
