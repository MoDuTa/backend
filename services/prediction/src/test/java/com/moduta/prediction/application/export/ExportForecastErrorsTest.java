package com.moduta.prediction.application.export;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.prediction.PredictionTest;
import com.moduta.prediction.PredictionTestConfig.Rows;
import com.moduta.prediction.application.port.ExportStoragePort;
import com.moduta.prediction.application.port.FieldOpsPort;
import com.moduta.prediction.application.port.StationNumberPort;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import tools.jackson.databind.json.JsonMapper;

/** F-PRD-08 1·2·4단계: 예측 오차 자료, 실패한 날짜, 경보, 두 pod */
@PredictionTest
@Import(ExportScenario.class)
class ExportForecastErrorsTest {

    private static final JsonMapper JSON = new JsonMapper();
    private static final String HEADER = "tenantId,stationId,baseTime,horizonMinutes,forecastVersion,predictedRental,"
            + "actualRental,predictedReturn,actualReturn,predictedInventory,actualInventory,truckNetChange,"
            + "mileageApplied,actualAvailable\n";

    @Autowired
    ExportScenario scenario;

    @Autowired
    ExportAiFiles exportAiFiles;

    @Autowired
    Rows rows;

    @BeforeEach
    void reset(
            @Autowired ExportStoragePort storage,
            @Autowired FieldOpsPort fieldOps,
            @Autowired StationNumberPort stationNumbers) {
        scenario.reset(storage, fieldOps, stationNumbers);
    }

    private static String key(String date) {
        return "forecast-errors/001/" + date + ".csv";
    }

    private void forecast(String baseAt, String stationId, int horizonMin, String rent, String giveback, String stock) {
        rows.run("INSERT INTO refresh_run (base_at, started_at) VALUES ('" + baseAt + "', '" + baseAt
                + "') ON CONFLICT DO NOTHING");
        rows.run("INSERT INTO forecast (base_at, station_id, horizon_min, horizon_end_at, expected_rent,"
                + " expected_return, expected_stock, policy, forecast_model_version) VALUES ('" + baseAt + "', '"
                + stationId + "', " + horizonMin + ", '" + baseAt + "'::timestamptz + interval '" + horizonMin
                + " minutes', " + rent + ", " + giveback + ", " + stock + ", 'TCN', 'fc-1')");
    }

    private void error(String baseAt, String stationId, int horizonMin, String values) {
        rows.run("INSERT INTO forecast_error (base_at, station_id, horizon_min, forecast_model_version, evaluated_at,"
                + " rent_error, return_error, calc_scope, actual_rent, actual_return, actual_stock, stock_error,"
                + " truck_net_change, is_mileage_on, is_truck_pending) VALUES ('" + baseAt + "', '" + stationId + "', "
                + horizonMin + ", 'fc-1', now(), 0, 0, " + values + ", false)");
    }

    @Test
    @DisplayName("F-PRD-08 2단계 전날의 예측값마다 실제 값을 이어 회차·대여소·구간 순으로 적는다. 오차가 없으면 다섯 칸을 비운다")
    void writesForecastsWithActuals() {
        forecast("2026-12-29T00:00:00+09:00", "001-S1", 30, "1", "1", "1");
        forecast("2026-12-28T23:50:00+09:00", "001-S1", 30, "0", "0.5", "12");
        forecast("2026-12-28T00:00:00+09:00", "001-S2", 30, "2.5", "0", "10");
        forecast("2026-12-28T00:00:00+09:00", "001-S1", 60, "8.1", "3.4", "-1.7");
        forecast("2026-12-28T00:00:00+09:00", "001-S1", 30, "4.25", "1.5", "0.25");
        forecast("2026-12-27T23:50:00+09:00", "001-S1", 30, "1", "1", "1");
        error("2026-12-28T00:00:00+09:00", "001-S1", 30, "'ALL', 5, 1, 4, 0, 4, true");
        error("2026-12-28T00:00:00+09:00", "001-S2", 30, "'USAGE_ONLY', 0, 2, NULL, NULL, -3, false");

        exportAiFiles.execute();

        assertThat(scenario.content(key("2026-12-28"))).isEqualTo(HEADER + """
                001,001-S1,2026-12-28T00:00:00+09:00,30,fc-1,4.25,5,1.5,1,0.25,4,4,true,true
                001,001-S1,2026-12-28T00:00:00+09:00,60,fc-1,8.1,,3.4,,-1.7,,,,false
                001,001-S2,2026-12-28T00:00:00+09:00,30,fc-1,2.5,0,0,2,10,,-3,false,true
                001,001-S1,2026-12-28T23:50:00+09:00,30,fc-1,0,,0.5,,12,,,,false
                """);
        assertThat(scenario.runs()).contains("FORECAST_ERROR 12-28 SUCCEEDED 1 4 " + key("2026-12-28"));
    }

    @Test
    @DisplayName("F-PRD-08 E2 전날 예측값이 하나도 없으면 머리줄만 올리고 성공으로 남긴다")
    void writesHeaderOnly() {
        exportAiFiles.execute();

        assertThat(scenario.content(key("2026-12-28"))).isEqualTo(HEADER);
        assertThat(scenario.runs()).contains("FORECAST_ERROR 12-28 SUCCEEDED 1 0 " + key("2026-12-28"));
    }

    @Test
    @DisplayName("F-PRD-08 E1 한 자료를 올리지 못해도 다른 자료는 올리고, 못 올린 예측 오차 자료는 다음 날 오래된 날짜부터 다시 만든다")
    void retriesFailedDates() {
        scenario.station("001-S1", "가", "OPERATING");
        scenario.run("FORECAST_ERROR", "2026-12-26", "SUCCEEDED");
        scenario.run("FORECAST_ERROR", "2026-12-27", "FAILED");
        scenario.isBroken = key -> key.startsWith("forecast-errors/");
        exportAiFiles.execute();
        assertThat(scenario.keys()).containsExactly("stations/001/2026-12-29.csv");
        assertThat(scenario.runs()).contains("FORECAST_ERROR 12-27 FAILED 2", "FORECAST_ERROR 12-28 FAILED 1");

        scenario.at("2026-12-30T03:00:00+09:00");
        scenario.uploads.clear();
        scenario.isBroken = key -> key.startsWith("stations/");
        exportAiFiles.execute();
        assertThat(scenario.keys()).containsExactly(key("2026-12-27"), key("2026-12-28"), key("2026-12-29"));
        assertThat(scenario.runs())
                .contains(
                        "FORECAST_ERROR 12-27 SUCCEEDED 3 0 " + key("2026-12-27"),
                        "FORECAST_ERROR 12-28 SUCCEEDED 2 0 " + key("2026-12-28"));
    }

    @Test
    @DisplayName("F-PRD-08 1단계 7일 전까지의 실패한 날짜만 다시 만든다")
    void retriesRecentDates() {
        scenario.run("FORECAST_ERROR", "2026-12-21", "FAILED");
        scenario.run("FORECAST_ERROR", "2026-12-22", "FAILED");

        exportAiFiles.execute();

        assertThat(scenario.keys()).containsExactly(key("2026-12-22"), key("2026-12-28"));
    }

    @Test
    @DisplayName("F-PRD-08 E5 실행하지 못해 기록이 없는 날짜도 실패한 날짜와 함께 오래된 것부터 만들고, 만든 뒤에는 다시 만들지 않는다")
    void makesMissingDates() {
        scenario.forget("FORECAST_ERROR", "2026-12-25");
        scenario.run("FORECAST_ERROR", "2026-12-26", "FAILED");
        scenario.forget("FORECAST_ERROR", "2026-12-27");
        forecast("2026-12-25T09:00:00+09:00", "001-S1", 30, "1", "2", "3");

        exportAiFiles.execute();

        assertThat(scenario.keys())
                .containsExactly(key("2026-12-25"), key("2026-12-26"), key("2026-12-27"), key("2026-12-28"));
        assertThat(scenario.content(key("2026-12-25")))
                .isEqualTo(HEADER + "001,001-S1,2026-12-25T09:00:00+09:00,30,fc-1,1,,2,,3,,,,false\n");
        assertThat(scenario.runs())
                .contains(
                        "FORECAST_ERROR 12-25 SUCCEEDED 1 1 " + key("2026-12-25"),
                        "FORECAST_ERROR 12-26 SUCCEEDED 2 0 " + key("2026-12-26"),
                        "FORECAST_ERROR 12-27 SUCCEEDED 1 0 " + key("2026-12-27"));

        scenario.uploads.clear();
        scenario.at("2026-12-30T03:00:00+09:00");
        exportAiFiles.execute();
        assertThat(scenario.keys()).containsExactly(key("2026-12-29"));
    }

    @Test
    @DisplayName("F-PRD-08 E5 처음 켠 날에는 지난 7일 치를 만들고, 대여소 기준정보는 지난 날짜를 만들지 않는다")
    void makesPastWeekAtFirst() {
        rows.run("DELETE FROM export_run");
        scenario.station("001-S1", "가", "OPERATING");

        exportAiFiles.execute();

        assertThat(scenario.keys())
                .containsExactly(
                        "stations/001/2026-12-29.csv",
                        key("2026-12-22"),
                        key("2026-12-23"),
                        key("2026-12-24"),
                        key("2026-12-25"),
                        key("2026-12-26"),
                        key("2026-12-27"),
                        key("2026-12-28"));
    }

    @Test
    @DisplayName("F-PRD-08 E5 D-PRD-36 실행하지 못한 전날 치와 이번 치가 모두 실패하면 경보를 보내고, 전날 치만 실패하면 보내지 않는다")
    void alertsWhenMissingDateFailsToo() {
        scenario.forget("FORECAST_ERROR", "2026-12-27");
        scenario.isBroken = key -> key.equals(key("2026-12-27"));
        exportAiFiles.execute();
        assertThat(scenario.runs()).contains("FORECAST_ERROR 12-27 FAILED 1");
        assertThat(scenario.alerts()).isEmpty();

        scenario.forget("FORECAST_ERROR", "2026-12-27");
        scenario.forget("FORECAST_ERROR", "2026-12-28");
        scenario.isBroken = key -> true;
        exportAiFiles.execute();
        assertThat(scenario.alertIds()).containsExactly("FORECAST_ERROR:2026-12-28");
    }

    @Test
    @DisplayName("F-PRD-08 1단계 이번 날짜가 이미 잡혀 있으면 그 자료는 지난 날짜까지 건너뛴다")
    void skipsTakenDates() {
        scenario.station("001-S1", "가", "OPERATING");
        scenario.isBroken = key -> true;
        exportAiFiles.execute();
        scenario.run("FORECAST_ERROR", "2026-12-27", "FAILED");
        scenario.isBroken = key -> false;

        exportAiFiles.execute();

        assertThat(scenario.uploads).isEmpty();
        assertThat(scenario.runs())
                .containsExactly(
                        "FORECAST_ERROR 12-27 FAILED 1",
                        "FORECAST_ERROR 12-28 FAILED 1",
                        "STATION_MASTER 12-29 FAILED 1");
    }

    @Test
    @DisplayName("F-PRD-08 E1 D-PRD-36 이틀 이어 실패하면 자료마다 하루 한 번 경보를 보내고, 하루만 실패하면 보내지 않는다")
    void alertsOnSecondFailure() {
        scenario.station("001-S1", "가", "OPERATING");
        scenario.isBroken = key -> true;
        exportAiFiles.execute();
        assertThat(scenario.alerts()).isEmpty();

        scenario.at("2026-12-30T03:00:00+09:00");
        exportAiFiles.execute();
        assertThat(scenario.alertIds()).containsExactly("STATION_MASTER:2026-12-30", "FORECAST_ERROR:2026-12-29");
        var alert = scenario.alerts().getFirst();
        assertThat(alert.topic()).isEqualTo("001.prediction.ops-alert-requested");
        assertThat(alert.payload()).isEqualTo(JSON.readTree("""
                {"alertType":"PRD_EXPORT_FAILED","target":"ROOT","occurredAt":"2026-12-30T03:00:00+09:00",
                 "validUntil":"2026-12-31T03:00:00+09:00","priority":"NORMAL","causeId":"%s",
                 "businessId":"STATION_MASTER:2026-12-30",
                 "params":{"tenantId":"001","exportType":"STATION_MASTER","targetDate":"2026-12-30"}}
                """.formatted(alert.messageKey())));

        scenario.at("2026-12-31T03:00:00+09:00");
        exportAiFiles.execute();
        assertThat(scenario.alertIds()).hasSize(4).endsWith("STATION_MASTER:2026-12-31", "FORECAST_ERROR:2026-12-30");
    }

    @Test
    @DisplayName("F-PRD-08 E1 전날 치를 다시 만들어 성공했으면 이번에 실패해도 경보를 보내지 않는다")
    void skipsAlertAfterRecovery() {
        scenario.run("FORECAST_ERROR", "2026-12-27", "FAILED");
        scenario.isBroken = key -> key.equals(key("2026-12-28"));

        exportAiFiles.execute();

        assertThat(scenario.runs())
                .contains("FORECAST_ERROR 12-27 SUCCEEDED 2 0 " + key("2026-12-27"), "FORECAST_ERROR 12-28 FAILED 1");
        assertThat(scenario.alerts()).isEmpty();
    }

    @Test
    @DisplayName("F-PRD-08 E1 끝나지 않은 채 남은 날짜는 실패로 닫으며 경보를 보내고, 예측 오차 자료만 다시 만든다. 이번 것도 실패하면 더 보내지 않는다")
    void closesUnfinishedRuns() {
        scenario.station("001-S1", "가", "OPERATING");
        for (String type : new String[] {"STATION_MASTER", "FORECAST_ERROR"}) {
            scenario.run(type, "2026-12-26", "FAILED");
            scenario.run(type, "2026-12-27", "RUNNING");
        }
        scenario.run("STATION_MASTER", "2026-12-28", "RUNNING");
        scenario.isBroken = key -> !key.equals(key("2026-12-27"));

        exportAiFiles.execute();

        assertThat(scenario.runs())
                .containsExactly(
                        "FORECAST_ERROR 12-26 FAILED 2",
                        "FORECAST_ERROR 12-27 SUCCEEDED 2 0 " + key("2026-12-27"),
                        "FORECAST_ERROR 12-28 FAILED 1",
                        "STATION_MASTER 12-26 FAILED 1",
                        "STATION_MASTER 12-27 FAILED 1",
                        "STATION_MASTER 12-28 FAILED 1",
                        "STATION_MASTER 12-29 FAILED 1");
        assertThat(scenario.alertIds()).containsExactly("STATION_MASTER:2026-12-27", "FORECAST_ERROR:2026-12-27");
    }

    @RepeatedTest(3)
    @DisplayName("F-PRD-08 1단계 두 pod가 함께 내보내도 자료와 날짜마다 한 번만 만들고 경보도 한 번만 보낸다")
    void exportsOnceTogether() {
        scenario.station("001-S1", "가", "OPERATING");
        scenario.run("STATION_MASTER", "2026-12-28", "FAILED");
        scenario.forget("FORECAST_ERROR", "2026-12-25");
        scenario.run("FORECAST_ERROR", "2026-12-26", "FAILED");
        scenario.run("FORECAST_ERROR", "2026-12-27", "FAILED");
        scenario.isBroken = key -> !key.equals(key("2026-12-26"));

        assertThat(ConcurrentCalls.twice(() -> {
                    exportAiFiles.execute();
                    return true;
                }))
                .extracting(Outcome::error)
                .containsOnlyNulls();

        assertThat(scenario.attempts)
                .containsExactlyInAnyOrder(
                        "stations/001/2026-12-29.csv",
                        key("2026-12-25"),
                        key("2026-12-26"),
                        key("2026-12-27"),
                        key("2026-12-28"));
        assertThat(scenario.runs())
                .containsExactly(
                        "FORECAST_ERROR 12-25 FAILED 1",
                        "FORECAST_ERROR 12-26 SUCCEEDED 2 0 " + key("2026-12-26"),
                        "FORECAST_ERROR 12-27 FAILED 2",
                        "FORECAST_ERROR 12-28 FAILED 1",
                        "STATION_MASTER 12-28 FAILED 1",
                        "STATION_MASTER 12-29 FAILED 1");
        assertThat(scenario.alertIds())
                .containsExactlyInAnyOrder("STATION_MASTER:2026-12-29", "FORECAST_ERROR:2026-12-28");
    }
}
