#!/usr/bin/env bash
# Encrypted logical backup of the MyApartment database (spec §8: encrypted backups, tested restore).
#
#   PGHOST/PGPORT/PGUSER/PGPASSWORD  connection (standard libpq variables; use a read-only backup role in production)
#   BACKUP_DB                        database name
#   BACKUP_DIR                       output directory (default ./backups)
#   BACKUP_PASSPHRASE_FILE           file holding the encryption passphrase (keep it in the secret manager, not with the backups)
#
# Output: <db>-<UTC timestamp>.dump.enc (pg_dump custom format, AES-256-CBC, PBKDF2) and a .sha256 checksum file.
# Nothing sensitive is printed.
set -euo pipefail
# Native path for tools that do not understand MSYS paths (Git Bash on Windows); a no-op elsewhere.
native() { if command -v cygpath > /dev/null 2>&1; then cygpath -m "$1"; else printf %s "$1"; fi; }

: "${BACKUP_DB:?set BACKUP_DB}"
: "${BACKUP_PASSPHRASE_FILE:?set BACKUP_PASSPHRASE_FILE}"
BACKUP_DIR="${BACKUP_DIR:-./backups}"
PG_BIN="${PG_BIN:-}"
mkdir -p "$BACKUP_DIR"
umask 077

stamp="$(date -u +%Y%m%dT%H%M%SZ)"
out="$BACKUP_DIR/${BACKUP_DB}-${stamp}.dump.enc"

"${PG_BIN}pg_dump" --format=custom --no-owner --no-privileges --dbname="$BACKUP_DB" \
  | openssl enc -aes-256-cbc -pbkdf2 -iter 200000 -salt -pass "file:$(native "$BACKUP_PASSPHRASE_FILE")" -out "$(native "$out")"

(cd "$BACKUP_DIR" && sha256sum "$(basename "$out")" > "$(basename "$out").sha256")
echo "backup written: $out ($(wc -c < "$out") bytes)"
