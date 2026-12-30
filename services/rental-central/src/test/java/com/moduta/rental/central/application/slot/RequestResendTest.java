package com.moduta.rental.central.application.slot;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.jsonResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.moduta.rental.central.CentralFixture.REQUESTED_AT;
import static com.moduta.rental.central.CentralFixture.USER;
import static com.moduta.rental.central.application.slot.SlotFixture.OTHER_REGION_RENT;
import static com.moduta.rental.central.application.slot.SlotFixture.RENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.rental.central.CentralFixture;
import com.moduta.rental.central.CentralTest;
import com.moduta.rental.central.application.slot.dto.RequestResendCommand;
import com.moduta.rental.central.domain.slot.BlockReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@CentralTest
@Import(SlotFixture.class)
class RequestResendTest {

    private static final String RESENDS = "/internal/rental/recovery-resends";

    @RegisterExtension
    static final WireMockExtension REGION_002 = WireMockExtension.newInstance().build();

    @Autowired
    RequestResend requestResend;

    @Autowired
    AcceptRecovery acceptRecovery;

    @Autowired
    SlotFixture slots;

    @Autowired
    CentralFixture fixture;

    @DynamicPropertySource
    static void ports(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.rental.region-002", REGION_002::getPort);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESENT", "NOT_ELIGIBLE", "THROTTLED"})
    @DisplayName("API-RNT-46 지금 자리를 막고 있는 대여면 원래 지역에 재전송을 요청하고, 답과 관계없이 자리는 그대로다")
    void requestsResendOfSlot(String result) {
        slots.occupy(OTHER_REGION_RENT);
        answer(result);

        requestResend.execute(command(BlockReason.SLOT, OTHER_REGION_RENT));

        REGION_002.verify(postRequestedFor(urlPathEqualTo(RESENDS))
                .withHeader("X-Tenant-ID", equalTo("002"))
                .withHeader("X-Internal-Service", equalTo("rental"))
                .withRequestBody(equalToJson("""
                        {"userId":"%s","blockReason":"SLOT","rentRequestId":"%s"}
                        """.formatted(USER, OTHER_REGION_RENT))));
        assertThat(fixture.slot(USER)).containsEntry("rent_request_id", OTHER_REGION_RENT);
    }

    @Test
    @DisplayName("F-RNT-33 쓰임 8: 막는 요금이 여러 건이면 요청받은 요금이 가장 먼저 막은 것이 아니어도 재전송을 요청한다")
    void requestsResendOfAnyBlockingFee() {
        fixture.addBlockingFee(USER, RENT, REQUESTED_AT);
        fixture.addBlockingFee(USER, OTHER_REGION_RENT, REQUESTED_AT.plusHours(1));
        answer("RESENT");

        requestResend.execute(command(BlockReason.FEE_PENDING, OTHER_REGION_RENT));

        REGION_002.verify(postRequestedFor(urlPathEqualTo(RESENDS))
                .withRequestBody(equalToJson("""
                {"userId":"%s","blockReason":"FEE_PENDING","rentRequestId":"%s"}
                """.formatted(USER, OTHER_REGION_RENT))));
        assertThat(fixture.feeState(OTHER_REGION_RENT)).containsEntry("is_blocking", true);
    }

    @ParameterizedTest
    @CsvSource({"SLOT", "FEE_PENDING"})
    @DisplayName("F-RNT-33 E7 지금 막고 있는 건이 아니면 원래 지역을 부르지 않는다")
    void skipsUnrelatedRequest(BlockReason reason) {
        slots.occupy(RENT);
        fixture.addBlockingFee(USER);

        requestResend.execute(command(reason, OTHER_REGION_RENT));

        REGION_002.verify(0, postRequestedFor(urlPathEqualTo(RESENDS)));
    }

    @Test
    @DisplayName("F-RNT-33 E7 막힌 이유가 자리인지 요금인지 다르면 부르지 않는다")
    void skipsOtherReason() {
        slots.occupy(OTHER_REGION_RENT);

        requestResend.execute(command(BlockReason.FEE_PENDING, OTHER_REGION_RENT));

        REGION_002.verify(0, postRequestedFor(urlPathEqualTo(RESENDS)));
    }

    @Test
    @DisplayName("F-RNT-33 E7 원래 지역이 답하지 않거나 오류로 답하면 막기를 그대로 둔다")
    void keepsBlockWithoutAnswer() {
        slots.occupy(OTHER_REGION_RENT);

        REGION_002.stubFor(
                post(urlPathEqualTo(RESENDS)).willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));
        assertThatExceptionOfType(RemoteCallException.class)
                .isThrownBy(() -> requestResend.execute(command(BlockReason.SLOT, OTHER_REGION_RENT)));

        REGION_002.stubFor(post(urlPathEqualTo(RESENDS)).willReturn(jsonResponse("""
                {"code":"RNT_RENT_REQUEST_NOT_FOUND","message":"없음","requestId":"r"}""", 404)));
        assertThatExceptionOfType(RemoteCallException.class)
                .isThrownBy(() -> requestResend.execute(command(BlockReason.SLOT, OTHER_REGION_RENT)));

        assertThat(fixture.slot(USER)).containsEntry("rent_request_id", OTHER_REGION_RENT);
    }

    @Test
    @DisplayName("API-RNT-50 접수는 원래 지역의 답을 기다리지 않고, 요청은 따로 보낸다")
    void acceptsWithoutWaiting() {
        slots.occupy(OTHER_REGION_RENT);
        REGION_002.stubFor(post(urlPathEqualTo(RESENDS)).willReturn(okJson("""
                        {"data":{"result":"RESENT","resentEvent":"EV-RNT-11"}}""").withFixedDelay(1000)));

        long startedAt = System.nanoTime();
        acceptRecovery.execute(command(BlockReason.SLOT, OTHER_REGION_RENT));
        long tookMillis = (System.nanoTime() - startedAt) / 1_000_000;

        assertThat(tookMillis).isLessThan(1000);
        await().untilAsserted(() -> REGION_002.verify(1, postRequestedFor(urlPathEqualTo(RESENDS))));
    }

    private static void answer(String result) {
        String event = result.equals("RESENT") ? "\"EV-RNT-11\"" : "null";
        REGION_002.stubFor(post(urlPathEqualTo(RESENDS)).willReturn(okJson("""
                {"data":{"result":"%s","resentEvent":%s}}""".formatted(result, event))));
    }

    private static RequestResendCommand command(BlockReason reason, String rentRequestId) {
        return RequestResendCommand.builder()
                .userId(USER)
                .blockReason(reason)
                .originTenantId(rentRequestId.substring(0, 3))
                .rentRequestId(rentRequestId)
                .build();
    }
}
