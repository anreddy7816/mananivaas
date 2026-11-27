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

// ---------------------------------------------------------------- M2: billing, payments, cashbook
// Every money field is a decimal string (e.g. "2500.00"); the UI never does arithmetic on it.

export type InvoiceType = 'MAINTENANCE' | 'ARREARS';
export type InvoiceStatus = 'ISSUED' | 'PARTIALLY_PAID' | 'PAID';
export type PaymentMethod = 'CASH' | 'UPI' | 'BANK_TRANSFER' | 'CHEQUE';
export type PaymentStatus = 'PENDING_CONFIRMATION' | 'CONFIRMED' | 'REJECTED' | 'REVERSED';
export type AllocationStatus = 'PLANNED' | 'APPLIED' | 'VOIDED' | 'REVERSED';
export type DueStatus = 'PAID' | 'CREDIT' | 'DUE' | 'OVERDUE';
export type AccountType = 'BANK' | 'CASH' | 'CLEARING';

export interface BillingRule {
  id: string;
  calculation: 'FIXED' | 'AREA';
  amount: string | null;
  ratePerSqft: string | null;
  dueDay: number;
  lateFeeEnabled: boolean;
  effectiveFrom: string;
  effectiveTo: string | null;
  ruleVersion: number;
}

export interface InvoicePreviewRow {
  flatId: string;
  flatLabel: string;
  amount: string | null;
  dueDate: string | null;
  responsibleName: string | null;
  status: 'NEW' | 'ALREADY_ISSUED' | 'ERROR';
  error: string | null;
}

export interface InvoicePreview {
  period: string;
  rule: BillingRule;
  newCount: number;
  newTotal: string;
  alreadyIssuedCount: number;
  errorCount: number;
  withoutResponsibleCount: number;
  rows: InvoicePreviewRow[];
}

export interface GenerateResult {
  runId: string;
  period: string;
  invoicesCreated: number;
  alreadyIssued: number;
  totalAmount: string;
}

export interface ArrearsResult {
  invoicesCreated: number;
  skipped: number;
  totalAmount: string;
}

export interface InvoiceSummary {
  id: string;
  number: string;
  flatId: string;
  flatLabel: string;
  period: string;
  type: InvoiceType;
  issueDate: string;
  dueDate: string;
  total: string;
  adjustmentsTotal: string;
  paidTotal: string;
  outstanding: string;
  status: InvoiceStatus;
}

export interface InvoiceDetail {
  invoice: InvoiceSummary;
  ruleSnapshot: string;
  items: { descriptionKey: string; amount: string }[];
  adjustments: { id: string; amount: string; reason: string; approvedByName: string | null; createdAt: string }[];
  allocations: { paymentId: string; paymentNumber: string; amount: string; status: AllocationStatus; paidOn: string }[];
}

export interface DueRow {
  flatId: string;
  flatLabel: string;
  responsibleName: string | null;
  currentDue: string;
  arrears: string;
  outstanding: string;
  advanceCredit: string;
  oldestDueDate: string | null;
  ageDays: number | null;
  status: DueStatus;
}

export interface DuesResponse {
  currentPeriod: string;
  totalOutstanding: string;
  flatsWithDues: number;
  overdueFlats: number;
  page: Page<DueRow>;
}

export interface AllocationPreview {
  flatId: string;
  amount: string;
  allocations: { invoiceId: string; number: string; amount: string }[];
  allocated: string;
  advance: string;
}

export interface Payment {
  id: string;
  number: string;
  flatId: string;
  flatLabel: string;
  amount: string;
  currency: 'INR';
  method: PaymentMethod;
  status: PaymentStatus;
  reference: string | null;
  paidOn: string;
  accountId: string;
  evidenceNote: string | null;
  unallocatedAmount: string;
  confirmedAt: string | null;
  rejectionReason: string | null;
  allocations: { invoiceId: string; invoiceNumber: string | null; amount: string; status: AllocationStatus }[];
}

export interface CreditApplication {
  flatId: string;
  applied: string;
  allocations: { invoiceId: string; invoiceNumber: string; amount: string; status: AllocationStatus }[];
}

export interface Account {
  id: string;
  name: string;
  type: AccountType;
  maskedDetails: string | null;
  openingDate: string;
  openingBalance: string;
  balance: string;
  active: boolean;
}

export interface CashbookEntry {
  id: string;
  accountId: string;
  sourceType: 'ACCOUNT_OPENING' | 'PAYMENT' | 'TRANSFER';
  sourceId: string;
  eventKind: 'OPENING_BALANCE' | 'RECEIPT' | 'RECEIPT_REVERSAL' | 'TRANSFER_OUT' | 'TRANSFER_IN';
  amount: string;
  effectiveDate: string;
  reversalOf: string | null;
  description: string | null;
}

export interface Dashboard {
  period: string;
  flats: number;
  invoicesInPeriod: number;
  billedInPeriod: string;
  collectedAgainstPeriod: string;
  outstandingInPeriod: string;
  arrears: string;
  totalOutstanding: string;
  advanceCredit: string;
  receiptsInPeriod: string;
  pendingConfirmations: number;
  pendingAmount: string;
  cashBalance: string;
  bankBalance: string;
  accounts: { id: string; name: string; type: AccountType; balance: string }[];
}
