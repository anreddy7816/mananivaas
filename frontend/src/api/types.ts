export type Role = 'APARTMENT_ADMIN' | 'TREASURER' | 'RESIDENT';
export type Locale = 'en-IN' | 'te-IN';

export interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface MembershipView {
  apartmentId: string;
  apartmentName: string;
  apartmentCode: string;
  apartmentStatus: 'ACTIVE' | 'SUSPENDED';
  roles: Role[];
  flats: { flatId: string; label: string }[];
}

export interface Me {
  id: string;
  fullName: string;
  email: string | null;
  mobile: string | null;
  locale: Locale;
  superAdmin: boolean;
  memberships: MembershipView[];
}

export interface Flat {
  id: string;
  blockId: string | null;
  blockCode: string | null;
  flatCode: string;
  label: string;
  /** Decimal as string, e.g. "1200.00" */
  areaSqft: string | null;
  active: boolean;
  version: number;
}

export interface Block {
  id: string;
  code: string;
  name: string | null;
}

export interface Member {
  id: string;
  userId: string;
  fullName: string;
  email: string | null;
  mobile: string | null;
  role: Role;
  status: 'INVITED' | 'ACTIVE' | 'REVOKED';
  version: number;
  flats: { id: string; flatId: string; flatLabel: string; relationship: string; billingResponsible: boolean }[];
  invitation: { channel: 'EMAIL' | 'MOBILE'; deliveryStatus: string; expiresAt: string; accepted: boolean } | null;
}

export interface Settings {
  id: string;
  name: string;
  code: string;
  address: string | null;
  timezone: string;
  defaultLocale: Locale;
  status: string;
  version: number;
}

export interface RowError {
  row: number;
  column: string;
  code: string;
  message: string;
  value: string | null;
}

export interface ImportPreview {
  importId: string;
  fileName: string;
  status: 'PREVIEWED' | 'COMMITTED' | 'FAILED';
  totalRows: number;
  errorRows: number;
  fileErrors: string[];
  warnings: string[];
  errors: RowError[];
  sample: {
    row: number;
    blockCode: string | null;
    flatCode: string;
    memberName: string | null;
    email: string | null;
    mobile: string | null;
    relationship: string | null;
    billingResponsible: boolean;
    openingArrears: string | null;
  }[];
  summary: {
    flatsToCreate: number;
    blocksToCreate: number;
    membersToInvite: number;
    assignments: number;
    flatsWithArrears: number;
    arrearsTotal: string;
  } | null;
  committable: boolean;
}

export interface ImportCommit {
  importId: string;
  flatsCreated: number;
  blocksCreated: number;
  membershipsInvited: number;
  assignmentsCreated: number;
  openingBalancesCreated: number;
}

export interface PlatformApartment {
  id: string;
  name: string;
  code: string;
  status: 'ACTIVE' | 'SUSPENDED';
  defaultLocale: Locale;
  createdAt: string;
  flatCount: number;
}
