package com.moduta.rental.regional.domain.copy;

import java.time.Duration;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 막힌 판정 때문에 원본에 바로 물은 기록(ERD 3.31). */
@Repository
@RequiredArgsConstructor
public class CopySyncRequestRepository {

    private final JdbcClient jdbc;

    /** 그 대상을 물어도 되는지 확인하고 물은 시각을 남긴다. 0이면 {@code interval} 안에 이미 물었다. */
    public int requestIfElapsed(CopyTarget target, String targetId, OffsetDateTime now, Duration interval) {
        return jdbc.sql("""
                INSERT INTO copy_sync_request (target_type, target_id, requested_at)
                VALUES (:targetType, :targetId, :now)
                ON CONFLICT (target_type, target_id) DO UPDATE SET requested_at = EXCLUDED.requested_at
                WHERE copy_sync_request.requested_at <= :askedBefore
                """)
                .param("targetType", target.name())
                .param("targetId", targetId)
                .param("now", now)
                .param("askedBefore", now.minus(interval))
                .update();
    }
}
