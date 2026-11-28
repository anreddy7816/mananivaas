package com.mananivaas.notices;

import com.mananivaas.common.persistence.TenantRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NoticeRepository extends TenantRepository<Notice> {

    @Query("""
            select n from Notice n where n.apartmentId = :apartmentId
              and n.status = com.mananivaas.notices.Notice.Status.PUBLISHED and n.publishAt <= :now
            order by n.publishAt desc
            """)
    List<Notice> visible(@Param("apartmentId") UUID apartmentId, @Param("now") Instant now, Pageable pageable);

    @Query("select n from Notice n where n.apartmentId = :apartmentId order by n.createdAt desc")
    List<Notice> all(@Param("apartmentId") UUID apartmentId, Pageable pageable);
}
