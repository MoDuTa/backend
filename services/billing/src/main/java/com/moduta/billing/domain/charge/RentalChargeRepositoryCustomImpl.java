package com.moduta.billing.domain.charge;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class RentalChargeRepositoryCustomImpl implements RentalChargeRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public void insert(RentalCharge charge) {
        jdbc.sql("""
                INSERT INTO rental_charge
                    (rental_id, user_id, tenant_id, applied_revision, amount, end_reason, is_no_charge_end,
                     is_user_withdrawn, first_applied_at)
                VALUES (:rentalId, :userId, :tenantId, :appliedRevision, :amount, :endReason, :isNoChargeEnd,
                        :isUserWithdrawn, :firstAppliedAt)
                """)
                .param("rentalId", charge.getRentalId())
                .param("userId", charge.getUserId())
                .param("tenantId", charge.getTenantId())
                .param("appliedRevision", charge.getAppliedRevision())
                .param("amount", charge.getAmount())
                .param("endReason", charge.getEndReason())
                .param("isNoChargeEnd", charge.isNoChargeEnd())
                .param("isUserWithdrawn", charge.isUserWithdrawn())
                .param("firstAppliedAt", charge.getFirstAppliedAt())
                .update();
    }

    @Override
    public int markUserWithdrawnIfNotMarked(String rentalId, String tenantId) {
        return jdbc.sql("""
                UPDATE rental_charge SET is_user_withdrawn = true
                WHERE rental_id = :rentalId AND tenant_id = :tenantId AND NOT is_user_withdrawn
                """)
                .param("rentalId", rentalId)
                .param("tenantId", tenantId)
                .update();
    }

    @Override
    public int correctIfNewer(ChargeRevision revision) {
        return jdbc.sql("""
                UPDATE rental_charge
                SET applied_revision = :revision, amount = :amount, end_reason = :endReason,
                    is_no_charge_end = :isNoChargeEnd
                WHERE rental_id = :rentalId AND applied_revision < :revision
                """)
                .param("rentalId", revision.getRentalId())
                .param("revision", revision.getRevision())
                .param("amount", revision.getAmount())
                .param("endReason", revision.getEndReason())
                .param("isNoChargeEnd", revision.isNoChargeEnd())
                .update();
    }

    @Override
    public boolean isOfWithdrawnUser(String rentalId) {
        return jdbc.sql("""
                SELECT c.is_user_withdrawn
                       OR EXISTS (SELECT 1 FROM withdrawal_lock w
                                  WHERE w.user_id = c.user_id AND w.status = 'CONFIRMED')
                FROM rental_charge c WHERE c.rental_id = :rentalId
                """).param("rentalId", rentalId).query(Boolean.class).single();
    }
}
