package com.moduta.payment;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 조회 시험에 쓰는 거래를 DB에 바로 넣는다. 끝난 시각을 마음대로 정하려고 기능을 거치지 않는다.
 *
 * <p>결제 P1의 항목은 P1-1, P1-2…이고, 항목이 하나면 이용권 구매, 여럿이면 미납 결제다. 회원은 모두 U1이다.
 */
public record TransactionRows(JdbcClient jdbc) {

    /** 항목 하나를 카드와 마일리지로 나눈 금액 */
    public record Split(int card, int mileage) {}

    public static Split split(int card, int mileage) {
        return new Split(card, mileage);
    }

    /** 성공한 결제. 종료 1분 전에 만들었다. */
    public void addSucceeded(String paymentId, String tenantId, String closedAt, Split... splits) {
        OffsetDateTime closed = OffsetDateTime.parse(closedAt);
        addPayment(paymentId, tenantId, "SUCCEEDED", closed.minusMinutes(1), closed, splits);
    }

    public void addPayment(
            String paymentId,
            String tenantId,
            String status,
            OffsetDateTime createdAt,
            @Nullable OffsetDateTime closedAt,
            Split... splits) {
        int card = 0;
        int mileage = 0;
        for (Split split : splits) {
            card += split.card();
            mileage += split.mileage();
        }
        boolean isRequested =
                card > 0 && (status.equals("SUCCEEDED") || status.equals("FAILED") || status.equals("APPROVING"));
        jdbc.sql("""
                INSERT INTO payment
                    (payment_id, source_type, source_id, tenant_id, user_id, amount, mileage_amount, card_amount,
                     request_seq, last_hold_seq, mock_card, status, fail_reason, expires_at, approval_requested_at,
                     closed_at, next_check_at, created_at)
                VALUES (:paymentId, :sourceType, 'S-' || :paymentId, :tenantId, 'U1', :amount, :mileage, :card,
                        1, :lastHoldSeq, :mockCard, :status, :failReason, :createdAt, :requestedAt,
                        :closedAt, :nextCheckAt, :createdAt)
                """)
                .param("paymentId", paymentId)
                .param("sourceType", splits.length == 1 ? "PASS_PURCHASE" : "ARREARS_PAYMENT")
                .param("tenantId", tenantId)
                .param("amount", card + mileage)
                .param("mileage", mileage)
                .param("card", card)
                .param("lastHoldSeq", mileage > 0 ? 1 : null)
                .param("mockCard", isRequested ? "APPROVE" : null)
                .param("status", status)
                .param("failReason", status.equals("FAILED") ? "DECLINED" : null)
                .param("requestedAt", isRequested ? createdAt : null)
                .param("closedAt", closedAt)
                .param("nextCheckAt", status.equals("APPROVING") ? createdAt : null)
                .param("createdAt", createdAt)
                .update();
        for (int seq = 1; seq <= splits.length; seq++) {
            Split split = splits[seq - 1];
            jdbc.sql("""
                    INSERT INTO payment_item
                        (payment_item_id, payment_id, tenant_id, item_seq, item_type, source_item_id, amount,
                         mileage_amount, card_amount)
                    VALUES (:itemId, :paymentId, :tenantId, :seq, :itemType, 'A-' || :itemId, :amount, :mileage, :card)
                    """)
                    .param("itemId", paymentId + "-" + seq)
                    .param("paymentId", paymentId)
                    .param("tenantId", tenantId)
                    .param("seq", seq)
                    .param("itemType", splits.length == 1 ? "PASS" : "ARREARS")
                    .param("amount", split.card() + split.mileage())
                    .param("mileage", split.mileage())
                    .param("card", split.card())
                    .update();
        }
    }

    /** 완료된 환불. 카드 취소액이 있으면 완료 3초 전에 접수했고, 없으면 접수한 때 완료됐다. */
    public void addCompletedRefund(String refundId, String paymentId, String completedAt, Split split) {
        OffsetDateTime completed = OffsetDateTime.parse(completedAt);
        addRefund(
                refundId,
                paymentId,
                "COMPLETED",
                split.card() > 0 ? completed.minusSeconds(3) : completed,
                completed,
                split);
    }

    /** 결제의 첫 항목을 환불한다. */
    public void addRefund(
            String refundId,
            String paymentId,
            String status,
            OffsetDateTime acceptedAt,
            @Nullable OffsetDateTime completedAt,
            Split split) {
        jdbc.sql("""
                INSERT INTO refund
                    (refund_id, refund_reason_id, payment_id, payment_item_id, tenant_id, user_id, amount,
                     card_cancel_amount, mileage_restore_amount, status, fail_reason, accepted_at,
                     cancel_requested_at, completed_at, failed_at, next_check_at)
                SELECT :refundId, 'R-' || :refundId, payment_id, payment_id || '-1', tenant_id, user_id, :amount,
                       :card, :mileage, :status, :failReason, :acceptedAt,
                       :requestedAt, :completedAt, :failedAt, :nextCheckAt
                  FROM payment WHERE payment_id = :paymentId
                """)
                .param("refundId", refundId)
                .param("paymentId", paymentId)
                .param("amount", split.card() + split.mileage())
                .param("card", split.card())
                .param("mileage", split.mileage())
                .param("status", status)
                .param("failReason", status.equals("FAILED") ? "CANCEL_DECLINED" : null)
                .param("acceptedAt", acceptedAt)
                .param("requestedAt", split.card() > 0 ? acceptedAt : null)
                .param("completedAt", completedAt)
                .param("failedAt", status.equals("FAILED") ? acceptedAt : null)
                .param("nextCheckAt", status.equals("PROCESSING") ? acceptedAt : null)
                .update();
    }

    /** 실패로 끝난 결제에 늦게 확인된 승인을 취소한 기록 */
    public void addAbnormalCancel(String paymentId, String canceledAt) {
        jdbc.sql("""
                INSERT INTO abnormal_cancel
                    (payment_id, cancel_id, tenant_id, amount, detected_at, cancel_requested_at, result, result_at)
                SELECT payment_id, 'C-' || payment_id, tenant_id, card_amount, :canceledAt, :canceledAt, 'CANCELED',
                       :canceledAt
                  FROM payment WHERE payment_id = :paymentId
                """)
                .param("paymentId", paymentId)
                .param("canceledAt", OffsetDateTime.parse(canceledAt))
                .update();
    }
}
