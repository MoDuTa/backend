package com.moduta.bike.application;

import java.time.OffsetDateTime;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIK-04 센터 정비 완료. D-BIK-34 같은 이벤트를 재사용해 자전거 번호와 제출 시각을 보존한다. */
@Service
@RequiredArgsConstructor
public class RedeliverClear {
    private final BikeRestrictions ops;

    @Transactional
    public int execute() {
        return execute(ops.changes.now());
    }

    @Transactional
    public int execute(OffsetDateTime now) {
        var due = ops.db
                .sql(
                        "select cleared_event_id from repair_submission where next_clear_at<=? order by next_clear_at limit 100 for update skip locked")
                .param(now)
                .query(UUID.class)
                .list();
        for (var event : due) {
            ops.outbox.resend(event);
            ops.db.sql("""
update repair_submission set next_clear_at=(
 select min(resolved_at+delay) from unnest(array[interval '1 hour',interval '24 hours',interval '48 hours',interval '72 hours']) as next(delay)
 where resolved_at+delay>?)
where cleared_event_id=?
""").params(now, event).update();
        }
        return due.size();
    }
}
