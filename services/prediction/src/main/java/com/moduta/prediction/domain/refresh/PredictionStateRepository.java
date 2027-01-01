package com.moduta.prediction.domain.refresh;

import com.moduta.prediction.domain.export.ExportType;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 지역에 한 행인 예측 상태(ERD 3.8). */
@Repository
@RequiredArgsConstructor
public class PredictionStateRepository {

    private final JdbcClient jdbc;

    /** 처음 만들 때의 시각이 이용 기록을 모으기 시작한 시각이 된다(D-PRD-20). */
    public void insertIfAbsent(OffsetDateTime collectStartedAt) {
        jdbc.sql("""
                INSERT INTO prediction_state (singleton_id, collect_started_at) VALUES (1, :collectStartedAt)
                ON CONFLICT (singleton_id) DO NOTHING
                """).param("collectStartedAt", collectStartedAt).update();
    }

    public OffsetDateTime findCollectStartedAt() {
        return jdbc.sql("SELECT collect_started_at FROM prediction_state")
                .query(OffsetDateTime.class)
                .single();
    }

    public boolean isFullPlanNeeded() {
        return jdbc.sql("SELECT is_full_plan_needed FROM prediction_state")
                .query(Boolean.class)
                .single();
    }

    /** 다음 회차에 전체 계획을 다시 요청할지(F-PRD-05 E5·E6) */
    public void saveFullPlanNeeded(boolean isNeeded) {
        jdbc.sql("UPDATE prediction_state SET is_full_plan_needed = :isNeeded")
                .param("isNeeded", isNeeded)
                .update();
    }

    /** 재고 기준이나 트럭 목표를 저장한 회차. 시민 지도의 마지막 갱신 시각이 된다(D-PRD-42). */
    public void saveTruckSavedIfNewer(OffsetDateTime baseAt) {
        jdbc.sql("""
                UPDATE prediction_state SET last_truck_saved_base_at = :baseAt
                WHERE last_truck_saved_base_at IS NULL OR last_truck_saved_base_at < :baseAt
                """).param("baseAt", baseAt).update();
    }

    /** 내보내기 실패 경보를 보낸 날을 남긴다. 0이면 그 자료의 경보를 오늘 이미 보냈다(D-PRD-36). */
    public int saveExportAlertDateIfOlder(ExportType type, LocalDate today) {
        String column = switch (type) {
            case STATION_MASTER -> "station_master_alert_date";
            case FORECAST_ERROR -> "forecast_error_alert_date";
        };
        return jdbc.sql("UPDATE prediction_state SET %1$s = :today WHERE %1$s IS NULL OR %1$s < :today"
                        .formatted(column))
                .param("today", today)
                .update();
    }

    /** 재고 기준이나 트럭 목표를 마지막으로 저장한 회차. 시민 지도의 마지막 갱신 시각이다(D-PRD-42). */
    public Optional<OffsetDateTime> findLastTruckSavedBaseAt() {
        return jdbc.sql(
                        "SELECT last_truck_saved_base_at FROM prediction_state WHERE last_truck_saved_base_at IS NOT NULL")
                .query(OffsetDateTime.class)
                .optional();
    }
}
