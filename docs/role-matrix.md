# Role matrix (M1)

Source of truth: `backend/src/main/java/com/mananivaas/membership/Permission.java` (pinned by `PermissionTest`).
Roles are per society membership; a user may hold several roles in one society and roles in several societies.

| Permission | APARTMENT_ADMIN | TREASURER | RESIDENT |
|---|:-:|:-:|:-:|
| SETTINGS_READ (GET /settings) | ✓ | ✓ | ✓ |
| SETTINGS_WRITE (PATCH /settings) | ✓ | | |
| FLATS_READ_ALL (all flats, occupants) | ✓ | ✓ | |
| FLATS_READ_OWN (own assigned flats only) | ✓ | ✓ | ✓ |
| FLATS_WRITE (blocks, flats) | ✓ | | |
| MEMBERS_READ | ✓ | ✓ | |
| MEMBERS_WRITE (invite, revoke, assign flats) | ✓ | | |
| IMPORT (flats/members onboarding) | ✓ | | |
| AUDIT_READ | ✓ | | |

**SUPER_ADMIN** (platform attribute, not a membership): onboard societies, suspend/reactivate, list operational
metadata (name, code, status, flat count). **No** access to any tenant route unless separately invited as a member.

Response rules: no membership in the society → `404 TENANT_NOT_FOUND`; member without permission → `403 PERMISSION_DENIED`;
resident requesting a neighbour's flat → `404 FLAT_NOT_FOUND`. Suspended society → reads allowed, writes `403 TENANT_SUSPENDED`.

Later milestones add: billing/invoice generation, payments, reconciliation, expenses (maker-checker), statements, exports.
