package com.moduta.simulator.infra.client;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder;
import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.port.DeviceMessagePort;
import com.moduta.simulator.domain.device.DeviceSamples;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** 요청은 Rent API 명세서 API-RNT-11·12의 예시처럼 공유 샘플의 서명을 그대로 보낸다. */
@IntegrationTest
@SpringBootTest
class RentalDeviceClientTest {

    private static final String PATH = "/api/device/rental/bikes/001-000123/events";

    @RegisterExtension
    static final WireMockExtension GATEWAY = WireMockExtension.newInstance().build();

    @Autowired
    DeviceMessagePort rental;

    @DynamicPropertySource
    static void gatewayPort(DynamicPropertyRegistry registry) {
        registry.add("moduta.local.ports.gateway.central", GATEWAY::getPort);
    }

    @Test
    @DisplayName("API-RNT-11 D-SIM-16 Gateway의 /device 구역에 실물 단말처럼 내부 헤더 없이 보내고 확인 순번을 받는다")
    void sendsLikeRealDevice() {
        GATEWAY.stubFor(post(urlEqualTo(PATH)).willReturn(okJson("{\"data\":{\"ackSeq\":43,\"discardedSeqs\":[]}}")));

        assertThat(send()).isEqualTo(43);

        GATEWAY.verify(postRequestedFor(urlEqualTo(PATH)).withRequestBody(equalToJson("""
                {"deviceKey":"KEY","signedPayload":"%s","signature":"%s",
                 "events":[{"signedPayload":"%s","signature":"%s"},{"signedPayload":"%s","signature":"%s"}]}""".formatted(
                        text("eventReport", "signedPayload"),
                        text("eventReport", "signature"),
                        text("event.UNLOCK_EXEC", "signedPayload"),
                        text("event.UNLOCK_EXEC", "signature"),
                        text("event.UNLOCK_RESULT", "signedPayload"),
                        text("event.UNLOCK_RESULT", "signature")))));
        assertThat(GATEWAY.getAllServeEvents().getFirst().getRequest().getAllHeaderKeys())
                .noneMatch(name ->
                        name.toLowerCase(Locale.ROOT).startsWith("x-") || name.equalsIgnoreCase("Authorization"));
    }

    @Test
    @DisplayName("API-RNT-12 상태 보고를 상태 보고 경로에 보내고 확인 순번을 받는다. 실을 사건이 없으면 빈 목록이다")
    void sendsStatusReport() {
        String path = "/api/device/rental/bikes/001-000123/status-reports";
        GATEWAY.stubFor(post(urlEqualTo(path)).willReturn(okJson("{\"data\":{\"ackSeq\":43,\"discardedSeqs\":[]}}")));

        assertThat(rental.sendStatusReport("001-000123", "KEY", DeviceSamples.signed("statusReport"), List.of()))
                .isEqualTo(43);

        GATEWAY.verify(postRequestedFor(urlEqualTo(path)).withRequestBody(equalToJson("""
                {"deviceKey":"KEY","signedPayload":"%s","signature":"%s","events":[]}""".formatted(
                        text("statusReport", "signedPayload"), text("statusReport", "signature")))));
        GATEWAY.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(503)));
        assertThatExceptionOfType(RemoteCallException.class)
                .isThrownBy(() ->
                        rental.sendStatusReport("001-000123", "KEY", DeviceSamples.signed("statusReport"), List.of()));
    }

    @Test
    @DisplayName("S1 E2 오류 상태, 읽을 수 없는 본문, 확인 순번이 없는 응답, 끊긴 연결은 모두 확인받지 못한 것이다")
    void failsWithoutAck() {
        assertThat(failure(aResponse().withStatus(404).withBody("{\"code\":\"GWY_NOT_FOUND\"}")))
                .hasMessageContaining("404");
        failure(aResponse().withStatus(401).withBody("<html>"));
        failure(aResponse().withStatus(503));
        failure(okJson("not json"));
        failure(okJson("{\"data\":{}}"));
        failure(okJson("{}"));
        failure(aResponse().withStatus(200));
        failure(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER));
    }

    @Test
    @DisplayName("API 명세서 3.5 응답을 3초까지만 기다린다")
    void waitsThreeSeconds() {
        long started = System.nanoTime();

        failure(okJson("{\"data\":{\"ackSeq\":43}}").withFixedDelay(8_000));

        assertThat(Duration.ofNanos(System.nanoTime() - started))
                .isBetween(Duration.ofMillis(2_500), Duration.ofSeconds(7));
    }

    private RemoteCallException failure(ResponseDefinitionBuilder response) {
        GATEWAY.stubFor(post(anyUrl()).willReturn(response));
        return assertThatExceptionOfType(RemoteCallException.class)
                .isThrownBy(this::send)
                .actual();
    }

    private long send() {
        return rental.sendEvents(
                "001-000123",
                "KEY",
                DeviceSamples.signed("eventReport"),
                List.of(DeviceSamples.signed("event.UNLOCK_EXEC"), DeviceSamples.signed("event.UNLOCK_RESULT")));
    }

    private static String text(String sample, String field) {
        return DeviceSamples.sample(sample).get(field).asString();
    }
}
