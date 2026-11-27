package com.mananivaas.imports;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.mananivaas.common.persistence.TenantRepository;

public interface ImportBatchRepository extends TenantRepository<ImportBatch> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from ImportBatch b where b.apartmentId = :apartmentId and b.id = :id")
    Optional<ImportBatch> lockForCommit(@Param("apartmentId") UUID apartmentId, @Param("id") UUID id);

    boolean existsByApartmentIdAndFileHashAndStatus(UUID apartmentId, String fileHash, ImportBatch.Status status);
}
