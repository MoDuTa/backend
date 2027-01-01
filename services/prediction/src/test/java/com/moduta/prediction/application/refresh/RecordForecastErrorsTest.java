package com.moduta.prediction.application.refresh;

import static com.moduta.prediction.RefreshScenario.S1;
import static com.moduta.prediction.RefreshScenario.S2;
import static com.moduta.prediction.RefreshScenario.S3;
import static com.moduta.prediction.RefreshScenario.at;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.RefreshScenario;
import com.moduta.prediction.application.port.EventBacklogPort;
import com.moduta.prediction.domain.ops.OpsCenterReport;
import com.moduta.prediction.domain.refresh.EventBacklog;
import com.moduta.prediction.domain.refresh.EventBacklog.State;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** F-PRD-05 7단계, R-PRD-07 예측 오차 */
@PredictionTest
class RecordForecastErrorsTest {

    private static final EventBacklog DONE = new EventBacklog(State.DONE, State.DONE);

    @Autowired
    RefreshScenario scenario;

    @Autowired
    RecordForecastErrors recordForecastErrors;

    @Autowired
    EventBacklogPort eventBacklog;

    @Autowired
    Rows rows;

    @BeforeEach
    void reset() {
        scenario.reset();
    }

    private List<String> rounds() {
        return rows.texts("""
                SELECT DISTINCT to_char(base_at AT TIME ZONE 'Asia/Seoul', 'HH24:MI') || ' ' || horizon_min
                FROM forecast_error ORDER BY 1
                """);
    }

    private void usage(String id, String type, String occurredAt) {
        scenario.run(
                "INSERT INTO usage_event (rental_id, usage_type, station_id, occurred_at) VALUES ('%s','%s','%s','%s')"
                        .formatted(id, type, S1, at(occurredAt)));
    }

    private void stock(int seq, int count, String changedAt) {
        scenario.run(
                "INSERT INTO stock_history (station_id, stock_seq, stock_count, changed_at) VALUES ('%s',%d,%d,'%s')"
                        .formatted(S1, seq, count, at(changedAt)));
    }

    /** 이 시각에 7단계만 돈다. */
    private void record(String base, EventBacklog backlog) {
        scenario.passUntil(at(base));
        recordForecastErrors.execute(at(base), backlog);
    }

    @Test
    @DisplayName("F-PRD-05 7단계 구간이 끝나고 10분이 지난 회차부터 오차를 남긴다. 이미 남긴 것은 고치지 않는다")
    void recordsDueHorizons() {
        scenario.refresh("08:00");
        scenario.refresh("08:30");
        assertThat(rounds()).isEmpty();
        scenario.refresh("08:40");
        assertThat(rounds()).containsExactly("08:00 30");
        scenario.run("UPDATE forecast_error SET actual_rent = 99, rent_error = -96");
        scenario.refresh("09:10");
        assertThat(rounds()).containsExactly("08:00 30", "08:00 60", "08:30 30");
        assertThat(rows.texts(
                        "SELECT DISTINCT actual_rent::text FROM forecast_error WHERE horizon_min = 30 AND base_at = '"
                                + at("08:00") + "'"))
                .containsExactly("99");
        assertThat(rows.count("forecast_error")).isEqualTo(9);
    }

    @Test
    @DisplayName("R-PRD-07 실제 건수와 재고를 구간 시작부터 끝(제외)까지 세고 예측에서 실제를 뺀다")
    void comparesWithActual() {
        scenario.refresh("08:00");
        usage("R0", "RENT", "07:59:59");
        usage("R1", "RENT", "08:00:00");
        usage("R2", "RENT", "08:29:59");
        usage("R3", "RENT", "08:30:00");
        usage("R4", "RETURN", "08:10:00");
        usage("R5", "RETURN", "08:20:00");
        stock(1, 11, "07:00");
        stock(2, 7, "08:29:59");
        stock(3, 2, "08:30:00");
        scenario.run("""
                INSERT INTO relocation_done (visit_id, station_id, completed_at, deployed_qty, collected_qty)
                VALUES ('V1', '001-S1', '%s', 4, 1), ('V2', '001-S1', '%s', 9, 0)
                """.formatted(at("08:10"), at("08:30")));
        record("08:40", DONE);

        assertThat(rows.row("SELECT * FROM forecast_error WHERE station_id = '001-S1'"))
                .containsEntry("horizon_min", 30)
                .containsEntry("calc_scope", "ALL")
                .containsEntry("actual_rent", 2)
                .containsEntry("actual_return", 2)
                .containsEntry("actual_stock", 7)
                .containsEntry("truck_net_change", 3)
                .containsEntry("forecast_model_version", "tcn-1");
        assertThat(
                        rows.texts(
                                "SELECT rent_error || ' ' || return_error || ' ' || stock_error FROM forecast_error WHERE station_id = '001-S1'"))
                .containsExactly("1.0000 -1.0000 1.0000");
    }

    @Test
    @DisplayName("R-PRD-07 재고 기록이 없으면 건수만 비교한다(USAGE_ONLY)")
    void comparesUsageOnly() {
        scenario.refresh("08:00");
        record("08:40", DONE);
        assertThat(rows.row("SELECT * FROM forecast_error WHERE station_id = '001-S2'"))
                .containsEntry("calc_scope", "USAGE_ONLY")
                .containsEntry("actual_stock", null)
                .containsEntry("stock_error", null)
                .containsEntry("actual_rent", 0);
    }

    @Test
    @DisplayName("R-PRD-07 구간 안에 마일리지를 지급했거나 끝나지 않은 트럭 작업이 있으면 표시한다")
    void marksInterventions() {
        scenario.mileages = request -> RefreshScenario.mileagesOf(
                request,
                row -> RefreshScenario.mileage(
                        row.stationId(),
                        0,
                        row.stationId().equals(S2) && request.input().baseAt().isEqual(at("08:20")) ? 100 : 0));
        scenario.opsAnswers(() -> List.of(
                RefreshScenario.center("C1", scenario.now(), S1, S2),
                new OpsCenterReport(
                        "C2", scenario.now(), 1L, 1, 0, 0, 0, 15, List.of(RefreshScenario.work(S3, 0, 2)))));
        scenario.refresh("08:00");
        scenario.refresh("08:20");
        scenario.refresh("08:40");
        assertThat(rows.texts("""
                SELECT station_id || ' ' || is_mileage_on || ' ' || is_truck_pending FROM forecast_error
                WHERE base_at = '%s' ORDER BY 1
                """.formatted(at("08:00"))))
                .containsExactly("001-S1 false false", "001-S2 true false", "001-S3 false true");
    }

    @Test
    @DisplayName("F-PRD-05 E14 이벤트가 밀린 회차에는 남기지 않고, 따라잡은 첫 회차가 이른 것부터 이어서 남긴다(D-PRD-44)")
    void postponesWhileLagged() {
        scenario.refresh("08:00");
        scenario.refresh("08:10");
        record("08:50", new EventBacklog(State.RECENT_LEFT, State.DONE));
        record("08:50", new EventBacklog(State.DONE, State.LAGGED));
        assertThat(rounds()).isEmpty();
        record("09:00", DONE);
        assertThat(rounds()).containsExactly("08:00 30", "08:10 30");
    }

    @Test
    @DisplayName("D-PRD-45 다음 회차를 시작하기 1분 전이면 멈추고 다음 회차에 이어서 남긴다")
    void stopsBeforeNextRound() {
        scenario.refresh("08:00");
        scenario.passUntil(at("08:46:30"));
        recordForecastErrors.execute(at("08:40"), DONE);
        assertThat(rounds()).isEmpty();
        scenario.passUntil(at("08:50"));
        recordForecastErrors.execute(at("08:50"), DONE);
        assertThat(rounds()).containsExactly("08:00 30");
    }

    @Test
    @DisplayName("D-PRD-20 기록을 모으기 전의 예측 회차에는 오차를 남기지 않는다")
    void skipsRoundsBeforeCollecting() {
        scenario.refresh("08:00");
        scenario.refresh("08:10");
        scenario.run("UPDATE prediction_state SET collect_started_at = '" + at("08:00:01") + "'");
        record("09:00", DONE);
        assertThat(rounds()).containsExactly("08:10 30");
    }

    @Test
    @DisplayName("F-PRD-05 E4·E9 부르지 않고 끝난 회차도 지난 예측의 오차는 남긴다")
    void recordsInUncalledRound() {
        scenario.refresh("08:00");
        scenario.run("UPDATE station_copy SET status = 'PAUSED'");
        scenario.refresh("08:40");
        assertThat(rounds()).containsExactly("08:00 30");
    }

    @Test
    @DisplayName("F-PRD-05 E14 한 회차의 오차를 남기지 못해도 나머지는 남기고 갱신 결과는 그대로다")
    void continuesAfterFailure() {
        // 오차를 담을 수 없을 만큼 큰 예측값
        scenario.forecasts = request -> RefreshScenario.forecastsOf(
                request, row -> RefreshScenario.forecast(row.stationId(), "0", "0", "-99999999.9999"));
        scenario.refresh("08:00");
        scenario.forecasts = request ->
                RefreshScenario.forecastsOf(request, row -> RefreshScenario.forecast(row.stationId(), "0", "0", "1"));
        stock(1, 1, "07:00");
        scenario.refresh("08:10");
        scenario.refresh("08:50");
        assertThat(rounds()).containsExactly("08:10 30");
        assertThat(rows.texts("SELECT DISTINCT status FROM refresh_call")).containsExactly("SUCCEEDED");

        scenario.run("UPDATE forecast SET expected_stock = 1 WHERE expected_stock < 0");
        scenario.refresh("09:00");
        assertThat(rounds()).containsExactly("08:00 30", "08:10 30");
    }

    @Test
    @DisplayName("F-PRD-05 E14 이벤트를 보기 전에 끝난 회차는 7단계 직전에 한 번 보고, 밀렸으면 남기지 않는다")
    void checksBacklogInUncalledRound() {
        scenario.refresh("08:00");
        scenario.run("UPDATE station_copy SET status = 'PAUSED'");
        scenario.backlog(new EventBacklog(State.LAGGED, State.DONE), DONE);
        scenario.refresh("08:40");
        assertThat(rounds()).isEmpty();
        scenario.refresh("08:50");
        assertThat(rounds()).containsExactly("08:00 30");
    }

    @Test
    @DisplayName("F-PRD-05 7단계 갱신이 뜻밖의 오류로 끝난 회차도 지난 예측의 오차는 남긴다")
    void recordsAfterUnexpectedFailure() {
        scenario.refresh("08:00");
        when(eventBacklog.check(any(), any()))
                .thenThrow(new IllegalStateException("뜻밖의 오류"))
                .thenReturn(DONE);
        scenario.refresh("08:40");
        assertThat(rows.texts("SELECT DISTINCT status FROM refresh_call WHERE base_at = '" + at("08:40") + "'"))
                .containsExactly("RUNNING");
        assertThat(rounds()).containsExactly("08:00 30");
    }
}
