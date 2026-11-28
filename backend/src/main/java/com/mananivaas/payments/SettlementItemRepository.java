package com.mananivaas.payments;

import java.util.List;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantRepository;

public interface SettlementItemRepository extends TenantRepository<SettlementItem> {

    List<SettlementItem> findByApartmentIdAndSettlementId(UUID apartmentId, UUID settlementId);

    boolean existsByApartmentIdAndPaymentId(UUID apartmentId, UUID paymentId);

    boolean existsByApartmentIdAndReversalId(UUID apartmentId, UUID reversalId);
}
