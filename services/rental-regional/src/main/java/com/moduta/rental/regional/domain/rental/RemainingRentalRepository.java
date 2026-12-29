package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 정리 전 남은 대여(D-RNT-57). */
@Repository
@RequiredArgsConstructor
public class RemainingRentalRepository {

    private final JdbcClient jdbc;

    /**
     * 끝내지 못한 대여 요청과 대여의 수. 여러 조건에 걸려도 번호마다 한 번만 센다. 대여 번호는 대여 요청 번호와 같다.
     *
     * <p>{@code rental}의 조건을 넓히면 부분 색인 {@code ix_rental_remaining}의 조건도 함께 바꾼다.
     *
     * @param theftConvertedAfter 이 시각 뒤에 도난 전환된 대여는 반납 확인 실패 신고 기간이 남아 있다
     */
    public int count(OffsetDateTime theftConvertedAfter) {
        return jdbc.sql("""
                SELECT count(*) FROM (
                    SELECT rent_request_id FROM rent_request WHERE status = 'PENDING_UNLOCK'
                    UNION
                    SELECT rental_id FROM rental
                    WHERE status <> 'ENDED' OR fee_revision = 0
                       OR (end_reason = 'THEFT_CONVERTED' AND theft_converted_at >= :theftConvertedAfter)
                    UNION
                    SELECT rental_id FROM rental_fee WHERE billing_result IS NULL
                    UNION
                    SELECT target_id FROM user_report WHERE status = 'RECEIVED'
                ) remaining
                """)
                .param("theftConvertedAfter", theftConvertedAfter)
                .query(Integer.class)
                .single();
    }
}
