package com.mananivaas.payments;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

import jakarta.persistence.LockModeType;

public interface PaymentRepository extends TenantRepository<Payment> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.apartmentId = :apartmentId and p.id = :id")
    Optional<Payment> lockOne(@Param("apartmentId") UUID apartmentId, @Param("id") UUID id);

    @Query("""
            select count(p) > 0 from Payment p where p.apartmentId = :apartmentId and p.method = :method
              and p.referenceNormalized = :ref and p.status <> com.mananivaas.payments.Payment.Status.REJECTED
            """)
    boolean referenceInUse(@Param("apartmentId") UUID apartmentId, @Param("method") Payment.Method method, @Param("ref") String ref);

    /** Confirmed payments of a flat with advance credit left, oldest first, row-locked. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select p from Payment p where p.apartmentId = :apartmentId and p.flatId = :flatId
              and p.status in (com.mananivaas.payments.Payment.Status.CONFIRMED, com.mananivaas.payments.Payment.Status.PARTIALLY_REFUNDED)
              and p.unallocatedAmount > 0
            order by p.paidOn, p.number
            """)
    List<Payment> lockCredit(@Param("apartmentId") UUID apartmentId, @Param("flatId") UUID flatId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.apartmentId = :apartmentId and p.provider = :provider and p.externalPaymentId = :ext")
    Optional<Payment> lockByExternal(@Param("apartmentId") UUID apartmentId, @Param("provider") String provider,
                                     @Param("ext") String externalPaymentId);

    Optional<Payment> findByApartmentIdAndProviderAndExternalPaymentId(UUID apartmentId, String provider, String externalPaymentId);

    List<Payment> findByApartmentIdAndOrderIdOrderByCreatedAt(UUID apartmentId, UUID orderId);

    @Query("""
            select p from Payment p where p.apartmentId = :apartmentId
              and (:flatId is null or p.flatId = :flatId)
              and (:status is null or p.status = :status)
            """)
    Page<Payment> search(@Param("apartmentId") UUID apartmentId, @Param("flatId") UUID flatId,
                         @Param("status") Payment.Status status, Pageable pageable);

    @Query("""
            select p from Payment p where p.apartmentId = :apartmentId and p.flatId in :flatIds
              and (:status is null or p.status = :status)
            """)
    Page<Payment> searchInFlats(@Param("apartmentId") UUID apartmentId, @Param("flatIds") Collection<UUID> flatIds,
                                @Param("status") Payment.Status status, Pageable pageable);
}
