package com.moduta.account.infra.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** F-ACC-01 시민 전화번호 회원가입. 실제 HTTP 클라이언트로 Octomo의 상태 코드와 결과를 함께 확인한다. */
class OctomoClientTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private HttpServer server;
    private OctomoClient client;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(
                new InetSocketAddress(java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0), 0);
        client = new OctomoClient(
                json, "fixture", "http://127.0.0.1:" + server.getAddress().getPort() + "/octomo/v1");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private boolean lookup(int status, String response) {
        server.createContext("/octomo/v1/public/message/exists", exchange -> {
            try (exchange) {
                var request = json.readTree(exchange.getRequestBody());
                boolean valid = "POST".equals(exchange.getRequestMethod())
                        && "Octomo fixture".equals(exchange.getRequestHeaders().getFirst("Authorization"))
                        && "01000000001".equals(request.path("mobileNum").asString())
                        && "MoDuTa test".equals(request.path("text").asString())
                        && request.path("withinMinutes").asInt() == 5;
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(valid ? status : 400, bytes.length);
                exchange.getResponseBody().write(bytes);
            }
        });
        server.start();
        return client.arrived("01000000001", "MoDuTa test");
    }

    @ParameterizedTest
    @ValueSource(ints = {201, 200})
    @DisplayName("F-ACC-01 Octomo 201 및 200에서 exists가 참이면 도착으로 판정한다")
    void arrived(int status) {
        assertThat(lookup(status, "{\"exists\":true}")).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"exists\":false}", "{}", "{\"exists\":\"true\"}", "null", "not-json", ""})
    @DisplayName("F-ACC-01 E3·E5 201이라도 미도착이나 잘못된 응답은 인증하지 않는다")
    void missingOrInvalid(String body) {
        assertThat(lookup(201, body)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404, 429, 500, 503})
    @DisplayName("F-ACC-01 E5 Octomo 오류는 본문에 관계없이 인증을 보류한다")
    void unavailable(int status) {
        assertThat(lookup(status, "{\"exists\":true}")).isFalse();
    }
}
