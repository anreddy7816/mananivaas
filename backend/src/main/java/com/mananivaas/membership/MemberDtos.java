package com.mananivaas.membership;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public final class MemberDtos {
    private MemberDtos() {
    }

    public record FlatAssignmentRequest(@NotNull UUID flatId, @NotNull FlatMember.Relationship relationship,
                                        LocalDate startDate, boolean billingResponsible) {
    }

    public record CreateMemberRequest(@NotBlank @Size(max = 200) String fullName,
                                      @Size(max = 254) String email,
                                      @Size(max = 20) String mobile,
                                      @NotNull Role role,
                                      @Valid @Size(max = 10) List<FlatAssignmentRequest> flatAssignments) {
    }

    public record UpdateMemberRequest(@NotNull Membership.Status status, @NotNull Long version) {
    }

    public record EndAssignmentRequest(LocalDate endDate, Boolean billingResponsible, @NotNull Long version) {
    }

    public record AssignmentResponse(UUID id, UUID flatId, String flatLabel, UUID membershipId,
                                     FlatMember.Relationship relationship, boolean billingResponsible,
                                     LocalDate startDate, LocalDate endDate, Long version) {
    }

    public record InvitationSummary(Invitation.Channel channel, Invitation.DeliveryStatus deliveryStatus,
                                    Instant expiresAt, boolean accepted) {
    }

    public record MemberResponse(UUID id, UUID userId, String fullName, String email, String mobile, Role role,
                                 Membership.Status status, Long version, List<AssignmentResponse> flats,
                                 InvitationSummary invitation) {
    }
}
