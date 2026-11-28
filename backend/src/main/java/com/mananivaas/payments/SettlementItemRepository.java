package com.mananivaas.payments;

import com.mananivaas.common.persistence.TenantRepository;
import java.util.List;
import java.util.UUID;

public interface SettlementItemRepository extends TenantRepository<SettlementItem> {

    List<SettlementItem> findByApartmentIdAndSettlementId(UUID apartmentId, UUID settlementId);

    boolean existsByApartmentIdAndPaymentId(UUID apartmentId, UUID paymentId);

    boolean existsByApartmentIdAndReversalId(UUID apartmentId, UUID reversalId);
}
