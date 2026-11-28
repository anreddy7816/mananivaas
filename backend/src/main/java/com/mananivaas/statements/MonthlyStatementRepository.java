package com.mananivaas.statements;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

import jakarta.persistence.LockModeType;

public interface MonthlyStatementRepository extends TenantRepository<MonthlyStatement> {

    List<MonthlyStatement> findByApartmentIdOrderByPeriodDescStatementVersionDesc(UUID apartmentId);

    List<MonthlyStatement> findByApartmentIdAndStatusOrderByPeriodDesc(UUID apartmentId, MonthlyStatement.Status status);

    List<MonthlyStatement> findByApartmentIdAndPeriodOrderByStatementVersionDesc(UUID apartmentId, LocalDate period);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from MonthlyStatement s where s.apartmentId = :apartmentId and s.id = :id")
    Optional<MonthlyStatement> lockOne(@Param("apartmentId") UUID apartmentId, @Param("id") UUID id);

    /** The current (not reopened) version of a period, if locked or published. */
    @Query("""
            select s from MonthlyStatement s where s.apartmentId = :apartmentId and s.period = :period
              and s.status in :statuses
            """)
    Optional<MonthlyStatement> current(@Param("apartmentId") UUID apartmentId, @Param("period") LocalDate period,
                                       @Param("statuses") Collection<MonthlyStatement.Status> statuses);
}
