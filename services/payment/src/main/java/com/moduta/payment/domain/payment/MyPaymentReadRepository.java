package com.moduta.payment.domain.payment;

import com.moduta.payment.domain.PagePosition;
import com.moduta.payment.domain.QueryPeriod;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-PAY-03 내 결제·환불 내역 조회. 모두타 결제와 기존 서비스 결제를 한 줄로 세워 이번 쪽의 번호를 고른다. */
@Repository
@RequiredArgsConstructor
public class MyPaymentReadRepository {

    private final JdbcClient jdbc;

    /**
     * 목록의 한 줄
     *
     * @param listedAt 정렬 시각. 모두타 결제는 생성 시각, 기존 서비스 결제는 결제 시각(D-PAY-29)
     */
    public record ListedPayment(String paymentId, OffsetDateTime listedAt, boolean isMigrated) {}

    /**
     * 그 기간의 본인 결제. 정렬 시각의 최신순이고 같으면 결제 번호의 내림차순이다.
     *
     * <p>두 테이블에서 각각 {@code limit}까지만 읽으므로 오래된 결제가 많아도 색인의 앞쪽만 본다.
     */
    public List<ListedPayment> findMine(String userId, QueryPeriod period, @Nullable PagePosition after, int limit) {
        JdbcClient.StatementSpec query = jdbc.sql(
                        """
                SELECT payment_id, listed_at, is_migrated
                  FROM ((SELECT payment_id, created_at AS listed_at, FALSE AS is_migrated
                           FROM payment
                          WHERE user_id = :userId AND created_at >= :from AND created_at < :until %s
                          ORDER BY created_at DESC, payment_id DESC
                          LIMIT :limit)
                        UNION ALL
                        (SELECT payment_id, closed_at, TRUE
                           FROM migrated_payment
                          WHERE user_id = :userId AND closed_at >= :from AND closed_at < :until %s
                          ORDER BY closed_at DESC, payment_id DESC
                          LIMIT :limit)) listed
                 ORDER BY listed_at DESC, payment_id DESC
                 LIMIT :limit
                """.formatted(isAfter("created_at", after), isAfter("closed_at", after)))
                .param("userId", userId)
                .param("from", period.from())
                .param("until", period.until())
                .param("limit", limit);
        if (after != null) {
            query = query.param("afterAt", after.at()).param("afterId", after.id());
        }
        return query.query(ListedPayment.class).list();
    }

    private static String isAfter(String column, @Nullable PagePosition after) {
        return after == null ? "" : "AND (%s, payment_id) < (:afterAt, :afterId)".formatted(column);
    }
}
