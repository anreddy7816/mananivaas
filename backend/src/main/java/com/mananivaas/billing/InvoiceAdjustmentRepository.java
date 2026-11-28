package com.mananivaas.billing;

import java.util.List;
import java.util.UUID;

import com.mananivaas.billing.InvoiceParts.InvoiceAdjustment;
import com.mananivaas.common.persistence.TenantRepository;


public interface InvoiceAdjustmentRepository extends TenantRepository<InvoiceAdjustment> {
    List<InvoiceAdjustment> findByApartmentIdAndInvoiceIdOrderByCreatedAt(UUID apartmentId, UUID invoiceId);
}
