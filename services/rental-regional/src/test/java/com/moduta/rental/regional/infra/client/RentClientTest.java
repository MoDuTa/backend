package com.moduta.rental.regional.infra.client;

import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.rental.regional.application.port.CentralSlotPort;
import com.moduta.rental.regional.application.port.CentralSlotPort.BlockReason;
import com.moduta.rental.regional.application.port.PassPort;
import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.rent.PassEligibility.Pass;
import com.moduta.rental.regional.domain.rent.PassRejection;
import com.moduta.rental.regional.domain.rent.RentRequest;
import com.moduta.rental.regional.domain.rent.RentRequestStatus;
import com.moduta.rental.regional.domain.rent.SlotAnswer;
import com.moduta.rental.regional.domain.rent.SlotHolder;
import com.moduta.rental.regional.domain.rent.SlotRejection;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 응답은 상대 API 명세서의 예시에서 쓰는 필드를 그대로 옮긴 것이다. */
@IntegrationTest
@SpringBootTest
class RentClientTest {

    private static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    private static final String REQUEST = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String OTHER = "002-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    private static final String PASS = "0193d4e7-1da0-7fa4-a501-f4c7b1632010";
    private static final String SLOT = "/internal/rental-history/slots/" + USER;
    private static final String USAGES = "/internal/billing/pass-usages";

    @RegisterExtension
    static final WireMockExtension SERVER = WireMockExtension.newInstance().build();

    @Autowired
    CentralSlotPort slots;

    @Autowired
    PassPort passes;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.rental.central", SERVER::getPort);
        registry.add("moduta.local.ports.billing.central", SERVER::getPort);
    }

    @Test
    @DisplayName("API-RNT-47 자리를 차지한 번호와 반영 대기 요금을 읽는다")
    void readsSlot() {
        SERVER.stubFor(get(urlPathEqualTo(SLOT)).willReturn(okJson("""
                {"data":{"userId":"%s","slotStatus":"OCCUPIED","occupant":{"tenantId":"002","rentRequestId":"%s"},
                 "pendingFee":{"tenantId":"001","rentalId":"%s"}}}""".formatted(USER, OTHER, REQUEST))));

        var slot = slots.getSlot(USER);

        assertThat(slot.occupant()).isEqualTo(new SlotHolder("002", OTHER));
        assertThat(slot.pendingFee()).isEqualTo(new SlotHolder("001", REQUEST));
        assertThat(slot.isWithdrawLocked()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"EMPTY, false", "WITHDRAW_LOCKED, true"})
    @DisplayName("API-RNT-47 빈 자리와 탈퇴 잠금을 구분한다")
    void readsEmptySlot(String status, boolean isLocked) {
        SERVER.stubFor(get(urlPathEqualTo(SLOT)).willReturn(okJson("""
                {"data":{"userId":"%s","slotStatus":"%s","occupant":null,"pendingFee":null}}""".formatted(USER, status))));

        assertThat(slots.getSlot(USER).occupant()).isNull();
        assertThat(slots.getSlot(USER).isWithdrawLocked()).isEqualTo(isLocked);
    }

    @Test
    @DisplayName("API-RNT-47 계약에 없는 자리 상태면 비어 있다고 보지 않는다")
    void rejectsUnknownSlot() {
        SERVER.stubFor(get(urlPathEqualTo(SLOT)).willReturn(okJson("""
                {"data":{"userId":"%s","slotStatus":"OCCUPIED","occupant":null,"pendingFee":null}}""".formatted(USER))));

        assertThatIllegalArgumentException().isThrownBy(() -> slots.getSlot(USER));
    }

    @Test
    @DisplayName("API-RNT-48 대여 요청 번호를 멱등 키로 자리를 잡는다")
    void occupies() {
        SERVER.stubFor(post(urlPathEqualTo(SLOT + "/occupations"))
                .withHeader("Idempotency-Key", equalTo(REQUEST))
                .withHeader("X-Tenant-ID", equalTo("001"))
                .withRequestBody(equalToJson("{\"tenantId\":\"001\",\"rentRequestId\":\"" + REQUEST + "\"}"))
                .willReturn(okJson("""
                        {"data":{"result":"TAKEN","rejectCode":null,"occupant":null,"pendingFee":null,
                         "occupiedAt":"2026-12-19T14:00:10+09:00"}}""")));

        assertThat(slots.occupy(USER, REQUEST)).isEqualTo(SlotAnswer.TAKEN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SLOT_OCCUPIED", "WITHDRAW_LOCKED", "ALREADY_RELEASED"})
    @DisplayName("API-RNT-49 자리 차수를 멱등 키에 붙여 다시 잡고 거절 사유를 읽는다(D-RNT-211)")
    void reoccupies(String code) {
        SERVER.stubFor(post(urlPathEqualTo(SLOT + "/reoccupations"))
                .withHeader("Idempotency-Key", equalTo(REQUEST + ":2"))
                .withRequestBody(
                        equalToJson("{\"tenantId\":\"001\",\"rentRequestId\":\"" + REQUEST + "\",\"slotSeq\":2}"))
                .willReturn(okJson("""
                        {"data":{"result":"REJECTED","rejectCode":"%s","occupant":null}}""".formatted(code))));

        assertThat(slots.reoccupy(USER, REQUEST, 2)).isEqualTo(new SlotAnswer(SlotRejection.valueOf(code), null));
    }

    @Test
    @DisplayName("API-RNT-50 막고 있는 건의 원래 지역과 번호로 복구를 맡긴다")
    void requestsRecovery() {
        String path = "/internal/rental-history/recovery-requests";
        SERVER.stubFor(post(urlPathEqualTo(path)).willReturn(jsonResponse("{\"data\":{\"accepted\":true}}", 202)));

        slots.requestRecovery(USER, BlockReason.SLOT, new SlotHolder("002", OTHER));

        SERVER.verify(postRequestedFor(urlPathEqualTo(path)).withRequestBody(equalToJson("""
                {"userId":"%s","blockReason":"SLOT","originTenantId":"002","rentRequestId":"%s"}""".formatted(USER, OTHER))));
    }

    @Test
    @DisplayName("F-RNT-01 E8 중앙 rental이 1초 안에 답하지 않으면 응답 없음이다")
    void timesOut() {
        SERVER.stubFor(post(urlPathEqualTo(SLOT + "/occupations"))
                .willReturn(okJson("{}").withFixedDelay(1_500)));

        assertThatExceptionOfType(RemoteCallException.class)
                .isThrownBy(() -> slots.occupy(USER, REQUEST))
                .matches(RemoteCallException::isNoResponse);
    }

    @Test
    @DisplayName("API 명세서 1.2 첫 승인이 아닌 중앙 rental 호출은 1초가 넘어도 3초까지 기다린다")
    void waitsLongerExceptApproval() {
        SERVER.stubFor(post(urlPathEqualTo(SLOT + "/reoccupations"))
                .willReturn(okJson("{\"data\":{\"result\":\"TAKEN\",\"rejectCode\":null,\"occupant\":null}}")
                        .withFixedDelay(1_500)));

        assertThat(slots.reoccupy(USER, REQUEST, 2)).isEqualTo(SlotAnswer.TAKEN);
    }

    @Test
    @DisplayName("API-BIL-20 쓸 이용권과 1회 이용 시간을 읽는다")
    void readsEligibility() {
        SERVER.stubFor(get(urlPathEqualTo("/internal/billing/rental-eligibility"))
                .withQueryParam("userId", equalTo(USER))
                .withQueryParam("tenantId", equalTo("001"))
                .willReturn(okJson("""
                        {"data":{"isEligible":true,"rejectReason":null,"unpaidTotal":null,"passId":"%s",
                         "rideMinutes":60,"displayStatus":"UNUSED","expiresAt":null}}""".formatted(PASS))));

        assertThat(passes.getEligibility(USER).pass()).isEqualTo(new Pass(PASS, 60));
        assertThat(passes.getEligibility(USER).rejection()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "ARREARS, ARREARS",
        "WITHDRAWAL_IN_PROGRESS, WITHDRAWAL_IN_PROGRESS",
        "PASS_NOT_FOUND, PASS_REQUIRED",
        "PASS_EXPIRED, PASS_REQUIRED",
        "PASS_REFUNDING, PASS_REFUNDING"
    })
    @DisplayName("API-BIL-20 대여할 수 없으면 사유를 옮긴다")
    void readsIneligible(String reason, PassRejection expected) {
        SERVER.stubFor(
                get(urlPathEqualTo("/internal/billing/rental-eligibility")).willReturn(okJson("""
                {"data":{"isEligible":false,"rejectReason":"%s","passId":null,"rideMinutes":null}}""".formatted(reason))));

        assertThat(passes.getEligibility(USER).rejection()).isEqualTo(expected);
        assertThat(passes.getEligibility(USER).pass()).isNull();
    }

    @ParameterizedTest
    @CsvSource({
        "BIL_ARREARS_RESTRICTED, ARREARS",
        "BIL_WITHDRAWAL_IN_PROGRESS, WITHDRAWAL_IN_PROGRESS",
        "BIL_PASS_NOT_USABLE, PASS_REQUIRED",
        "BIL_PASS_EXPIRED, PASS_REQUIRED",
        "BIL_PASS_REFUNDING, PASS_REFUNDING",
        "BIL_USAGE_RELEASED, USAGE_CLOSED",
        "BIL_KEY_CONFLICT, USAGE_CLOSED"
    })
    @DisplayName("API-BIL-21 사용 표시를 거절하면 사유를 옮긴다")
    void readsMarkRejection(String code, PassRejection expected) {
        stubMark(jsonResponse("{\"code\":\"" + code + "\",\"message\":\"m\",\"requestId\":\"r\"}", 409));

        assertThat(passes.mark(request(), USER)).contains(expected);
    }

    @ParameterizedTest
    @CsvSource({"MARKED, ", "USED, USAGE_CLOSED", "INVALID, USAGE_CLOSED"})
    @DisplayName("API-BIL-21 사용 표시가 남아 있을 때만 이어서 진행한다")
    void marksPass(String status, PassRejection expected) {
        stubMark(okJson("""
                {"data":{"rentRequestId":"%s","status":"%s","passId":"%s","rideMinutes":60}}""".formatted(REQUEST, status, PASS)));

        assertThat(passes.mark(request(), USER).orElse(null)).isEqualTo(expected);
    }

    @Test
    @DisplayName("API-BIL-21 업무 거절이 아닌 오류는 거절로 옮기지 않는다")
    void doesNotTranslateFailure() {
        stubMark(jsonResponse("{\"code\":\"BIL_FORBIDDEN\",\"message\":\"m\",\"requestId\":\"r\"}", 403));

        assertThatExceptionOfType(RemoteCallException.class).isThrownBy(() -> passes.mark(request(), USER));
    }

    @Test
    @DisplayName("API-BIL-22 사용 표시가 남았는지, 해제됐는지, 기록이 없는지 구분한다")
    void findsUsage() {
        String path = USAGES + "/" + REQUEST;
        SERVER.stubFor(get(urlPathEqualTo(path)).willReturn(okJson("{\"data\":{\"status\":\"MARKED\"}}")));
        assertThat(passes.findMarked(REQUEST)).contains(true);

        SERVER.stubFor(get(urlPathEqualTo(path)).willReturn(okJson("{\"data\":{\"status\":\"RELEASED\"}}")));
        assertThat(passes.findMarked(REQUEST)).contains(false);

        SERVER.stubFor(get(urlPathEqualTo(path))
                .willReturn(
                        jsonResponse("{\"code\":\"BIL_USAGE_NOT_FOUND\",\"message\":\"m\",\"requestId\":\"r\"}", 404)));
        assertThat(passes.findMarked(REQUEST)).isEmpty();
    }

    private static void stubMark(ResponseDefinitionBuilder response) {
        SERVER.stubFor(post(urlPathEqualTo(USAGES))
                .withHeader("Idempotency-Key", equalTo(REQUEST))
                .withRequestBody(equalToJson("""
                        {"rentRequestId":"%s","userId":"%s","tenantId":"001","passId":"%s"}""".formatted(REQUEST, USER, PASS)))
                .willReturn(response));
    }

    private static RentRequest request() {
        OffsetDateTime now = OffsetDateTime.parse("2026-12-19T14:00:10+09:00");
        return new RentRequest(
                REQUEST,
                USER,
                "001-000123",
                DeviceKey.of("11qYAYKxCrfVS/7TyWQHOg7hcvPapiMlrwIaaPcHURo="),
                "001-S1",
                "P1",
                PASS,
                60,
                RentRequestStatus.PENDING_UNLOCK,
                null,
                null,
                now,
                null,
                now,
                null,
                null,
                null,
                false,
                0);
    }
}
