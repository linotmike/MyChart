#!/bin/bash
# Nightly PostgreSQL backup at 01:00 Addis Ababa time (22:00 UTC), kept for BACKUP_KEEP_DAYS days.
# Backups are written to deploy/backups on the host. Copy them off the server too (see docs/RUNBOOK.md).
set -euo pipefail
keep="${BACKUP_KEEP_DAYS:-14}"
while true; do
  now=$(date -u +%s)
  next=$(date -u -d "today 22:00" +%s)
  if [ "$next" -le "$now" ]; then next=$(date -u -d "tomorrow 22:00" +%s); fi
  sleep $((next - now))
  file="/backups/mychart-$(date -u +%Y%m%d-%H%M%S).dump"
  if pg_dump --format=custom --file="$file.partial"; then
    mv "$file.partial" "$file"
    echo "Backup written: $file ($(du -h "$file" | cut -f1))"
  else
    rm -f "$file.partial"
    echo "BACKUP FAILED at $(date -u)" >&2
  fi
  find /backups -name 'mychart-*.dump' -mtime +"$keep" -delete
done
