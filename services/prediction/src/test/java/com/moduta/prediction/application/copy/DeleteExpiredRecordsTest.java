package com.moduta.prediction.application.copy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.domain.copy.CopySyncRunRepository;
import com.moduta.prediction.domain.export.ExportRunRepository;
import com.moduta.prediction.domain.refresh.RefreshRunRepository;
import com.moduta.prediction.domain.relocation.RelocationDoneRepository;
import com.moduta.prediction.domain.stock.StockHistoryRepository;
import com.moduta.prediction.domain.usage.UsageEventRepository;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 지금은 2026-12-29 09:00이다. 90일 전은 2026-09-30 09:00이다. */
@PredictionTest
class DeleteExpiredRecordsTest {

    private static final String JUST_EXPIRED = "2026-09-30T08:59:59+09:00";
    private static final String KEPT = "2026-09-30T09:00:00+09:00";

    @Autowired
    DeleteExpiredRecords deleteExpiredRecords;

    @Autowired
    StockHistoryRepository stockHistories;

    @Autowired
    RelocationDoneRepository relocations;

    @Autowired
    RefreshRunRepository refreshRuns;

    @Autowired
    CopySyncRunRepository copySyncRuns;

    @Autowired
    ExportRunRepository exportRuns;

    @Autowired
    MovableClock clock;

    @Autowired
    Rows rows;

    @Test
    @DisplayName("F-PRD-07 5단계 90일이 지난 이용·재배치 완료 기록을 지우고, 90일이 된 것은 남긴다")
    void deletesByTime() {
        rows.run("INSERT INTO usage_event (rental_id, usage_type, station_id, occurred_at) VALUES ('R1', 'RENT', 'S', '"
                + JUST_EXPIRED + "'), ('R2', 'RENT', 'S', '" + KEPT + "')");
        rows.run("INSERT INTO relocation_done (visit_id, station_id, completed_at, deployed_qty, collected_qty) VALUES"
                + " ('V1', 'S', '" + JUST_EXPIRED + "', 1, 0), ('V2', 'S', '" + KEPT + "', 1, 0)");

        deleteExpiredRecords.execute();

        assertThat(rows.texts("SELECT rental_id FROM usage_event")).containsExactly("R2");
        assertThat(rows.texts("SELECT visit_id FROM relocation_done")).containsExactly("V2");
    }

    @Test
    @DisplayName("F-PRD-07 5단계 재고 기록은 대여소마다 90일이 지난 것 가운데 마지막 한 건을 남긴다")
    void keepsLastStock() {
        rows.run("INSERT INTO stock_history (station_id, stock_seq, stock_count, changed_at) VALUES"
                + " ('S1', 1, 5, '2026-08-01T00:00:00+09:00'), ('S1', 2, 4, '2026-08-02T00:00:00+09:00'),"
                + " ('S2', 1, 3, '2026-08-01T00:00:00+09:00'), ('S2', 2, 3, '" + JUST_EXPIRED + "'),"
                + " ('S2', 3, 2, '" + KEPT + "'), ('S2', 4, 1, '2026-12-29T08:00:00+09:00')");

        deleteExpiredRecords.execute();

        assertThat(rows.texts("SELECT station_id || ':' || stock_seq FROM stock_history ORDER BY 1"))
                .containsExactly("S1:2", "S2:2", "S2:3", "S2:4");
    }

    @Test
    @DisplayName("F-PRD-07 5단계 90일 넘게 그대로이던 대여소가 방금 바뀌었어도, 바뀌기 전 구간의 재고를 찾을 수 있다(R-PRD-07)")
    void keepsStockBeforeRecentChange() {
        rows.run("INSERT INTO stock_history (station_id, stock_seq, stock_count, changed_at) VALUES"
                + " ('S1', 1, 5, '2026-08-01T00:00:00+09:00'), ('S1', 2, 4, '2026-12-29T08:55:00+09:00')");

        deleteExpiredRecords.execute();

        assertThat(rows.texts("SELECT stock_count::text FROM stock_history WHERE station_id = 'S1'"
                        + " AND changed_at < '2026-12-29T08:50:00+09:00' ORDER BY stock_seq DESC LIMIT 1"))
                .containsExactly("5");
    }

    @Test
    @DisplayName("F-PRD-07 5단계 대조 기록과 내보내기 기록은 한국 날짜로 90일이 지난 것을 지운다")
    void deletesByDate() {
        rows.run("INSERT INTO copy_sync_run (sync_date, attempt_no, started_at, finished_at, result) VALUES"
                + " ('2026-09-29', 1, now(), now(), 'SUCCEEDED'), ('2026-09-30', 1, now(), now(), 'SUCCEEDED')");
        rows.run(
                "INSERT INTO export_run (export_type, target_date, status, started_at) VALUES"
                        + " ('FORECAST_ERROR', '2026-09-29', 'RUNNING', now()), ('FORECAST_ERROR', '2026-09-30', 'RUNNING', now())");

        deleteExpiredRecords.execute();

        assertThat(rows.texts("SELECT sync_date FROM copy_sync_run")).containsExactly("2026-09-30");
        assertThat(rows.texts("SELECT target_date FROM export_run")).containsExactly("2026-09-30");
    }

    @Test
    @DisplayName("F-PRD-07 5단계 회차를 지우면 딸린 기록도 지우고, 센터의 지금 계획과 트럭 목표가 나온 회차는 남긴다")
    void keepsCurrentPlan() {
        // 08:00에 받은 계획을 08:10의 목표까지 쓰는 센터. 08:20 회차와 앞선 계획은 쓰지 않는다
        addRun("2026-09-01T06:00:00+09:00");
        addRun("2026-09-01T08:00:00+09:00");
        addRun("2026-09-01T08:10:00+09:00");
        addRun("2026-09-01T08:20:00+09:00");
        addRun(KEPT);
        addPlan("P1", "2026-09-01T06:00:00+09:00");
        addPlan("P2", "2026-09-01T08:00:00+09:00");
        addTarget("P1", "2026-09-01T06:00:00+09:00");
        addTarget("P2", "2026-09-01T08:10:00+09:00");
        addTarget("P2", "2026-09-01T08:20:00+09:00");
        rows.run("INSERT INTO center_plan_state (center_id, plan_id, target_base_at, last_policy_seq, last_base_at)"
                + " VALUES ('C1', 'P2', '2026-09-01T08:10:00+09:00', 1, '2026-09-01T08:10:00+09:00')");

        deleteExpiredRecords.execute();

        assertThat(rows.texts("SELECT to_char(base_at AT TIME ZONE 'Asia/Seoul', 'MM-DD HH24:MI') FROM refresh_run"
                        + " ORDER BY base_at"))
                .containsExactly("09-01 08:00", "09-01 08:10", "09-30 09:00");
        assertThat(rows.texts("SELECT plan_id FROM relocation_plan")).containsExactly("P2");
        assertThat(rows.texts("SELECT plan_id FROM relocation_plan_station")).containsExactly("P2");
        assertThat(rows.count("truck_target")).isOne();
        assertThat(rows.count("truck_target_station")).isOne();
    }

    @Test
    @DisplayName("F-PRD-07 5단계 한 종류나 한 회차를 지우지 못해도 나머지는 지우고, 남은 것은 다음 날 지운다")
    void continuesAfterFailure() {
        rows.run("INSERT INTO usage_event (rental_id, usage_type, station_id, occurred_at) VALUES ('R1', 'RENT', 'S', '"
                + JUST_EXPIRED + "')");
        rows.run("INSERT INTO relocation_done (visit_id, station_id, completed_at, deployed_qty, collected_qty) VALUES"
                + " ('V1', 'S', '" + JUST_EXPIRED + "', 1, 0)");
        addRun("2026-09-01T06:00:00+09:00");
        addRun("2026-09-01T06:10:00+09:00");
        UsageEventRepository brokenUsages = mock();
        when(brokenUsages.deleteBefore(any())).thenThrow(new IllegalStateException("지울 수 없음"));
        RefreshRunRepository brokenRuns = mock(delegatesTo(refreshRuns));
        doThrow(new IllegalStateException("지울 수 없음"))
                .when(brokenRuns)
                .delete(argThat(baseAt -> baseAt.isEqual(OffsetDateTime.parse("2026-09-01T06:00:00+09:00"))));

        new DeleteExpiredRecords(stockHistories, brokenUsages, relocations, brokenRuns, copySyncRuns, exportRuns, clock)
                .execute();

        assertThat(rows.count("usage_event")).isOne();
        assertThat(rows.count("relocation_done")).isZero();
        assertThat(rows.count("refresh_run")).isOne();

        deleteExpiredRecords.execute();
        assertThat(rows.count("usage_event")).isZero();
        assertThat(rows.count("refresh_run")).isZero();
    }

    @Test
    @DisplayName("F-PRD-07 5단계 두 pod가 함께 지워도 오류 없이 결과가 같다")
    void deletesTogether() {
        for (int hour = 10; hour < 20; hour++) {
            addRun("2026-09-01T" + hour + ":00:00+09:00");
        }

        var outcomes = ConcurrentCalls.twice(() -> {
            deleteExpiredRecords.execute();
            return true;
        });

        assertThat(outcomes).extracting(outcome -> outcome.error()).containsOnlyNulls();
        assertThat(rows.count("refresh_run")).isZero();
    }

    private void addRun(String baseAt) {
        rows.run("INSERT INTO refresh_run (base_at, status, started_at, finished_at) VALUES ('" + baseAt
                + "', 'FINISHED', '" + baseAt + "', '" + baseAt + "')");
    }

    private void addPlan(String planId, String baseAt) {
        rows.run("INSERT INTO relocation_plan"
                + " (center_id, plan_id, base_at, valid_from, valid_until, initial_target_until) SELECT 'C1', '"
                + planId + "', t, t, t + interval '2 hours', t + interval '10 minutes' FROM (SELECT '" + baseAt
                + "'::timestamptz AS t) base");
        rows.run("INSERT INTO relocation_plan_station"
                + " (center_id, plan_id, station_id, min_stock, optimal_stock, max_stock) VALUES ('C1', '"
                + planId + "', 'S1', 1, 2, 3)");
    }

    private void addTarget(String planId, String baseAt) {
        rows.run("INSERT INTO truck_target (center_id, base_at, plan_id, valid_from, valid_until) SELECT 'C1', t, '"
                + planId + "', t, t + interval '10 minutes' FROM (SELECT '" + baseAt + "'::timestamptz AS t) base");
        rows.run("INSERT INTO truck_target_station"
                + " (center_id, base_at, station_id, plan_id, direction, policy, policy_version) VALUES ('C1', '"
                + baseAt + "', 'S1', '" + planId + "', 'NONE', 'T', 't-1')");
    }
}
