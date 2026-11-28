#!/bin/sh
# Runs once, when the staging database volume is first initialised (docker-entrypoint-initdb.d). Creates the restricted
# runtime login (ADR-0015); the container's POSTGRES_USER (myapartment) owns the schema and is used only by Flyway.
set -eu
APP_PW="$(cat /run/secrets/app_db_password)"
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" -v app_pw="$APP_PW" <<'SQL'
CREATE ROLE myapartment_app LOGIN PASSWORD :'app_pw' CONNECTION LIMIT 40;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO myapartment_app;
SQL
