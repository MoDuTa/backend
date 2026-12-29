package com.moduta.payment.domain.payment;

import com.moduta.payment.domain.PagePosition;
import com.moduta.payment.domain.QueryPeriod;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-PAY-04 지자체 결제 내역 조회와 F-PAY-09 월 대사 자료의 결제. 상태를 바꾸지 않고 읽기만 한다. */
@Repository
@RequiredArgsConstructor
public class PaymentReadRepository {

    /** 합계와 목록이 어긋나지 않게 같은 조건을 쓴다. */
    private static final String SUCCEEDED_ITEMS = """
              FROM payment p
              JOIN payment_item i ON i.payment_id = p.payment_id
             WHERE p.tenant_id = :tenantId
               AND p.status = 'SUCCEEDED'
               AND p.closed_at >= :from
               AND p.closed_at < :until
            """;

    private final JdbcClient jdbc;

    /** 지자체 결제 목록의 한 줄. 한 결제의 항목은 모두 같은 종류다. */
    public record TenantPayment(
            String paymentId,
            String userId,
            String sourceType,
            String itemType,
            int itemCount,
            int amount,
            int cardAmount,
            int mileageAmount,
            String status,
            OffsetDateTime createdAt,
            @Nullable OffsetDateTime closedAt) {}

    /** 성공한 결제의 항목 하나 */
    public record SucceededItem(
            String paymentId,
            String paymentItemId,
            String userId,
            String tenantId,
            String itemType,
            String sourceType,
            String sourceId,
            String sourceItemId,
            int amount,
            int cardAmount,
            int mileageAmount,
            OffsetDateTime closedAt) {}

    public record ItemTotals(long itemCount, long amount, long cardAmount, long mileageAmount) {}

    /** 그 기간에 만든 결제. 생성 시각의 최신순 */
    public List<TenantPayment> findTenantPayments(
            String tenantId,
            QueryPeriod period,
            @Nullable PaymentStatus status,
            @Nullable SourceType sourceType,
            @Nullable PagePosition after,
            int limit) {
        StringBuilder sql = new StringBuilder("""
                SELECT p.payment_id, p.user_id, p.source_type, i.item_type, i.item_count, p.amount, p.card_amount,
                       p.mileage_amount, p.status, p.created_at, p.closed_at
                  FROM payment p
                 CROSS JOIN LATERAL (
                       SELECT min(item_type) AS item_type, count(*) AS item_count
                         FROM payment_item
                        WHERE payment_id = p.payment_id) i
                 WHERE p.tenant_id = :tenantId
                   AND p.created_at >= :from
                   AND p.created_at < :until
                """);
        if (status != null) {
            sql.append(" AND p.status = :status\n");
        }
        if (sourceType != null) {
            sql.append(" AND p.source_type = :sourceType\n");
        }
        if (after != null) {
            sql.append(" AND (p.created_at, p.payment_id) < (:afterAt, :afterId)\n");
        }
        sql.append(" ORDER BY p.created_at DESC, p.payment_id DESC LIMIT :limit");

        JdbcClient.StatementSpec query = inPeriod(sql.toString(), tenantId, period);
        if (status != null) {
            query = query.param("status", status.name());
        }
        if (sourceType != null) {
            query = query.param("sourceType", sourceType.name());
        }
        if (after != null) {
            query = query.param("afterAt", after.at()).param("afterId", after.id());
        }
        return query.param("limit", limit).query(TenantPayment.class).list();
    }

    /** 그 기간에 성공으로 끝난 결제가 있는 지자체 */
    public List<String> findTenantIdsWithSucceeded(QueryPeriod period) {
        return jdbc.sql("""
                SELECT DISTINCT tenant_id
                  FROM payment
                 WHERE status = 'SUCCEEDED'
                   AND closed_at >= :from
                   AND closed_at < :until
                """)
                .param("from", period.from())
                .param("until", period.until())
                .query(String.class)
                .list();
    }

    public ItemTotals sumSucceededItems(String tenantId, QueryPeriod period) {
        return inPeriod("""
                SELECT count(*) AS item_count,
                       coalesce(sum(i.amount), 0) AS amount,
                       coalesce(sum(i.card_amount), 0) AS card_amount,
                       coalesce(sum(i.mileage_amount), 0) AS mileage_amount
                """ + SUCCEEDED_ITEMS, tenantId, period)
                .query(ItemTotals.class)
                .single();
    }

    /** 종료 시각과 항목 번호의 오름차순 */
    public List<SucceededItem> findSucceededItems(
            String tenantId, QueryPeriod period, @Nullable PagePosition after, int limit) {
        String select = """
                SELECT p.payment_id, i.payment_item_id, p.user_id, p.tenant_id, i.item_type, p.source_type, p.source_id,
                       i.source_item_id, i.amount, i.card_amount, i.mileage_amount, p.closed_at
                """ + SUCCEEDED_ITEMS;
        String order = " ORDER BY p.closed_at, i.payment_item_id LIMIT :limit";
        if (after == null) {
            return inPeriod(select + order, tenantId, period)
                    .param("limit", limit)
                    .query(SucceededItem.class)
                    .list();
        }
        // 두 테이블의 값을 묶은 비교에는 색인을 쓰지 못해, 앞쪽에서 읽은 거래를 건너뛰게 시각 조건을 따로 둔다
        return inPeriod(select + """
                 AND p.closed_at >= :afterAt
                 AND (p.closed_at, i.payment_item_id) > (:afterAt, :afterId)
                """ + order, tenantId, period)
                .param("afterAt", after.at())
                .param("afterId", after.id())
                .param("limit", limit)
                .query(SucceededItem.class)
                .list();
    }

    private JdbcClient.StatementSpec inPeriod(String sql, String tenantId, QueryPeriod period) {
        return jdbc.sql(sql)
                .param("tenantId", tenantId)
                .param("from", period.from())
                .param("until", period.until());
    }
}
