package com.mananivaas.payments;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

public interface PaymentAllocationRepository extends TenantRepository<PaymentAllocation> {

    List<PaymentAllocation> findByApartmentIdAndPaymentId(UUID apartmentId, UUID paymentId);

    List<PaymentAllocation> findByApartmentIdAndPaymentIdIn(UUID apartmentId, Collection<UUID> paymentIds);

    /** Amount planned against an invoice by payments still awaiting confirmation. */
    @Query("""
            select coalesce(sum(a.amount), 0) from PaymentAllocation a
            where a.apartmentId = :apartmentId and a.invoiceId = :invoiceId
              and a.status = com.mananivaas.payments.PaymentAllocation.Status.PLANNED
            """)
    BigDecimal plannedFor(@Param("apartmentId") UUID apartmentId, @Param("invoiceId") UUID invoiceId);
}
