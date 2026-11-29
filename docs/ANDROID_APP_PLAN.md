# MyApartment Android App — Step-by-Step Build Plan

As of 2026-11-29 · Draft, not started. Exported from the shared doc: https://claude.ai/artifact/6Y7RF8JkdQk9BpU7yHS4uh

## Summary

Ship MyApartment to the Play Store as a **Trusted Web Activity (TWA)** that wraps the existing PWA. Build a native **React Native** app only after pilot feedback, as the spec already plans.

- **Why TWA first:** it runs the real web app full-screen in Chrome, so sign-in (HttpOnly refresh cookie), Razorpay checkout, Telugu fonts and every feature work unchanged. No backend change, no second codebase, roughly 1–2 weeks including Play review.
- **Why not native now:** the spec says "Do not build native app until pilot feedback" and budgets React Native at ~60–120h later. A native app also needs a new mobile sign-in design, because the refresh cookie is `SameSite=Strict` and only works on the web origin (ADR-0004).
- **Owner approval needed before release:** Play Console account, app signing key custody, production domain and privacy policy.

## Choosing the approach

TWA is the only option that reuses the current code and security model unchanged; React Native is the spec's planned native step.

| Approach | Code reuse | Backend changes | Effort (approx.) | Main risk | Verdict |
| --- | --- | --- | --- | --- | --- |
| Trusted Web Activity (Bubblewrap) | 100% of the web app | None (add `assetlinks.json`) | 15–30h | Needs Chrome on the phone; looks like the web app | **Do now** |
| Capacitor (React app in a WebView) | ~90% | Mobile token flow: the app origin is `https://localhost`, so the `SameSite=Strict` cookie is not sent | 40–70h | Weakens ADR-0004 if done carelessly; CSP and Razorpay inside a WebView | Skip |
| React Native | API client, types, zod schemas, i18n JSON | Mobile token flow + push notifications | 60–120h (spec estimate) | Second UI to keep in step with the web | **After pilot** |
| Native Kotlin (Jetpack Compose) | None | Same as React Native | 150h+ | Second language and stack for a solo developer | Skip |

Effort figures are planning estimates, not measured; the React Native figure comes from the spec.

## Prerequisites

A public HTTPS domain serving the PWA is the one hard blocker; everything else is a tool install or an account.

**Tools (on this Windows machine)**

- Node.js (already installed) and `npm i -g @bubblewrap/cli`
- JDK 17+ (JDK 22 is installed; Bubblewrap can also download its own) and Android SDK command-line tools (Bubblewrap offers to install them)
- An Android phone with Chrome and USB debugging on, or an emulator from Android Studio

**Accounts and assets**

- Google Play Console developer account (one-time US$25 fee, identity verification)
- App icons: 512×512 and maskable 512 already exist in `frontend/public/icons`; a 1024×500 feature graphic and 2–8 phone screenshots for the store listing
- A privacy policy page on the production domain (Play requires one because the app handles accounts and payments)

**Decisions for the owner (project rule: no deployment or production credentials without approval)**

- [ ] Production domain for the PWA (for example `app.<your-domain>`)
- [ ] Package name, for example `com.mananivaas.myapartment` (cannot change after first upload)
- [ ] Who holds the upload key and its backup; use Play App Signing
- [ ] Store listing name, languages (English and Telugu), and countries (India first)

## Step-by-step build

Phases A–C produce the Play Store app from the existing PWA; Phase D is the native app and starts only after the pilot.

### Phase A — Make the PWA store-ready (web repo, ~4–8h)

1. Deploy the frontend to the production HTTPS domain (owner approval). The TWA can only open a public HTTPS origin.
2. Check `public/manifest.webmanifest`: `name`, `short_name`, `start_url: "/"`, `display: "standalone"`, `theme_color: "#172554"`, 192/512/maskable icons. Add `"id": "/"` and 2–4 `screenshots` entries for the install sheet.
3. Run a Lighthouse PWA audit in Chrome DevTools on the production URL; fix any installability failures.
4. Add a `/privacy` page (UI strings in `en-IN.json` and `te-IN.json`, same keys).
5. Make nginx serve `/.well-known/assetlinks.json` as `application/json` with no redirect and no auth. Leave it empty until Phase B step 5.

### Phase B — Generate the Android wrapper (new `android-twa/` folder, ~6–10h)

1. `npm i -g @bubblewrap/cli`
2. In a new folder: `bubblewrap init --manifest https://<domain>/manifest.webmanifest`
3. Answer the prompts: package name (owner decision), app name `MyApartment`, launcher name, theme `#172554`, navigation bar colour, start URL `/`, splash colour `#ffffff`.
4. Let Bubblewrap create a new upload keystore. Store it and its passwords outside the repo, in the owner's password manager, with one offline backup.
5. `bubblewrap fingerprint` prints the SHA-256 certificate fingerprint. After the first Play upload, also add the **Play App Signing** fingerprint from Play Console → Setup → App signing. Publish both in `assetlinks.json`.
6. `bubblewrap build` produces `app-release-bundle.aab` (for Play) and `app-release-signed.apk` (for direct testing).
7. Commit `twa-manifest.json` and the generated Gradle project. Never commit the keystore: add `*.keystore` and `*.jks` to `.gitignore`.

### Phase C — Verify on a device (~3–5h)

1. `bubblewrap install` (or `adb install app-release-signed.apk`) onto a phone with Chrome.
2. Confirm there is **no URL bar**. A visible bar means Digital Asset Links failed: recheck the fingerprints and the JSON content type.
3. Run the checks in *Testing and release* below.

### Phase D — React Native app (after pilot feedback, ~60–120h)

1. Write an ADR for mobile sessions: refresh token in Android Keystore-backed storage (`expo-secure-store`), sent in a header to new `/api/v1/auth/mobile/*` endpoints. Keep rotation and family revocation, and keep the web cookie flow unchanged.
2. Set up an Expo (React Native, TypeScript) project in `mobile/`. Share the API client, types, zod schemas and the i18n JSON files with `frontend/`.
3. Build resident flows first (home, dues, pay, receipts, notices), then the treasurer and admin flows (MFA required).
4. Payments: Razorpay's official React Native SDK in test mode only. Money is still marked received only by the verified webhook or server fetch, never by the app's success callback.
5. Push notifications (optional): FCM tokens registered per device, sent through `notification_jobs` with dedupe keys and opt-out, like email reminders.
6. Extend `SecuritySweepIT` to cover the new mobile auth endpoints.

## Security and project rules

The TWA inherits every web control automatically; the React Native app must re-implement these rules, so each becomes a review checklist item in Phase D.

| Rule (from CLAUDE.md / ADRs) | TWA | React Native |
| --- | --- | --- |
| Access token in memory only; refresh token never readable by JS | Unchanged (cookie) | Access token in memory; refresh token in Keystore-backed secure storage, never AsyncStorage |
| No sensitive offline caching; the service worker never caches `/api` | Unchanged | No disk cache of API responses; show an offline banner, never stale balances |
| Money received only via a verified webhook or server fetch | Unchanged | Treat the Razorpay SDK callback as a hint; poll the server for the result |
| Test keys only unless `live-approved` | Unchanged | Same; no live key in the app bundle |
| Admin/treasurer routes need an MFA session | Unchanged | Same TOTP step at sign-in |
| UI strings only in `en-IN` / `te-IN` JSON, identical keys | Unchanged | Reuse the same JSON files and key-parity test |
| Never log tokens, passwords, PII or bank details | Unchanged | Strip logs in release builds; no crash-report fields with PII |
| Reminders only to the billing-responsible member, opt-out honoured | n/a (email) | Push sent through `notification_jobs` with dedupe key and opt-out |

Also for both: release builds signed with Play App Signing, `android:allowBackup="false"` (no app data in device backups), and no screenshots of financial screens in the store listing that show real resident data (use the dev seed).

## Testing and release to Play Store

Release goes internal testing → closed testing with the pilot society → production, and each step is gated by the device checks below.

**Device checks (run on Android 10+ with Chrome, English and Telugu)**

- [ ] Opens full-screen with no URL bar; splash and icon look right
- [ ] Sign in, refresh after 15 minutes idle, sign out; reopen after closing the app keeps the session (14-day refresh)
- [ ] Admin sign-in asks for the MFA code
- [ ] Resident pays a due with the Razorpay test checkout; the payment shows only after the webhook confirms it
- [ ] Receipt PDF downloads and opens, Telugu text shaped correctly
- [ ] Expense attachment upload from the camera and from files
- [ ] Airplane mode shows the offline banner, never old balances
- [ ] Light/dark toggle, language switch, Android back button, links to other sites open in a Chrome tab

**Play Console steps**

1. Create the app; fill in store listing (English, plus Telugu translation), category *House & Home*, contact email, privacy policy URL.
2. Complete *App content*: Data safety form (account data, payment info handled by Razorpay, no data sold), content rating questionnaire, target audience 18+.
3. Upload the `.aab` to **Internal testing**; add the developer accounts; install from the Play link and re-run the device checks.
4. Add the Play App Signing SHA-256 to `assetlinks.json`, redeploy, and confirm the URL bar is gone in the Play-installed build.
5. Move to **Closed testing** for the pilot society's committee members. New personal developer accounts must run a closed test with at least 12 testers for 14 days before production access.
6. Promote to **Production** with a staged rollout (20% → 100%) once the pilot gate passes.

**Updates:** web changes reach the TWA instantly on deploy. Rebuild the `.aab` (bump `appVersionCode` in `twa-manifest.json`) only for icon, name, colour or Android-level changes.

## Open questions

- [ ] Is TWA now and React Native after the pilot acceptable, or do you want native earlier (this overrides the spec's pilot-first rule)?
- [ ] Which production domain will the PWA live on, and when is it approved for deployment?
- [ ] Personal or organisation Play developer account? An organisation account (needs a D-U-N-S number) skips the 12-tester, 14-day closed test.
- [ ] Package name and store name: keep "MyApartment" or use "Mananivaas"?
- [ ] Do residents need push notifications for the pilot, or is email enough until Phase D?
- [ ] iOS: out of scope for now (PWA install on Safari), or plan it with React Native in Phase D?
