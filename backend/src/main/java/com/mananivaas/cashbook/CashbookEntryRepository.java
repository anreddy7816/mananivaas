package com.mananivaas.cashbook;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import com.mananivaas.common.persistence.TenantRepository;

public interface CashbookEntryRepository extends TenantRepository<CashbookEntry> {
    Page<CashbookEntry> findByApartmentIdAndAccountId(UUID apartmentId, UUID accountId, Pageable pageable);

    List<CashbookEntry> findByApartmentIdAndSourceTypeAndSourceId(UUID apartmentId, CashbookEntry.SourceType sourceType, UUID sourceId);
}
