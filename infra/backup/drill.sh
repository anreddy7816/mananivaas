#!/usr/bin/env bash
# Backup/restore drill (spec §8/§11 M6): back up SOURCE_DB, restore it into a fresh database, compare
# fingerprints (schema version, every table's row count, financial totals, statement snapshots), report the
# time taken, then drop the restored copy. Exit code 0 only if the fingerprints are identical.
#
#   SOURCE_DB, BACKUP_PASSPHRASE_FILE, PGHOST/PGPORT/PGUSER/PGPASSWORD, optional PG_BIN, BACKUP_DIR
set -euo pipefail

: "${SOURCE_DB:?set SOURCE_DB}"
: "${BACKUP_PASSPHRASE_FILE:?set BACKUP_PASSPHRASE_FILE}"
here="$(cd "$(dirname "$0")" && pwd)"
PG_BIN="${PG_BIN:-}"
export BACKUP_DIR="${BACKUP_DIR:-$(mktemp -d)}"
restore_db="${SOURCE_DB}_drill_$(date -u +%Y%m%d%H%M%S)"

t0=$(date +%s)
BACKUP_DB="$SOURCE_DB" "$here/backup.sh"
file="$(ls -t "$BACKUP_DIR"/"$SOURCE_DB"-*.dump.enc | head -1)"
t1=$(date +%s)
RESTORE_FILE="$file" RESTORE_DB="$restore_db" "$here/restore.sh"
t2=$(date +%s)

"${PG_BIN}psql" -d "$SOURCE_DB" -q -f "$here/verify.sql" > "$BACKUP_DIR/source.fingerprint"
"${PG_BIN}psql" -d "$restore_db" -q -f "$here/verify.sql" > "$BACKUP_DIR/restored.fingerprint"
lines=$(wc -l < "$BACKUP_DIR/source.fingerprint")

status=0
if diff -q "$BACKUP_DIR/source.fingerprint" "$BACKUP_DIR/restored.fingerprint" > /dev/null; then
  echo "DRILL PASSED: $lines fingerprint lines identical"
else
  echo "DRILL FAILED: fingerprints differ" >&2
  diff "$BACKUP_DIR/source.fingerprint" "$BACKUP_DIR/restored.fingerprint" | head -20 >&2
  status=1
fi
echo "backup: $((t1 - t0)) s, restore: $((t2 - t1)) s, backup size: $(wc -c < "$file") bytes"

"${PG_BIN}psql" -d postgres -qc "DROP DATABASE \"$restore_db\""
echo "restored copy $restore_db dropped; encrypted backup kept at $file"
exit $status
