package com.mananivaas.expenses;

import java.util.List;
import java.util.UUID;

import com.mananivaas.common.persistence.TenantRepository;

public interface ExpenseCategoryRepository extends TenantRepository<ExpenseCategory> {

    List<ExpenseCategory> findByApartmentIdOrderByCode(UUID apartmentId);

    boolean existsByApartmentIdAndCode(UUID apartmentId, String code);
}
