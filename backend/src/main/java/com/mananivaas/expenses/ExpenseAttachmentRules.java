package com.mananivaas.expenses;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.mananivaas.attachments.Attachment;
import com.mananivaas.attachments.AttachmentService;
import com.mananivaas.common.error.ApiException;

/**
 * Attachment rules for expenses. Residents may see an expense's RESIDENTS-visibility files only when
 * the expense is approved and appears in a PUBLISHED statement (spec §2: resident visibility excludes
 * unapproved/private attachments).
 */
@Component
class ExpenseAttachmentRules implements AttachmentService.OwnerCheck, AttachmentService.ResidentVisibility {
    private final ExpenseRepository expenses;
    private final JdbcTemplate jdbc;

    ExpenseAttachmentRules(ExpenseRepository expenses, JdbcTemplate jdbc) {
        this.expenses = expenses;
        this.jdbc = jdbc;
    }

    @Override
    public void requireOwner(UUID apartmentId, Attachment.OwnerType ownerType, UUID ownerId) {
        if (ownerType == Attachment.OwnerType.EXPENSE) {
            Expense e = expenses.findByApartmentIdAndId(apartmentId, ownerId).orElseThrow(() -> ApiException.notFound("EXPENSE_NOT_FOUND"));
            if (e.getStatus() == Expense.Status.VOIDED || e.getStatus() == Expense.Status.REJECTED) {
                throw ApiException.unprocessable("INVALID_EXPENSE_STATE", "Evidence cannot be added to a voided or rejected expense");
            }
        }
    }

    @Override
    public boolean visibleToResidents(UUID apartmentId, Attachment.OwnerType ownerType, UUID ownerId) {
        if (ownerType != Attachment.OwnerType.EXPENSE) {
            return false;
        }
        Boolean published = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM monthly_statements s, expenses e
                    WHERE s.apartment_id = ? AND s.status = 'PUBLISHED' AND e.apartment_id = s.apartment_id AND e.id = ?
                      AND e.status IN ('APPROVED', 'PARTIALLY_PAID', 'PAID')
                      AND s.snapshot_json -> 'expenses' @> jsonb_build_array(jsonb_build_object('id', CAST(? AS text))))
                """, Boolean.class, apartmentId, ownerId, ownerId.toString());
        return Boolean.TRUE.equals(published);
    }
}
