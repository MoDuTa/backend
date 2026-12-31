package com.moduta.rental.regional.infra.client;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.rental.regional.application.handover.dto.SwitchHandoverCommand;
import com.moduta.rental.regional.application.handover.dto.SwitchHandoverCommand.Action;
import com.moduta.rental.regional.application.handover.dto.VerificationChunk;
import com.moduta.rental.regional.application.port.HandoverPort;
import com.moduta.rental.regional.application.port.HandoverPort.HandoverSwitchedException;
import com.moduta.rental.regional.application.port.HandoverPort.PreservedCount;
import com.moduta.rental.regional.application.port.HandoverPort.RoundConfirmedException;
import com.moduta.rental.regional.application.port.StationNamePort;
import com.moduta.rental.regional.domain.rental.EndReason;
import com.moduta.rental.regional.domain.rental.HandoverRide;
import com.moduta.rental.regional.domain.rental.RentalFee;
import com.moduta.rental.regional.domain.rental.SourceRide;
import com.moduta.rental.regional.domain.report.UserReport;
import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 요청과 응답은 API 명세서의 예시와 같다. */
@IntegrationTest
@SpringBootTest(properties = "moduta.rental.handover.resend-interval=10ms")
class HandoverClientTest {

    private static final String RENTAL = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    private static final String OPERATOR = "0193d4e7-1da0-7fa4-a501-f4c7b1632061";
    private static final String HANDOVER = "/internal/rental-history/handovers/001";
    private static final String NAMES = "/internal/station/snapshot-queries";

    @RegisterExtension
    static final WireMockExtension SERVER = WireMockExtension.newInstance().build();

    @Autowired
    HandoverPort central;

    @Autowired
    StationNamePort stations;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.rental.central", SERVER::getPort);
        registry.add("moduta.local.ports.station.region-001", SERVER::getPort);
    }

    @Test
    @DisplayName("API-RNT-52 상세와 대여소 이름을 명세의 예시대로 보낸다")
    void preserves() {
        SERVER.stubFor(post(urlPathEqualTo(HANDOVER + "/rides")).willReturn(okJson("""
                {"data":{"receivedCount":1,"createdCount":0,"mergedCount":1,"unlinkedIds":["%s"]}}""".formatted(RENTAL))));

        PreservedCount count = central.preserve(42, List.of(ride()), Map.of("001-S1", "시청역 1번 출구"));

        assertThat(count).isEqualTo(new PreservedCount(0, 1, 1));
        SERVER.verify(postRequestedFor(urlPathEqualTo(HANDOVER + "/rides"))
                .withHeader("X-Tenant-ID", equalTo("001"))
                .withRequestBody(equalToJson("""
                        {"endAppliedNo":42,"rides":[{"rideId":"%s","userId":"%s","bikeNo":"001-000123",
                        "startedAt":"2026-12-19T14:00:12+09:00","dueAt":"2026-12-19T15:00:12+09:00",
                        "endedAt":"2026-12-19T15:20:40+09:00","rentStationId":"001-S1","returnStationId":"001-S2",
                        "rentStationName":"시청역 1번 출구","returnStationName":null,"endReason":"RETURNED",
                        "isLateReturn":true,"feeRevision":1,"feeAmount":1000,"legacyFeeUnit":null,
                        "fees":[{"revision":1,"amount":1000,"endReason":"RETURNED",
                        "endedAt":"2026-12-19T15:20:40+09:00","correctionCause":null,
                        "confirmedAt":"2026-12-19T15:20:45+09:00","billingResult":"APPLIED"}],
                        "reports":[{"reportId":"R1","reportType":"RETURN_FAIL","reportedAt":"2026-12-19T15:10:00+09:00",
                        "status":"RECEIVED","resolution":null,"resolvedAt":null}],
                        "retainUntil":"2031-12-19T15:20:40+09:00"}]}
                        """.formatted(RENTAL, USER))));
    }

    @Test
    @DisplayName("API-RNT-53 요약을 보내고, 마지막 묶음이면 결과와 번호, 조회에 실패한 권한을 읽는다")
    void verifies() {
        SERVER.stubFor(post(urlPathEqualTo(HANDOVER + "/verifications"))
                .withRequestBody(equalToJson("""
                        {"endAppliedNo":42,"verifyRound":2,"baseAt":"2026-12-19T05:00:00+09:00","sourceCount":1,
                        "sourceDigest":[{"rideId":"%s","feeRevision":1}],"isLastChunk":true,"verifiedBy":"%s"}
                        """.formatted(RENTAL, OPERATOR)))
                .willReturn(okJson("""
                        {"data":{"verifyRound":2,"sourceCount":1,"receivedCount":2,"missingCount":0,"mismatchCount":1,
                        "missingIds":[],"mismatchIds":["%s"],
                        "queryResults":{"citizen":{"checkedCount":1,"isSuccess":false},
                        "tenantAdmin":{"checkedCount":1,"isSuccess":true},
                        "centralAdmin":{"checkedCount":1,"isSuccess":true}},
                        "isPassed":false,"verifiedAt":"2026-12-19T05:10:00+09:00"}}""".formatted(RENTAL))));

        assertThat(central.verify(chunk())).hasValueSatisfying(verification -> {
            assertThat(verification.isPassed()).isFalse();
            assertThat(verification.getVerifyRound()).isEqualTo(2);
            assertThat(verification.getReceivedCount()).isEqualTo(2);
            assertThat(verification.getMissingIds()).isEmpty();
            assertThat(verification.getMismatchIds()).containsExactly(RENTAL);
            assertThat(verification.getFailedRoles()).containsExactly("시민 본인");
        });
    }

    @Test
    @DisplayName("API-RNT-53 마지막 묶음 전의 답에는 결과가 없다")
    void readsPart() {
        SERVER.stubFor(post(urlPathEqualTo(HANDOVER + "/verifications")).willReturn(okJson("""
                {"data":{"verifyRound":2,"sourceCount":1,"receivedCount":null,"missingCount":null,"mismatchCount":null,
                "missingIds":null,"mismatchIds":null,"queryResults":null,"isPassed":null,"verifiedAt":null}}""")));

        assertThat(central.verify(chunk())).isEmpty();
    }

    @Test
    @DisplayName("API-RNT-53 이미 확정한 차수와 이미 전환한 지자체를 구분하고, 업무 거절은 다시 보내지 않는다")
    void distinguishesRejections() {
        stubError("/verifications", 409, "RNT_REQUEST_CONFLICT");
        assertThatExceptionOfType(RoundConfirmedException.class).isThrownBy(() -> central.verify(chunk()));
        SERVER.verify(1, postRequestedFor(urlPathEqualTo(HANDOVER + "/verifications")));

        stubError("/verifications", 409, "RNT_HANDOVER_SWITCHED");
        assertThatExceptionOfType(HandoverSwitchedException.class).isThrownBy(() -> central.verify(chunk()));
        stubError("/rides", 409, "RNT_HANDOVER_SWITCHED");
        assertThatExceptionOfType(HandoverSwitchedException.class)
                .isThrownBy(() -> central.preserve(42, List.of(ride()), Map.of()));

        stubError("/rides", 409, "RNT_HANDOVER_NOT_READY");
        assertThatExceptionOfType(RemoteCallException.class)
                .isThrownBy(() -> central.preserve(42, List.of(ride()), Map.of()));
        SERVER.verify(2, postRequestedFor(urlPathEqualTo(HANDOVER + "/rides")));
    }

    @Test
    @DisplayName("D-RNT-209 5xx나 응답 없음이면 같은 요청을 2번(안)까지 다시 보내고 그래도 실패하면 끝낸다")
    void resends() {
        stubError("/verifications", 503, "RNT_TEMPORARILY_UNAVAILABLE");

        assertThatExceptionOfType(RemoteCallException.class).isThrownBy(() -> central.verify(chunk()));

        SERVER.verify(3, postRequestedFor(urlPathEqualTo(HANDOVER + "/verifications")));
    }

    @Test
    @DisplayName("API 명세서 1.2 인수 검증은 다른 호출의 제한 시간 3초가 넘어도 기다린다")
    void waitsLongerForVerification() {
        SERVER.stubFor(post(urlPathEqualTo(HANDOVER + "/verifications"))
                .willReturn(okJson("{\"data\":{\"verifyRound\":2,\"sourceCount\":1,\"isPassed\":null}}")
                        .withFixedDelay(3_500)));

        assertThat(central.verify(chunk())).isEmpty();
        SERVER.verify(1, postRequestedFor(urlPathEqualTo(HANDOVER + "/verifications")));
    }

    @Test
    @DisplayName("API-RNT-54 차수와 할 일을 보내고 지금 상태를 읽는다")
    void switches() {
        SERVER.stubFor(post(urlPathEqualTo(HANDOVER + "/switches"))
                .withRequestBody(equalToJson("""
                        {"endAppliedNo":42,"verifyRound":1,"action":"INVALIDATE","operatorId":"%s"}""".formatted(OPERATOR)))
                .willReturn(okJson("""
                        {"data":{"prevTenantId":"001","isSwitched":false,"switchedAt":null,
                        "invalidatedAt":"2026-12-19T07:00:00+09:00"}}""")));

        var result = central.switchHandover(42, new SwitchHandoverCommand(Action.INVALIDATE, 1, OPERATOR));

        assertThat(result.isSwitched()).isFalse();
        assertThat(result.switchedAt()).isNull();
        assertThat(result.invalidatedAt()).isAtSameInstantAs(OffsetDateTime.parse("2026-12-19T07:00:00+09:00"));
    }

    @Test
    @DisplayName("API-STN-16 대여소 이름을 원문 그대로 읽고 없는 대여소는 뺀다")
    void readsStationNames() {
        SERVER.stubFor(post(urlPathEqualTo(NAMES))
                .withRequestBody(equalToJson("{\"stationIds\":[\"001-S1\",\"001-S2\"]}"))
                .willReturn(okJson("""
                        {"data":[{"tenantId":"001","stationId":"001-S1","stationVersion":3,"stationName":" 시청역 1번 출구",
                        "status":"CLOSED","beaconIds":[]}],"page":{"nextCursor":null,"size":500}}""")));

        assertThat(stations.getNames(List.of("001-S1", "001-S2"))).isEqualTo(Map.of("001-S1", " 시청역 1번 출구"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "\"\""})
    @DisplayName("D-RNT-230 이름이 빠진 답은 이름 없는 대여소로 보지 않고 실패로 끝낸다")
    void rejectsNamelessStation(String name) {
        SERVER.stubFor(post(urlPathEqualTo(NAMES)).willReturn(okJson("""
                {"data":[{"stationId":"001-S1","stationName":%s}],"page":{"nextCursor":null,"size":500}}""".formatted(name))));

        assertThatIllegalArgumentException().isThrownBy(() -> stations.getNames(List.of("001-S1")));
    }

    private static void stubError(String api, int status, String code) {
        SERVER.stubFor(post(urlPathEqualTo(HANDOVER + api))
                .willReturn(jsonResponse("{\"code\":\"" + code + "\",\"message\":\"m\",\"requestId\":\"r\"}", status)));
    }

    private static VerificationChunk chunk() {
        return VerificationChunk.builder()
                .endAppliedNo(42)
                .verifyRound(2)
                .baseAt(OffsetDateTime.parse("2026-12-19T05:00:00+09:00"))
                .sourceCount(1)
                .rides(List.of(new SourceRide(RENTAL, 1)))
                .lastChunk(true)
                .operatorId(OPERATOR)
                .build();
    }

    private static HandoverRide ride() {
        OffsetDateTime endedAt = OffsetDateTime.parse("2026-12-19T15:20:40+09:00");
        return HandoverRide.builder()
                .rideId(RENTAL)
                .userId(USER)
                .bikeNo("001-000123")
                .startedAt(OffsetDateTime.parse("2026-12-19T14:00:12+09:00"))
                .dueAt(OffsetDateTime.parse("2026-12-19T15:00:12+09:00"))
                .endedAt(endedAt)
                .rentStationId("001-S1")
                .returnStationId("001-S2")
                .endReason(EndReason.RETURNED)
                .lateReturn(true)
                .feeRevision(1)
                .feeAmount(1000)
                .fees(List.of(
                        new RentalFee(1, 1000, EndReason.RETURNED, endedAt, null, endedAt.plusSeconds(5), "APPLIED")))
                .reports(List.of(new UserReport(
                        "R1",
                        ReportType.RETURN_FAIL,
                        TargetType.RENTAL,
                        OffsetDateTime.parse("2026-12-19T15:10:00+09:00"),
                        "RECEIVED",
                        null,
                        null)))
                .retainedFrom(endedAt)
                .build();
    }
}
