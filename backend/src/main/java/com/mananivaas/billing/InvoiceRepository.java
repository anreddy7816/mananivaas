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


public interface InvoiceRepository extends TenantRepository<Invoice> {

    boolean existsByApartmentIdAndFlatIdAndPeriodAndType(UUID apartmentId, UUID flatId, LocalDate period, Invoice.Type type);

    List<Invoice> findByApartmentIdAndPeriodAndType(UUID apartmentId, LocalDate period, Invoice.Type type);

    boolean existsByApartmentIdAndPeriodGreaterThanEqualAndType(UUID apartmentId, LocalDate period, Invoice.Type type);

    /** Row-locks in id order so concurrent payment confirmations cannot deadlock. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invoice i where i.apartmentId = :apartmentId and i.id in :ids order by i.id")
    List<Invoice> lockAll(@Param("apartmentId") UUID apartmentId, @Param("ids") Collection<UUID> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from Invoice i where i.apartmentId = :apartmentId and i.id = :id")
    Optional<Invoice> lockOne(@Param("apartmentId") UUID apartmentId, @Param("id") UUID id);

    /** Open invoices of a flat, oldest first: the default allocation order. */
    @Query("""
            select i from Invoice i
            where i.apartmentId = :apartmentId and i.flatId = :flatId and i.status <> com.mananivaas.billing.Invoice.Status.PAID
            order by i.dueDate, i.period, i.number
            """)
    List<Invoice> openForFlat(@Param("apartmentId") UUID apartmentId, @Param("flatId") UUID flatId);

    /**
     * A null {@code LocalDate} parameter cannot be typed by PostgreSQL inside {@code :p is null or ...}
     * (it arrives as unknown/bytea), so the optional period is passed as a flag plus a non-null value.
     */
    LocalDate ANY_PERIOD = LocalDate.of(1970, 1, 1);

    default Page<Invoice> search(UUID apartmentId, UUID flatId, LocalDate period, Invoice.Status status, Invoice.Type type,
                                 Pageable pageable) {
        return searchFiltered(apartmentId, flatId, period == null, period == null ? ANY_PERIOD : period, status, type, pageable);
    }

    default Page<Invoice> searchInFlats(UUID apartmentId, Collection<UUID> flatIds, LocalDate period, Invoice.Status status,
                                        Invoice.Type type, Pageable pageable) {
        return searchInFlatsFiltered(apartmentId, flatIds, period == null, period == null ? ANY_PERIOD : period, status, type, pageable);
    }

    @Query("""
            select i from Invoice i where i.apartmentId = :apartmentId
              and (:flatId is null or i.flatId = :flatId)
              and (:anyPeriod = true or i.period = :period)
              and (:status is null or i.status = :status)
              and (:type is null or i.type = :type)
            """)
    Page<Invoice> searchFiltered(@Param("apartmentId") UUID apartmentId, @Param("flatId") UUID flatId,
                                 @Param("anyPeriod") boolean anyPeriod, @Param("period") LocalDate period,
                                 @Param("status") Invoice.Status status, @Param("type") Invoice.Type type, Pageable pageable);

    @Query("""
            select i from Invoice i where i.apartmentId = :apartmentId and i.flatId in :flatIds
              and (:anyPeriod = true or i.period = :period)
              and (:status is null or i.status = :status)
              and (:type is null or i.type = :type)
            """)
    Page<Invoice> searchInFlatsFiltered(@Param("apartmentId") UUID apartmentId, @Param("flatIds") Collection<UUID> flatIds,
                                        @Param("anyPeriod") boolean anyPeriod, @Param("period") LocalDate period,
                                        @Param("status") Invoice.Status status, @Param("type") Invoice.Type type,
                                        Pageable pageable);
}
