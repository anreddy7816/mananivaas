-- Flyway callback, runs after every migrate (ADR-0015). Re-applies the runtime role's privileges so tables added by
-- later migrations are covered automatically. Skipped when app.database.app-role / DATABASE_APP_ROLE is empty
-- (local dev with a single login).
--   runtime role: read/write rows only; no DDL, no TRUNCATE, no access to Flyway's history
--   audit_events and cashbook_entries: insert-only (history is never rewritten; corrections are new rows)
DO $$
DECLARE
    app_role text := '${appRole}';
    s text := current_schema();
BEGIN
    IF app_role = '' THEN
        RETURN;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = app_role) THEN
        RAISE EXCEPTION 'Runtime database role "%" does not exist (see infra/db/roles.sql)', app_role;
    END IF;
    IF app_role = current_user THEN
        RAISE EXCEPTION 'Runtime role "%" must differ from the migration role', app_role;
    END IF;
    EXECUTE format('GRANT USAGE ON SCHEMA %I TO %I', s, app_role);
    EXECUTE format('REVOKE CREATE ON SCHEMA %I FROM %I', s, app_role);
    EXECUTE format('GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA %I TO %I', s, app_role);
    EXECUTE format('REVOKE TRUNCATE, REFERENCES, TRIGGER ON ALL TABLES IN SCHEMA %I FROM %I', s, app_role);
    EXECUTE format('GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA %I TO %I', s, app_role);
    EXECUTE format('REVOKE UPDATE, DELETE ON audit_events, cashbook_entries FROM %I', app_role);
    EXECUTE format('REVOKE ALL ON flyway_schema_history FROM %I', app_role);
END
$$;
