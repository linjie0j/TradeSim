#!/usr/bin/env bash
source "$(dirname -- "$0")/common.sh"
systemctl is-active docker
"$SCRIPT_DIR/status.sh"
wait_healthy
compose exec -T tradesim-backend curl --fail --silent --max-time 7 http://127.0.0.1:8080/internal/health/readiness
curl --fail --silent --max-time 10 "http://127.0.0.1:${TRADESIM_HTTP_PORT:-18080}/healthz"
mysql_admin -e "SELECT VERSION() AS mysql_version,@@time_zone AS session_zone; SELECT MAX(trade_date) AS latest_bar FROM \`$TRADESIM_DATABASE\`.security_daily_bar; SELECT MAX(calendar_date) AS latest_calendar FROM \`$TRADESIM_DATABASE\`.market_trade_calendar; SHOW GLOBAL STATUS LIKE 'Threads_connected'"
printf '\nSchedulers market=%s orders=%s t1=%s snapshots=%s\n' "${MARKET_SCHEDULER_ENABLED:-false}" "${ORDER_SCHEDULER_ENABLED:-false}" "${T1_SCHEDULER_ENABLED:-false}" "${SNAPSHOT_SCHEDULER_ENABLED:-false}"
find "$TRADESIM_BACKUP_DIR" -maxdepth 1 -type f -name '*.sql.gz' -printf '%TY-%Tm-%TdT%TH:%TM %f\n' | sort | tail -n 1
