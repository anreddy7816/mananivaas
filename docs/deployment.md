# Deployment, backup and Razorpay sandbox runbook (staging)

Status: prepared in M6, **not executed** — deploying needs the owner's hosting choice, domain and credentials
(spec §0). Docker was not available on the authoring machine, so the compose file is reviewed but untested.

## 1. Staging host

1. A Linux VM in an India region (spec §8), Docker Engine + Compose plugin, a TLS reverse proxy (Caddy/nginx) on
   443 forwarding to `127.0.0.1:8081`. Only 443 (and 22 from admin IPs) open.
2. Clone the repository at a reviewed commit/tag.
3. Create `infra/staging/secrets/` (mode 0700) from the secret manager:
   - `db_password.txt`
   - `app_secrets.yml` from `infra/staging/app_secrets.example.yml` (JWT secret, mail credentials, Razorpay test keys)
   - file mode 0400 for both; never copy them into backups or tickets.
4. `cp infra/staging/.env.staging.example infra/staging/.env.staging` and set the public URL and mail settings.
5. `docker compose -f infra/staging/docker-compose.staging.yml --env-file infra/staging/.env.staging up -d --build`
6. Check: `curl -fsS https://<host>/actuator/health` → `{"status":"UP"}`; `/actuator/info` must be 403; the API docs
   must be off; response headers include CSP, `X-Frame-Options: DENY`, `nosniff` on `/`, `/assets/*` and `/sw.js`.
7. Set `APP_BOOTSTRAP_SUPER_ADMIN_EMAIL` once to receive the platform admin's password-reset email, then remove it.
8. Admin MFA is enforced (ADR-0012): the platform admin sets up an authenticator app at first sign-in and stores the
   recovery codes offline. `app.mfa.encryption-key` must be set in `app_secrets.yml` and backed up in the secret manager.
9. Upload scanning (ADR-0013): the `clamav` service needs ~2–3 GB RAM and a few minutes to download signatures on
   first start. Check: upload the standard EICAR anti-virus test file as an expense attachment; it must show "Blocked:
   a virus was found" and an `ATTACHMENT_QUARANTINED` audit entry. A normal PDF must become downloadable.

**Client IP and rate limits (ADR-0014):** the TLS proxy must append the client address to `X-Forwarded-For`
(Caddy and nginx `$proxy_add_x_forwarded_for` do). The backend trusts forwarding headers only from loopback and
private-network proxies; if the proxy has a public address, set `SERVER_TOMCAT_REMOTEIP_INTERNAL_PROXIES`. Verify:
more quick wrong-password sign-ins than `AUTH_RATE_LIMIT_PER_MINUTE` from one browser must hit "Too many attempts". Optionally also limit
`/api/v1/webhooks/` and `/api/v1/auth/` at the proxy (e.g. nginx `limit_req`).

Flyway migrates the schema on start as the owner login; the application runs as the restricted `myapartment_app`
role (ADR-0015). The staging compose creates that role on first start (`infra/staging/db-init/`); for a managed
PostgreSQL run `infra/db/roles.sql` once. Put both passwords in `secrets/` (`db_password.txt` = owner,
`app_db_password.txt` = runtime) and `app_secrets.yml`. Check after start: the backend log has no "can change the
schema" warning. Use `myapartment_backup` (read-only) for `infra/backup/backup.sh`.

## 2. Razorpay sandbox (test mode)

The adapter follows Razorpay's public documentation only (ADR-0011). Per society:

1. The society (not the developer) owns a Razorpay account with its own KYC; payouts go to the society's bank
   account (spec §7). In **Test Mode**, create API keys (`rzp_test_...`).
2. Add the account to `app_secrets.yml` under `app.payments.razorpay.accounts` keyed by its account id
   (`acc_...`) with `key-id`, `key-secret`, `webhook-secret`. Restart the backend.
3. In that account's Dashboard (Test Mode) add a webhook:
   - URL: `https://<host>/api/v1/webhooks/payments/razorpay` (port 443)
   - Secret: the `webhook-secret` above
   - Events: `payment.captured`, `payment.failed`, `refund.processed`, `refund.failed`, `payment.dispute.lost`
     (optionally `settlement.processed`; its payload is not documented, so settlements are imported by id)
   - Allow Razorpay's webhook IPs at the firewall if one is in front of the proxy.
4. Payment capture: configure automatic capture in the Dashboard (orders are created without capture options).
5. The society admin links the account in **Billing settings → Online payments** (provider Razorpay, account id).
   It shows "waiting for platform verification".
6. The platform operator checks KYC and direct settlement, then activates it in **Platform → Payment provider links**
   (both confirmations and a note are required and audited).
7. Smoke test with Razorpay test instruments: pay a dues bill, close the checkout, confirm the order page says
   "waiting for confirmation" until the webhook arrives and then shows the receipt; refund part of it; import the
   test settlement by id under **Reconciliation** and check it is RECORDED and the clearing account returns to zero.
8. **CSP:** Razorpay documents only `https://checkout.razorpay.com/v1/checkout.js`. The frame hosts in
   `frontend/security-headers.conf` (`api.razorpay.com`, `checkout.razorpay.com`) are an assumption: open the
   browser console during the smoke test and add any blocked Razorpay host reported as a CSP violation.

Live mode needs the owner's written approval, society consent and verified KYC (spec §11 M7). The application
refuses live keys unless `app.payments.razorpay.live-approved: true`.

## 3. Backups (RPO 24 h / RTO 4 h targets, spec §8)

Scripts in `infra/backup/` (bash, `pg_dump`/`pg_restore`, `openssl`, `sha256sum`):

- `backup.sh`: custom-format dump piped through AES-256-CBC (PBKDF2, 200k iterations) with a passphrase file, plus a
  SHA-256 checksum file. Run daily from cron with a read-only backup role; copy `.dump.enc` + `.sha256` to separate,
  encrypted, access-controlled object storage in another zone. Keep the passphrase in the secret manager, never
  next to the backups.
- `restore.sh`: verifies the checksum, refuses to restore over an existing database, restores into a new one, and
  drops it again if anything fails.
- `drill.sh` + `verify.sql`: backup → restore into a fresh database → compare fingerprints (schema version, every
  table's row count, cashbook totals per account, invoice/payment/expense totals, statement snapshot hashes, audit
  count) → drop the copy. Exit 0 only if identical.

Run the drill monthly and after every schema migration; record the result and timings.

**Drill executed 2026-11-28** on the local dev database (PostgreSQL 18, seed + all E2E activity): 82 fingerprint
lines identical; backup 8 s, restore 9 s, 0.5 MB encrypted. A tampered backup was refused (checksum) and a wrong
passphrase failed without leaving a database behind.

## 4. Restore in an incident

1. Stop the backend (`docker compose ... stop backend`) so no new writes arrive.
2. `RESTORE_FILE=... RESTORE_DB=myapartment_restored BACKUP_PASSPHRASE_FILE=... infra/backup/restore.sh`
3. Run `verify.sql` against it and compare with the last recorded fingerprint/expectations.
4. Point `DATABASE_URL` at the restored database (or rename databases), start the backend, check health.
5. Payments captured after the backup are recovered from Razorpay: the order reconciliation job and settlement
   imports re-fetch them; review the reconciliation page and provider events.

## 5. Rollback of a release

Deploy by tag. To roll back: check out the previous tag and `up -d --build`. Flyway migrations are forward-only:
if a release added a migration, restore the pre-release backup into a new database instead of running older code
against a newer schema.

## 6. Monitoring (minimum for staging)

Health endpoint polling, container restarts, disk space, backup job success, attachments stuck in NOT_SCANNED or
SCAN_FAILED (scanner down), webhook events in RETRY/DEAD/
NEEDS_REVIEW (Reconciliation page), notification DEAD rows, settlement discrepancies (dashboard warnings).
Expose metrics only on a separate management port if added later (the API port serves only `/actuator/health`).
