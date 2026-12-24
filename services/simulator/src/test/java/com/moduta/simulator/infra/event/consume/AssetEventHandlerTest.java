package com.moduta.simulator.infra.event.consume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.common.testsupport.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;

@IntegrationTest
@SpringBootTest
class AssetEventHandlerTest {

    /** Bike API 명세서 EV-BIK-01의 예시 */
    private static final String BIKE_CHANGED = """
            {"bikeNo":"001-000123","tenantId":"001","bikeVersion":4,"operationStatus":"INSPECTION",
             "currentPublicKey":"11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=",
             "previousPublicKey":"PUAXw+hDiVqStwqnTRt+vJyYLM8uxJaMwM1V8Sr0Zgw=",
             "previousKeyExpiresAt":"2026-12-19T14:00:00+09:00",
             "reasons":[{"reasonType":"BREAKDOWN_REPORT","basisId":null,"appliedSeq":3,"active":true}]}""";

    /** Station API 명세서 EV-STN-01의 예시 */
    private static final String STATION_CHANGED = """
            {"tenantId":"001","stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","stationVersion":7,
             "stationName":"가람역","changedAt":"2026-12-18T10:00:00+09:00","districtCode":"11110",
             "adminDongCode":"1111051500","latitude":37.5665,"longitude":126.978,"rackCount":12,
             "status":"OPERATING","beaconIds":["001-B017"]}""";

    @Autowired
    BikeAssetChangedHandler bikeHandler;

    @Autowired
    StationChangedHandler stationHandler;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("EV-BIK-01 bike 명세서의 예시를 자전거 사본에 반영하고, 두 번 와도 결과가 같다")
    void copiesBike() {
        EventEnvelope event = EventEnvelopes.of("EV-BIK-01", "001", BIKE_CHANGED);

        bikeHandler.handle(event);
        bikeHandler.handle(event);

        assertThat(jdbc.sql("SELECT * FROM bike_copy").query().singleRow())
                .containsEntry("bike_no", "001-000123")
                .containsEntry("tenant_id", "001")
                .containsEntry("bike_version", 4L);
    }

    @Test
    @DisplayName("EV-STN-01 station 명세서의 예시를 대여소 사본과 가상 비콘에 반영한다")
    void copiesStation() {
        stationHandler.handle(EventEnvelopes.of("EV-STN-01", "001", STATION_CHANGED));

        assertThat(jdbc.sql("SELECT * FROM station_copy").query().singleRow())
                .containsEntry("station_id", "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001")
                .containsEntry("capacity", 12)
                .containsEntry("station_version", 7L);
        assertThat(jdbc.sql("SELECT beacon_id FROM virtual_beacon")
                        .query(String.class)
                        .single())
                .isEqualTo("001-B017");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "tenantId":"001"         | "tenantId":"002"
                    "bikeNo":"001-000123"    | "bikeNo":"002-000123"
                    "bikeNo":"001-000123"    | "bikeNo":null
                    "bikeVersion":4          | "bikeVersion":0
                    "currentPublicKey":"11q  | "currentPublicKey":"1
                    """)
    @DisplayName("EV-BIK-01 봉투와 지자체가 다르거나 계약과 다른 값이면 반영하지 않고 읽을 수 없는 이벤트로 넘긴다")
    void rejectsWrongBike(String from, String to) {
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() ->
                        bikeHandler.handle(EventEnvelopes.of("EV-BIK-01", "001", BIKE_CHANGED.replace(from, to))));

        assertThat(count("bike_copy")).isZero();
        assertThat(count("copy_sync")).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "tenantId":"001"         | "tenantId":"002"
                    "stationId":"001-        | "stationId":"002-
                    "stationVersion":7       | "stationVersion":0
                    "latitude":37.5665       | "latitude":97
                    "rackCount":12           | "rackCount":null
                    "OPERATING"              | "OPEN"
                    ["001-B017"]             | ["002-B017"]
                    ["001-B017"]             | null
                    """)
    @DisplayName("EV-STN-01 봉투와 지자체가 다르거나 계약과 다른 값이면 반영하지 않고 읽을 수 없는 이벤트로 넘긴다")
    void rejectsWrongStation(String from, String to) {
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> stationHandler.handle(
                        EventEnvelopes.of("EV-STN-01", "001", STATION_CHANGED.replace(from, to))));

        assertThat(count("station_copy")).isZero();
        assertThat(count("copy_sync")).isZero();
    }

    private int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }
}
