package com.moduta.billing.domain.charge;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 정정과 그 차액 환불의 진행 상태(ERD 3.14). 회원 행을 잡은 뒤에만 바꾼다. */
@Repository
@RequiredArgsConstructor
public class ChargeCorrectionRepository {

    private final JdbcClient jdbc;

    /** 돌려줄 차액이 있으면 첫 시도를 기다리는 상태로, 없으면 끝난 상태로 넣는다. */
    public void insert(ChargeCorrection correction) {
        jdbc.sql("""
                INSERT INTO charge_correction
                    (rental_id, revision, arrears_id, user_id, tenant_id, before_amount, after_amount, refund_amount,
                     status, attempt_seq)
                VALUES (:rentalId, :revision, :arrearsId, :userId, :tenantId, :beforeAmount, :afterAmount,
                        :refundAmount, :status, :attemptSeq)
                """)
                .param("rentalId", correction.rentalId())
                .param("revision", correction.revision())
                .param("arrearsId", correction.arrearsId())
                .param("userId", correction.userId())
                .param("tenantId", correction.tenantId())
                .param("beforeAmount", correction.beforeAmount())
                .param("afterAmount", correction.afterAmount())
                .param("refundAmount", correction.refundAmount())
                .param("status", correction.hasRefund() ? "REFUND_WAIT" : "FIXED")
                .param("attemptSeq", correction.hasRefund() ? DiffRefund.FIRST_ATTEMPT : 0)
                .update();
    }

    /** 차액 환불을 완료로 끝낸다. 실패로 남긴 뒤 늦게 완료된 것도 끝낸다. 지금 시도가 아니거나 이미 끝났으면 0 */
    public int refundIfCurrent(DiffRefund refund, OffsetDateTime completedAt) {
        return jdbc.sql("""
                UPDATE charge_correction SET status = 'REFUNDED', completed_at = :completedAt
                WHERE rental_id = :rentalId AND revision = :revision AND attempt_seq = :attemptSeq
                  AND status IN ('REFUND_WAIT', 'MANUAL')
                """)
                .param("rentalId", refund.getRentalId())
                .param("revision", refund.getRevision())
                .param("attemptSeq", refund.getAttemptSeq())
                .param("completedAt", completedAt)
                .update();
    }

    /** 실패가 확정된 시도 다음의 시도를 기다리게 한다. 지금 시도가 아니거나 사람이 확인하는 정정이 아니면 0 */
    public int restartIfManual(DiffRefund failed) {
        return jdbc.sql("""
                UPDATE charge_correction SET status = 'REFUND_WAIT', attempt_seq = attempt_seq + 1
                WHERE rental_id = :rentalId AND revision = :revision AND attempt_seq = :attemptSeq
                  AND status = 'MANUAL'
                """)
                .param("rentalId", failed.getRentalId())
                .param("revision", failed.getRevision())
                .param("attemptSeq", failed.getAttemptSeq())
                .update();
    }

    /** 환불 실패가 확정돼 사람이 확인하게 한다. 지금 시도가 아니거나 환불을 기다리는 정정이 아니면 0 */
    public int requireManualIfWaiting(DiffRefund refund) {
        return jdbc.sql("""
                UPDATE charge_correction SET status = 'MANUAL'
                WHERE rental_id = :rentalId AND revision = :revision AND attempt_seq = :attemptSeq
                  AND status = 'REFUND_WAIT'
                """)
                .param("rentalId", refund.getRentalId())
                .param("revision", refund.getRevision())
                .param("attemptSeq", refund.getAttemptSeq())
                .update();
    }
}
