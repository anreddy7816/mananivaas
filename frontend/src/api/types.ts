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
  remindersOptOut: boolean;
  /** Two-step verification. `required && !satisfied`: the user must enrol / verify before admin work. */
  mfa: MfaStatus;
}

export interface MfaStatus {
  enabled: boolean;
  enabledAt: string | null;
  required: boolean;
  satisfied: boolean;
  recoveryCodesRemaining: number;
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
  paymentMakerChecker: boolean;
  expenseMakerChecker: boolean;
  remindersEnabled: boolean;
  reminderOffsets: string;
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
export type PaymentMethod = 'CASH' | 'UPI' | 'BANK_TRANSFER' | 'CHEQUE' | 'ONLINE';
export type PaymentStatus = 'PENDING_CONFIRMATION' | 'CONFIRMED' | 'REJECTED' | 'REVERSED' | 'PARTIALLY_REFUNDED' | 'REFUNDED';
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
  refundedAmount: string;
  confirmedAt: string | null;
  rejectionReason: string | null;
  orderId: string | null;
  provider: string | null;
  allocations: { invoiceId: string; invoiceNumber: string | null; amount: string; status: AllocationStatus }[];
  receipt: ReceiptRef | null;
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
  sourceType: 'ACCOUNT_OPENING' | 'PAYMENT' | 'TRANSFER' | 'REVERSAL' | 'SETTLEMENT';
  sourceId: string;
  eventKind: CashbookKind;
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
  clearingBalance: string;
  accounts: { id: string; name: string; type: AccountType; balance: string }[];
  reconciliation: ReconciliationWarnings;
  expensesPaidInPeriod: string;
  unpaidCommitments: string;
  expensesAwaitingApproval: number;
}

// ---- M3: online payments, receipts, refunds, settlements, reconciliation ----

export type CashbookKind =
  | 'OPENING_BALANCE' | 'RECEIPT' | 'RECEIPT_REVERSAL' | 'TRANSFER_OUT' | 'TRANSFER_IN'
  | 'REFUND' | 'CHARGEBACK' | 'GATEWAY_FEE' | 'SETTLEMENT_OUT' | 'SETTLEMENT_IN';

export type ReceiptStatus = 'ISSUED' | 'PARTIALLY_REFUNDED' | 'REVERSED';

export interface ReceiptRef {
  id: string;
  receiptNo: string;
  status: ReceiptStatus;
}

export interface ReconciliationWarnings {
  unmatchedBankLines: number;
  settlementDiscrepancies: number;
  paymentEventsNeedingReview: number;
  staleOnlineOrders: number;
  pendingRefunds: number;
}

export interface OnlineAvailability {
  onlinePaymentsEnabled: boolean;
  provider: string | null;
}

export interface AllocationLine {
  invoiceId: string;
  number: string;
  amount: string;
}

export interface PaymentQuote {
  flatId: string;
  payable: string;
  amount: string;
  allocations: AllocationLine[];
}

export type OrderStatus = 'CREATED' | 'PAID' | 'FAILED' | 'EXPIRED';

export interface PaymentOrder {
  orderId: string;
  number: string;
  flatId: string;
  flatLabel: string;
  amount: string;
  currency: 'INR';
  status: OrderStatus;
  invoiceIds: string[];
  createdAt: string;
  expiresAt: string;
  paidAt: string | null;
  failureReason: string | null;
  /** Public provider fields for hosted checkout (e.g. Razorpay keyId, amountPaise); never secrets. */
  checkout: ({ provider: string; checkoutRef: string } & Record<string, string>) | null;
  payments: { paymentId: string; paymentNumber: string; amount: string; status: PaymentStatus; receiptId: string | null; receiptNo: string | null }[];
}

export interface MockCheckout {
  checkoutRef: string;
  amount: string;
  currency: 'INR';
  expired: boolean;
}

export interface Reversal {
  id: string;
  paymentId: string;
  type: 'REFUND' | 'CHARGEBACK' | 'MANUAL_REVERSAL';
  amount: string;
  status: 'PENDING' | 'PROCESSED' | 'FAILED';
  externalRef: string | null;
  reason: string;
  createdAt: string;
  processedAt: string | null;
}

export interface GatewayAccount {
  id: string;
  provider: string;
  merchantRef: string;
  status: 'PENDING_VERIFICATION' | 'ACTIVE' | 'SUSPENDED';
  clearingAccountId: string;
  settlementAccountId: string;
  createdAt: string;
}

export interface Settlement {
  id: string;
  provider: string;
  externalSettlementId: string;
  gross: string;
  fees: string;
  refunds: string;
  net: string;
  settledOn: string;
  accountId: string;
  status: 'RECORDED' | 'DISCREPANCY';
  issues: string[];
  items: { kind: 'PAYMENT' | 'REFUND'; paymentId: string | null; reversalId: string | null; amount: string }[];
}

export interface PaymentEvent {
  id: string;
  provider: string;
  externalEventId: string;
  eventType: string;
  source: 'WEBHOOK' | 'RECONCILIATION';
  status: 'RECEIVED' | 'PROCESSED' | 'IGNORED' | 'RETRY' | 'NEEDS_REVIEW' | 'DEAD';
  attempts: number;
  lastError: string | null;
  receivedAt: string;
  processedAt: string | null;
}

export interface BankMapping {
  dateColumn: string;
  dateFormat: string;
  amountColumn?: string;
  creditColumn?: string;
  debitColumn?: string;
  referenceColumn?: string;
  descriptionColumn?: string;
}

export interface BankImportPreview {
  importId: string;
  accountId: string;
  fileName: string;
  status: 'PREVIEWED' | 'COMMITTED';
  totalRows: number;
  validRows: number;
  errorRows: number;
  duplicateRows: number;
  lines: { lineNo: number; date: string | null; amount: string | null; reference: string | null; description: string | null;
    status: 'NEW' | 'DUPLICATE' | 'ERROR'; errors: string[] }[];
}

export interface BankImportCommit {
  importId: string;
  inserted: number;
  duplicates: number;
  suggested: number;
  ambiguous: number;
  unmatched: number;
}

export interface MatchCandidate {
  entryId: string;
  effectiveDate: string;
  amount: string;
  eventKind: CashbookKind;
  description: string | null;
  reference: string | null;
  referenceMatch: boolean;
}

export interface BankLine {
  id: string;
  accountId: string;
  lineNo: number;
  date: string;
  amount: string;
  reference: string | null;
  description: string | null;
  status: 'UNMATCHED' | 'SUGGESTED' | 'AMBIGUOUS' | 'MATCHED' | 'IGNORED';
  suggestedEntryId: string | null;
  candidates: MatchCandidate[];
}

export interface UnmatchedResponse {
  accountId: string;
  lines: BankLine[];
  unmatchedEntries: { id: string; effectiveDate: string; amount: string; eventKind: CashbookKind; description: string | null }[];
}

// ---- M4: expenses, water, statements ----

export type ExpenseStatus = 'DRAFT' | 'SUBMITTED' | 'APPROVED' | 'PARTIALLY_PAID' | 'PAID' | 'REJECTED' | 'VOIDED';
export type ExpenseMethod = 'CASH' | 'UPI' | 'BANK_TRANSFER' | 'CHEQUE';

export interface Vendor { id: string; name: string; contact: string | null; active: boolean; version: number }

export interface ExpenseCategory { id: string; code: string; labelEn: string; labelTe: string; water: boolean; active: boolean; version: number }

export interface AttachmentInfo {
  id: string;
  fileName: string;
  mime: string;
  sizeBytes: number;
  checksum: string;
  visibility: 'PRIVATE' | 'RESIDENTS';
  scanStatus: 'NOT_SCANNED' | 'CLEAN' | 'INFECTED' | 'SCAN_FAILED';
  createdAt: string;
  /** Server decides: passed the virus check (or checking is off in this environment). */
  downloadable: boolean;
}

export interface Expense {
  id: string;
  number: string;
  categoryId: string;
  categoryCode: string;
  categoryLabelEn: string;
  categoryLabelTe: string;
  water: boolean;
  vendorId: string | null;
  vendorName: string | null;
  payeeName: string | null;
  incurredDate: string;
  amount: string;
  paidTotal: string;
  outstanding: string;
  description: string;
  notes: string | null;
  status: ExpenseStatus;
  createdBy: string;
  submittedBy: string | null;
  submittedAt: string | null;
  approvedBy: string | null;
  approvedAt: string | null;
  decisionReason: string | null;
  tanker: { litres: number; deliveryDate: string; vehicleRef: string | null; pricePerLitre: string } | null;
  payments: { id: string; accountId: string; amount: string; paidOn: string; method: ExpenseMethod; reference: string | null;
    status: 'PAID' | 'REVERSED'; reversalReason: string | null }[];
  attachments: AttachmentInfo[];
  version: number;
}

export interface WaterSummary {
  from: string;
  to: string;
  tankers: number;
  litres: number;
  totalCost: string;
  pricePerLitre: string | null;
  suppliers: { vendorId: string; vendorName: string; tankers: number; litres: number; totalCost: string; pricePerLitre: string | null }[];
}

export interface WaterDelivery {
  expenseId: string;
  expenseNumber: string;
  deliveryDate: string;
  vendorName: string;
  litres: number;
  amount: string;
  pricePerLitre: string;
  vehicleRef: string | null;
  status: ExpenseStatus;
}

export type StatementStatus = 'LOCKED' | 'PUBLISHED' | 'REOPENED';

export interface StatementSummary {
  id: string;
  period: string;
  version: number;
  status: StatementStatus;
  closingTotal: string;
  lockedAt: string;
  publishedAt: string | null;
  reopenedAt: string | null;
  reopenReason: string | null;
}

export interface StatementSnapshot {
  reportVersion: string;
  period: string;
  periodEnd: string;
  generatedAt: string;
  currency: 'INR';
  societyName: string;
  accounts: { id: string; name: string; type: AccountType; opening: string; inflows: string; outflows: string; closing: string }[];
  totals: { opening: string; collections: string; expensesPaid: string; gatewayFees: string; internalNet: string; closing: string };
  categories: { code: string; labelEn: string; labelTe: string; amount: string }[];
  expenses: { id: string; number: string; incurredDate: string; categoryCode: string; labelEn: string; labelTe: string; payee: string;
    description: string; amount: string; paidInPeriod: string; litres: number | null }[];
  water: WaterSummary;
  disclosures: { asAt: string; pendingDues: string; approvedUnpaidExpenses: string };
  reconciliation: { unmatchedBankLines: number; settlementDiscrepancies: number; paymentEventsNeedingReview: number;
    pendingPaymentConfirmations: number; expensesAwaitingApproval: number };
  warnings: string[];
}

export interface StatementView {
  statement: StatementSummary;
  snapshot: StatementSnapshot;
}

// ---- M5: notices, reminders, notifications ----

export interface Notice {
  id: string;
  titleEn: string;
  bodyEn: string;
  titleTe: string | null;
  bodyTe: string | null;
  hasTelugu: boolean;
  status: 'DRAFT' | 'PUBLISHED' | 'ARCHIVED';
  publishAt: string | null;
  emailResidents: boolean;
  createdAt: string;
  version: number;
}

export interface ReminderResult { queued: number; alreadySentToday: number; optedOut: number; noRecipient: number }

export interface NotificationJob {
  id: string;
  template: 'DUES_REMINDER' | 'NOTICE_PUBLISHED';
  status: 'PENDING' | 'SENT' | 'SKIPPED' | 'FAILED' | 'DEAD';
  recipientName: string;
  flatLabel: string | null;
  attempts: number;
  lastError: string | null;
  createdAt: string;
  sentAt: string | null;
}
