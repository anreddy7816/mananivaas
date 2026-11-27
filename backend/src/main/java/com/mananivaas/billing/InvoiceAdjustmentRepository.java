package com.mananivaas.billing;

import com.mananivaas.billing.InvoiceParts.BillingRun;
import com.mananivaas.billing.InvoiceParts.InvoiceAdjustment;
import com.mananivaas.billing.InvoiceParts.InvoiceItem;
import com.mananivaas.common.persistence.TenantRepository;
import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;


public interface InvoiceAdjustmentRepository extends TenantRepository<InvoiceAdjustment> {
    List<InvoiceAdjustment> findByApartmentIdAndInvoiceIdOrderByCreatedAt(UUID apartmentId, UUID invoiceId);
}
