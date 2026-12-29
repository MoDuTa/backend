package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 갱신 기록(ERD 3.9). 지우면 그 회차의 현황, 계획, 목표, 정책, 예측값, 오차가 함께 지워진다. */
@Repository
@RequiredArgsConstructor
public class RefreshRunRepository {

    private final JdbcClient jdbc;

    /** 예측 기준 시각이 {@code time}보다 앞선 회차. 센터의 지금 계획이나 트럭 목표가 나온 회차는 뺀다. */
    public List<OffsetDateTime> findUnusedBefore(OffsetDateTime time) {
        return jdbc.sql("""
                SELECT r.base_at FROM refresh_run r
                WHERE r.base_at < :time
                  AND NOT EXISTS (SELECT 1 FROM center_plan_state s
                                  JOIN relocation_plan p ON p.center_id = s.center_id AND p.plan_id = s.plan_id
                                  WHERE p.base_at = r.base_at)
                  AND NOT EXISTS (SELECT 1 FROM center_plan_state s WHERE s.target_base_at = r.base_at)
                ORDER BY r.base_at
                """).param("time", time).query(OffsetDateTime.class).list();
    }

    public int delete(OffsetDateTime baseAt) {
        return jdbc.sql("DELETE FROM refresh_run WHERE base_at = :baseAt")
                .param("baseAt", baseAt)
                .update();
    }
}
