package com.mananivaas.billing;

import java.util.List;
import java.util.UUID;

import com.mananivaas.billing.InvoiceParts.InvoiceItem;
import com.mananivaas.common.persistence.TenantRepository;


public interface InvoiceItemRepository extends TenantRepository<InvoiceItem> {
    List<InvoiceItem> findByApartmentIdAndInvoiceId(UUID apartmentId, UUID invoiceId);
}
