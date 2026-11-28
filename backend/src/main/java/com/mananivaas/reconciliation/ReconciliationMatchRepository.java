package com.mananivaas.reconciliation;

import com.mananivaas.common.persistence.TenantRepository;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ReconciliationMatchRepository extends TenantRepository<ReconciliationMatch> {

    List<ReconciliationMatch> findByApartmentIdAndBankLineId(UUID apartmentId, UUID bankLineId);

    boolean existsByApartmentIdAndCashbookEntryIdIn(UUID apartmentId, Collection<UUID> entryIds);
}
