package com.mananivaas.receipts;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantRepository;

public interface ReceiptRepository extends TenantRepository<Receipt> {

    Optional<Receipt> findByApartmentIdAndPaymentId(UUID apartmentId, UUID paymentId);

    List<Receipt> findByApartmentIdAndPaymentIdIn(UUID apartmentId, Collection<UUID> paymentIds);

    Optional<Receipt> findByApartmentIdAndReceiptNo(UUID apartmentId, String receiptNo);
}
