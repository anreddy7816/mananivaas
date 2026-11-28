# MyApartment

Financial-first apartment management SaaS for small Indian housing societies (English + Telugu).
Working name, not trademark-cleared. Specification: `Apartment_SaaS_Claude_Code_Spec.md`.

**Status:** milestones M0 (foundation), M1 (identity, tenant isolation, roles, onboarding/import),
M2 (billing rules, invoices, dues, manual payments, allocations, bank/cash accounts, append-only cashbook, dashboard) and
M3 (online payments through a **mock** gateway, verified webhooks, receipts with Telugu PDFs, refunds, settlements,
bank statement reconciliation) and M4 (expenses with maker-checker, water tanker analytics, monthly statements with
lock/publish/reopen versions, CSV/PDF exports) and M5 (bilingual notices, deduplicated dues reminders with opt-out, installable PWA,
axe-clean accessibility, the full spec §10 end-to-end scenario) are implemented and tested. M6 adds a Razorpay **sandbox**
adapter (test-mode keys only), a security review (`docs/security-review-m6.md`), an executed backup/restore drill and a
prepared staging setup (`docs/deployment.md`); admin MFA (TOTP, ADR-0012) is enforced for admins, treasurers and platform
operators. The staging deployment, a real Razorpay test account run and an independent security review are still open. M7–M8 need owner approval.
See `IMPLEMENTATION_STATUS.md`. No real payment provider is integrated; none will be without owner approval —
the mock gateway is enabled only in the `dev`/`test` profiles and moves no real money.

## Layout

```
backend/    Spring Boot 3.5 (Java 21) modular monolith, Flyway migrations, tests
frontend/   React + TypeScript + Vite SPA, i18n (en-IN, te-IN), Vitest + Playwright
docs/       Plan, ADRs, architecture/ER, role matrix, security checklist, OpenAPI, sample import file
infra/      (reserved for deployment config, M6)
docker-compose.yml, .env.example
```

## Prerequisites

* JDK 21 or newer (bytecode targets 21; the Docker image runs Temurin 21)
* Node.js 24 + npm
* PostgreSQL 16+ **or** Docker (Compose and Testcontainers)

## Run everything with Docker Compose

```bash
cp .env.example .env          # edit secrets if you like; values are for local use only
docker compose up --build
```

* App: http://localhost:8081 · API docs: http://localhost:8080/swagger-ui.html · Mail catcher: http://localhost:8025
* Fictional demo logins (dev only, password `Demo@12345` unless `DEMO_PASSWORD` is set):
  `admin@greenview.test` (admin, 50 flats), `treasurer@greenview.test`, `resident01@greenview.test` … `resident50@greenview.test`,
  `admin@lakeside.test` (second society, for isolation checks), `platform@myapartment.test` (platform super admin).
  Green View also gets fictional M2 data: two months of ₹2,500 invoices, confirmed and pending payments, bank/cash accounts,
  plus (M3) a clearing account linked to the mock gateway: sign in as e.g. `resident50@greenview.test` → **Pay now** →
  mock checkout → the order page shows the server-confirmed result and the receipt PDF. Treasurers can simulate a settlement
  and import a bank CSV under **Reconciliation**. M4: last month has ₹87,500 of fictional paid expenses (10 water tankers);
  treasurers lock it under **Statements**, administrators publish it, residents see it under **Society expenses** and **Water**.
  The seed runs only on an empty database, so recreate an older dev DB to see it.

> Compose has not been executed on the authoring machine (Docker was unavailable there). The backend
> and frontend were run natively as below.

## Run natively (without Docker)

```bash
# 1. Database
createdb myapartment_dev

# 2. Backend (dev profile seeds fictional demo data)
cd backend
SPRING_PROFILES_ACTIVE=dev \
DATABASE_URL=jdbc:postgresql://localhost:5432/myapartment_dev DATABASE_USERNAME=postgres DATABASE_PASSWORD= \
./mvnw spring-boot:run

# 3. Frontend (proxies /api to :8080)
cd frontend
npm ci
npm run dev        # http://localhost:5173
```

## Tests

```bash
# Backend: unit (Surefire) + integration on real PostgreSQL (Failsafe)
cd backend
./mvnw verify                                  # uses Testcontainers (needs Docker)
# or against a disposable local database (it is wiped):
TEST_DATABASE_URL=jdbc:postgresql://localhost:5432/myapartment_test TEST_DATABASE_USERNAME=postgres ./mvnw verify

# Frontend
cd frontend
npm run typecheck && npm test && npm run build

# End-to-end (backend running on :8080 with the dev seed; Playwright starts Vite). Start that backend with
# AUTH_RATE_LIMIT_PER_MINUTE=1000: the suite refreshes sessions far more often than the dev default of 30/min allows.
npx playwright install chromium
npm run e2e
```

## Onboarding a society (M1)

1. Platform admin → **Platform** → *Onboard society* (name, code, first administrator email). The administrator receives an invitation email.
2. Administrator accepts the invitation, sets a password, then **Import** → upload CSV/XLSX
   (template: `docs/samples/flats-members-import.csv`) → review preview/errors → confirm.
3. Residents receive invitations; once accepted they see only their own flats.

## Production

Not production-ready. Gate items (real gateway KYC, verified webhooks, security review, MFA for admins,
backup/restore drill, legal/DPDP review) are tracked in `IMPLEMENTATION_STATUS.md` and `docs/security-checklist.md`.
