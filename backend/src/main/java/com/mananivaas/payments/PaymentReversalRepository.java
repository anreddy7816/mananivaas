package com.mananivaas.payments;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

import jakarta.persistence.LockModeType;

public interface PaymentReversalRepository extends TenantRepository<PaymentReversal> {

    List<PaymentReversal> findByApartmentIdAndPaymentIdOrderByCreatedAt(UUID apartmentId, UUID paymentId);

    List<PaymentReversal> findByApartmentIdAndPaymentIdIn(UUID apartmentId, Collection<UUID> paymentIds);

    Optional<PaymentReversal> findByApartmentIdAndTypeAndExternalRef(UUID apartmentId, PaymentReversal.Type type, String externalRef);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r from PaymentReversal r where r.apartmentId = :apartmentId and r.type = :type and r.externalRef = :ref
            """)
    Optional<PaymentReversal> lockByExternal(@Param("apartmentId") UUID apartmentId, @Param("type") PaymentReversal.Type type,
                                             @Param("ref") String externalRef);

    /** Refunds requested but not yet confirmed by the provider: reserved against the refundable amount. */
    @Query("""
            select coalesce(sum(r.amount), 0) from PaymentReversal r where r.apartmentId = :apartmentId
              and r.paymentId = :paymentId and r.status = com.mananivaas.payments.PaymentReversal.Status.PENDING
            """)
    BigDecimal pendingFor(@Param("apartmentId") UUID apartmentId, @Param("paymentId") UUID paymentId);
}
