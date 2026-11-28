package com.mananivaas.membership;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.mananivaas.common.web.PageResponse;
import com.mananivaas.membership.MemberDtos.AssignmentResponse;
import com.mananivaas.membership.MemberDtos.CreateMemberRequest;
import com.mananivaas.membership.MemberDtos.EndAssignmentRequest;
import com.mananivaas.membership.MemberDtos.MemberResponse;
import com.mananivaas.membership.MemberDtos.UpdateMemberRequest;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

@RestController
@RequestMapping("/api/v1/apartments/{apartmentId}")
public class MemberController {

    public record AssignRequest(@NotNull UUID membershipId, @NotNull FlatMember.Relationship relationship,
                                LocalDate startDate, boolean billingResponsible) {
    }

    private final MemberService members;

    public MemberController(MemberService members) {
        this.members = members;
    }

    @GetMapping("/members")
    public PageResponse<MemberResponse> list(@PathVariable UUID apartmentId,
                                             @RequestParam(required = false) Role role,
                                             @RequestParam(required = false) Membership.Status status,
                                             @RequestParam(required = false) String q,
                                             @RequestParam(required = false) Integer page,
                                             @RequestParam(required = false) Integer size,
                                             @RequestParam(required = false) String sort) {
        return members.list(apartmentId, role, status, q, page, size, sort);
    }

    @GetMapping("/members/{membershipId}")
    public MemberResponse get(@PathVariable UUID apartmentId, @PathVariable UUID membershipId) {
        return members.get(apartmentId, membershipId);
    }

    @PostMapping("/members")
    @ResponseStatus(HttpStatus.CREATED)
    public MemberResponse create(@PathVariable UUID apartmentId, @Valid @RequestBody CreateMemberRequest req) {
        return members.create(apartmentId, req);
    }

    @PatchMapping("/members/{membershipId}")
    public MemberResponse update(@PathVariable UUID apartmentId, @PathVariable UUID membershipId,
                                 @Valid @RequestBody UpdateMemberRequest req) {
        return members.updateStatus(apartmentId, membershipId, req);
    }

    @PostMapping("/members/{membershipId}/invitations")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public MemberResponse resend(@PathVariable UUID apartmentId, @PathVariable UUID membershipId) {
        return members.resendInvitation(apartmentId, membershipId);
    }

    @PostMapping("/flats/{flatId}/members")
    @ResponseStatus(HttpStatus.CREATED)
    public AssignmentResponse assign(@PathVariable UUID apartmentId, @PathVariable UUID flatId,
                                     @Valid @RequestBody AssignRequest req) {
        return members.addAssignment(apartmentId, flatId, req.membershipId(), req.relationship(), req.startDate(), req.billingResponsible());
    }

    @PatchMapping("/flats/{flatId}/members/{assignmentId}")
    public AssignmentResponse updateAssignment(@PathVariable UUID apartmentId, @PathVariable UUID flatId,
                                               @PathVariable UUID assignmentId, @Valid @RequestBody EndAssignmentRequest req) {
        return members.updateAssignment(apartmentId, flatId, assignmentId, req);
    }
}
