# Developer Guide: run MyApartment locally and test every screen

This guide starts the three parts of the application on your own computer (database, backend, frontend), signs you
in with the built-in demo accounts, and walks through every screen step by step. It ends with how to add Razorpay
test keys later, a reset procedure, and troubleshooting.

Everything here is **local and fictional**: demo data uses made-up names and `.test` email addresses, and online
payments use a **mock gateway** that moves no real money.

---

## 1. What runs where

```
 Browser ──► http://localhost:5173   Frontend (React, Vite dev server)
                     │  /api/*  (proxied by Vite)
                     ▼
             http://localhost:8080   Backend (Spring Boot, profile "dev")
                     │
                     ▼
             localhost:5432          PostgreSQL database "myapartment_dev"

 Optional:   http://localhost:8025   Mailpit (catches emails: invitations, password resets, reminders)
```

You always open the app at **http://localhost:5173**. The backend's API documentation (Swagger UI) is at
http://localhost:8080/swagger-ui.html.

---

## 2. Prerequisites (install once)

| Tool | Version | Check with | Notes |
|---|---|---|---|
| Java JDK | **21 or newer** | `java -version` | Temurin/Oracle/any OpenJDK. `JAVA_HOME` must point to it. |
| Node.js + npm | **24** (LTS) | `node -v`, `npm -v` | |
| PostgreSQL | **16 or newer** | `psql --version` | Server running locally; you need a login that can create a database. |
| Git | any | `git --version` | On Windows, Git Bash is used for the bash commands below. |
| Mailpit | latest | `mailpit version` | *Optional but recommended* (section 6). Single executable, no install. |

Maven does **not** need to be installed: the backend ships the Maven wrapper (`mvnw` / `mvnw.cmd`).

> **Windows:** commands are given for **Git Bash** and for **PowerShell**. If `java -version` shows an older Java,
> set `JAVA_HOME` for the session, e.g. Git Bash: `export JAVA_HOME="/c/Program Files/Java/jdk-22"`;
> PowerShell: `$env:JAVA_HOME = "C:\Program Files\Java\jdk-22"`.

---

## 3. One-time setup

### 3.1 Get the code

```bash
git clone <your repository URL> myapartment
cd myapartment
```

### 3.2 Create the database

Use any PostgreSQL login that may create databases (often `postgres`):

```bash
psql -h localhost -p 5432 -U postgres -c "CREATE DATABASE myapartment_dev;"
```

That is all: the backend creates every table itself on first start (Flyway migrations) and then fills in the demo
data.

> The demo data is created **only when the database is empty**. To start over with fresh demo data, see section 9.

### 3.3 Install frontend packages

```bash
cd frontend
npm ci
cd ..
```

---

## 4. Start the backend

Open a terminal in the repository folder. Replace the username/password with your PostgreSQL login
(leave the password empty if your local server does not ask for one).

**Git Bash / macOS / Linux**

```bash
cd backend
SPRING_PROFILES_ACTIVE=dev \
DATABASE_URL=jdbc:postgresql://localhost:5432/myapartment_dev \
DATABASE_USERNAME=postgres \
DATABASE_PASSWORD=yourpassword \
./mvnw spring-boot:run
```

**PowerShell**

```powershell
cd backend
$env:SPRING_PROFILES_ACTIVE = "dev"
$env:DATABASE_URL = "jdbc:postgresql://localhost:5432/myapartment_dev"
$env:DATABASE_USERNAME = "postgres"
$env:DATABASE_PASSWORD = "yourpassword"
.\mvnw.cmd spring-boot:run
```

The first start downloads dependencies (a few minutes). It is ready when you see:

```
Started MyApartmentApplication in … seconds
Demo data seeded: 2 fictional societies (GVR-DEMO with 50 flats and M2 billing data, LST-DEMO with 10 flats)
```

Leave this terminal running. Quick check in another terminal: `curl http://localhost:8080/actuator/health`
should print `{"status":"UP"}`.

### 4.1 Backend settings

In the `dev` profile everything has a safe local default. **Only the three database variables are required.**

| Variable | Needed locally? | Dev default / meaning |
|---|---|---|
| `SPRING_PROFILES_ACTIVE` | **Yes** → `dev` | Turns on local defaults, demo data and the mock gateway. Never use `dev` on a server. |
| `DATABASE_URL`, `DATABASE_USERNAME`, `DATABASE_PASSWORD` | **Yes** | Your local database. |
| `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT` | Recommended | Unset = emails are kept in memory only. `localhost` / `1025` sends them to Mailpit (section 6). |
| `AUTH_RATE_LIMIT_PER_MINUTE` | No | `30` sign-in attempts per minute. Raise it (e.g. `1000`) if you get "Too many attempts" while testing. |
| `MFA_ENFORCED` | No | `false` in dev. Set `true` to test two-step verification for admins (section 7.12). |
| `ATTACHMENT_SCAN_MODE` | No | `none` in dev (no ClamAV needed). `clamd` needs a local ClamAV on port 3310. |
| `DEMO_PASSWORD` | No | `Demo@12345`, the password of every demo account. |
| `JWT_SECRET`, `MFA_ENCRYPTION_KEY` | No | Dev-only values are built in. **Production must set its own.** |
| `MOCK_PAYMENTS_ENABLED` | No | `true` in dev (mock gateway). |
| `OPENAPI_ENABLED` | No | Swagger UI is on in dev. |

---

## 5. Start the frontend

Open a **second** terminal:

```bash
cd frontend
npm run dev
```

Open **http://localhost:5173**. You should see the **Sign in** page. Vite forwards every `/api` call to the
backend on port 8080, so no extra configuration is needed.

---

## 6. (Recommended) Catch emails with Mailpit

Several features send email: member invitations, password resets, notices and dues reminders. Without a mail
server the backend keeps these messages in memory, so you can't click their links. Mailpit is a small local mail
catcher:

1. Download Mailpit for your OS from its GitHub releases page (`axllent/mailpit`) and run it:
   `mailpit` (Windows: `mailpit.exe`). It listens for mail on port **1025** and shows a web inbox at
   **http://localhost:8025**.
2. Stop the backend (Ctrl+C) and start it again with two more variables:
   - Git Bash: add `SPRING_MAIL_HOST=localhost SPRING_MAIL_PORT=1025` before `./mvnw spring-boot:run`
   - PowerShell: `$env:SPRING_MAIL_HOST = "localhost"; $env:SPRING_MAIL_PORT = "1025"`
3. Every email the app sends now appears in http://localhost:8025, and its links open the local app.

> Without Mailpit you can still test everything except clicking email links (accepting invitations, resetting
> passwords from the email).

---

## 7. Test the application screen by screen

### 7.0 Demo accounts

Every demo account's password is **`Demo@12345`**.

| Account | Role | Society |
|---|---|---|
| `platform@myapartment.test` | Platform operator (super admin) | none: sees the **Platform** screen |
| `admin@greenview.test` | Society administrator | Green View Residency (Demo), 50 flats, with billing, payment and expense history |
| `treasurer@greenview.test` | Treasurer | Green View |
| `resident01@greenview.test` … `resident50@greenview.test` | Residents (one flat each) | Green View |
| `admin@lakeside.test` | Society administrator | Lake Side Towers (Demo), 10 flats, no billing set up (a clean society) |
| `resident01@lakeside.test` … `resident10@lakeside.test` | Residents | Lake Side |

**Green View** already has two months of ₹2,500 maintenance bills, confirmed and pending payments, bank, cash and
clearing accounts, the mock gateway linked, and last month's expenses (including 10 water tankers).

> Tip: use a normal window for one user and a private/incognito window for another (for example treasurer and
> resident side by side). Each window keeps its own session.

---

### 7.1 Sign in, language, session

1. Open http://localhost:5173 → **Sign in** with `admin@greenview.test` / `Demo@12345`.
2. You land on **Dashboard** (billed, collected and outstanding amounts, bank and cash balances, pending payments).
3. **Language:** on the sign-in page or under **Profile**, switch to **తెలుగు**. The whole UI changes to
   Telugu. Switch back to English.
4. **Session:** reload the page (F5). You stay signed in: the session is restored from a secure cookie, and no
   token is stored in the browser's storage.
5. **Sign out** (top bar) → you return to **Sign in**.
6. **Wrong password:** try a wrong password. You get a generic "incorrect" message (it never reveals whether the
   email exists).

---

### 7.2 Treasurer: dues and manual payments

Sign in as `treasurer@greenview.test`.

1. **Dues**: the list of flats with this month's dues, arrears, outstanding amount and age. Search by flat (`A-101`) or
   resident name.
2. **Record a cash or UPI payment:** on a flat with dues → **Record payment** → choose method (Cash/UPI/Bank
   transfer/Cheque), amount (e.g. `2500.00`), reference (UPI ref or UTR; required for non-cash), date and account
   (*Deposited to*) → save.
   - Without ticking *"I have verified this payment — confirm it now"*, the payment is saved as **pending** and
     does **not** reduce dues yet.
3. **Payments**: find the pending payment → **Confirm**. Dues drop, and a receipt is issued (receipt PDFs support
   Telugu).
   - Optional: under **Settings** (as admin), turn on *A different person must confirm manual payments*. The person
     who recorded a payment can then no longer confirm it themselves.
4. **Reverse** a confirmed payment (e.g. a bounced cheque): it requires a reason. Dues come back, and the cashbook
   gets a reversal entry. Nothing is ever deleted.
5. **Bank & cash**: open an account to see its **cashbook** (every receipt, transfer, fee and settlement). Try
   **Transfer between accounts** (e.g. cash deposited in the bank).
6. **Dashboard**: the pending-payments alert and the balances reflect what you did.

---

### 7.3 Administrator: billing rules and monthly invoices

Sign in as `admin@greenview.test`.

1. **Billing settings** → **Maintenance rules**: see the current rule (fixed ₹2,500 per flat). Rules are never
   edited: **New rule** starts on the 1st of a month (fixed amount or per sq ft) and ends the previous one.
2. **Dues** → **Generate monthly invoices** → pick a month that has no invoices yet → **Preview** (shows how many
   bills and the total) → **Generate N invoices**.
3. **Invoices**: open an invoice → **Add an adjustment** (negative = credit, e.g. `-500.00`; positive = extra
   charge). The original invoice is never changed; every adjustment is audited.
4. **Dues** → **Export CSV / PDF**: download the dues list.
5. **Dues** → **Send reminder** on one flat, or **Remind all overdue flats**. You see how many were queued, how many
   were already sent today, how many opted out, and how many have no email. With Mailpit running, the reminder
   emails arrive within about 30 seconds. Sending again the same day queues nothing (each reminder goes once).

---

### 7.4 Resident: home and online payment (mock gateway)

Sign in as `resident50@greenview.test` (private window).

1. **Home** (*My home*): your flat, bills and what you owe.
2. **Pay now** → select bills → amount (you may pay part; it applies to the oldest bill first) →
   **Continue to secure payment**.
3. You reach the **Test payment page**, marked *MOCK GATEWAY: for testing only*.
   - **Simulate successful payment** → the order page shows *Waiting for confirmation* briefly, then
     **Payment received** with a **receipt** link (PDF). The payment counts only once the server has confirmed it
     with the provider; a browser redirect alone never marks a bill paid.
   - Start another payment and choose **Simulate failed payment** → *Payment did not go through*, nothing is
     recorded, and **Try again** is offered.
4. **Payment history**: all your payments with their status.
5. **Notices**, **Water**, **Statements**, **Society expenses**: what residents can see (after 7.6/7.7, more
   appears here).
6. **Profile**: language, **Do not send me payment reminder emails** (opt-out), and how to install the app on a
   phone (PWA).
7. **Privacy check:** a resident sees only their own flat. Admin screens (e.g. type `/s/<id>/admin/dues` in the
   address bar) are refused.

---

### 7.5 Treasurer: reconciliation (settlements and bank statements)

Sign in as `treasurer@greenview.test`.

1. **Reconciliation** → **Provider settlements** → **Simulate settlement (mock, 2% fee)**. It moves the online
   captures from the clearing account to the bank account, minus a 2% fee. Check **Bank & cash**: the clearing
   balance drops, the bank balance rises, and a gateway fee entry appears.
2. **Import bank statement (CSV)**: save the following as `bank.csv` (adjust dates to the current month, and use
   amounts that match payments you recorded):

   ```csv
   Date,Amount,Reference,Narration
   05/11/2026,2500.00,UPI123456,UPI from resident
   06/11/2026,2500.00,UTR998877,NEFT credit
   07/11/2026,1234.00,XYZ1,Unknown deposit
   ```

   Select the society **Account** (the bank account) → choose the file → map **Date column** = `Date`, **Date format** = `dd/MM/yyyy`, *One amount column*, **Amount
   column** = `Amount`, **Reference** = `Reference`, **Narration** = `Narration` → **Preview** (nothing is saved
   yet) → **Import N line(s)**.
3. **Bank lines to reconcile**: lines get *Suggested* matches (same amount within a date window), *Ambiguous*,
   or none. **Confirm match**, **Match with other entries**, or leave unknown deposits open. Matching never moves
   money; it links bank evidence to existing cashbook entries.
4. Importing the same file again skips lines already imported.

---

### 7.6 Expenses with approval (maker-checker) and water tankers

1. As **treasurer** → **Expenses** → **New expense** → category (e.g. *Water tanker*: needs supplier and litres;
   *Repairs*), payee/vendor, date, amount, description → **Save draft** → **Submit for approval**.
2. **Attach evidence**: on the expense, choose a PDF/JPEG/PNG under 2 MB. The file type is checked from the
   file's content, not its name.
3. As **admin** → **Expenses** → open it → **Approve** (or **Reject** with a reason).
   - Self-approval is blocked while maker-checker is on: an admin can't approve their own expense. Change this
     under **Settings**.
4. As **treasurer** → **Record payment** on the approved expense (leave the amount empty for the full balance) →
   choose the account. The cashbook shows the expense payment.
5. As **admin**: on an attachment, **Share with residents** (only administrators can do this).
6. **Water**: tankers, litres and cost per period (the demo has 10 tankers last month).

---

### 7.7 Monthly statements (lock → publish → resident view)

1. As **treasurer** → **Statements** → **Prepare a statement** → choose **last month** → **Preview** (opening and
   closing balances, collections, expenses by category, gateway fees, water) → **Lock this month**. If there are
   open items you are warned; use **Lock anyway** to proceed.
2. Try recording a back-dated cash payment into the locked month: it is refused (locked months can't change).
3. As **admin** → **Statements** → open the locked version → **Publish to residents**.
4. As a **resident** → **Statements** and **Society expenses**: the published statement, with any shared
   attachments.
5. **Reopen** (admin, with a reason) keeps the old version for the record and lets you lock a corrected version.

---

### 7.8 Notices

1. As **admin** → **Notices** → **New notice** → English title and text (Telugu optional; without it, Telugu readers
   see the English text marked *English only*) → optionally tick **Also email all members when publishing** →
   **Save draft** → **Publish**.
2. As a **resident**: the notice appears on **Home** and under **Notices**. Switch to Telugu to see the Telugu
   version.
3. **Notification delivery log** (on the admin Notices page): every email reminder and notice with its status.
4. **Archive** removes a notice from residents' view.

---

### 7.9 Members, invitations, import

Mailpit (section 6) makes this complete.

1. As **admin** → **Flats**: 50 flats, paged. **Members**: everyone with role and status.
2. **Invite member** → name and email (e.g. `newperson@example.test`), role, flat → the invitation email appears in
   Mailpit → open its link in a private window → choose a password → you are signed in as the new member.
   **Resend invite** or **Revoke access** from the list.
3. **Import** (best in **Lake Side** as `admin@lakeside.test`): upload `docs/samples/flats-members-import.csv` →
   review the preview (rows, errors, flats to create, members to invite, opening arrears) → confirm. If there are
   errors, **Download error file** shows what to fix. The preview never saves anything.
4. **Audit log**: every financial and role change with who, when and what.
5. **Forgot password?** on the sign-in page → the email goes to Mailpit → reset via its link.

---

### 7.10 Platform operator

Sign in as `platform@myapartment.test`.

1. **Platform** → **Societies**: name, code, status and flat count only (no resident or financial data).
2. **Onboard society** → name, code, first administrator's name and email → the administrator gets an
   invitation email (Mailpit).
3. **Suspend / Reactivate** a society: a suspended society's members can still read and export, but can't change
   anything.
4. **Payment provider links**: Razorpay links waiting for verification (section 8). Activating one needs both
   confirmations (KYC and direct settlement) plus a note.
5. **Reset two-step verification**: for a user who lost their phone (after verifying identity outside the app).

---

### 7.11 Tenant isolation (privacy between societies)

1. As `admin@greenview.test`, open **Flats** and copy the address bar (contains `/s/<GreenView id>/…`).
2. Sign in as `admin@lakeside.test` and paste that address. You get *not found*: another society's data is
   invisible, not just forbidden.

---

### 7.12 Two-step verification (admin MFA)

Off in dev by default. To test it:

1. Restart the backend with `MFA_ENFORCED=true` added.
2. Sign in as `admin@lakeside.test`. You are taken to **Two-step verification** before any admin screen.
3. Enter your password → **Continue** → add the shown **setup key** to an authenticator app on your phone (Google
   Authenticator, Microsoft Authenticator, Aegis) as a time-based key → type the 6-digit code → **Turn on**.
4. Save the 10 **recovery codes** (**Download codes**) → **I have saved my codes**.
5. Sign out and sign in again: after the password, **Enter your code** asks for the app's code. **Lost your phone? Use
   a recovery code** works once per code.
6. Profile → **Manage two-step verification**: create new recovery codes. Turning it off is blocked while your
   role requires it.

> Enrolling changes that user permanently in your local database. To undo, sign in as the platform operator →
> **Reset two-step verification**, or reset the database (section 9).

---

### 7.13 Phone layout and installable app

1. Browser DevTools → device toolbar → width **360 px**. Every screen works on a small phone (scrollable navigation
   bar, large touch targets).
2. The app is a PWA: on Android Chrome you can **Install app** (see **Profile** for instructions). API data is never
   cached offline.

---

## 8. Razorpay test mode (when you have keys)

The app talks to Razorpay only in **test mode** (`rzp_test_…` keys). Live keys are refused unless explicitly
approved. Do this when you have a Razorpay **test** account.

### 8.1 What you need from the Razorpay Dashboard (Test Mode)

- **Account id** (`acc_…`)
- **Key id** (`rzp_test_…`) and **key secret** (API Keys)
- A **webhook secret**: a value you choose when creating the webhook in 8.4

### 8.2 Put the keys in a local secrets file (never in git)

Create `backend/local-secrets.yml` (already listed in `.gitignore`):

```yaml
app:
  payments:
    razorpay:
      enabled: true
      checkout-name: "MyApartment (local)"
      accounts:
        "acc_YOUR_ACCOUNT_ID":
          key-id: "rzp_test_xxxxxxxxxxxx"
          key-secret: "xxxxxxxxxxxxxxxxxxxx"
          webhook-secret: "the-secret-you-will-enter-in-the-dashboard"
```

Start the backend as in section 4, adding:

- Git Bash: `SPRING_CONFIG_IMPORT=optional:file:./local-secrets.yml`
- PowerShell: `$env:SPRING_CONFIG_IMPORT = "optional:file:./local-secrets.yml"`

If a key is missing, or a non-test key is used without approval, the backend refuses to start and says why.

### 8.3 Link the account in a society and activate it

Use **Lake Side**. In Green View the mock gateway is already linked, and when a society has more than one
active link, checkout uses the oldest one (the mock).

1. As `admin@lakeside.test` → **Bank & cash** → **Add account**: one **Bank** account and one **Clearing** account.
2. **Billing settings** → **New rule** (e.g. fixed ₹1,000) → **Dues** → **Generate monthly invoices** for this month.
3. **Billing settings** → **Online payments** → provider **Razorpay (sandbox)** → **Razorpay account id** =
   your `acc_…` → choose the clearing and bank accounts → link. It shows *waiting for platform verification*.
4. As `platform@myapartment.test` → **Platform** → **Payment provider links** → tick both confirmations, add a note →
   activate.
5. As `resident01@lakeside.test` → **Pay now** → Razorpay's checkout opens → pay with the test card/UPI details
   from Razorpay's test-mode documentation → the order page shows **Payment received** and the receipt.

In the Razorpay Dashboard, set payments to be **captured automatically** (the app doesn't send capture
instructions).

### 8.4 Webhooks (for refunds, failures and robustness)

Razorpay must reach your backend over public HTTPS, and `localhost` isn't reachable from the internet. Use a
tunnel, e.g. `cloudflared tunnel --url http://localhost:8080` or `ngrok http 8080`, then in the Razorpay Dashboard
(Test Mode) → Webhooks:

- URL: `https://<your-tunnel-host>/api/v1/webhooks/payments/razorpay`
- Secret: the `webhook-secret` from your file
- Events: `payment.captured`, `payment.failed`, `refund.processed`, `refund.failed`, `payment.dispute.lost`

Without a tunnel, successful payments still confirm (the server checks with Razorpay when you return from
checkout, and a background job re-checks open orders every 2 minutes). Refunds, however, stay *requested* until the
webhook arrives.

**Refund test:** as admin/treasurer → **Payments** → the online payment → **Refund** (full or partial).

**Settlements:** under **Reconciliation** → **Provider settlement id** you can import a Razorpay settlement
(`setl_…`) once one exists. Test-mode accounts may not produce settlements.

> **Browser security policy:** the local dev server doesn't apply the production Content-Security-Policy. When you
> deploy, check the browser console during the first Razorpay payment for blocked Razorpay URLs
> (`docs/deployment.md` §2).

---

## 9. Reset everything (fresh demo data)

The demo data is created only on an empty database. To start over: stop the backend, then

```bash
psql -h localhost -U postgres -c "DROP DATABASE myapartment_dev;"
psql -h localhost -U postgres -c "CREATE DATABASE myapartment_dev;"
```

and start the backend again.

---

## 10. Running the automated tests (optional)

```bash
# Backend: unit + integration tests. Needs a throwaway database that will be WIPED, or Docker (Testcontainers).
psql -h localhost -U postgres -c "CREATE DATABASE myapartment_test;"
cd backend
TEST_DATABASE_URL=jdbc:postgresql://localhost:5432/myapartment_test TEST_DATABASE_USERNAME=postgres ./mvnw verify

# Frontend
cd frontend
npm run typecheck && npm test && npm run build

# End-to-end browser tests: backend running on :8080 with the dev seed on a FRESH database and
# AUTH_RATE_LIMIT_PER_MINUTE=1000; Playwright starts the frontend itself.
npx playwright install chromium
npm run e2e
```

The integration tests create a restricted database login (`myapartment_app_test`), so the test login must be
allowed to create roles (the default `postgres` superuser is).

---

## 11. Troubleshooting

| Symptom | Cause / fix |
|---|---|
| Backend: `Unsupported class file major version` or won't compile | Java older than 21. Install JDK 21+ and set `JAVA_HOME`. |
| Backend: `password authentication failed` / `database "myapartment_dev" does not exist` | Check `DATABASE_*` values; create the database (3.2). |
| Backend: `Could not resolve placeholder 'JWT_ISSUER'` (or similar) | You forgot `SPRING_PROFILES_ACTIVE=dev`. |
| Sign-in fails for demo accounts | The database already had data, so the demo seed skipped. Reset it (section 9). Password is `Demo@12345`. |
| "Too many attempts. Please wait a minute" | Rate limit (30/min in dev). Wait a minute or restart with `AUTH_RATE_LIMIT_PER_MINUTE=1000`. |
| Frontend shows network errors | Backend not running on 8080, or started on another port (set `VITE_API_TARGET=http://localhost:<port>` before `npm run dev`). |
| Port 8080 or 5173 already in use | Stop the other program, or use `PORT=8081` for the backend plus `VITE_API_TARGET` for the frontend. |
| Invitation/reset emails don't arrive | Mailpit not running, or backend started without `SPRING_MAIL_HOST/PORT` (section 6). |
| Admin is sent to *Two-step verification* | You started with `MFA_ENFORCED=true`. Enrol, or restart without it. |
| Attachment says *Checking for viruses…* forever | Started with `ATTACHMENT_SCAN_MODE=clamd` but no ClamAV running. Use the dev default (`none`). |
| Razorpay: backend refuses to start | Missing key field, or a non-`rzp_test_` key. Check `local-secrets.yml`. |
| Razorpay link can't be created: *provider account not configured* | The `acc_…` in the UI doesn't match the key in `local-secrets.yml`, or the backend wasn't restarted. |
| Residents still see the mock test page after linking Razorpay | That society also has an active mock link (checkout uses the oldest). Use Lake Side (8.3). |

---

## 12. Important things besides Razorpay keys

**For local testing nothing else is mandatory.** JDK 21+, Node 24, PostgreSQL 16+ and the three database variables
are enough. Strongly recommended locally: **Mailpit** (section 6), otherwise you can't click invitation or
password-reset links.

**Before any shared or staging deployment** (not needed locally), these must be provided. Details are in
`docs/deployment.md`:

| Item | Why |
|---|---|
| `JWT_SECRET`, `JWT_ISSUER`, `JWT_AUDIENCE` (unique per environment) | Signs sign-in tokens; dev values must never be reused. |
| `MFA_ENCRYPTION_KEY` (`openssl rand -base64 32`) | Encrypts two-step verification secrets; the server won't start without it, and losing it forces every admin to re-enrol. |
| An SMTP email service (`SPRING_MAIL_HOST`, credentials, `APP_MAIL_FROM`) | Invitations, password resets, notices, reminders. |
| `PUBLIC_BASE_URL` and `ALLOWED_ORIGINS` (your HTTPS domain) | Links in emails, and browser security (CORS). |
| Two database logins: owner (migrations) and restricted app login (`infra/db/roles.sql`) | Least privilege (ADR-0015). |
| ClamAV service (`ATTACHMENT_SCAN_MODE=clamd`) | Virus scanning of uploads; without it, uploads are never served. |
| HTTPS reverse proxy that appends `X-Forwarded-For` | Correct client IPs for rate limits (ADR-0014). |
| First platform admin (`APP_BOOTSTRAP_SUPER_ADMIN_EMAIL`, once) | No demo accounts exist outside `dev`. |
| Encrypted daily backups (`infra/backup/`) | Recovery (RPO 24 h / RTO 4 h). |
| SMS provider (future) | Mobile-only invitations and reminders are not sent yet; email works. |

Live Razorpay keys additionally need your written approval, each society's consent and verified KYC, plus an
independent security review (see `IMPLEMENTATION_STATUS.md`).
