package com.moduta.prediction.application.refresh;

import static com.moduta.prediction.RefreshScenario.BUNDLE;
import static com.moduta.prediction.RefreshScenario.S1;
import static com.moduta.prediction.RefreshScenario.S2;
import static com.moduta.prediction.RefreshScenario.S3;
import static com.moduta.prediction.RefreshScenario.at;
import static com.moduta.prediction.RefreshScenario.failed;
import static com.moduta.prediction.RefreshScenario.forecast;
import static com.moduta.prediction.RefreshScenario.held;
import static com.moduta.prediction.RefreshScenario.mileage;
import static com.moduta.prediction.RefreshScenario.reply;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.event.testing.OutboxEvents.Saved;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.RefreshScenario;
import com.moduta.prediction.application.copy.ApplyTenantStatus;
import com.moduta.prediction.application.port.EventBacklogPort;
import com.moduta.prediction.application.port.PredictionApiPort;
import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.CallReason;
import com.moduta.prediction.domain.refresh.EventBacklog;
import com.moduta.prediction.domain.refresh.EventBacklog.State;
import com.moduta.prediction.domain.refresh.RequestType;
import com.moduta.prediction.domain.refresh.StationInput;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** F-PRD-05 회차와 호출의 흐름, 입력, 수요 예측과 마일리지. 트럭은 {@link RefreshTruckTest}에 있다. */
@PredictionTest
class RefreshForecastsTest {

    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    RefreshScenario scenario;

    @Autowired
    PredictionApiPort api;

    @Autowired
    EventBacklogPort eventBacklog;

    @Autowired
    ApplyTenantStatus applyTenantStatus;

    @Autowired
    MovableClock clock;

    @Autowired
    DataSource dataSource;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Rows rows;

    @BeforeEach
    void reset() {
        scenario.reset();
    }

    private List<String> calls(String base) {
        return rows.texts("""
                SELECT api_type || ' ' || status || coalesce(' ' || reason, '') FROM refresh_call
                WHERE base_at = '%s' ORDER BY api_type
                """.formatted(at(base)));
    }

    private List<String> states() {
        return rows.texts(
                "SELECT api_type || ' ' || coalesce(refresh_status, '-') FROM prediction_api_state ORDER BY api_type");
    }

    private List<Saved> events(String type) {
        return OutboxEvents.ofType(jdbc, type);
    }

    private void stock(String stationId, int seq, int count, String changedAt) {
        scenario.run(
                "INSERT INTO stock_history (station_id, stock_seq, stock_count, changed_at) VALUES ('%s',%d,%d,'%s')"
                        .formatted(stationId, seq, count, at(changedAt)));
        scenario.run("""
                INSERT INTO station_stock (station_id, stock_seq, stock_count, changed_at) VALUES ('%s',%d,%d,'%s')
                ON CONFLICT (station_id) DO UPDATE SET stock_seq = EXCLUDED.stock_seq,
                    stock_count = EXCLUDED.stock_count, changed_at = EXCLUDED.changed_at
                """.formatted(stationId, seq, count, at(changedAt)));
    }

    private void usage(String rentalId, String type, String stationId, String occurredAt) {
        scenario.run(
                "INSERT INTO usage_event (rental_id, usage_type, station_id, occurred_at) VALUES ('%s','%s','%s','%s')"
                        .formatted(rentalId, type, stationId, at(occurredAt)));
    }

    private Map<String, StationInput> sentStations() {
        return scenario.input().stations().stream().collect(Collectors.toMap(StationInput::stationId, row -> row));
    }

    @Test
    @DisplayName("F-PRD-05 1~6단계 세 API를 같은 입력으로 함께 부르고, 예측 기준 시각에 API마다 저장해 이벤트로 보낸다")
    void refreshes() {
        scenario.refresh("08:00");
        scenario.refresh("08:30");

        assertThat(calls("08:30")).containsExactly("FORECAST SUCCEEDED", "MILEAGE SUCCEEDED", "TRUCK SUCCEEDED");
        assertThat(states()).containsExactly("FORECAST FRESH", "MILEAGE FRESH", "TRUCK FRESH");
        assertThat(rows.row("SELECT * FROM refresh_run WHERE base_at = '" + at("08:30") + "'"))
                .containsEntry("status", "FINISHED")
                .containsEntry("input_station_count", 3)
                .containsEntry("omitted_station_count", 0)
                .containsEntry("no_ops_center_count", 0)
                .containsEntry("is_usage_lagged", false);
        assertThat(rows.texts("""
                SELECT to_char(started_at AT TIME ZONE 'Asia/Seoul', 'HH24:MI:SS') || ' ' ||
                       to_char(snapshot_at AT TIME ZONE 'Asia/Seoul', 'HH24:MI:SS') || ' ' ||
                       to_char(finished_at AT TIME ZONE 'Asia/Seoul', 'HH24:MI:SS')
                FROM refresh_run ORDER BY base_at
                """)).containsExactly("07:57:30 07:58:00 08:00:00", "08:27:30 08:28:00 08:30:00");
        assertThat(rows.texts("""
                SELECT station_id || ' ' || horizon_min || ' ' ||
                       to_char(horizon_end_at AT TIME ZONE 'Asia/Seoul', 'HH24:MI') || ' ' || expected_rent || ' ' ||
                       expected_return || ' ' || expected_stock || ' ' || policy || ' ' || forecast_model_version
                FROM forecast WHERE base_at = '%s' AND station_id = '001-S1' ORDER BY horizon_min
                """.formatted(at("08:30"))))
                .containsExactly(
                        "001-S1 30 09:00 3.0000 1.0000 8.0000 TCN tcn-1",
                        "001-S1 60 09:30 3.0000 1.0000 8.0000 TCN tcn-1",
                        "001-S1 120 10:30 3.0000 1.0000 8.0000 TCN tcn-1");
        assertThat(rows.count("forecast")).isEqualTo(18);
        assertThat(events("EV-PRD-01")).hasSize(2);
        assertThat(events("EV-PRD-02")).hasSize(2);
        assertThat(events("EV-PRD-03")).hasSize(2);
        assertThat(events("EV-COM-01")).isEmpty();
    }

    @Test
    @DisplayName("D-PRD-15·40 요청 번호와 정책 순번은 API마다 따로 만들고 묶음 버전은 셋이 같다")
    void assignsRequests() {
        scenario.refresh("08:00");
        scenario.refresh("08:10");

        assertThat(rows.texts("""
                SELECT api_type || ' ' || policy_seq || ' ' || bundle_version || ' ' || coalesce(request_type, '-')
                FROM refresh_call ORDER BY base_at, api_type
                """))
                .containsExactly(
                        "FORECAST 1 bundle-001-01 -",
                        "MILEAGE 1 bundle-001-01 -",
                        "TRUCK 1 bundle-001-01 FULL_PLAN",
                        "FORECAST 2 bundle-001-01 -",
                        "MILEAGE 2 bundle-001-01 -",
                        "TRUCK 2 bundle-001-01 TRUCK_TARGETS");
        assertThat(rows.texts("SELECT DISTINCT request_id FROM refresh_call")).hasSize(6);
        assertThat(scenario.requests.get(ApiType.MILEAGE).requestId())
                .isEqualTo(
                        rows.texts("SELECT request_id FROM refresh_call WHERE api_type = 'MILEAGE' AND policy_seq = 2")
                                .getFirst());
        assertThat(scenario.requests.values())
                .allMatch(request -> request.bundleVersion().equals(BUNDLE));
    }

    @Test
    @DisplayName("F-PRD-05 3단계 재고와 이용 건수를 입력을 모으는 시각 전까지만 센다. 재고 기록이 없으면 0이 아니라 비운다")
    void collectsInput() {
        stock(S1, 1, 7, "08:20");
        stock(S1, 2, 6, "08:27:59");
        stock(S1, 3, 5, "08:28:00");
        stock(S2, 1, 4, "08:28:00");
        stock(S3, 1, 0, "06:00");
        usage("R1", "RENT", S1, "08:18:00");
        usage("R2", "RENT", S1, "08:17:59");
        usage("R3", "RENT", S1, "07:58:00");
        usage("R4", "RENT", S1, "07:28:00");
        usage("R5", "RENT", S1, "07:27:59");
        usage("R6", "RENT", S1, "08:28:00");
        usage("R7", "RETURN", S1, "08:27:59");

        scenario.refresh("08:30");

        assertThat(sentStations().get(S1))
                .isEqualTo(new StationInput(S1, "C1", 20, 6, List.of(1, 3, 4), List.of(1, 1, 1)));
        assertThat(sentStations().get(S2).stockCount()).isNull();
        assertThat(sentStations().get(S3))
                .isEqualTo(new StationInput(S3, "C2", 20, 0, List.of(0, 0, 0), List.of(0, 0, 0)));
        assertThat(scenario.input().snapshotAt()).isEqualTo(at("08:28"));
        assertThat(scenario.input().madeAt()).isEqualTo(at("08:28:05"));
    }

    @Test
    @DisplayName("D-PRD-20 기록을 모으기 전의 구간은 그 자리만 비운다")
    void leavesUncountableWindowsEmpty() {
        scenario.run("UPDATE prediction_state SET collect_started_at = '" + at("07:58:00") + "'");
        usage("R1", "RENT", S1, "08:20:00");
        scenario.refresh("08:30");
        assertThat(sentStations().get(S1).rents()).containsExactly(1, 1, null);

        scenario.run("UPDATE prediction_state SET collect_started_at = '" + at("08:28:01") + "'");
        scenario.refresh("08:40");
        assertThat(sentStations().get(S1).rents()).containsExactly(null, null, null);
    }

    @Test
    @DisplayName("F-PRD-05 3단계 운영 대여소만 넣는다(R-PRD-01)")
    void sendsOperatingOnly() {
        scenario.run("UPDATE station_copy SET status = 'PAUSED' WHERE station_id = '001-S2'");
        scenario.refresh("08:30");
        assertThat(sentStations()).containsOnlyKeys(S1, S3);
    }

    @ParameterizedTest
    @EnumSource(ApiType.class)
    @DisplayName("F-PRD-05 E1 한 API가 실패해도 나머지의 저장과 이벤트는 그대로다(D-PRD-39)")
    void keepsOthers(ApiType failing) {
        scenario.refresh("08:00");
        switch (failing) {
            case FORECAST -> scenario.forecasts = request -> failed(CallReason.API_TIMEOUT);
            case MILEAGE -> scenario.mileages = request -> failed(CallReason.API_TIMEOUT);
            case TRUCK -> scenario.trucks = request -> failed(CallReason.API_TIMEOUT);
        }
        scenario.refresh("08:10");

        assertThat(rows.texts("SELECT api_type FROM refresh_call WHERE status = 'FAILED'"))
                .containsExactly(failing.name());
        assertThat(rows.row("SELECT * FROM refresh_call WHERE status = 'FAILED'"))
                .containsEntry("reason", "API_TIMEOUT")
                .containsEntry("attempt_count", 2)
                .containsEntry("state_after", "DELAYED")
                .containsEntry("is_state_changed", true);
        assertThat(rows.texts("SELECT api_type FROM prediction_api_state WHERE refresh_status = 'DELAYED'"))
                .containsExactly(failing.name());
        assertThat(rows.count("forecast")).isEqualTo(failing == ApiType.FORECAST ? 9 : 18);
        assertThat(events("EV-PRD-01")).hasSize(failing == ApiType.MILEAGE ? 1 : 2);
        assertThat(events("EV-PRD-03")).hasSize(failing == ApiType.TRUCK ? 0 : 2);
        assertThat(rows.texts("SELECT status FROM refresh_run")).containsExactly("FINISHED", "FINISHED");
    }

    @Test
    @DisplayName("F-PRD-05 E1 마일리지가 실패한 10분에는 유효한 정책이 없고 직전 정책을 이어 쓰지 않는다")
    void leavesNoPolicyOnFailure() {
        scenario.refresh("08:30");
        scenario.mileages = request -> failed(CallReason.API_ERROR);
        scenario.refresh("08:40");

        assertThat(events("EV-PRD-01")).hasSize(1);
        assertThat(events("EV-PRD-01").getFirst().payload().get("validUntil").asString())
                .isEqualTo("2026-12-29T08:40:00+09:00");
        assertThat(rows.texts("SELECT DISTINCT base_at::text FROM mileage_policy"))
                .hasSize(1);
        assertThat(rows.row(
                        "SELECT policy_valid_from FROM refresh_call WHERE api_type = 'MILEAGE' AND status = 'FAILED'"))
                .containsEntry("policy_valid_from", null);
    }

    @Test
    @DisplayName("EV-PRD-01 보류와 0P를 나눠 담는다. 담당 센터를 모르는 대여소도 보류로 담는다(D-PRD-41, E9)")
    void publishesMileagePolicy() {
        scenario.station("001-S4", null);
        scenario.mileages = request -> reply(mileage(S1, 0, 100), mileage(S2, 0, 0), held(S3, "MODEL_UNAVAILABLE"));
        scenario.refresh("08:30");

        Saved event = events("EV-PRD-01").getFirst();
        assertThat(event.topic()).isEqualTo("001.prediction.mileage-policy");
        assertThat(event.messageKey()).isEqualTo("001");
        assertThat(event.payload()).isEqualTo(JSON.readTree("""
                {"tenantId":"001","baseAt":"2026-12-29T08:30:00+09:00","policySeq":1,
                 "validFrom":"2026-12-29T08:30:00+09:00","validUntil":"2026-12-29T08:40:00+09:00",
                 "stations":[
                  {"stationId":"001-S1","isHeld":false,"isRentPaid":false,"rentAmount":0,"isReturnPaid":true,"returnAmount":100},
                  {"stationId":"001-S2","isHeld":false,"isRentPaid":false,"rentAmount":0,"isReturnPaid":false,"returnAmount":0},
                  {"stationId":"001-S3","isHeld":true,"isRentPaid":null,"rentAmount":null,"isReturnPaid":null,"returnAmount":null},
                  {"stationId":"001-S4","isHeld":true,"isRentPaid":null,"rentAmount":null,"isReturnPaid":null,"returnAmount":null}]}
                """));
        assertThat(rows.texts("SELECT station_id FROM mileage_policy ORDER BY 1"))
                .containsExactly(S1, S2);
        assertThat(rows.texts("SELECT api_type || station_id || reason FROM refresh_hold"))
                .containsExactly("MILEAGE001-S3MODEL_UNAVAILABLE");
        assertThat(rows.row("SELECT * FROM refresh_call WHERE api_type = 'MILEAGE'"))
                .containsEntry("result_station_count", 2)
                .containsEntry("held_station_count", 1)
                .containsEntry("pay_station_count", 1)
                .containsEntry("is_partial", false);
        assertThat(rows.texts("SELECT stage || reason || station_id FROM refresh_omission"))
                .containsExactly("INPUTNO_CENTER001-S4");
        assertThat(rows.row("SELECT * FROM refresh_run")).containsEntry("omitted_station_count", 1);
    }

    @Test
    @DisplayName("R-PRD-05 응답을 예측 기준 시각 뒤에 받으면 저장한 시각부터 유효하고 소급하지 않는다")
    void startsLateWhenAnswerIsLate() {
        scenario.mileages = request -> {
            scenario.passUntil(at("08:31:10"));
            return reply(mileage(S1, 100, 0));
        };
        scenario.refresh("08:30");

        assertThat(events("EV-PRD-01").getFirst().payload().get("validFrom").asString())
                .isEqualTo("2026-12-29T08:31:10+09:00");
        assertThat(events("EV-PRD-01").getFirst().payload().get("validUntil").asString())
                .isEqualTo("2026-12-29T08:40:00+09:00");
        assertThat(rows.texts("""
                SELECT to_char(policy_valid_from AT TIME ZONE 'Asia/Seoul', 'HH24:MI:SS') FROM refresh_call
                WHERE api_type = 'MILEAGE'
                """)).containsExactly("08:31:10");
    }

    @Test
    @DisplayName("F-PRD-05 5단계 예측 기준 시각에서 10분이 지난 뒤의 응답은 저장하지 않고 미완료로 끝낸다")
    void abandonsWhenPeriodIsOver() {
        scenario.mileages = request -> {
            scenario.passUntil(at("08:40"));
            return reply(mileage(S1, 100, 0));
        };
        scenario.refresh("08:30");

        assertThat(calls("08:30")).contains("MILEAGE FAILED ABANDONED");
        assertThat(rows.count("mileage_policy")).isZero();
        assertThat(events("EV-PRD-01")).isEmpty();
    }

    @Test
    @DisplayName("F-PRD-05 E7 빠졌거나 두 번 왔거나 값이 어긋난 대여소만 빼고 저장한다. 마일리지는 보류로 담는다")
    void dropsBadStations() {
        scenario.station("001-S4", "C2");
        scenario.opsAnswers(() -> List.of(
                RefreshScenario.center("C1", scenario.now(), S1, S2),
                RefreshScenario.center("C2", scenario.now(), S3, "001-S4")));
        scenario.mileages = request -> reply(
                mileage(S1, 100, 0),
                mileage(S2, -1, 0),
                mileage(S3, 100, 0),
                mileage(S3, 200, 0),
                mileage("001-UNKNOWN", 100, 0));
        scenario.forecasts = request ->
                reply(forecast(S1, "0", "0", "-2.5"), forecast(S2, "-0.1", "0", "3"), forecast(S3, "1", "1", "1"));
        scenario.refresh("08:30");

        assertThat(rows.texts("""
                SELECT api_type || ' ' || reason || ' ' || station_id || ' ' || center_id FROM refresh_omission
                WHERE stage = 'RESPONSE' ORDER BY 1
                """))
                .containsExactly(
                        "FORECAST BAD_VALUE 001-S2 C1",
                        "FORECAST NOT_IN_RESPONSE 001-S4 C2",
                        "MILEAGE BAD_VALUE 001-S2 C1",
                        "MILEAGE DUPLICATE 001-S3 C2",
                        "MILEAGE NOT_IN_RESPONSE 001-S4 C2");
        assertThat(rows.texts("SELECT station_id FROM mileage_policy")).containsExactly(S1);
        assertThat(rows.texts("SELECT DISTINCT station_id FROM forecast ORDER BY 1"))
                .containsExactly(S1, S3);
        assertThat(rows.texts("SELECT is_partial::text FROM refresh_call ORDER BY api_type"))
                .containsExactly("true", "true", "false");
        List<String> held = events("EV-PRD-01")
                .getFirst()
                .payload()
                .get("stations")
                .valueStream()
                .filter(row -> row.get("isHeld").asBoolean())
                .map(row -> row.get("stationId").asString())
                .toList();
        assertThat(held).containsExactly(S2, S3, "001-S4");
    }

    @Test
    @DisplayName("R-PRD-06 모든 대여소가 보류면 실패이고 이벤트를 보내지 않는다. 보류 사유는 남긴다")
    void failsWhenAllHeld() {
        scenario.mileages = request -> RefreshScenario.mileagesOf(request, row -> held(row.stationId(), null));
        scenario.refresh("08:30");

        assertThat(calls("08:30")).contains("MILEAGE FAILED NO_RESULT");
        assertThat(events("EV-PRD-01")).isEmpty();
        assertThat(rows.texts("SELECT DISTINCT reason FROM refresh_hold")).containsExactly("NO_REASON");
        assertThat(rows.row("SELECT * FROM refresh_call WHERE api_type = 'MILEAGE'"))
                .containsEntry("held_station_count", 3)
                .containsEntry("result_station_count", 0);
    }

    @Test
    @DisplayName("F-PRD-05 E2 마지막 성공에서 30분이 지나면 중단으로 두고 API를 모아 경보를 한 번만 보낸다. 돌아오면 복구를 보낸다")
    void alertsOnceWhenStopped() {
        scenario.refresh("08:00");
        scenario.mileages = request -> failed(CallReason.API_ERROR);
        scenario.trucks = request -> failed(CallReason.API_TIMEOUT);
        scenario.refresh("08:10");
        scenario.refresh("08:20");
        assertThat(events("EV-COM-01")).isEmpty();
        scenario.refresh("08:30");
        assertThat(states()).containsExactly("FORECAST FRESH", "MILEAGE STOPPED", "TRUCK STOPPED");
        scenario.refresh("08:40");

        assertThat(events("EV-COM-01")).hasSize(1);
        Saved stopped = events("EV-COM-01").getFirst();
        assertThat(stopped.topic()).isEqualTo("001.prediction.ops-alert-requested");
        assertThat(stopped.messageKey())
                .isEqualTo(stopped.payload().get("causeId").asString());
        assertThat(stopped.payload()).isEqualTo(JSON.readTree("""
                {"alertType":"PRD_REFRESH_STOPPED","target":"ROOT","occurredAt":"2026-12-29T08:30:00+09:00",
                 "validUntil":"2026-12-30T08:30:00+09:00","priority":"URGENT","causeId":"%s",
                 "businessId":"2026-12-29T08:30:00+09:00",
                 "params":{"tenantId":"001","apis":[
                   {"api":"MILEAGE","lastSuccessBaseAt":"2026-12-29T08:00:00+09:00","reason":"API_ERROR"},
                   {"api":"TRUCK","lastSuccessBaseAt":"2026-12-29T08:00:00+09:00","reason":"API_TIMEOUT"}]}}
                """.formatted(stopped.messageKey())));

        scenario.mileages = request -> reply(mileage(S1, 100, 0));
        scenario.refresh("08:50");
        scenario.refresh("09:00");
        assertThat(events("EV-COM-01")).hasSize(2);
        assertThat(events("EV-COM-01").getLast().payload().get("alertType").asString())
                .isEqualTo("PRD_REFRESH_RECOVERED");
        assertThat(events("EV-COM-01").getLast().payload().get("priority").asString())
                .isEqualTo("NORMAL");
        assertThat(events("EV-COM-01").getLast().payload().get("params").get("apis"))
                .isEqualTo(
                        JSON.readTree("[{\"api\":\"MILEAGE\",\"lastSuccessBaseAt\":\"2026-12-29T08:50:00+09:00\"}]"));
        assertThat(states()).containsExactly("FORECAST FRESH", "MILEAGE FRESH", "TRUCK STOPPED");
    }

    @Test
    @DisplayName("D-PRD-36 한 번도 성공하지 못한 API는 상태 없이, 첫 실패에서 30분이 지나면 '첫 예측 실패'를 한 번 보낸다")
    void alertsFirstFailure() {
        scenario.forecasts = request -> failed(CallReason.BAD_RESPONSE);
        for (String base : List.of("09:10", "09:20", "09:30")) {
            scenario.refresh(base);
        }
        assertThat(events("EV-COM-01")).isEmpty();
        assertThat(states()).contains("FORECAST -");
        scenario.refresh("09:40");
        scenario.refresh("09:50");

        assertThat(events("EV-COM-01")).hasSize(1);
        assertThat(events("EV-COM-01").getFirst().payload().get("alertType").asString())
                .isEqualTo("PRD_FIRST_REFRESH_FAILED");
        assertThat(events("EV-COM-01").getFirst().payload().get("params").get("apis"))
                .isEqualTo(
                        JSON.readTree(
                                "[{\"api\":\"FORECAST\",\"firstFailedBaseAt\":\"2026-12-29T09:10:00+09:00\",\"reason\":\"BAD_RESPONSE\"}]"));
        assertThat(states()).contains("FORECAST -");
    }

    @Test
    @DisplayName("F-PRD-05 E3 이미 잡힌 회차면 부르지 않고 끝낸다")
    void skipsTakenRound() {
        scenario.refresh("08:30");
        scenario.refresh("08:30");
        verify(api, times(1)).forecast(any());
        assertThat(rows.count("refresh_run")).isEqualTo(1);
    }

    @Test
    @DisplayName("F-PRD-05 E3·E10 앞 회차에서 진행 중인 호출만 미완료로 닫고 이번 회차는 그대로 한다. 저장한 호출은 성공으로 남긴다")
    void closesPreviousRound() {
        scenario.refresh("08:00");
        scenario.run("INSERT INTO refresh_run (base_at, started_at) VALUES ('%s', '%s')"
                .formatted(at("08:10"), at("08:07:30")));
        scenario.run("""
                INSERT INTO refresh_call (base_at, api_type, status, request_id, policy_seq, bundle_version, attempt_count,
                    response_ms, result_station_count, finished_at)
                VALUES ('%s', 'FORECAST', 'SUCCEEDED', 'REQ', 99, 'B', 1, 10, 3, '%s')
                """.formatted(at("08:10"), at("08:10")));
        scenario.run("INSERT INTO refresh_call (base_at, api_type) VALUES ('%1$s', 'MILEAGE'), ('%1$s', 'TRUCK')"
                .formatted(at("08:10")));
        scenario.refresh("08:20");

        assertThat(calls("08:10"))
                .containsExactly("FORECAST SUCCEEDED", "MILEAGE FAILED ABANDONED", "TRUCK FAILED ABANDONED");
        assertThat(calls("08:20")).containsExactly("FORECAST SUCCEEDED", "MILEAGE SUCCEEDED", "TRUCK SUCCEEDED");
        assertThat(rows.texts("SELECT DISTINCT status FROM refresh_run")).containsExactly("FINISHED");
        assertThat(rows.texts("SELECT state_after FROM refresh_call WHERE reason = 'ABANDONED'"))
                .containsExactly("DELAYED", "DELAYED");
    }

    @Test
    @DisplayName("ERD 3.9 세 호출이 끝난 뒤 회차를 닫기 전에 꺼졌어도 다음 회차가 닫으며 경보를 보낸다")
    void closesFinishedCallsWithAlert() {
        scenario.refresh("08:00");
        scenario.mileages = request -> failed(CallReason.API_ERROR);
        scenario.refresh("08:10");
        scenario.refresh("08:20");
        scenario.refresh("08:30");
        scenario.run("DELETE FROM outbox_event");
        scenario.run(
                "UPDATE refresh_run SET status = 'RUNNING', finished_at = NULL WHERE base_at = '" + at("08:30") + "'");
        scenario.refresh("08:40");
        assertThat(events("EV-COM-01")).hasSize(1);
        assertThat(events("EV-COM-01").getFirst().payload().get("businessId").asString())
                .isEqualTo("2026-12-29T08:30:00+09:00");
    }

    @ParameterizedTest
    @ValueSource(strings = {"READY", "ENDED"})
    @DisplayName("F-PRD-05 1단계 대상이 아닌 지자체는 호출 없이 건너뜀으로 남기고, 앞 회차는 닫는다")
    void skipsTenant(String status) {
        scenario.run("INSERT INTO refresh_run (base_at, started_at) VALUES ('%s', '%s')"
                .formatted(at("08:20"), at("08:17:30")));
        scenario.run("INSERT INTO refresh_call (base_at, api_type) VALUES ('" + at("08:20") + "', 'MILEAGE')");
        applyTenantStatus.execute(PredictionTestConfig.tenant(2, status));
        scenario.refresh("08:30");

        verify(api, never()).findBundleVersion();
        assertThat(rows.row("SELECT * FROM refresh_run WHERE base_at = '" + at("08:30") + "'"))
                .containsEntry("status", "SKIPPED")
                .containsEntry("reason", "TENANT_NOT_TARGET");
        assertThat(calls("08:30")).isEmpty();
        assertThat(calls("08:20")).containsExactly("MILEAGE FAILED ABANDONED");
    }

    @Test
    @DisplayName("R-PRD-01 운영 중지인 지자체는 갱신하고, 상태를 아직 모르면 건너뛴다")
    void refreshesPausedTenant() {
        applyTenantStatus.execute(PredictionTestConfig.tenant(2, "PAUSED"));
        scenario.refresh("08:30");
        assertThat(calls("08:30")).contains("MILEAGE SUCCEEDED");

        scenario.run("DELETE FROM tenant_snapshot");
        scenario.refresh("08:40");
        assertThat(rows.texts("SELECT status FROM refresh_run ORDER BY base_at"))
                .containsExactly("FINISHED", "SKIPPED");
    }

    @Test
    @DisplayName("F-PRD-05 E4 대상 대여소가 없으면 부르지 않고 성공으로 남긴다. 이벤트는 없다")
    void succeedsWithoutTarget() {
        scenario.run("UPDATE station_copy SET status = 'CLOSED'");
        scenario.refresh("08:30");

        assertThat(calls("08:30"))
                .containsExactly(
                        "FORECAST SUCCEEDED NO_TARGET_STATION",
                        "MILEAGE SUCCEEDED NO_TARGET_STATION",
                        "TRUCK SUCCEEDED NO_TARGET_STATION");
        verify(api, never()).mileage(any());
        assertThat(rows.count("outbox_event")).isZero();
        assertThat(rows.texts("SELECT status FROM refresh_run")).containsExactly("FINISHED");
    }

    @Test
    @DisplayName("F-PRD-05 E9 담당 센터를 아는 대여소가 하나도 없으면 부르지 않고 실패로 남긴다")
    void failsWithoutCenter() {
        scenario.run("UPDATE station_copy SET center_id = NULL");
        scenario.opsAnswers(List::of);
        scenario.refresh("08:30");

        assertThat(calls("08:30"))
                .containsExactly("FORECAST FAILED NO_CENTER", "MILEAGE FAILED NO_CENTER", "TRUCK FAILED NO_CENTER");
        verify(api, never()).mileage(any());
        assertThat(rows.texts("SELECT reason || station_id FROM refresh_omission ORDER BY 1"))
                .containsExactly("NO_CENTER001-S1", "NO_CENTER001-S2", "NO_CENTER001-S3");
        assertThat(rows.row("SELECT * FROM refresh_run"))
                .containsEntry("input_station_count", 0)
                .containsEntry("omitted_station_count", 3);
    }

    @Test
    @DisplayName("F-PRD-05 E11 묶음 버전을 두 번 물어도 받지 못하면 부르지 않고 실패로 남긴다")
    void failsWithoutBundle() {
        when(api.findBundleVersion()).thenReturn(Optional.empty());
        scenario.refresh("08:30");

        verify(api, times(2)).findBundleVersion();
        verify(api, never()).mileage(any());
        assertThat(calls("08:30"))
                .containsExactly("FORECAST FAILED NO_BUNDLE", "MILEAGE FAILED NO_BUNDLE", "TRUCK FAILED NO_BUNDLE");
        assertThat(rows.texts("SELECT request_id FROM refresh_call")).containsOnlyNulls();
    }

    @Test
    @DisplayName("D-PRD-40 처음에 받지 못한 묶음 버전을 부르기 직전에 받으면 그대로 부른다")
    void asksBundleAgain() {
        when(api.findBundleVersion()).thenReturn(Optional.empty(), Optional.of("bundle-late"));
        scenario.refresh("08:30");
        assertThat(rows.texts("SELECT DISTINCT bundle_version FROM refresh_call"))
                .containsExactly("bundle-late");
        assertThat(calls("08:30")).contains("MILEAGE SUCCEEDED");
    }

    @Test
    @DisplayName("F-PRD-05 E13 20초를 기다려도 재고 이벤트가 밀렸으면 부르지 않고 세 호출을 실패로 남긴다")
    void failsWhenStockLagged() {
        scenario.backlog(new EventBacklog(State.LAGGED, State.DONE));
        scenario.refresh("08:30");

        assertThat(calls("08:30"))
                .containsExactly(
                        "FORECAST FAILED STOCK_LAGGED", "MILEAGE FAILED STOCK_LAGGED", "TRUCK FAILED STOCK_LAGGED");
        verify(api, never()).mileage(any());
        // 08:28:05부터 5초마다 08:28:25까지
        verify(eventBacklog, times(5))
                .check(
                        at("08:28").withOffsetSameInstant(java.time.ZoneOffset.UTC),
                        at("08:27:30").withOffsetSameInstant(java.time.ZoneOffset.UTC));
        assertThat(clock.instant()).isEqualTo(at("08:28:25").toInstant());
        assertThat(rows.count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-PRD-05 E13 기다리는 동안 따라잡으면 바로 부른다. 그때까지 받은 재고를 쓴다")
    void callsAfterCatchingUp() {
        scenario.backlog(new EventBacklog(State.LAGGED, State.LAGGED), new EventBacklog(State.DONE, State.DONE));
        scenario.refresh("08:30");
        assertThat(scenario.input().madeAt()).isEqualTo(at("08:28:10"));
        assertThat(scenario.input().isUsageLagged()).isFalse();
        assertThat(calls("08:30")).contains("MILEAGE SUCCEEDED");
    }

    @Test
    @DisplayName("D-PRD-27 이용 이벤트만 밀렸으면 이용 건수를 모두 비우고 부른다. 마지막 30초 것만 남았으면 비우지 않는다")
    void emptiesUsageWhenLagged() {
        stock(S1, 1, 7, "08:20");
        usage("R1", "RENT", S1, "08:20:00");
        scenario.backlog(new EventBacklog(State.RECENT_LEFT, State.LAGGED));
        scenario.refresh("08:30");
        assertThat(sentStations().get(S1).rents()).containsExactly(null, null, null);
        assertThat(sentStations().get(S1).returns()).containsExactly(null, null, null);
        assertThat(sentStations().get(S1).stockCount()).isEqualTo(7);
        assertThat(rows.row("SELECT * FROM refresh_run")).containsEntry("is_usage_lagged", true);

        scenario.backlog(new EventBacklog(State.RECENT_LEFT, State.RECENT_LEFT));
        scenario.refresh("08:40");
        assertThat(sentStations().get(S1).rents()).containsExactly(0, 1, 1);
    }

    @Test
    @DisplayName("F-PRD-05 회차를 끝내면 빌린 DB 연결을 모두 돌려준다")
    void returnsConnections() {
        scenario.refresh("08:00");
        scenario.refresh("08:10");
        assertThat(((HikariDataSource) dataSource).getHikariPoolMXBean().getActiveConnections())
                .isZero();
    }

    @Test
    @DisplayName("F-PRD-05 1단계 늦게 시작한 회차도 같은 기준 시각을 맡고, 기준 시각이 지났으면 기다리지 않고 저장한다")
    void startsLate() {
        clock.moveTo(at("08:28:40").toZonedDateTime());
        scenario.passUntil(at("08:28:40"));
        refreshAt("08:28:40");
        assertThat(calls("08:30")).contains("MILEAGE SUCCEEDED");
        assertThat(scenario.input().snapshotAt()).isEqualTo(at("08:28"));
        assertThat(scenario.input().requestType()).isEqualTo(RequestType.FULL_PLAN);
    }

    private void refreshAt(String time) {
        scenario.refresh(at(time).plus(Duration.ofSeconds(150)).toLocalTime().toString());
    }
}
