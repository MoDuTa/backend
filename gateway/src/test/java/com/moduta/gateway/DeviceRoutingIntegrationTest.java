package com.moduta.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import com.github.tomakehurst.wiremock.http.Fault;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.gateway.error.GatewayFailure;
import com.moduta.gateway.session.AccessTokens;
import com.moduta.gateway.session.AccountClient;
import com.moduta.gateway.session.SessionVerifier;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;

/** F-GWY-03 단말 메시지 보내기 */
@Tag("integration")
@ActiveProfiles("local")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@MockitoBean(types = {AccessTokens.class, AccountClient.class})
class DeviceRoutingIntegrationTest {
    @RegisterExtension
    static final WireMockExtension RENTAL_001 = WireMockExtension.newInstance().build();

    @RegisterExtension
    static final WireMockExtension RENTAL_002 = WireMockExtension.newInstance().build();

    private static final Socket unavailable = new Socket();
    private static final AtomicInteger attempts = new AtomicInteger();

    @BeforeAll
    static void reservePort() throws IOException {
        // 포트만 점유하고 수신 대기하지 않아 다른 프로세스에 연결되지 않는다.
        unavailable.bind(new InetSocketAddress("localhost", 0));
    }

    @AfterAll
    static void closePort() throws IOException {
        unavailable.close();
    }

    @TestConfiguration
    static class ConnectionProbe {
        @Bean
        HttpClientCustomizer countAttempts() {
            return client -> client.doOnConnect(config -> attempts.incrementAndGet());
        }
    }

    @DynamicPropertySource
    static void regions(DynamicPropertyRegistry props) {
        props.add("moduta.local.ports[gateway.central]", () -> 0);
        props.add("moduta.local.ports[rental.region-001]", RENTAL_001::getPort);
        props.add("moduta.local.ports[rental.region-002]", RENTAL_002::getPort);
        props.add("moduta.local.ports[rental.region-004]", unavailable::getLocalPort);
        props.add("moduta.gateway.regions[001]", () -> "ACTIVE");
        props.add("moduta.gateway.regions[002]", () -> "ACTIVE");
        props.add("moduta.gateway.regions[003]", () -> "REMOVED");
        props.add("moduta.gateway.regions[004]", () -> "ACTIVE");
        props.add("moduta.gateway.regions[005]", () -> "BLOCKED");
        props.add("moduta.internal.token", () -> "test-gateway");
    }

    @MockitoBean
    SessionVerifier sessions;

    @LocalServerPort
    int port;

    private WebTestClient client;

    @BeforeEach
    void connect() {
        client = WebTestClient.bindToServer()
                .baseUrl("http://127.0.0.1:" + port)
                .responseTimeout(Duration.ofSeconds(20))
                .build();
    }

    @AfterEach
    void noSessionLookup() {
        verifyNoInteractions(sessions);
    }

    private WebTestClient.RequestBodySpec device(String path, String externalTenant) {
        return client.post()
                .uri("/api" + path)
                .contentType(MediaType.APPLICATION_JSON)
                .header("X-Tenant-ID", externalTenant)
                .header("CloudFront-Viewer-Address", "192.0.2.1:1000")
                .header("Idempotency-Key", "device-001")
                .header("X-Request-ID", "injected")
                .header("X-Internal-Service", "injected")
                .header("X-Internal-Token", "injected")
                .header("X-Internal-Extra", "injected")
                .header("X-User-ID", "injected")
                .header("X-User-Role", "ROOT")
                .header("X-User-Tenant-ID", externalTenant)
                .header("X-Session-ID", "injected")
                .header("X-Session-Type", "NORMAL")
                .header("X-Session-Absolute-Expires-At", "injected")
                .header("X-Session-Version", "1")
                .header("X-Account-Status-Version", "1");
    }

    @ParameterizedTest
    @CsvSource({"001,002,events", "002,001,events", "001,002,status-reports", "002,001,status-reports"})
    @DisplayName("F-GWY-03 RT-GWY-07 자전거 번호로만 지역을 골라 단말 원문과 Rental 응답을 그대로 전달한다")
    void forward(String tenant, String externalTenant, String endpoint) {
        var target = tenant.equals("001") ? RENTAL_001 : RENTAL_002;
        var other = tenant.equals("001") ? RENTAL_002 : RENTAL_001;
        String path = "/device/rental/bikes/" + tenant + "-000123/" + endpoint;
        byte[] body = """
                {
                  "deviceKey": "AQI=", "signedPayload" : "AwQ=", "signature":"BQY=",
                  "events": [ {"signedPayload":"Bwg=", "signature":"CQo="} ]
                }
                """.getBytes(UTF_8);
        byte[] reply = "{ \"data\": {\"ackSeq\": 7, \"discardedSeqs\": []} }\r\n".getBytes(UTF_8);
        target.stubFor(
                post(urlEqualTo(path)).willReturn(ok().withBody(reply).withHeader("Content-Type", "application/json")));

        var request = device(path, externalTenant);
        if (endpoint.equals("status-reports")) request.header("Authorization", "Bearer injected");
        request.bodyValue(body)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .consumeWith(result -> assertThat(result.getResponseBody()).containsExactly(reply));

        other.verify(0, anyRequestedFor(anyUrl()));
        var calls = target.findAll(anyRequestedFor(anyUrl()));
        assertThat(calls).hasSize(1);
        var received = calls.getFirst();
        assertThat(received.header("Idempotency-Key").values()).containsExactly("device-001");
        assertThat(received.getBody()).containsExactly(body);
        assertThat(received.header("X-Tenant-ID").values()).containsExactly(tenant);
        assertThat(received.header("X-Internal-Service").values()).containsExactly("gateway");
        assertThat(received.header("X-Internal-Token").values()).containsExactly("test-gateway");
        assertThat(received.header("X-Request-ID").values())
                .singleElement()
                .asString()
                .isNotBlank()
                .isNotEqualTo("injected");
        assertThat(received.getHeaders().keys())
                .noneMatch(
                        name -> name.matches(
                                "(?i)Authorization|CloudFront-Viewer-Address|X-(User-.*|Session-.*|Account-Status-Version|Internal-Extra)"));
    }

    @ParameterizedTest
    @CsvSource({
        "events,400,RNT_INVALID_REQUEST,입력값을 확인해 주세요",
        "events,401,RNT_DEVICE_SIGNATURE_INVALID,단말 서명이 맞지 않습니다",
        "events,404,RNT_BIKE_NOT_FOUND,자전거 번호를 다시 확인해 주세요",
        "status-reports,400,RNT_INVALID_REQUEST,입력값을 확인해 주세요",
        "status-reports,401,RNT_DEVICE_SIGNATURE_INVALID,단말 서명이 맞지 않습니다",
        "status-reports,404,RNT_BIKE_NOT_FOUND,자전거 번호를 다시 확인해 주세요"
    })
    @DisplayName("F-GWY-03 API-RNT-11·12 Rental의 오류 응답도 Gateway가 바꾸거나 재전송하지 않는다")
    void rentalRejection(String endpoint, int status, String code, String message) {
        String path = "/device/rental/bikes/002-000123/" + endpoint;
        byte[] rejection = """
                {"code":"%s","message":"%s","requestId":"rental-request"}
                """.formatted(code, message).getBytes(UTF_8);
        RENTAL_002.stubFor(post(urlEqualTo(path))
                .willReturn(aResponse()
                        .withStatus(status)
                        .withBody(rejection)
                        .withHeader("Content-Type", "application/json")));
        client.post()
                .uri("/api" + path)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody()
                .consumeWith(result -> assertThat(result.getResponseBody()).containsExactly(rejection));
        RENTAL_002.verify(1, postRequestedFor(urlEqualTo(path)));
        RENTAL_001.verify(0, anyRequestedFor(anyUrl()));
    }

    private String gatewayError(WebTestClient.ResponseSpec response, int status, String code) {
        var error = response.expectStatus()
                .isEqualTo(status)
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
        assertThat(error.propertyNames()).containsExactlyInAnyOrder("code", "message", "requestId");
        assertThat(error.get("code").asString()).isEqualTo(code);
        // GatewayContractTest가 안내 문구와 명세서 6장을 대조한다.
        assertThat(error.get("message").asString())
                .isEqualTo(new GatewayFailure(status, code.substring(4)).clientMessage());
        String requestId = error.get("requestId").asString();
        assertThat(requestId).isNotBlank().isNotEqualTo("injected");
        return requestId;
    }

    @ParameterizedTest
    @CsvSource({
        "000-000123,400,GWY_TENANT_ID_INVALID",
        "00X-000123,400,GWY_TENANT_ID_INVALID",
        "00,400,GWY_TENANT_ID_INVALID",
        "999-000123,404,GWY_TENANT_NOT_FOUND",
        "003-000123,410,GWY_TENANT_REMOVED",
        "005-000123,410,GWY_TENANT_REMOVED"
    })
    @DisplayName("F-GWY-03 D-GWY-14 잘못된 번호·미등록·철거·차단 지역은 유효한 외부 헤더가 있어도 전달하지 않는다")
    void rejectRegion(String bikeNo, int status, String code) {
        gatewayError(
                device("/device/rental/bikes/" + bikeNo + "/events", "001")
                        .bodyValue("{}")
                        .exchange(),
                status,
                code);
        RENTAL_001.verify(0, anyRequestedFor(anyUrl()));
        RENTAL_002.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    @DisplayName("F-GWY-03 RT-GWY-07 단말 경로에 등록하지 않은 메서드는 전달하지 않는다")
    void wrongMethod() {
        gatewayError(
                client.get().uri("/api/device/rental/bikes/001-000123/events").exchange(), 404, "GWY_ROUTE_NOT_FOUND");
        RENTAL_001.verify(0, anyRequestedFor(anyUrl()));
        RENTAL_002.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    @DisplayName("F-GWY-03 RT-GWY-07 1MB를 넘는 단말 메시지는 전달하지 않는다")
    void oversized() {
        gatewayError(
                device("/device/rental/bikes/001-000123/status-reports", "002")
                        .bodyValue(new byte[1024 * 1024 + 1])
                        .exchange(),
                413,
                "GWY_BODY_TOO_LARGE");
        RENTAL_001.verify(0, anyRequestedFor(anyUrl()));
        RENTAL_002.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    @DisplayName("F-GWY-03 E1 Rental 접속이 거절되면 한 번만 연결을 시도하고 503으로 답한다")
    void connectionRefused() {
        attempts.set(0);
        gatewayError(
                device("/device/rental/bikes/004-000123/events", "001")
                        .bodyValue("{}")
                        .exchange(),
                503,
                "GWY_UPSTREAM_UNAVAILABLE");
        assertThat(attempts.get()).isOne();
        RENTAL_001.verify(0, anyRequestedFor(anyUrl()));
        RENTAL_002.verify(0, anyRequestedFor(anyUrl()));
    }

    private void assertSingleRequest(WireMockExtension rental, String path, String requestId) {
        rental.verify(1, anyRequestedFor(anyUrl()));
        rental.verify(postRequestedFor(urlEqualTo(path)).withHeader("X-Request-ID", equalTo(requestId)));
    }

    @Test
    @DisplayName("F-GWY-03 E1 Rental이 응답 없이 연결을 끊으면 503으로 답하고 사건을 다시 보내지 않는다")
    void disconnected() {
        String path = "/device/rental/bikes/001-000123/events";
        RENTAL_001.stubFor(post(urlEqualTo(path)).willReturn(aResponse().withFault(Fault.EMPTY_RESPONSE)));
        var requestId = gatewayError(device(path, "002").bodyValue("{}").exchange(), 503, "GWY_UPSTREAM_UNAVAILABLE");
        assertSingleRequest(RENTAL_001, path, requestId);
        RENTAL_002.verify(0, anyRequestedFor(anyUrl()));
    }

    @Test
    @DisplayName("F-GWY-03 E1 Rental 응답 대기 10초를 넘기면 504로 답하고 상태 보고를 다시 보내지 않는다")
    void timeout() {
        String path = "/device/rental/bikes/002-000123/status-reports";
        RENTAL_002.stubFor(post(urlEqualTo(path)).willReturn(ok().withFixedDelay(12000)));
        long start = System.nanoTime();
        var requestId = gatewayError(device(path, "001").bodyValue("{}").exchange(), 504, "GWY_UPSTREAM_TIMEOUT");
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofSeconds(10));
        assertSingleRequest(RENTAL_002, path, requestId);
        RENTAL_001.verify(0, anyRequestedFor(anyUrl()));
    }
}
