package com.mananivaas.payments;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.mananivaas.billing.Invoice;
import com.mananivaas.billing.InvoiceRepository;
import com.mananivaas.common.money.Money;

/**
 * Invoice-side effects of money arriving or leaving, shared by online captures, refunds and
 * chargebacks. Always runs inside the caller's transaction and always row-locks invoices (ordered by
 * id, see {@link InvoiceRepository#lockAll}) before changing their running totals.
 */
@Service
public class PaymentEffects {

    private final InvoiceRepository invoices;
    private final PaymentAllocationRepository allocations;

    public PaymentEffects(InvoiceRepository invoices, PaymentAllocationRepository allocations) {
        this.invoices = invoices;
        this.allocations = allocations;
    }

    /**
     * Plans how {@code amount} would be applied to the given invoices of a flat, oldest first, after
     * locking them. Amounts reserved by pending manual payments are respected; anything left is
     * advance credit. Invoices of another flat or already settled are skipped.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AllocationPlanner.Plan planLocked(UUID apartmentId, UUID flatId, Collection<UUID> invoiceIds, BigDecimal amount) {
        Map<UUID, Invoice> locked = lock(apartmentId, invoiceIds);
        List<AllocationPlanner.OpenInvoice> open = locked.values().stream()
                .filter(i -> i.getFlatId().equals(flatId) && i.outstanding().signum() > 0)
                .map(i -> new AllocationPlanner.OpenInvoice(i.getId(), i.getNumber(), i.getDueDate(), i.getPeriod(),
                        i.outstanding().subtract(allocations.plannedFor(apartmentId, i.getId()))))
                .filter(o -> o.available().signum() > 0)
                .toList();
        return AllocationPlanner.oldestFirst(amount, open);
    }

    /** Applies a plan computed by {@link #planLocked} (same transaction, invoices still locked). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void applyPlan(UUID apartmentId, UUID paymentId, AllocationPlanner.Plan plan, UUID actorId) {
        Map<UUID, Invoice> locked = lock(apartmentId, plan.lines().stream().map(AllocationPlanner.Line::invoiceId).toList());
        for (AllocationPlanner.Line line : plan.lines()) {
            locked.get(line.invoiceId()).applyPayment(line.amount());
            allocations.save(new PaymentAllocation(apartmentId, paymentId, line.invoiceId(), line.amount(),
                    PaymentAllocation.Status.APPLIED, actorId));
        }
    }

    /**
     * Takes {@code amount} back from a payment that still holds money: first from its unused advance
     * credit, then from applied allocations, newest invoice first (an allocation partly kept is split
     * into a REVERSED row and a new APPLIED row for the remainder). Invoice totals reopen accordingly.
     * The caller holds the payment row lock and updates the payment's refunded amount.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void takeBack(UUID apartmentId, Payment payment, BigDecimal amount, UUID actorId) {
        BigDecimal remaining = amount;
        BigDecimal fromCredit = Money.min(payment.getUnallocatedAmount(), remaining);
        if (fromCredit.signum() > 0) {
            payment.consumeCredit(fromCredit);
            remaining = remaining.subtract(fromCredit);
        }
        if (remaining.signum() == 0) {
            return;
        }
        List<PaymentAllocation> applied = allocations.findByApartmentIdAndPaymentId(apartmentId, payment.getId()).stream()
                .filter(a -> a.getStatus() == PaymentAllocation.Status.APPLIED).toList();
        Map<UUID, Invoice> locked = lock(apartmentId, applied.stream().map(PaymentAllocation::getInvoiceId).toList());
        List<PaymentAllocation> newestFirst = new ArrayList<>(applied);
        newestFirst.sort(Comparator.comparing((PaymentAllocation a) -> locked.get(a.getInvoiceId()).getDueDate())
                .thenComparing(a -> locked.get(a.getInvoiceId()).getNumber()).reversed());
        for (PaymentAllocation a : newestFirst) {
            if (remaining.signum() == 0) {
                break;
            }
            BigDecimal take = Money.min(a.getAmount(), remaining);
            locked.get(a.getInvoiceId()).reversePayment(take);
            a.setStatus(PaymentAllocation.Status.REVERSED);
            BigDecimal kept = a.getAmount().subtract(take);
            if (kept.signum() > 0) {
                allocations.save(new PaymentAllocation(apartmentId, payment.getId(), a.getInvoiceId(), kept,
                        PaymentAllocation.Status.APPLIED, actorId));
            }
            remaining = remaining.subtract(take);
        }
        if (remaining.signum() != 0) {
            throw new IllegalStateException("Payment " + payment.getNumber() + " does not hold enough to take back " + amount);
        }
    }

    private Map<UUID, Invoice> lock(UUID apartmentId, Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return invoices.lockAll(apartmentId, ids.stream().distinct().toList()).stream()
                .collect(Collectors.toMap(Invoice::getId, Function.identity()));
    }
}
