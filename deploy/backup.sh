#!/bin/bash
# MyChart backups. Every night at 01:00 Addis Ababa time (22:00 UTC):
#   1. dump the database (PostgreSQL custom format);
#   2. on Sundays (or with --once), restore that dump into a scratch database and check it: the measured restore drill;
#   3. encrypt it with age for BACKUP_AGE_RECIPIENT (the private key is kept OFF this server);
#   4. copy it off the server with rclone to BACKUP_RCLONE_REMOTE, if set;
#   5. keep BACKUP_KEEP_DAYS days on this server, and write /backups/status.env for the monitor.
# Usage: backup.sh            run every night
#        backup.sh --once     back up, check and copy now (manual backup, CI)
set -euo pipefail
keep="${BACKUP_KEEP_DAYS:-14}"
status=/backups/status.env
umask 077

log() { echo "$(date -u +%Y-%m-%dT%H:%M:%SZ) $*"; }
set_status() {  # set_status KEY VALUE
  touch "$status"
  grep -v "^$1=" "$status" > "$status.tmp" || true
  echo "$1=$2" >> "$status.tmp"
  mv "$status.tmp" "$status"
}

counts() {  # counts DATABASE -> "table=count ..." for the tables that matter most
  psql -X -At -d "$1" -c "select 'accounts='||(select count(*) from accounts)||' patients='||(select count(*) from patients)
    ||' appointments='||(select count(*) from appointments)||' bills='||(select count(*) from bills)
    ||' access_events='||(select count(*) from access_events)||' changesets='||(select count(*) from databasechangelog)"
}

# Restores the dump into a scratch database as the superuser and compares it with the live database.
restore_check() {
  local dump="$1" before="$2" after="$3" scratch="mychart_restore_check"
  if [ -z "${PGSUPERUSER:-}" ] || [ -z "${PGSUPERPASSWORD:-}" ]; then
    log "Restore check skipped: PGSUPERUSER and PGSUPERPASSWORD are not set"
    set_status LAST_RESTORE_CHECK_RESULT skipped
    return 0
  fi
  local started restored seconds
  started=$(date +%s)
  # Each step is checked by hand: this runs inside "|| result=1", where bash ignores set -e.
  if ! PGUSER="$PGSUPERUSER" PGPASSWORD="$PGSUPERPASSWORD" dropdb --if-exists "$scratch" \
     || ! PGUSER="$PGSUPERUSER" PGPASSWORD="$PGSUPERPASSWORD" createdb "$scratch"; then
    log "RESTORE CHECK FAILED: could not create the scratch database"
    set_status LAST_RESTORE_CHECK_RESULT failed
    return 1
  fi
  if ! PGUSER="$PGSUPERUSER" PGPASSWORD="$PGSUPERPASSWORD" pg_restore --dbname="$scratch" --no-owner --no-privileges --exit-on-error "$dump" \
     || ! restored=$(PGUSER="$PGSUPERUSER" PGPASSWORD="$PGSUPERPASSWORD" counts "$scratch") || [ -z "$restored" ]; then
    PGUSER="$PGSUPERUSER" PGPASSWORD="$PGSUPERPASSWORD" dropdb --if-exists "$scratch" || true
    log "RESTORE CHECK FAILED: the dump could not be restored"
    set_status LAST_RESTORE_CHECK_AT "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
    set_status LAST_RESTORE_CHECK_RESULT failed
    return 1
  fi
  PGUSER="$PGSUPERUSER" PGPASSWORD="$PGSUPERPASSWORD" dropdb "$scratch" || true
  seconds=$(( $(date +%s) - started ))
  # Every count must lie between the live counts just before and just after the dump; the schema must match exactly.
  local ok=yes
  for pair in $restored; do
    name=${pair%%=*}; value=${pair#*=}
    low=$(echo "$before" | tr ' ' '\n' | grep "^$name=" | cut -d= -f2)
    high=$(echo "$after" | tr ' ' '\n' | grep "^$name=" | cut -d= -f2)
    if [ -z "$low" ] || [ -z "$high" ] || [ "$value" -lt "$low" ] || [ "$value" -gt "$high" ]; then ok=no; log "Restore check: $name is $value, expected $low..$high"; fi
  done
  set_status LAST_RESTORE_CHECK_AT "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  set_status LAST_RESTORE_CHECK_SECONDS "$seconds"
  set_status LAST_RESTORE_CHECK_COUNTS "\"$restored\""
  if [ "$ok" = yes ]; then
    set_status LAST_RESTORE_CHECK_RESULT ok
    log "Restore check passed in ${seconds}s: $restored"
  else
    set_status LAST_RESTORE_CHECK_RESULT failed
    log "RESTORE CHECK FAILED: $restored"
    return 1
  fi
}

backup_once() {
  local check="$1" name file work
  name="mychart-$(date -u +%Y%m%d-%H%M%S)"
  mkdir -p /backups/.work
  work="/backups/.work/$name.dump"
  local before after
  before=$(counts "${PGDATABASE:-mychart}")
  if ! pg_dump --format=custom --file="$work.partial"; then
    rm -f "$work.partial"
    log "BACKUP FAILED"
    set_status LAST_BACKUP_RESULT failed
    return 1
  fi
  mv "$work.partial" "$work"
  after=$(counts "${PGDATABASE:-mychart}")
  local result=0
  if [ -z "$before" ] || [ -z "$after" ]; then log "Could not count rows in the live database"; check=no; result=1; fi
  if [ "$check" = yes ]; then restore_check "$work" "$before" "$after" || result=1; fi

  if [ -n "${BACKUP_AGE_RECIPIENT:-}" ]; then
    file="/backups/$name.dump.age"
    age --recipient "$BACKUP_AGE_RECIPIENT" --output "$file.partial" "$work"
    mv "$file.partial" "$file"
    rm -f "$work"
    set_status LAST_BACKUP_ENCRYPTED yes
  else
    file="/backups/$name.dump"
    mv "$work" "$file"
    set_status LAST_BACKUP_ENCRYPTED no
    log "WARNING: backup is not encrypted. Set BACKUP_AGE_RECIPIENT (see docs/RUNBOOK.md)."
  fi
  set_status LAST_BACKUP_AT "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
  set_status LAST_BACKUP_FILE "$(basename "$file")"
  set_status LAST_BACKUP_BYTES "$(stat -c %s "$file")"
  set_status LAST_BACKUP_RESULT ok
  log "Backup written: $file ($(du -h "$file" | cut -f1))"

  if [ -n "${BACKUP_RCLONE_REMOTE:-}" ]; then
    if rclone --config /config/rclone.conf copy "$file" "$BACKUP_RCLONE_REMOTE"; then
      set_status LAST_OFFSITE_AT "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
      set_status LAST_OFFSITE_RESULT ok
      log "Copied off the server to $BACKUP_RCLONE_REMOTE"
    else
      set_status LAST_OFFSITE_RESULT failed
      log "OFF-SERVER COPY FAILED to $BACKUP_RCLONE_REMOTE"
      result=1
    fi
  else
    set_status LAST_OFFSITE_RESULT not-configured
  fi
  find /backups -maxdepth 1 \( -name 'mychart-*.dump' -o -name 'mychart-*.dump.age' \) -mtime +"$keep" -delete
  return $result
}

if [ "${1:-}" = "--once" ]; then
  backup_once yes
  exit $?
fi

while true; do
  now=$(date -u +%s)
  next=$(date -u -d "today 22:00" +%s)
  if [ "$next" -le "$now" ]; then next=$(date -u -d "tomorrow 22:00" +%s); fi
  sleep $((next - now))
  # 22:00 UTC on Saturday is 01:00 Sunday in Addis Ababa: the weekly restore drill.
  check=no
  if [ "$(date -u +%u)" = "6" ] || [ "${BACKUP_CHECK_EVERY_NIGHT:-}" = "yes" ]; then check=yes; fi
  backup_once "$check" || true
done
