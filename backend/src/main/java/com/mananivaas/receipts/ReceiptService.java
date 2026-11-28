package com.mananivaas.receipts;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.billing.Invoice;
import com.mananivaas.billing.InvoiceRepository;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.sequence.DocumentNumbers;
import com.mananivaas.identity.UserRepository;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.notifications.OutboxService;
import com.mananivaas.payments.Payment;
import com.mananivaas.payments.PaymentAllocation;
import com.mananivaas.payments.PaymentAllocationRepository;
import com.mananivaas.payments.PaymentRepository;
import com.mananivaas.receipts.pdf.ReceiptPdfRenderer;
import com.mananivaas.tenancy.ApartmentRepository;
import com.mananivaas.tenancy.FlatLabels;
import com.mananivaas.tenancy.FlatScope;

/**
 * Receipts: issued in the same transaction as a manual confirmation or a verified online capture,
 * with a tenant-scoped number; status follows the payment (refunds/reversals); PDF in en-IN/te-IN.
 */
@Service
public class ReceiptService {
    private static final Set<String> LOCALES = Set.of("en-IN", "te-IN");

    public record ReceiptLine(UUID invoiceId, String invoiceNumber, Invoice.Type invoiceType, LocalDate period, BigDecimal amount) {
    }

    public record ReceiptView(UUID id, String receiptNo, Receipt.Status status, Instant issuedAt, UUID paymentId,
                              String paymentNumber, UUID flatId, String flatLabel, BigDecimal amount, BigDecimal refundedAmount,
                              Payment.Method method, String reference, LocalDate paidOn, List<ReceiptLine> lines,
                              BigDecimal advanceCredit) {
    }

    public record Pdf(String fileName, byte[] content) {
    }

    private final ReceiptRepository receipts;
    private final PaymentRepository payments;
    private final PaymentAllocationRepository allocations;
    private final InvoiceRepository invoices;
    private final ApartmentRepository apartments;
    private final UserRepository users;
    private final FlatLabels flatLabels;
    private final FlatScope flatScope;
    private final DocumentNumbers numbers;
    private final OutboxService outbox;
    private final TenantAccess access;
    private final Clock clock;

    public ReceiptService(ReceiptRepository receipts, PaymentRepository payments, PaymentAllocationRepository allocations,
                          InvoiceRepository invoices, ApartmentRepository apartments, UserRepository users, FlatLabels flatLabels,
                          FlatScope flatScope, DocumentNumbers numbers, OutboxService outbox, TenantAccess access, Clock clock) {
        this.receipts = receipts;
        this.payments = payments;
        this.allocations = allocations;
        this.invoices = invoices;
        this.apartments = apartments;
        this.users = users;
        this.flatLabels = flatLabels;
        this.flatScope = flatScope;
        this.numbers = numbers;
        this.outbox = outbox;
        this.access = access;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ used inside payment transactions

    /** Issues the payment's receipt (once) and queues the resident notification via the outbox. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Receipt issue(UUID apartmentId, Payment payment, UUID actorId) {
        return receipts.findByApartmentIdAndPaymentId(apartmentId, payment.getId()).orElseGet(() -> {
            Receipt r = receipts.save(new Receipt(apartmentId, payment.getId(),
                    numbers.next(apartmentId, DocumentNumbers.Kind.RECEIPT), clock.instant(), actorId));
            outbox.enqueue(apartmentId, OutboxService.RECEIPT_ISSUED, Map.of("receiptId", r.getId().toString()));
            return r;
        });
    }

    /** Marks the receipt to match the payment after a refund, chargeback or reversal. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void syncStatus(UUID apartmentId, Payment payment) {
        receipts.findByApartmentIdAndPaymentId(apartmentId, payment.getId()).ifPresent(r -> r.setStatus(switch (payment.getStatus()) {
            case PARTIALLY_REFUNDED -> Receipt.Status.PARTIALLY_REFUNDED;
            case REFUNDED, REVERSED -> Receipt.Status.REVERSED;
            default -> Receipt.Status.ISSUED;
        }));
    }

    // ------------------------------------------------------------------ API

    @Transactional(readOnly = true)
    public ReceiptView get(UUID apartmentId, UUID receiptId) {
        TenantPrincipal p = access.require(apartmentId, Permission.BILLING_READ_OWN);
        Receipt r = receipts.findByApartmentIdAndId(apartmentId, receiptId).orElseThrow(() -> ApiException.notFound("RECEIPT_NOT_FOUND"));
        Payment payment = payment(apartmentId, r);
        flatScope.requireVisible(p, payment.getFlatId(), "RECEIPT_NOT_FOUND");
        return view(apartmentId, r, payment);
    }

    /** Staff verification of a receipt someone presents, by its number. */
    @Transactional(readOnly = true)
    public ReceiptView byNumber(UUID apartmentId, String receiptNo) {
        access.require(apartmentId, Permission.BILLING_READ);
        Receipt r = receipts.findByApartmentIdAndReceiptNo(apartmentId, receiptNo == null ? "" : receiptNo.trim().toUpperCase())
                .orElseThrow(() -> ApiException.notFound("RECEIPT_NOT_FOUND"));
        return view(apartmentId, r, payment(apartmentId, r));
    }

    @Transactional(readOnly = true)
    public Pdf pdf(UUID apartmentId, UUID receiptId, String requestedLocale) {
        TenantPrincipal p = access.require(apartmentId, Permission.BILLING_READ_OWN);
        Receipt r = receipts.findByApartmentIdAndId(apartmentId, receiptId).orElseThrow(() -> ApiException.notFound("RECEIPT_NOT_FOUND"));
        Payment payment = payment(apartmentId, r);
        flatScope.requireVisible(p, payment.getFlatId(), "RECEIPT_NOT_FOUND");
        String locale = requestedLocale != null && LOCALES.contains(requestedLocale) ? requestedLocale
                : users.findById(p.userId()).map(u -> u.getLocale()).filter(LOCALES::contains).orElse("en-IN");
        ReceiptView v = view(apartmentId, r, payment);
        String society = apartments.findById(apartmentId).map(a -> a.getName()).orElse("");
        ReceiptPdfRenderer.ReceiptDocument doc = new ReceiptPdfRenderer.ReceiptDocument(society, v.receiptNo(), v.issuedAt(),
                v.flatLabel(), v.paymentNumber(), v.amount(), v.refundedAmount(), v.method().name(), v.reference(), v.paidOn(),
                v.lines().stream().map(l -> new ReceiptPdfRenderer.Line(l.invoiceNumber(), l.invoiceType().name(), l.period(), l.amount()))
                        .toList(),
                v.advanceCredit(), ReceiptPdfRenderer.Status.valueOf(v.status().name()));
        return new Pdf(v.receiptNo() + "-" + locale + ".pdf", ReceiptPdfRenderer.render(doc, locale, clock.instant()));
    }

    private Payment payment(UUID apartmentId, Receipt r) {
        return payments.findByApartmentIdAndId(apartmentId, r.getPaymentId()).orElseThrow(() -> ApiException.notFound("RECEIPT_NOT_FOUND"));
    }

    private ReceiptView view(UUID apartmentId, Receipt r, Payment p) {
        List<ReceiptLine> lines = allocations.findByApartmentIdAndPaymentId(apartmentId, p.getId()).stream()
                .filter(a -> a.getStatus() == PaymentAllocation.Status.APPLIED)
                .map(a -> {
                    Invoice inv = invoices.findByApartmentIdAndId(apartmentId, a.getInvoiceId()).orElseThrow();
                    return new ReceiptLine(inv.getId(), inv.getNumber(), inv.getType(), inv.getPeriod(), a.getAmount());
                })
                .sorted(java.util.Comparator.comparing(ReceiptLine::period).thenComparing(ReceiptLine::invoiceNumber))
                .toList();
        String label = flatLabels.labels(apartmentId, List.of(p.getFlatId())).get(p.getFlatId());
        return new ReceiptView(r.getId(), r.getReceiptNo(), r.getStatus(), r.getIssuedAt(), p.getId(), p.getNumber(), p.getFlatId(),
                label, p.getAmount(), p.getRefundedAmount(), p.getMethod(), p.getReference(), p.getPaidOn(), lines,
                p.getUnallocatedAmount());
    }
}
