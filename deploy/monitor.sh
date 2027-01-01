#!/bin/bash
# MyChart's watchdog. Every 5 minutes it checks that MyChart answers, that last night's backup is there (and its
# weekly restore drill and off-server copy worked), and that the disk isn't full. Problems go to MYCHART_ALERT_EMAIL
# by email through the same SMTP server MyChart uses: once when they start, again every 6 hours while they last,
# and once when they're fixed. Without MYCHART_ALERT_EMAIL it only writes to its log (docker compose logs monitor).
set -uo pipefail
state=/backups/.monitor
mkdir -p "$state"
[ -f "$state/.started" ] || date +%s > "$state/.started"
every="${MONITOR_INTERVAL_SECONDS:-300}"
log() { echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) $*"; }

send() {  # send SUBJECT BODY
  if [ -z "${MYCHART_ALERT_EMAIL:-}" ] || [ -z "${MYCHART_SMTP_HOST:-}" ]; then return 0; fi
  local scheme=smtp; [ "${MYCHART_SMTP_PORT:-587}" = "465" ] && scheme=smtps
  local auth=(); [ -n "${MYCHART_SMTP_USERNAME:-}" ] && auth=(--user "$MYCHART_SMTP_USERNAME:$MYCHART_SMTP_PASSWORD")
  local tls=(); [ "$scheme" = smtp ] && [ "${MONITOR_SMTP_STARTTLS:-yes}" = yes ] && tls=(--ssl-reqd)
  printf 'From: %s\r\nTo: %s\r\nSubject: %s\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n%s\r\n' \
    "$MYCHART_MAIL_FROM" "$MYCHART_ALERT_EMAIL" "$1" "$2" > /tmp/alert.eml
  curl --silent --show-error --max-time 30 "${tls[@]}" "${auth[@]}" --url "$scheme://$MYCHART_SMTP_HOST:${MYCHART_SMTP_PORT:-587}" \
    --mail-from "$MYCHART_MAIL_FROM" --mail-rcpt "$MYCHART_ALERT_EMAIL" --upload-file /tmp/alert.eml \
    || log "Alert email could not be sent"
}

# problem KEY MESSAGE, or ok KEY: emails on change, and every 6 hours while a problem lasts.
problem() {
  local key="$1" message="$2" now; now=$(date +%s)
  if [ ! -f "$state/$key" ] || [ $(( now - $(stat -c %Y "$state/$key") )) -ge 21600 ]; then
    log "PROBLEM $key: $message"
    send "MyChart alert: $message" "$message
Server: ${MYCHART_DOMAIN:-unknown}
Time: $(date -u)

See docs/RUNBOOK.md, section 6."
    echo "$message" > "$state/$key"
  fi
}
ok() {
  local key="$1"
  if [ -f "$state/$key" ]; then
    log "RESOLVED $key: $(cat "$state/$key")"
    send "MyChart resolved: $(cat "$state/$key")" "This is working again: $(cat "$state/$key")
Server: ${MYCHART_DOMAIN:-unknown}
Time: $(date -u)"
    rm -f "$state/$key"
  fi
}

age_hours() {  # hours since an ISO time
  local then; then=$(date -u -d "$1" +%s 2>/dev/null) || { echo 9999; return; }
  echo $(( ( $(date +%s) - then ) / 3600 ))
}

check() {
  # 1. MyChart answers and reaches its database. Three failures in a row before alerting.
  if curl --silent --fail --max-time 10 "${MONITOR_READINESS_URL:-http://app:8080/actuator/health/readiness}" > /dev/null; then
    rm -f "$state/.down-count"; ok down
  else
    local n=$(( $(cat "$state/.down-count" 2>/dev/null || echo 0) + 1 )); echo "$n" > "$state/.down-count"
    [ "$n" -ge 3 ] && problem down "MyChart is not answering (readiness check failed $n times)"
  fi
  # 2. Backups: last night's backup, the weekly restore drill, the off-server copy.
  local LAST_BACKUP_AT="" LAST_BACKUP_RESULT="" LAST_RESTORE_CHECK_AT="" LAST_RESTORE_CHECK_RESULT="" LAST_OFFSITE_RESULT="" LAST_BACKUP_ENCRYPTED=""
  [ -f /backups/status.env ] && source <(grep -E '^[A-Z_]+=' /backups/status.env)
  if [ "$LAST_BACKUP_RESULT" = failed ]; then problem backup "Last night's backup failed"
  elif [ -n "$LAST_BACKUP_AT" ] && [ "$(age_hours "$LAST_BACKUP_AT")" -gt 26 ]; then problem backup "No backup for $(age_hours "$LAST_BACKUP_AT") hours"
  elif [ -z "$LAST_BACKUP_AT" ] && [ $(( $(date +%s) - $(cat "$state/.started") )) -gt 93600 ]; then problem backup "No backup has been made yet"
  else ok backup; fi
  if [ "$LAST_RESTORE_CHECK_RESULT" = failed ]; then problem restore "The weekly restore drill failed"
  elif [ -n "$LAST_RESTORE_CHECK_AT" ] && [ "$(age_hours "$LAST_RESTORE_CHECK_AT")" -gt 192 ]; then problem restore "No restore drill for $(( $(age_hours "$LAST_RESTORE_CHECK_AT") / 24 )) days"
  else ok restore; fi
  if [ "$LAST_OFFSITE_RESULT" = failed ]; then problem offsite "Copying the backup off the server failed"; else ok offsite; fi
  if [ "$LAST_BACKUP_ENCRYPTED" = no ]; then problem unencrypted "Backups are not encrypted (set BACKUP_AGE_RECIPIENT)"; else ok unencrypted; fi
  # 3. Disk space where backups are written.
  local used; used=$(df --output=pcent /backups | tail -1 | tr -dc '0-9')
  if [ "${used:-0}" -ge "${MONITOR_DISK_PERCENT:-90}" ]; then problem disk "The disk is ${used}% full"; else ok disk; fi
}

if [ "${1:-}" = "--once" ]; then check; exit 0; fi
log "Watching MyChart every ${every}s; alerts to ${MYCHART_ALERT_EMAIL:-(log only)}"
while true; do check; sleep "$every"; done
