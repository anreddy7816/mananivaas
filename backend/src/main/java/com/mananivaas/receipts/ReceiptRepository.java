package com.mananivaas.receipts;

import com.mananivaas.common.persistence.TenantRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface ReceiptRepository extends TenantRepository<Receipt> {

    Optional<Receipt> findByApartmentIdAndPaymentId(UUID apartmentId, UUID paymentId);

    List<Receipt> findByApartmentIdAndPaymentIdIn(UUID apartmentId, Collection<UUID> paymentIds);

    Optional<Receipt> findByApartmentIdAndReceiptNo(UUID apartmentId, String receiptNo);
}
