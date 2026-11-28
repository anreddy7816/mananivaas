package com.mananivaas.reconciliation;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

import jakarta.persistence.LockModeType;

public interface BankStatementLineRepository extends TenantRepository<BankStatementLine> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from BankStatementLine l where l.apartmentId = :apartmentId and l.id = :id")
    Optional<BankStatementLine> lockOne(@Param("apartmentId") UUID apartmentId, @Param("id") UUID id);

    List<BankStatementLine> findByApartmentIdAndAccountIdAndFingerprintIn(UUID apartmentId, UUID accountId, Collection<String> fingerprints);

    List<BankStatementLine> findByApartmentIdAndAccountIdAndMatchingStatusInOrderByTxnDateAscLineNoAsc(
            UUID apartmentId, UUID accountId, Collection<BankStatementLine.MatchingStatus> statuses);

    List<BankStatementLine> findByApartmentIdAndImportIdOrderByLineNo(UUID apartmentId, UUID importId);
}
