package com.moduta.payment.domain.refund;

import com.moduta.payment.domain.PagePosition;
import com.moduta.payment.domain.QueryPeriod;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-PAY-04 지자체 결제 내역 조회와 F-PAY-09 월 대사·환불 대조 자료의 환불. 상태를 바꾸지 않고 읽기만 한다. */
@Repository
@RequiredArgsConstructor
public class RefundReadRepository {

    /** 합계와 목록이 어긋나지 않게 같은 조건을 쓴다. */
    private static final String IS_COMPLETED = """
             WHERE r.tenant_id = :tenantId
               AND r.status = 'COMPLETED'
               AND r.completed_at >= :from
               AND r.completed_at < :until
               AND r.mileage_restore_amount >= :minMileageRestoreAmount
            """;

    private final JdbcClient jdbc;

    /** 지자체 환불 목록의 한 줄 */
    public record TenantRefund(
            String refundId,
            String paymentId,
            String paymentItemId,
            int amount,
            int cardCancelAmount,
            int mileageRestoreAmount,
            String status,
            OffsetDateTime acceptedAt,
            @Nullable OffsetDateTime completedAt) {}

    /** 완료된 환불 한 건 */
    public record CompletedRefund(
            String refundId,
            String refundReasonId,
            String paymentId,
            String paymentItemId,
            String userId,
            String tenantId,
            String itemType,
            int amount,
            int cardCancelAmount,
            int mileageRestoreAmount,
            OffsetDateTime completedAt) {}

    public record RefundTotals(long refundCount, long amount, long cardCancelAmount, long mileageRestoreAmount) {}

    /** 그 기간에 접수한 환불. 접수 시각의 최신순 */
    public List<TenantRefund> findTenantRefunds(
            String tenantId, QueryPeriod period, @Nullable PagePosition after, int limit) {
        String select = """
                SELECT refund_id, payment_id, payment_item_id, amount, card_cancel_amount, mileage_restore_amount,
                       status, accepted_at, completed_at
                  FROM refund
                 WHERE tenant_id = :tenantId
                   AND accepted_at >= :from
                   AND accepted_at < :until
                """;
        String order = " ORDER BY accepted_at DESC, refund_id DESC LIMIT :limit";
        JdbcClient.StatementSpec query = after == null
                ? inPeriod(select + order, tenantId, period)
                : inPeriod(select + " AND (accepted_at, refund_id) < (:afterAt, :afterId)" + order, tenantId, period)
                        .param("afterAt", after.at())
                        .param("afterId", after.id());
        return query.param("limit", limit).query(TenantRefund.class).list();
    }

    /** 그 기간에 완료된 환불이 있는 지자체 */
    public List<String> findTenantIdsWithCompleted(QueryPeriod period) {
        return jdbc.sql("""
                SELECT DISTINCT tenant_id
                  FROM refund
                 WHERE status = 'COMPLETED'
                   AND completed_at >= :from
                   AND completed_at < :until
                """)
                .param("from", period.from())
                .param("until", period.until())
                .query(String.class)
                .list();
    }

    /**
     * 완료된 환불의 합계.
     *
     * @param minMileageRestoreAmount 마일리지 복구액이 이보다 적은 환불은 뺀다. 모두 세려면 0
     */
    public RefundTotals sumCompleted(String tenantId, QueryPeriod period, int minMileageRestoreAmount) {
        return inPeriod("""
                SELECT count(*) AS refund_count,
                       coalesce(sum(r.amount), 0) AS amount,
                       coalesce(sum(r.card_cancel_amount), 0) AS card_cancel_amount,
                       coalesce(sum(r.mileage_restore_amount), 0) AS mileage_restore_amount
                  FROM refund r
                """ + IS_COMPLETED, tenantId, period)
                .param("minMileageRestoreAmount", minMileageRestoreAmount)
                .query(RefundTotals.class)
                .single();
    }

    /** {@link #sumCompleted}와 같은 조건의 환불. 완료 시각과 환불 번호의 오름차순 */
    public List<CompletedRefund> findCompleted(
            String tenantId, QueryPeriod period, int minMileageRestoreAmount, @Nullable PagePosition after, int limit) {
        String select = """
                SELECT r.refund_id, r.refund_reason_id, r.payment_id, r.payment_item_id, r.user_id, r.tenant_id,
                       i.item_type, r.amount, r.card_cancel_amount, r.mileage_restore_amount, r.completed_at
                  FROM refund r
                  JOIN payment_item i ON i.payment_item_id = r.payment_item_id
                """ + IS_COMPLETED;
        String order = " ORDER BY r.completed_at, r.refund_id LIMIT :limit";
        JdbcClient.StatementSpec query = after == null
                ? inPeriod(select + order, tenantId, period)
                : inPeriod(
                                select + " AND (r.completed_at, r.refund_id) > (:afterAt, :afterId)" + order,
                                tenantId,
                                period)
                        .param("afterAt", after.at())
                        .param("afterId", after.id());
        return query.param("minMileageRestoreAmount", minMileageRestoreAmount)
                .param("limit", limit)
                .query(CompletedRefund.class)
                .list();
    }

    private JdbcClient.StatementSpec inPeriod(String sql, String tenantId, QueryPeriod period) {
        return jdbc.sql(sql)
                .param("tenantId", tenantId)
                .param("from", period.from())
                .param("until", period.until());
    }
}
