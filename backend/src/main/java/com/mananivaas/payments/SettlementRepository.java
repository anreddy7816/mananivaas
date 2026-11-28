package com.mananivaas.payments;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

import jakarta.persistence.LockModeType;

public interface SettlementRepository extends TenantRepository<Settlement> {

    Page<Settlement> findByApartmentId(UUID apartmentId, Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Settlement s where s.apartmentId = :apartmentId and s.provider = :provider and s.externalSettlementId = :ext")
    Optional<Settlement> lockByExternal(@Param("apartmentId") UUID apartmentId, @Param("provider") String provider,
                                        @Param("ext") String externalSettlementId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Settlement s where s.apartmentId = :apartmentId and s.id = :id")
    Optional<Settlement> lockOne(@Param("apartmentId") UUID apartmentId, @Param("id") UUID id);
}
