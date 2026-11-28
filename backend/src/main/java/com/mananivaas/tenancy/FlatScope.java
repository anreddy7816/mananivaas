package com.mananivaas.tenancy;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.mananivaas.common.ClockConfig;
import com.mananivaas.common.error.ApiException;
import com.mananivaas.membership.TenantPrincipal;

/** Row-level scoping for residents: the flats currently assigned to the caller. */
@Component
public class FlatScope {
    private final FlatRepository flats;
    private final Clock clock;

    public FlatScope(FlatRepository flats, Clock clock) {
        this.flats = flats;
        this.clock = clock;
    }

    /** @return null for staff (no restriction), otherwise the caller's own flat ids (possibly empty). */
    public List<UUID> restriction(TenantPrincipal p) {
        if (!p.residentOnly()) {
            return null;
        }
        LocalDate today = LocalDate.now(clock.withZone(ClockConfig.SOCIETY_ZONE));
        return flats.findAssigned(p.apartmentId(), p.membershipByRole().values(), today).stream().map(Flat::getId).toList();
    }

    /** 404 (not 403) so residents cannot probe neighbours' flats. */
    public void requireVisible(TenantPrincipal p, UUID flatId, String notFoundCode) {
        List<UUID> own = restriction(p);
        if (own != null && !own.contains(flatId)) {
            throw ApiException.notFound(notFoundCode);
        }
    }
}
