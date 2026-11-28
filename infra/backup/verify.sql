-- Fingerprint of a MyApartment database, run against the source and the restored copy; the outputs must be identical.
-- Covers schema version, row counts of every table, and the financial totals that statements depend on.
\pset format unaligned
\pset tuples_only on
SELECT 'flyway_version=' || max(version) FROM flyway_schema_history WHERE success;
SELECT 'rows:' || relname || '=' || n FROM (
  SELECT c.relname, (xpath('/row/n/text()', query_to_xml(format('SELECT count(*) AS n FROM %I', c.relname), false, true, '')))[1]::text AS n
  FROM pg_class c JOIN pg_namespace ns ON ns.oid = c.relnamespace
  WHERE ns.nspname = current_schema() AND c.relkind = 'r'
) t ORDER BY relname;
SELECT 'cashbook:' || apartment_id || ':' || account_id || '=' || sum(amount) FROM cashbook_entries GROUP BY apartment_id, account_id ORDER BY 1;
SELECT 'invoices:' || apartment_id || '=' || sum(total) || '/' || sum(adjustments_total) || '/' || sum(paid_total) FROM invoices GROUP BY apartment_id ORDER BY 1;
SELECT 'payments:' || apartment_id || '=' || sum(amount) || '/' || sum(unallocated_amount) || '/' || sum(refunded_amount) FROM payments GROUP BY apartment_id ORDER BY 1;
SELECT 'expenses:' || apartment_id || '=' || sum(amount) || '/' || sum(paid_total) FROM expenses GROUP BY apartment_id ORDER BY 1;
SELECT 'statements:' || apartment_id || ':' || period || ':v' || version || '=' || status || '/' || closing_total || '/' || md5(snapshot_json::text)
  FROM monthly_statements ORDER BY 1;
SELECT 'audit_events=' || count(*) || '/' || coalesce(max(occurred_at)::text, '-') FROM audit_events;
