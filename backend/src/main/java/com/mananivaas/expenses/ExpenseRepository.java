package com.mananivaas.expenses;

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

import com.mananivaas.common.persistence.TenantRepository;

import jakarta.persistence.LockModeType;

public interface ExpenseRepository extends TenantRepository<Expense> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from Expense e where e.apartmentId = :apartmentId and e.id = :id")
    Optional<Expense> lockOne(@Param("apartmentId") UUID apartmentId, @Param("id") UUID id);

    @Query("""
            select e from Expense e where e.apartmentId = :apartmentId
              and (:status is null or e.status = :status)
              and (:categoryId is null or e.categoryId = :categoryId)
              and e.incurredDate >= :from and e.incurredDate <= :to
            """)
    Page<Expense> search(@Param("apartmentId") UUID apartmentId, @Param("status") Expense.Status status,
                         @Param("categoryId") UUID categoryId, @Param("from") LocalDate from, @Param("to") LocalDate to,
                         Pageable pageable);

    List<Expense> findByApartmentIdAndIdIn(UUID apartmentId, Collection<UUID> ids);
}
