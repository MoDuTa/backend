package com.moduta.billing.domain.charge;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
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
                .param("rejectReason", revision.getRejectReason())
                .param("receivedAt", receivedAt)
                .param("processedAt", revision.getProcessedAt())
                .update();
    }
}
