package com.moduta.billing.domain.charge;

import java.sql.Types;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class ChargeRevisionRepositoryCustomImpl implements ChargeRevisionRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public void insert(ChargeRevision revision, OffsetDateTime receivedAt) {
        jdbc.sql("""
                INSERT INTO charge_revision
                    (rental_id, revision, tenant_id, amount, end_reason, correction_cause, is_no_charge_end, result,
                     reject_reason, received_at, processed_at)
                VALUES (:rentalId, :revision, :tenantId, :amount, :endReason, :correctionCause, :isNoChargeEnd, :result,
                        :rejectReason, :receivedAt, :processedAt)
                """)
                .param("rentalId", revision.getRentalId())
                .param("revision", revision.getRevision())
                .param("tenantId", revision.getTenantId())
                .param("amount", revision.getAmount())
                .param("endReason", revision.getEndReason())
                .param("correctionCause", revision.getCorrectionCause())
                .param("isNoChargeEnd", revision.isNoChargeEnd())
                .param("result", revision.getResult().name())
                .param("rejectReason", toCode(revision.getRejectReason()), Types.VARCHAR)
                .param("receivedAt", receivedAt)
                .param("processedAt", revision.getProcessedAt())
                .update();
    }

    @Override
    public int supersedeIfHeld(String rentalId, long newRevision) {
        return jdbc.sql("""
                UPDATE charge_revision SET result = 'SUPERSEDED'
                WHERE rental_id = :rentalId AND result = 'HELD' AND revision < :newRevision
                """)
                .param("rentalId", rentalId)
                .param("newRevision", newRevision)
                .update();
    }

    @Override
    public int closeIfHeld(ChargeRevision closed) {
        return jdbc.sql("""
                UPDATE charge_revision
                SET result = :result, reject_reason = :rejectReason, processed_at = :processedAt
                WHERE rental_id = :rentalId AND revision = :revision AND result = 'HELD'
                """)
                .param("rentalId", closed.getRentalId())
                .param("revision", closed.getRevision())
                .param("result", closed.getResult().name())
                .param("rejectReason", toCode(closed.getRejectReason()), Types.VARCHAR)
                .param("processedAt", closed.getProcessedAt())
                .update();
    }

    private static @Nullable String toCode(@Nullable ChargeRejectReason reason) {
        return reason == null ? null : reason.name();
    }
}
