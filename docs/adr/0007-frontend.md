# ADR-0007: Frontend stack

Status: Accepted — 2026-11-27

## Decision
* React + TypeScript + Vite SPA in `frontend/`, React Router, TanStack Query for server state,
  React Hook Form + Zod for forms, i18next with `en-IN` and `te-IN` resource files.
* Plain CSS with design tokens (no component library yet) to keep the bundle small and control
  accessibility details: visible focus, 44px targets, labelled inputs, sufficient contrast.
* All UI strings come from translation files; a unit test enforces key parity between languages.
* Served same-origin: Vite dev proxy `/api → :8080`; in Compose, nginx serves the build and proxies
  `/api`.
* Dependency versions are pinned exactly in `package.json` and locked by `package-lock.json`.
* PWA (static shell caching only, no private data cached) arrives in M5.
