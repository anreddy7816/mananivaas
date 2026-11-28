-- Database logins for MyApartment (ADR-0015). Run once per environment as a PostgreSQL administrator, e.g.
--   psql -h <host> -U <admin> -d postgres \
--        -v owner_pw=... -v app_pw=... -v backup_pw=... -f infra/db/roles.sql
-- Passwords come from the secret manager; never commit them.
--
--   myapartment_owner   owns the database and schema; used ONLY by Flyway (DATABASE_MIGRATION_USERNAME)
--   myapartment_app     the running application (DATABASE_USERNAME, DATABASE_APP_ROLE): rows only; privileges are
--                       (re)applied by Flyway's afterMigrate callback after every migration
--   myapartment_backup  read-only, for infra/backup/backup.sh (pg_dump)

CREATE ROLE myapartment_owner LOGIN PASSWORD :'owner_pw';
CREATE ROLE myapartment_app LOGIN PASSWORD :'app_pw' CONNECTION LIMIT 40;
CREATE ROLE myapartment_backup LOGIN PASSWORD :'backup_pw';

CREATE DATABASE myapartment OWNER myapartment_owner;
\connect myapartment

-- Only the owner may create objects in the schema.
ALTER SCHEMA public OWNER TO myapartment_owner;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO myapartment_app, myapartment_backup;

-- Backups: read everything, write nothing (PostgreSQL 14+).
GRANT pg_read_all_data TO myapartment_backup;

-- Existing database migrated so far by a single login? Hand its objects to the owner first, then restart the backend
-- with the new settings (Flyway's afterMigrate grants the runtime role its privileges):
--   REASSIGN OWNED BY <old_login> TO myapartment_owner;
