package com.moduta.notification.infra.push;

import static com.moduta.notification.application.port.PushProvider.Outcome.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.*;

import com.moduta.notification.application.port.PushProvider.*;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.*;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** F-NTF-03 알림 저장 및 전송. 가짜 제공사만 사용한다. */
class FcmPushProviderTest {
    private static final Instant DEADLINE = Instant.parse("2027-01-01T00:05:00.500Z");
    private Instant now = Instant.parse("2027-01-01T00:00:00.750Z");
    private final JsonMapper json = JsonMapper.builder().build();
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicReference<String> payload = new AtomicReference<>();
    private final AtomicReference<String> auth = new AtomicReference<>();
    private HttpServer server;
    private FcmPushProvider provider;

    @TempDir
    Path directory;

    private Path file;
    private String retryAfter = "180";
    private Duration timeout = Duration.ofSeconds(10);

    private void setup(int status, String body) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0), 0);
        server.createContext("/messages:send", exchange -> {
            try (exchange) {
                calls.incrementAndGet();
                auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
                payload.set(new String(exchange.getRequestBody().readAllBytes(), UTF_8));
                if (status == 0) return;
                if (status == -1) {
                    try {
                        Thread.sleep(1500);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return;
                }
                if (status == 429 || status == 503)
                    exchange.getResponseHeaders().add("Retry-After", retryAfter);
                byte[] response = body.getBytes(UTF_8);
                exchange.sendResponseHeaders(status, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        file = Files.writeString(directory.resolve("access"), "fake.first");
        provider = new FcmPushProvider(
                json,
                () -> now,
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/messages:send"),
                file,
                timeout);
    }

    @Test
    @DisplayName("F-NTF-03 E3 · 날짜로 받은 재시도 하한보다 일찍 시작하지 않는다")
    void date() throws IOException {
        var until = ZonedDateTime.now(ZoneOffset.UTC).plusMinutes(4).withNano(0);
        retryAfter = DateTimeFormatter.RFC_1123_DATE_TIME.format(until);
        setup(503, "{\"error\":{\"code\":503,\"status\":\"UNAVAILABLE\"}}");
        var result = provider.prepare().send("test-device", "n1", DEADLINE);
        assertThat(result.outcome()).isEqualTo(UNAVAILABLE);
        assertThat(Instant.now().plus(result.retryAfter())).isAfterOrEqualTo(until.toInstant());
    }

    @Test
    @DisplayName("F-NTF-03 E3 · 연결 수립 시간 초과만 재시도하고 응답 시간 초과·단절은 결과 불명이다")
    void connectionTimeout() {
        assertThat(FcmPushProvider.transportFailure(new HttpConnectTimeoutException("connect")))
                .isEqualTo(UNAVAILABLE);
        assertThat(FcmPushProvider.transportFailure(new HttpTimeoutException("response")))
                .isEqualTo(UNKNOWN);
        assertThat(FcmPushProvider.transportFailure(new SocketException("reset")))
                .isEqualTo(UNKNOWN);
    }

    @Test
    @DisplayName("F-NTF-03 E3 · 연결 거절은 전송 전 미전달로 구분한다")
    void refusedBeforeSend() throws IOException {
        setup(200, "{}");
        close();
        assertThat(provider.prepare().send("test-device", "n1", DEADLINE).outcome())
                .isEqualTo(UNAVAILABLE);
        assertThat(calls).hasValue(0);
    }

    @Test
    @DisplayName("F-NTF-03 E3 · 제공사가 요청 수신 후 응답하지 않아도 자동 재요청하지 않는다")
    void timeout() throws IOException {
        timeout = Duration.ofMillis(500);
        setup(-1, "");
        assertThat(provider.prepare().send("test-device", "n1", DEADLINE).outcome())
                .isEqualTo(UNKNOWN);
        assertThat(calls).hasValue(1);
    }

    @AfterEach
    void close() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    @DisplayName("F-NTF-03 기본 · 공통 안내와 알림 번호만 전송하고 단기 인증 교체를 반영한다")
    void accepted() throws IOException {
        setup(200, "{\"name\":\"projects/test/messages/1\"}");
        assertThat(provider.prepare().send("test-device", "n1", DEADLINE).outcome())
                .isEqualTo(ACCEPTED);
        assertThat(auth.get()).isEqualTo("Bearer fake.first");
        assertThat(json.readTree(payload.get())).isEqualTo(json.readTree("""
            {"message":{"token":"test-device","notification":{"title":"모두타","body":"새 알림이 있습니다."},
            "data":{"notificationId":"n1"},"android":{"ttl":"299s"},
            "apns":{"headers":{"apns-expiration":"1798761900"}}}}
            """));
        Files.writeString(file, "fake.second");
        provider.prepare().send("test-device", "n2", DEADLINE);
        assertThat(auth.get()).isEqualTo("Bearer fake.second");
        Files.delete(file);
        assertThatThrownBy(provider::prepare)
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("FCM credential unavailable");
        assertThat(calls).hasValue(2);
    }

    @ParameterizedTest
    @CsvSource({
        "1,0s,0",
        "999,0s,0",
        "1000,1s,1798761601",
        "1999,1s,1798761602",
        "2419200000,2419200s,1801180800",
        "2419201000,2419200s,1801180801"
    })
    @DisplayName("F-NTF-03 기본 · 1초 미만은 즉시 전달만 요청하고 Android 보관 시간은 최대 28일이다")
    void lifespan(long millis, String ttl, String expiration) throws IOException {
        setup(200, "{\"name\":\"projects/test/messages/1\"}");
        var result = provider.prepare().send("test-device", "n1", now.plusMillis(millis));
        assertThat(result.outcome()).isEqualTo(ACCEPTED);
        assertLifespan(ttl, expiration);
        assertThat(calls).hasValue(1);
    }

    @Test
    @DisplayName("F-NTF-03 E3·E5 · 재시도는 최초 종료 시각까지 남은 초만 보내고 기한부터 호출하지 않는다")
    void retryUntilDeadline() throws IOException {
        setup(503, "{\"error\":{\"code\":503,\"status\":\"UNAVAILABLE\"}}");
        var first = provider.prepare().send("test-device", "n1", DEADLINE);
        assertThat(first.outcome()).isEqualTo(UNAVAILABLE);
        assertLifespan("299s", "1798761900");
        now = now.plus(first.retryAfter());
        assertThat(provider.prepare().send("test-device", "n1", DEADLINE).outcome())
                .isEqualTo(UNAVAILABLE);
        assertLifespan("119s", "1798761900");
        var sender = provider.prepare();
        now = DEADLINE;
        assertThat(sender.send("test-device", "n1", DEADLINE).outcome()).isEqualTo(EXPIRED);
        now = now.plusNanos(1);
        assertThat(provider.prepare().send("test-device", "n2", DEADLINE).outcome())
                .isEqualTo(EXPIRED);
        assertThat(calls).hasValue(2);
    }

    private void assertLifespan(String ttl, String expiration) {
        var message = json.readTree(payload.get()).path("message");
        assertThat(message.path("android").path("ttl")).isEqualTo(json.valueToTree(ttl));
        assertThat(message.path("apns").path("headers").path("apns-expiration"))
                .isEqualTo(json.valueToTree(expiration));
    }

    @ParameterizedTest
    @CsvSource({
        "429,RESOURCE_EXHAUSTED,QUOTA_EXCEEDED",
        "503,UNAVAILABLE,UNAVAILABLE",
        "500,INTERNAL,UNKNOWN",
        "404,NOT_FOUND,REJECTED",
        "400,INVALID_ARGUMENT,REJECTED",
        "401,UNAUTHENTICATED,REJECTED",
        "403,PERMISSION_DENIED,REJECTED"
    })
    @DisplayName("F-NTF-03 E3·E4 · 명시적인 일시 거부만 재시도하고 일반 오류로 등록을 해제하지 않는다")
    void error(int status, String reason, Outcome expected) throws IOException {
        setup(status, """
            {"error":{"code":%d,"status":"%s","message":"private","details":[{"errorCode":"UNREGISTERED"}]}}
            """.formatted(status, reason));
        var result = provider.prepare().send("test-device", "n1", DEADLINE);
        assertThat(result.outcome()).isEqualTo(expected);
        assertThat(result.retryAfter())
                .isEqualTo(status == 429 || status == 503 ? Duration.ofMinutes(3) : Duration.ZERO);
        assertThat(calls).hasValue(1);
    }

    @Test
    @DisplayName("F-NTF-03 E3 · FCM 상세 유형이 없는 플랫폼 오류 문구로 공통 인증 실패를 무시하지 않는다")
    void untypedAuthError() throws IOException {
        setup(401, """
            {"error":{"code":401,"status":"UNAUTHENTICATED","message":"private-response",
              "details":[{"errorCode":"THIRD_PARTY_AUTH_ERROR"}]}}
            """);
        var result = provider.prepare().send("test-device", "n1", DEADLINE);
        assertThat(result.authFailure()).isEqualTo(AuthFailure.COMMON);
        assertThat(result.toString()).doesNotContain("private-response", "fake.first", "test-device");
    }

    @ParameterizedTest
    @ValueSource(strings = {"broken", "{}", "{\"error\":{\"code\":404}}", ""})
    @DisplayName("F-NTF-03 E3 · 본문을 신뢰할 수 없는 401은 결과 불명과 회차 중단을 함께 알린다")
    void malformedAuthError(String body) throws IOException {
        setup(401, body);
        var result = provider.prepare().send("test-device", "n1", DEADLINE);
        assertThat(result.outcome()).isEqualTo(UNKNOWN);
        assertThat(result.authFailure()).isEqualTo(AuthFailure.UNCLASSIFIED);
        assertThat(calls).hasValue(1);
    }

    @Test
    @DisplayName("F-NTF-03 E4 · FCM 상세 유형까지 확인한 영구 무효만 구별한다")
    void invalid() throws IOException {
        setup(404, """
           {"error":{"code":404,"status":"NOT_FOUND","details":[
           {"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"UNREGISTERED"}]}}
           """);
        assertThat(provider.prepare().send("test-device", "n1", DEADLINE).outcome())
                .isEqualTo(TOKEN_INVALID);
    }

    @ParameterizedTest
    @CsvSource({"0,closed", "200,broken", "200,{}", "503,broken", "429,{}"})
    @DisplayName("F-NTF-03 E3 · 응답 단절과 잘못된 결과는 한 번만 호출하고 불명으로 남긴다")
    void uncertain(int status, String response) throws IOException {
        setup(status, response);
        assertThat(provider.prepare().send("test-device", "n1", DEADLINE).outcome())
                .isEqualTo(UNKNOWN);
        assertThat(calls).hasValue(1);
    }
}
