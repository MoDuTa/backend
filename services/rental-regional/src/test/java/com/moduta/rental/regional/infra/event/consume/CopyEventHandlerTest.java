package com.moduta.rental.regional.infra.event.consume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.rental.regional.application.copy.CopyTest;
import com.moduta.rental.regional.application.copy.CopyTestConfig;
import com.moduta.rental.regional.application.copy.CopyTestConfig.CopyFixture;
import com.moduta.rental.regional.application.port.PolicyPort;
import com.moduta.rental.regional.application.port.StationPort;
import com.moduta.rental.regional.domain.copy.PolicySnapshot;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;

@CopyTest
class CopyEventHandlerTest {

    /** Bike API 명세서 EV-BIK-01의 예시 */
    private static final String BIKE_CHANGED = """
            {"bikeNo":"001-000123","tenantId":"001","bikeVersion":4,"operationStatus":"INSPECTION",
             "currentPublicKey":"11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo=",
             "previousPublicKey":"PUAXw+hDiVqStwqnTRt+vJyYLM8uxJaMwM1V8Sr0Zgw=",
             "previousKeyExpiresAt":"2026-12-19T14:00:00+09:00",
             "reasons":[{"reasonType":"BREAKDOWN_REPORT","basisId":null,"appliedSeq":3,"active":true},
                        {"reasonType":"UNRECOVERED","basisId":"001-019b38ab-3ec1-7abc-a123-000000000031",
                         "appliedSeq":2,"active":false}]}""";

    /** Station API 명세서 EV-STN-01의 예시 */
    private static final String STATION_CHANGED = """
            {"tenantId":"001","stationId":"001-0193d4e7-1da0-7fa4-a501-f4c7b1632001","stationVersion":7,
             "stationName":"가람역","changedAt":"2026-12-18T10:00:00+09:00","districtCode":"11110",
             "adminDongCode":"1111051500","latitude":37.5665,"longitude":126.978,"rackCount":12,
             "status":"OPERATING","beaconIds":["001-B017"]}""";

    private static final String TENANT_CHANGED = """
            {"tenantId":"001","changeType":"SCHEDULE","changeNo":4,"appliedNo":3,
             "appliedAt":"2026-12-01T00:00:00+09:00","operationStatus":"ACTIVE",
             "flags":{"isRentalAllowed":true,"isPassPurchaseAllowed":true},
             "reservation":{"reservationNo":4,"targetStatus":"PAUSED","effectiveAt":"2026-12-31T00:00:00+09:00",
                            "flags":{"isRentalAllowed":false,"isPassPurchaseAllowed":false}}}""";

    @Autowired
    BikeAssetChangedHandler bikeHandler;

    @Autowired
    StationChangedHandler stationHandler;

    @Autowired
    LocalPolicyChangedHandler policyHandler;

    @Autowired
    TenantStatusChangedHandler tenantHandler;

    @Autowired
    PolicyPort policyPort;

    @Autowired
    StationPort stationPort;

    @Autowired
    CopyFixture fixture;

    @Test
    @DisplayName("EV-BIK-01 bike 명세서의 예시를 자전거 사본에 반영하고, 두 번 와도 결과가 같다")
    void copiesBike() {
        EventEnvelope event = EventEnvelopes.of("EV-BIK-01", "001", BIKE_CHANGED);

        bikeHandler.handle(event);
        bikeHandler.handle(event);

        assertThat(fixture.row("SELECT * FROM bike_copy"))
                .containsEntry("bike_no", "001-000123")
                .containsEntry("bike_version", 4L);
        assertThat(fixture.count("bike_usage_history")).isOne();
    }

    @Test
    @DisplayName("EV-STN-01 station 명세서의 예시를 대여소 사본과 비콘에 반영한다")
    void copiesStation() {
        stationHandler.handle(EventEnvelopes.of("EV-STN-01", "001", STATION_CHANGED));

        assertThat(fixture.row("SELECT * FROM station_copy")).containsEntry("station_version", 7L);
        assertThat(fixture.texts("SELECT beacon_id FROM station_beacon_copy")).containsExactly("001-B017");
    }

    @Test
    @DisplayName("D-RNT-180 비콘을 옮긴 뒤 옛 대여소의 앞선 이벤트가 늦게 와도 원본에 물어 새 대여소에 남긴다")
    void keepsMovedBeacon() {
        when(stationPort.findByBeacon("001-B1"))
                .thenReturn(List.of(CopyTestConfig.station("001-S2", 3, "OPERATING", "001-B1")));
        stationHandler.handle(stationChanged("001-S1", 4, "001-B1"));
        verify(stationPort, never()).findByBeacon("001-B1");

        stationHandler.handle(stationChanged("001-S2", 3, "001-B1"));
        stationHandler.handle(stationChanged("001-S1", 5, "001-B1"));
        stationHandler.handle(stationChanged("001-S1", 6));

        assertThat(fixture.row("SELECT * FROM station_beacon_copy")).containsEntry("station_id", "001-S2");
        verify(stationPort, times(2)).findByBeacon("001-B1");
    }

    @Test
    @DisplayName("D-RNT-180 옮긴 비콘을 물었을 때 원본이 응답하지 않아도 이벤트는 반영한 것으로 끝낸다")
    void keepsEventWithoutSource() {
        when(stationPort.findByBeacon("001-B1")).thenThrow(new IllegalStateException("응답 없음"));
        stationHandler.handle(stationChanged("001-S1", 1, "001-B1"));

        stationHandler.handle(stationChanged("001-S2", 1, "001-B1"));

        verify(stationPort, times(1)).findByBeacon("001-B1");
        assertThat(fixture.row("SELECT * FROM station_beacon_copy")).containsEntry("station_id", "001-S2");
    }

    @Test
    @DisplayName("EV-TNT-02 지자체 상태의 예정과 현재를 반영하고 받은 번호로 회신한다")
    void copiesTenant() {
        tenantHandler.handle(EventEnvelopes.of("EV-TNT-02", "001", TENANT_CHANGED));

        assertThat(fixture.row("SELECT * FROM tenant_snapshot"))
                .containsEntry("current_status", "ACTIVE")
                .containsEntry("is_rental_allowed", true)
                .containsEntry("reservation_no", 4L)
                .containsEntry("is_scheduled_rental_allowed", false);
        assertThat(OutboxEvents.ofType(fixture.jdbc(), "EV-RNT-13")).hasSize(1);
    }

    @Test
    @DisplayName("EV-POL-01·03 정책 버전을 넣고, 같은 토픽의 예약 취소로 뺀다")
    void copiesPolicy() {
        policyHandler.handle(policyChanged("P1", 1));
        policyHandler.handle(policyChanged("P2", 2));
        policyHandler.handle(
                EventEnvelopes.of("EV-POL-03", "001", "{\"tenantId\":\"001\",\"changeNo\":3,\"versionId\":\"P2\"}"));

        assertThat(versions()).containsExactly("P1");
        assertThat(lastChangeSeq()).isEqualTo(3);
        verify(policyPort, never()).getSnapshot();
    }

    @Test
    @DisplayName("F-RNT-26 1단계 정책 순서가 빠졌으면 원본의 전체로 바꾸고 이벤트를 끝낸다")
    void restoresPolicy() {
        when(policyPort.getSnapshot())
                .thenReturn(new PolicySnapshot(
                        5, CopyTestConfig.policy("P1", 5, "2026-12-01T00:00:00+09:00", 100), List.of()));

        policyHandler.handle(policyChanged("P1", 5));

        assertThat(versions()).containsExactly("P1");
        assertThat(lastChangeSeq()).isEqualTo(5);
        verify(policyPort, times(1)).getSnapshot();
    }

    @Test
    @DisplayName("F-RNT-26 1단계 원본의 답이 이 이벤트의 바로 앞까지면 전체로 바꾼 뒤 이 이벤트를 이어 반영한다")
    void appliesAfterRestore() {
        when(policyPort.getSnapshot())
                .thenReturn(new PolicySnapshot(
                        4, CopyTestConfig.policy("P1", 4, "2026-12-01T00:00:00+09:00", 100), List.of()));

        policyHandler.handle(policyChanged("P2", 5));

        assertThat(versions()).containsExactly("P1", "P2");
        assertThat(lastChangeSeq()).isEqualTo(5);
    }

    @Test
    @DisplayName("F-RNT-26 E1 원본이 응답하지 않거나 답이 이벤트보다 오래됐으면 실패로 알려 이벤트를 다시 받는다")
    void failsWithoutSource() {
        when(policyPort.getSnapshot())
                .thenThrow(new IllegalStateException("응답 없음"))
                .thenReturn(new PolicySnapshot(
                        2, CopyTestConfig.policy("P1", 2, "2026-12-01T00:00:00+09:00", 100), List.of()));

        assertThatIllegalStateException()
                .isThrownBy(() -> policyHandler.handle(policyChanged("P2", 5)))
                .withMessage("응답 없음");
        assertThat(fixture.count("policy_copy")).isZero();

        assertThatIllegalStateException().isThrownBy(() -> policyHandler.handle(policyChanged("P2", 5)));
        assertThat(lastChangeSeq()).isEqualTo(2);
    }

    @Test
    @DisplayName("공통 규격 4장 다른 지자체의 중앙 이벤트는 반영하지 않고 끝낸다")
    void ignoresOtherTenant() {
        tenantHandler.handle(EventEnvelopes.of("EV-TNT-02", "002", TENANT_CHANGED.replace("\"001\"", "\"002\"")));
        policyHandler.handle(
                EventEnvelopes.of("EV-POL-03", "002", "{\"tenantId\":\"002\",\"changeNo\":3,\"versionId\":\"P2\"}"));

        assertThat(fixture.count("tenant_snapshot")).isZero();
        assertThat(fixture.count("policy_copy")).isZero();
        verify(policyPort, never()).getSnapshot();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "tenantId":"001"         | "tenantId":"002"
                    "bikeNo":"001-000123"    | "bikeNo":"002-000123"
                    "bikeNo":"001-000123"    | "bikeNo":null
                    "bikeVersion":4          | "bikeVersion":0
                    "bikeVersion":4          | "bikeVersion":4.5
                    "INSPECTION"             | "BROKEN"
                    "currentPublicKey":"11q  | "currentPublicKey":"1
                    "appliedSeq":3           | "appliedSeq":null
                    "reasons":[              | "reasons":[null,
                    """)
    @DisplayName("EV-BIK-01 봉투와 지자체가 다르거나 계약과 다른 값이면 반영하지 않고 읽을 수 없는 이벤트로 넘긴다")
    void rejectsWrongBike(String from, String to) {
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() ->
                        bikeHandler.handle(EventEnvelopes.of("EV-BIK-01", "001", BIKE_CHANGED.replace(from, to))));

        assertThat(fixture.count("bike_copy")).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "tenantId":"001"         | "tenantId":"002"
                    "stationId":"001-        | "stationId":"002-
                    "stationVersion":7       | "stationVersion":0
                    "latitude":37.5665       | "latitude":97
                    "OPERATING"              | "OPEN"
                    ["001-B017"]             | null
                    ["001-B017"]             | [null]
                    """)
    @DisplayName("EV-STN-01 봉투와 지자체가 다르거나 계약과 다른 값이면 반영하지 않고 읽을 수 없는 이벤트로 넘긴다")
    void rejectsWrongStation(String from, String to) {
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> stationHandler.handle(
                        EventEnvelopes.of("EV-STN-01", "001", STATION_CHANGED.replace(from, to))));

        assertThat(fixture.count("station_copy")).isZero();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "tenantId":"001"            | "tenantId":"002"
                    "SCHEDULE"                  | "MOVE"
                    "changeNo":4                | "changeNo":2
                    "appliedNo":3               | "appliedNo":null
                    "operationStatus":"ACTIVE"  | "operationStatus":"OPEN"
                    "isRentalAllowed":true      | "isRentalAllowed":null
                    "targetStatus":"PAUSED"     | "targetStatus":null
                    """)
    @DisplayName("EV-TNT-02 봉투와 지자체가 다르거나 계약과 다른 값이면 반영하지 않고 읽을 수 없는 이벤트로 넘긴다")
    void rejectsWrongTenant(String from, String to) {
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() ->
                        tenantHandler.handle(EventEnvelopes.of("EV-TNT-02", "001", TENANT_CHANGED.replace(from, to))));

        assertThat(fixture.count("tenant_snapshot")).isZero();
        assertThat(OutboxEvents.all(fixture.jdbc())).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
                    "tenantId":"001"      | "tenantId":"002"
                    "changeNo":1          | "changeNo":0
                    "unitFee":200         | "unitFee":200.5
                    "unitFee":200         | "unitFee":null
                    "unitFee":200         | "unitFee":-1
                    "versionId":"P1"      | "versionId":null
                    """)
    @DisplayName("EV-POL-01 봉투와 지자체가 다르거나 계약과 다른 값이면 반영하지 않고 읽을 수 없는 이벤트로 넘긴다")
    void rejectsWrongPolicy(String from, String to) {
        assertThatExceptionOfType(UnreadableEventException.class)
                .isThrownBy(() -> policyHandler.handle(EventEnvelopes.of(
                        "EV-POL-01", "001", policyJson("P1", 1).replace(from, to))));

        assertThat(fixture.count("policy_copy")).isZero();
    }

    private static EventEnvelope stationChanged(String stationId, long version, String... beaconIds) {
        String beacons = beaconIds.length == 0 ? "[]" : "[\"" + String.join("\",\"", beaconIds) + "\"]";
        return EventEnvelopes.of(
                "EV-STN-01",
                "001",
                STATION_CHANGED
                        .replace("001-0193d4e7-1da0-7fa4-a501-f4c7b1632001", stationId)
                        .replace("\"stationVersion\":7", "\"stationVersion\":" + version)
                        .replace("[\"001-B017\"]", beacons));
    }

    private static EventEnvelope policyChanged(String versionId, long changeNo) {
        return EventEnvelopes.of("EV-POL-01", "001", policyJson(versionId, changeNo));
    }

    private static String policyJson(String versionId, long changeNo) {
        return """
                {"tenantId":"001","changeNo":%d,"versionId":"%s","effectiveAt":"2026-12-10T00:00:00+09:00",
                 "chargeUnitMinutes":5,"unitFee":200,"graceMinutes":5,"feeCap":null,"theftHours":4,"lossHours":24}""".formatted(changeNo, versionId);
    }

    private List<String> versions() {
        return fixture.texts("SELECT policy_version FROM policy_copy ORDER BY policy_version");
    }

    private long lastChangeSeq() {
        return fixture.jdbc()
                .sql("SELECT last_change_seq FROM policy_sync")
                .query(Long.class)
                .single();
    }
}
