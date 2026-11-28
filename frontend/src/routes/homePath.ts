import type { Me } from '../api/types';

/** Where a user lands after sign-in. Tenant context lives in the URL (/s/:apartmentId/...). */
export function homePath(me: Me): string {
  if (me.mfa?.required && !me.mfa.satisfied) return '/security';
  if (me.memberships.length === 1) return `/s/${me.memberships[0].apartmentId}`;
  if (me.memberships.length === 0 && me.superAdmin) return '/platform';
  return '/select';
}
