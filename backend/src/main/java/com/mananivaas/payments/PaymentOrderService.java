package com.mananivaas.payments;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mananivaas.audit.AuditService;
import com.mananivaas.billing.Invoice;
import com.mananivaas.billing.InvoiceRepository;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.common.idempotency.IdempotencyService;
import com.mananivaas.common.money.Money;
import com.mananivaas.common.sequence.DocumentNumbers;
import com.mananivaas.common.util.Tokens;
import com.mananivaas.common.web.PageResponse;
import com.mananivaas.common.web.Paging;
import com.mananivaas.membership.Permission;
import com.mananivaas.membership.TenantAccess;
import com.mananivaas.membership.TenantPrincipal;
import com.mananivaas.payments.provider.PaymentProperties;
import com.mananivaas.payments.provider.PaymentProvider;
import com.mananivaas.payments.provider.PaymentProviders;
import com.mananivaas.receipts.Receipt;
import com.mananivaas.receipts.ReceiptRepository;
import com.mananivaas.tenancy.FlatLabels;
import com.mananivaas.tenancy.FlatScope;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Online payment orders (spec §6/§7). The server verifies tenant, flat ownership, invoices and the
 * outstanding balance and fixes the amount. The provider is called outside any database transaction:
 * <ol>
 *   <li>tx 1: validate and insert the order (idempotent per user + Idempotency-Key + request hash);</li>
 *   <li>provider {@code createOrder}, deduplicated by our order id;</li>
 *   <li>tx 2: store the provider's order id.</li>
 * </ol>
 * A retry with the same key resumes at whichever step did not finish. Nothing here marks anything
 * paid: only {@code OnlinePaymentService} does, from a verified provider event.
 */
@Service
public class PaymentOrderService {
    private static final Map<String, String> SORT = Map.of("createdAt", "createdAt");

    public record CreateOrderRequest(UUID flatId, @NotEmpty @Size(max = 24) List<@NotNull UUID> invoiceIds, @NotNull BigDecimal amount) {
    }

    public record OrderPayment(UUID paymentId, String paymentNumber, BigDecimal amount, Payment.Status status, UUID receiptId,
                               String receiptNo) {
    }

    public record OrderView(UUID orderId, String number, UUID flatId, String flatLabel, BigDecimal amount, String currency,
                            PaymentOrder.Status status, List<UUID> invoiceIds, Instant createdAt, Instant expiresAt, Instant paidAt,
                            String failureReason, Map<String, String> checkout, List<OrderPayment> payments) {
    }

    private final PaymentOrderRepository orders;
    private final GatewayAccountRepository gateways;
    private final InvoiceRepository invoices;
    private final PaymentAllocationRepository allocations;
    private final PaymentRepository payments;
    private final ReceiptRepository receipts;
    private final PaymentProviders providers;
    private final PaymentProperties props;
    private final DocumentNumbers numbers;
    private final FlatScope flatScope;
    private final FlatLabels flatLabels;
    private final TenantAccess access;
    private final AuditService audit;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final Clock clock;

    public PaymentOrderService(PaymentOrderRepository orders, GatewayAccountRepository gateways, InvoiceRepository invoices,
                               PaymentAllocationRepository allocations, PaymentRepository payments, ReceiptRepository receipts,
                               PaymentProviders providers, PaymentProperties props, DocumentNumbers numbers, FlatScope flatScope,
                               FlatLabels flatLabels, TenantAccess access, AuditService audit, ObjectMapper json,
                               PlatformTransactionManager txManager, Clock clock) {
        this.orders = orders;
        this.gateways = gateways;
        this.invoices = invoices;
        this.allocations = allocations;
        this.payments = payments;
        this.receipts = receipts;
        this.providers = providers;
        this.props = props;
        this.numbers = numbers;
        this.flatScope = flatScope;
        this.flatLabels = flatLabels;
        this.access = access;
        this.audit = audit;
        this.json = json;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    /** Not transactional on purpose: see class comment. */
    public OrderView create(UUID apartmentId, CreateOrderRequest req, String idempotencyKey) {
        TenantPrincipal actor = access.require(apartmentId, Permission.PAYMENT_ORDER_CREATE);
        String key = IdempotencyService.requireKey(idempotencyKey);
        BigDecimal amount = Money.positive(req.amount(), "amount");
        String hash = hash(req);

        UUID orderId = tx.execute(s -> orders.findByApartmentIdAndCreatedByAndIdempotencyKey(apartmentId, actor.userId(), key)
                .map(existing -> {
                    if (!existing.getRequestHash().equals(hash)) {
                        throw ApiException.conflict("IDEMPOTENCY_KEY_REUSED", "This Idempotency-Key was already used for a different request");
                    }
                    return existing.getId();
                })
                .orElse(null));
        if (orderId == null) {
            try {
                orderId = tx.execute(s -> insert(apartmentId, actor, req, amount, key, hash));
            } catch (DataIntegrityViolationException race) {
                // A concurrent request with the same key won; resume with its order.
                orderId = tx.execute(s -> orders.findByApartmentIdAndCreatedByAndIdempotencyKey(apartmentId, actor.userId(), key)
                        .orElseThrow(() -> race).getId());
            }
        }
        UUID id = orderId;
        PaymentOrder order = tx.execute(s -> orders.findByApartmentIdAndId(apartmentId, id).orElseThrow());
        if (order.getExternalOrderId() == null) {
            GatewayAccount ga = tx.execute(s -> gateways.findByApartmentIdAndId(apartmentId, order.getGatewayAccountId()).orElseThrow());
            PaymentProvider provider = providers.require(order.getProvider());
            PaymentProvider.CreatedOrder created = provider.createOrder(new PaymentProvider.OrderRequest(ga.getMerchantRef(),
                    order.getId().toString(), Money.toPaise(order.getAmount()), order.getCurrency(), order.getExpiresAt()));
            tx.executeWithoutResult(s -> {
                PaymentOrder locked = orders.lockOne(apartmentId, id).orElseThrow();
                if (locked.getExternalOrderId() == null) {
                    locked.attachExternal(created.externalOrderId());
                    orders.saveAndFlush(locked);
                }
            });
        }
        return tx.execute(s -> view(apartmentId, orders.findByApartmentIdAndId(apartmentId, id).orElseThrow()));
    }

    public record QuoteRequest(@NotEmpty @Size(max = 24) List<@NotNull UUID> invoiceIds, BigDecimal amount) {
    }

    public record Quote(UUID flatId, BigDecimal payable, BigDecimal amount, List<AllocationPlanner.Line> allocations) {
    }

    /**
     * What the resident would pay for the selected invoices: the payable total and, for the chosen
     * (or full) amount, the oldest-first allocation. The browser never adds up money (CLAUDE.md).
     */
    @Transactional(readOnly = true)
    public Quote quote(UUID apartmentId, QuoteRequest req) {
        TenantPrincipal actor = access.require(apartmentId, Permission.PAYMENT_ORDER_CREATE);
        List<Invoice> selected = selectedInvoices(apartmentId, actor, req.invoiceIds(), null);
        List<AllocationPlanner.OpenInvoice> open = new java.util.ArrayList<>();
        BigDecimal payable = Money.ZERO;
        for (Invoice inv : selected) {
            BigDecimal available = inv.outstanding().subtract(allocations.plannedFor(apartmentId, inv.getId()));
            if (available.signum() > 0) {
                open.add(new AllocationPlanner.OpenInvoice(inv.getId(), inv.getNumber(), inv.getDueDate(), inv.getPeriod(), available));
                payable = payable.add(available);
            }
        }
        BigDecimal amount = req.amount() == null ? payable : Money.positive(req.amount(), "amount");
        if (amount.compareTo(payable) > 0) {
            throw ApiException.unprocessable("AMOUNT_EXCEEDS_OUTSTANDING",
                    "The amount is more than the outstanding balance of the selected invoices (" + payable.toPlainString() + ")");
        }
        List<AllocationPlanner.Line> lines = amount.signum() == 0 ? List.of() : AllocationPlanner.oldestFirst(amount, open).lines();
        return new Quote(selected.get(0).getFlatId(), payable, amount, lines);
    }

    private List<Invoice> selectedInvoices(UUID apartmentId, TenantPrincipal actor, List<UUID> invoiceIds, UUID expectedFlat) {
        List<Invoice> selected = invoiceIds.stream().distinct()
                .map(i -> invoices.findByApartmentIdAndId(apartmentId, i).orElseThrow(() -> ApiException.notFound("INVOICE_NOT_FOUND")))
                .toList();
        UUID flatId = selected.get(0).getFlatId();
        for (Invoice inv : selected) {
            // Hide other flats' invoices from residents: 404, never 403.
            flatScope.requireVisible(actor, inv.getFlatId(), "INVOICE_NOT_FOUND");
            if (!inv.getFlatId().equals(flatId) || (expectedFlat != null && !expectedFlat.equals(flatId))) {
                throw ApiException.unprocessable("INVOICES_DIFFERENT_FLATS", "All invoices must belong to the same flat");
            }
        }
        return selected;
    }

    private UUID insert(UUID apartmentId, TenantPrincipal actor, CreateOrderRequest req, BigDecimal amount, String key, String hash) {
        GatewayAccount ga = gateways.findByApartmentIdOrderByCreatedAt(apartmentId).stream()
                .filter(g -> g.getStatus() == GatewayAccount.Status.ACTIVE && providers.find(g.getProvider()).isPresent())
                .findFirst()
                .orElseThrow(() -> ApiException.unprocessable("ONLINE_PAYMENTS_NOT_ENABLED", "Online payments are not enabled for this society"));
        List<UUID> ids = req.invoiceIds().stream().distinct().toList();
        List<Invoice> selected = selectedInvoices(apartmentId, actor, ids, req.flatId());
        UUID flatId = selected.get(0).getFlatId();
        BigDecimal payable = Money.ZERO;
        for (Invoice inv : selected) {
            BigDecimal available = inv.outstanding().subtract(allocations.plannedFor(apartmentId, inv.getId()));
            if (available.signum() <= 0) {
                throw ApiException.unprocessable("INVOICE_NOT_PAYABLE", "Invoice " + inv.getNumber() + " has nothing left to pay");
            }
            payable = payable.add(available);
        }
        if (amount.compareTo(payable) > 0) {
            throw ApiException.unprocessable("AMOUNT_EXCEEDS_OUTSTANDING",
                    "The amount is more than the outstanding balance of the selected invoices (" + payable.toPlainString() + ")");
        }
        Instant expires = clock.instant().plus(props.orderTtl());
        PaymentOrder order = orders.save(new PaymentOrder(apartmentId, numbers.next(apartmentId, DocumentNumbers.Kind.ORDER), flatId,
                ga.getId(), ga.getProvider(), amount, ids, key, hash, expires, actor.userId()));
        orders.saveAndFlush(order);
        audit.record(apartmentId, "PAYMENT_ORDER_CREATED", "PAYMENT_ORDER", order.getId(), Map.of(
                "number", order.getNumber(), "amount", amount.toPlainString(), "invoices", ids.size(), "provider", ga.getProvider()));
        return order.getId();
    }

    @Transactional(readOnly = true)
    public OrderView get(UUID apartmentId, UUID orderId) {
        TenantPrincipal p = access.require(apartmentId, Permission.BILLING_READ_OWN);
        PaymentOrder o = orders.findByApartmentIdAndId(apartmentId, orderId).orElseThrow(() -> ApiException.notFound("PAYMENT_ORDER_NOT_FOUND"));
        flatScope.requireVisible(p, o.getFlatId(), "PAYMENT_ORDER_NOT_FOUND");
        return view(apartmentId, o);
    }

    @Transactional(readOnly = true)
    public PageResponse<OrderView> list(UUID apartmentId, UUID flatId, Integer page, Integer size) {
        TenantPrincipal p = access.require(apartmentId, Permission.BILLING_READ_OWN);
        var pageable = Paging.of(page, size, null, SORT, Sort.by(Sort.Order.desc("createdAt")));
        List<UUID> own = flatScope.restriction(p);
        Page<PaymentOrder> result;
        if (own == null) {
            result = orders.search(apartmentId, flatId, pageable);
        } else {
            List<UUID> scope = flatId == null ? own : own.contains(flatId) ? List.of(flatId) : List.of();
            result = scope.isEmpty() ? Page.empty(pageable) : orders.findInFlats(apartmentId, scope, pageable);
        }
        return PageResponse.of(result, o -> view(apartmentId, o));
    }

    private OrderView view(UUID apartmentId, PaymentOrder o) {
        List<OrderPayment> paid = payments.findByApartmentIdAndOrderIdOrderByCreatedAt(apartmentId, o.getId()).stream().map(pay -> {
            Receipt r = receipts.findByApartmentIdAndPaymentId(apartmentId, pay.getId()).orElse(null);
            return new OrderPayment(pay.getId(), pay.getNumber(), pay.getAmount(), pay.getStatus(), r == null ? null : r.getId(),
                    r == null ? null : r.getReceiptNo());
        }).toList();
        Map<String, String> checkout = null;
        if (o.getStatus() == PaymentOrder.Status.CREATED && o.getExternalOrderId() != null && clock.instant().isBefore(o.getExpiresAt())) {
            String merchantRef = gateways.findByApartmentIdAndId(apartmentId, o.getGatewayAccountId()).map(GatewayAccount::getMerchantRef).orElse(null);
            checkout = providers.find(o.getProvider())
                    .map(pr -> new LinkedHashMap<>(pr.checkoutFields(merchantRef, o.getExternalOrderId(), Money.toPaise(o.getAmount()))))
                    .orElse(null);
        }
        String label = flatLabels.labels(apartmentId, List.of(o.getFlatId())).get(o.getFlatId());
        return new OrderView(o.getId(), o.getNumber(), o.getFlatId(), label, o.getAmount(), o.getCurrency(), o.getStatus(),
                o.getInvoiceIds(), o.getCreatedAt(), o.getExpiresAt(), o.getPaidAt(), o.getFailureReason(), checkout, paid);
    }

    private String hash(Object request) {
        try {
            return Tokens.sha256(json.writeValueAsString(request));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
