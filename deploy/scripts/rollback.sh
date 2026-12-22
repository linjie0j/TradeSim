#!/usr/bin/env bash
source "$(dirname -- "$0")/common.sh"
history=${1:-$(cat "$TRADESIM_STATE_DIR/previous-release")}
history=$(realpath -- "$history")
[[ "$history" = "$(realpath -- "$TRADESIM_STATE_DIR")"/history/* ]] || exit 2
test -r "$history/compose.env" && test -r "$history/compose.yaml"
cmp "$DEPLOY_DIR/compose.yaml" "$history/compose.yaml" || { echo 'Compose transition requires review' >&2; exit 1; }
exec 9>"$TRADESIM_STATE_DIR/deploy.lock"
flock -n 9 || exit 1
python3 "$SCRIPT_DIR/verify-update.py" "$ENV_FILE" "$history/compose.env"
TRADESIM_ENV_FILE="$history/compose.env" bash -c 'source "$1/common.sh"; verify_images' bash "$SCRIPT_DIR"
verify_schema
incident="$TRADESIM_STATE_DIR/rollback-$(date -u +%Y%m%dT%H%M%SZ)"
install -d -m 700 "$incident"
cp -- "$ENV_FILE" "$incident/compose.env"
compose ps --format json > "$incident/before.json"
install -m 600 "$history/compose.env" "$ENV_FILE.next"
mv -- "$ENV_FILE.next" "$ENV_FILE"
TRADESIM_ENV_FILE="$ENV_FILE" bash -c 'source "$1/common.sh"; compose up -d --no-build --pull never; wait_healthy' bash "$SCRIPT_DIR"
"$SCRIPT_DIR/healthcheck.sh"
