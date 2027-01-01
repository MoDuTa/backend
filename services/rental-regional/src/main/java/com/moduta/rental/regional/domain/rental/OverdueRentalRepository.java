package com.moduta.rental.regional.domain.rental;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 알리거나 전환할 때가 된 대여(ERD 3.4). 기한이 이른 것부터 준다.
 *
 * <p>잠그지 않고 찾으므로 부르는 쪽이 대여를 잠근 뒤 상태와 기한을 다시 본다.
 */
@Repository
@RequiredArgsConstructor
public class OverdueRentalRepository {

    /** 요금 항목을 고정하지 않은 대여는 지금 정책의 도난 기준을 쓴다. 둘 다 없으면 NULL이라 어느 조건에도 맞지 않는다(D-RNT-237). */
    private static final String THEFT_AT =
            "due_at + make_interval(hours => COALESCE(theft_hours, CAST(:currentHours AS integer)))";

    private static final String NOT_NOTIFIED = """
             AND user_id IS NOT NULL
             AND NOT EXISTS (SELECT 1 FROM notice_sent n WHERE n.cause_id = r.rental_id || ':' || :noticeType || ':1')
            """;

    private final JdbcClient jdbc;

    /** 반납 예정 시각이 {@code until}까지로 다가왔는데 아직 알리지 않은 이용 중 대여 */
    public List<String> findDueSoon(OffsetDateTime now, OffsetDateTime until) {
        return jdbc.sql("""
                SELECT rental_id FROM rental r
                WHERE status = 'RIDING' AND due_at > :now AND due_at <= :until
                """ + NOT_NOTIFIED + "ORDER BY due_at, rental_id")
                .param("now", now)
                .param("until", until)
                .param("noticeType", "DUE_SOON")
                .query(String.class)
                .list();
    }

    /** 반납 예정 시각이 지난 이용 중 대여 */
    public List<String> findOverdue(OffsetDateTime now) {
        return jdbc.sql("""
                SELECT rental_id FROM rental WHERE status = 'RIDING' AND due_at <= :now ORDER BY due_at, rental_id
                """).param("now", now).query(String.class).list();
    }

    /** 도난 전환 예정 시각이 {@code until}까지로 다가왔는데 아직 알리지 않은 연체 대여. 도난 보류 중인 것은 뺀다. */
    public List<String> findTheftSoon(OffsetDateTime now, OffsetDateTime until, @Nullable Integer currentHours) {
        return jdbc.sql("""
                SELECT rental_id FROM rental r
                WHERE status = 'OVERDUE' AND NOT is_theft_hold AND %1$s > :now AND %1$s <= :until
                """.formatted(THEFT_AT) + NOT_NOTIFIED + "ORDER BY due_at, rental_id")
                .param("now", now)
                .param("until", until)
                .param("currentHours", currentHours)
                .param("noticeType", "THEFT_SOON")
                .query(String.class)
                .list();
    }

    /** 도난 전환 예정 시각이 된 연체 대여. 도난 보류 중인 것은 뺀다. */
    public List<String> findTheftDue(OffsetDateTime now, @Nullable Integer currentHours) {
        return jdbc.sql("""
                SELECT rental_id FROM rental
                WHERE status = 'OVERDUE' AND NOT is_theft_hold AND %s <= :now
                ORDER BY due_at, rental_id
                """.formatted(THEFT_AT))
                .param("now", now)
                .param("currentHours", currentHours)
                .query(String.class)
                .list();
    }

    /** 연체로 바꾼다. 0이면 그사이 끝났거나 다른 pod가 먼저 바꿨다. */
    public int markOverdueIfRiding(String rentalId, OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE rental SET status = 'OVERDUE' WHERE rental_id = :id AND status = 'RIDING' AND due_at <= :now
                """).param("id", rentalId).param("now", now).update();
    }
}
