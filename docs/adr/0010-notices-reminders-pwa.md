# ADR-0010: Notices, reminders and the PWA shell

Status: Accepted — 2026-11-28 (M5)

## Decision
* **Notices** are bilingual (English required, Telugu optional as a title+text pair). Residents see only published notices whose
  publish time has passed; without Telugu the English text is shown and marked "English only" (spec §9 fallback).
* **One delivery log** (`notification_jobs`) for every email beyond transactional receipts: a unique `(apartment, dedupe_key)`
  makes queuing idempotent; payloads carry ids/figures only and addresses are resolved at send time; a scheduled dispatcher claims
  rows with `SKIP LOCKED`, backs off, and marks rows DEAD after 6 attempts.
* **Reminders** go only to the flat's current billing-responsible member and never mention other flats or people (no public
  shaming, spec §2). Manual reminders: once per flat per day. Scheduled reminders: per society, off by default, offsets in days from
  the due date, once per invoice and offset. Opt-out is a per-user preference, checked when queuing and again when sending.
  Receipts and security email are not affected by the opt-out. SMS/WhatsApp wait for an approved provider (P1).
* **PWA:** manifest + service worker that caches only the static shell (hashed assets, icons, manifest). `/api` and `/actuator`
  are never intercepted, so no financial or personal data is stored on the device (spec §3 "no sensitive offline caching").
  Registered only in production builds; `sw.js` is served with `Cache-Control: no-cache`.
* **Dev mailbox:** `GET /api/v1/dev/mailbox` exists only in the `dev` profile, only for the platform super admin, and only when
  the in-memory mail gateway is active (no SMTP). It replaces Mailpit for local end-to-end tests.

## Consequences
* Reminder volume is bounded and auditable; residents can stop reminders themselves.
* Offline users see the app shell with an offline banner, never stale balances.
