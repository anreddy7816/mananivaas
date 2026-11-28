package com.mananivaas.reconciliation;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

import jakarta.persistence.LockModeType;

public interface BankImportRepository extends TenantRepository<BankImport> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from BankImport b where b.apartmentId = :apartmentId and b.id = :id")
    Optional<BankImport> lockOne(@Param("apartmentId") UUID apartmentId, @Param("id") UUID id);

    boolean existsByApartmentIdAndAccountIdAndFileHashAndStatus(UUID apartmentId, UUID accountId, String fileHash,
                                                                BankImport.Status status);

    Page<BankImport> findByApartmentId(UUID apartmentId, Pageable pageable);
}
