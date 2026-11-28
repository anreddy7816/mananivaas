package com.mananivaas.expenses;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

import jakarta.persistence.LockModeType;

public interface ExpensePaymentRepository extends TenantRepository<ExpensePayment> {

    List<ExpensePayment> findByApartmentIdAndExpenseIdOrderByCreatedAt(UUID apartmentId, UUID expenseId);

    List<ExpensePayment> findByApartmentIdAndExpenseIdIn(UUID apartmentId, Collection<UUID> expenseIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ExpensePayment p where p.apartmentId = :apartmentId and p.id = :id")
    Optional<ExpensePayment> lockOne(@Param("apartmentId") UUID apartmentId, @Param("id") UUID id);
}
