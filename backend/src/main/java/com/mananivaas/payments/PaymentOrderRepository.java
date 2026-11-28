package com.mananivaas.payments;

import java.time.Instant;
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

public interface PaymentOrderRepository extends TenantRepository<PaymentOrder> {

    Optional<PaymentOrder> findByApartmentIdAndCreatedByAndIdempotencyKey(UUID apartmentId, UUID createdBy, String key);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from PaymentOrder o where o.apartmentId = :apartmentId and o.provider = :provider and o.externalOrderId = :ext")
    Optional<PaymentOrder> lockByExternal(@Param("apartmentId") UUID apartmentId, @Param("provider") String provider,
                                          @Param("ext") String externalOrderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from PaymentOrder o where o.apartmentId = :apartmentId and o.id = :id")
    Optional<PaymentOrder> lockOne(@Param("apartmentId") UUID apartmentId, @Param("id") UUID id);

    @Query("""
            select o from PaymentOrder o where o.apartmentId = :apartmentId and o.flatId in :flatIds
            """)
    Page<PaymentOrder> findInFlats(@Param("apartmentId") UUID apartmentId, @Param("flatIds") Collection<UUID> flatIds, Pageable pageable);

    @Query("select o from PaymentOrder o where o.apartmentId = :apartmentId and (:flatId is null or o.flatId = :flatId)")
    Page<PaymentOrder> search(@Param("apartmentId") UUID apartmentId, @Param("flatId") UUID flatId, Pageable pageable);

    /** Open orders older than {@code before}, across tenants, for the reconciliation job (ids only). */
    @Query("""
            select o.apartmentId, o.id from PaymentOrder o
            where o.status in (com.mananivaas.payments.PaymentOrder.Status.CREATED, com.mananivaas.payments.PaymentOrder.Status.FAILED)
              and o.createdAt < :before and o.externalOrderId is not null
            order by o.createdAt
            """)
    List<Object[]> staleOpenOrders(@Param("before") Instant before, Pageable pageable);
}
