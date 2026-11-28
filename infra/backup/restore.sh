#!/usr/bin/env bash
# Restore an encrypted MyApartment backup into a NEW, empty database (never over the live one).
#
#   RESTORE_FILE              path to <db>-<stamp>.dump.enc (its .sha256 must sit next to it)
#   RESTORE_DB                name of the database to create and restore into (must not exist)
#   BACKUP_PASSPHRASE_FILE    file holding the passphrase used by backup.sh
#   PGHOST/PGPORT/PGUSER/PGPASSWORD  connection
set -euo pipefail
# Native path for tools that do not understand MSYS paths (Git Bash on Windows); a no-op elsewhere.
native() { if command -v cygpath > /dev/null 2>&1; then cygpath -m "$1"; else printf %s "$1"; fi; }

: "${RESTORE_FILE:?set RESTORE_FILE}"
: "${RESTORE_DB:?set RESTORE_DB}"
: "${BACKUP_PASSPHRASE_FILE:?set BACKUP_PASSPHRASE_FILE}"
PG_BIN="${PG_BIN:-}"

(cd "$(dirname "$RESTORE_FILE")" && sha256sum --check --status "$(basename "$RESTORE_FILE").sha256") \
  || { echo "checksum mismatch: refusing to restore" >&2; exit 1; }

exists="$("${PG_BIN}psql" -d postgres -Atc "SELECT 1 FROM pg_database WHERE datname = '$RESTORE_DB'")"
if [ "$exists" = "1" ]; then
  echo "database $RESTORE_DB already exists: restore only into a new database" >&2
  exit 1
fi
"${PG_BIN}psql" -d postgres -qc "CREATE DATABASE \"$RESTORE_DB\""
# A failed restore (wrong passphrase, corrupt archive) must not leave a half-restored database behind.
cleanup() { "${PG_BIN}psql" -d postgres -qc "DROP DATABASE IF EXISTS \"$RESTORE_DB\"" || true; }
trap cleanup ERR

openssl enc -d -aes-256-cbc -pbkdf2 -iter 200000 -pass "file:$(native "$BACKUP_PASSPHRASE_FILE")" -in "$(native "$RESTORE_FILE")" \
  | "${PG_BIN}pg_restore" --no-owner --no-privileges --exit-on-error --dbname="$RESTORE_DB"
echo "restored into $RESTORE_DB"
