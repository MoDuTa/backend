package com.moduta.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.moduta.gateway.route.GatewayRules;
import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.*;
import java.net.*;
import java.net.http.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.test.context.*;

@Tag("integration")
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayRoutingIntegrationTest {
    static final String USER = UUID.randomUUID().toString(),
            SID = UUID.randomUUID().toString();
    static final HttpClient CLIENT = HttpClient.newHttpClient();
    static KeyPair pair;
    static WireMockServer upstream;

    private static int checks() {
        return upstream.findAll(postRequestedFor(urlEqualTo("/internal/account/session-checks")))
                .size();
    }

    private static LoggedRequest forwarded() {
        return upstream.findAll(anyRequestedFor(urlMatching("/(?!internal/).*")))
                .getFirst();
    }

    static final String SESSION = """
            {"result":"VALID","accountId":"%s","roleCode":"CENTRAL_MASTER","accountStatus":"ACTIVE",
            "sessionId":"%s","sessionVersion":3,"sessionType":"NORMAL","isLogoutOnly":false,
            "sessionAbsoluteExpiresAt":"%s","recordNo":3}
            """.formatted(USER, SID, Instant.now().plusSeconds(300));

    @DynamicPropertySource
    static void config(DynamicPropertyRegistry props) throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        pair = generator.generateKeyPair();
        upstream = new WireMockServer(wireMockConfig().dynamicPort().bindAddress("127.0.0.1"));
        upstream.start();
        upstream.stubFor(get(urlEqualTo("/internal/account/signing-keys")).willReturn(okJson("""
            {"data":{"keys":[{"keyId":"fixture","algorithm":"RS256","use":"CURRENT","validFrom":"2020-01-01T00:00:00Z","publicKey":"%s"}],"issuedAt":"%s"}}
            """.formatted(
                        Base64.getEncoder().encodeToString(pair.getPublic().getEncoded()), Instant.now()))));
        upstream.stubFor(
                post(urlEqualTo("/internal/account/session-checks")).willReturn(okJson("{\"data\":" + SESSION + "}")));
        upstream.stubFor(any(urlMatching("/(?!internal/).*"))
                .willReturn(ok("{{{request.url}}}").withTransformers("response-template")));
        props.add("moduta.local.ports[gateway.central]", () -> 0);
        props.add("moduta.local.ports[account.central]", upstream::port);
        props.add("moduta.local.ports[tenant.central]", upstream::port);
        props.add("moduta.gateway.regions[001]", () -> "ACTIVE");
        props.add("moduta.gateway.regions[002]", () -> "REMOVED");
        props.add("moduta.local.ports[station.region-001]", upstream::port);
        props.add("moduta.internal.token", () -> "test-gateway");
        props.add("moduta.gateway.limit-key", () -> UUID.randomUUID().toString());
    }

    @BeforeEach
    void resetRequests() {
        upstream.resetRequests();
    }

    @AfterAll
    static void stop() {
        if (upstream != null) upstream.stop();
    }

    @LocalServerPort
    int port;

    @Autowired
    GatewayRules rules;

    @Autowired
    ReactiveStringRedisTemplate redis;

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + path))
                .timeout(Duration.ofSeconds(10))
                .header("X-Internal-Service", "injected")
                .header("X-Internal-Token", "injected")
                .header("X-User-ID", "injected")
                .header("X-Session-ID", "injected")
                .header("X-Request-ID", "injected")
                .header("X-Tenant-ID", "002");
    }

    private HttpResponse<String> send(HttpRequest.Builder r) throws Exception {
        return CLIENT.send(r.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String token(int seconds) throws Exception {
        return token(USER, seconds);
    }

    private String token(String user, int seconds) throws Exception {
        Instant now = Instant.now();
        var jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("fixture").build(),
                new JWTClaimsSet.Builder()
                        .issuer("account")
                        .audience("gateway")
                        .subject(user)
                        .claim("sessionId", SID)
                        .claim("sessionVersion", 3L)
                        .issueTime(Date.from(now.minusSeconds(30)))
                        .expirationTime(Date.from(now.plusSeconds(seconds)))
                        .build());
        jwt.sign(new RSASSASigner(pair.getPrivate()));
        return "Bearer " + jwt.serialize();
    }

    @Test
    @DisplayName("F-GWY-02 공개 요청 처리에서 소셜 가입과 소셜 전용 계정 등록을 차단하고 F-GWY-01 소셜 연결은 로그인을 요구한다")
    void socialLoginOnly() throws Exception {
        for (String path : List.of("/account/signups/social", "/me/account/login-credentials")) {
            var denied = send(request(path).POST(HttpRequest.BodyPublishers.noBody()));
            assertThat(denied.statusCode()).isEqualTo(404);
            assertThat(denied.body()).contains("GWY_ROUTE_NOT_FOUND");
        }
        for (String path : List.of(
                "/me/account/social-links/authorizations",
                "/me/account/social-links/callbacks",
                "/me/account/social-links/unlinks")) {
            assertThat(send(request(path).POST(HttpRequest.BodyPublishers.noBody()))
                            .statusCode())
                    .isEqualTo(401);
        }
        for (String path : List.of("/account/social/login-authorizations", "/account/social/login-callbacks")) {
            var rule = GatewayRules.match(rules.compile(), "POST", "/api" + path);
            assertThat(rule.access()).isEqualTo(GatewayRules.Access.PUBLIC);
            assertThat(rule.id()).isEqualTo("RT-GWY-64");
        }
    }

    @Test
    @DisplayName("F-GWY-02 공개 요청 처리에서 내부 경로와 위조 헤더를 차단하고 외부 접두어를 한 번 제거한다")
    void publicPaths() throws Exception {
        assertThat(rules.rules()).hasSize(88);
        assertThat(send(request("/internal/account/signing-keys")).statusCode()).isEqualTo(404);
        assertThat(send(request("/tenant/tenants").POST(HttpRequest.BodyPublishers.noBody()))
                        .statusCode())
                .isEqualTo(404);
        var response = send(request("/tenant/tenants?purpose=MAP").header("Authorization", "Bearer injected"));
        assertThat(response.body()).isEqualTo("/tenant/tenants?purpose=MAP");
        var headers = forwarded();
        assertThat(headers.getHeader("Authorization")).isNull();
        assertThat(headers.getHeader("X-User-ID")).isNull();
        assertThat(headers.getHeader("X-Tenant-ID")).isNull();
        assertThat(headers.getHeader("X-Session-ID")).isNull();
        assertThat(headers.getHeader("X-Internal-Service")).isEqualTo("gateway");
        assertThat(headers.getHeader("X-Request-ID")).isNotEqualTo("injected");
    }

    @Test
    @DisplayName("F-GWY-01 로그인이 필요한 요청 처리와 F-GWY-04 서명 공개키 갱신은 원본과 사본을 대조하고 만료·권한을 확인한다")
    void protectedPaths() throws Exception {
        String url = "/central/tenant/tenants";
        assertThat(send(request(url)).statusCode()).isEqualTo(401);
        assertThat(send(request(url).header("Authorization", token(-1))).body()).contains("GWY_TOKEN_EXPIRED");
        String access = token(300);
        String key = "account:session:" + USER;
        redis.opsForValue()
                .set(key, "{\"needsSourceCheck\":true,\"recordNo\":4}")
                .block();
        int before = checks();
        var response = send(request(url).header("Authorization", access));
        assertThat(response.body()).isEqualTo(url);
        assertThat(checks()).isEqualTo(before + 1);
        assertThat(forwarded().getHeader("X-User-ID")).isEqualTo(USER);
        assertThat(forwarded().getHeader("X-Session-ID")).isEqualTo(SID);
        redis.opsForValue().set(key, SESSION).block();
        assertThat(send(request("/admin/tenant/tenants/001").header("Authorization", access))
                        .statusCode())
                .isEqualTo(403);
        assertThat(checks()).isEqualTo(before + 1);
        redis.opsForValue()
                .set(key, SESSION.replace("NORMAL", "FIRST_CHANGE_RESTRICTED"))
                .block();
        assertThat(send(request(url).header("Authorization", access)).body()).contains("GWY_PASSWORD_CHANGE_REQUIRED");
        redis.opsForValue()
                .set(key, SESSION.replace(SID, UUID.randomUUID().toString()))
                .block();
        assertThat(send(request(url).header("Authorization", access)).body()).contains("GWY_SESSION_ENDED");
    }

    @Test
    @DisplayName("F-GWY-01 로그인이 필요한 요청 처리에서 서명이 일치하지 않으면 세션 조회 전에 차단한다")
    void invalidSignature() throws Exception {
        String access = token(300);
        int start = access.lastIndexOf('.') + 1;
        String changed =
                access.substring(0, start) + (access.charAt(start) == 'A' ? 'B' : 'A') + access.substring(start + 1);
        int before = checks();
        var response = send(request("/central/tenant/tenants").header("Authorization", changed));
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("GWY_AUTH_REQUIRED");
        assertThat(checks()).isEqualTo(before);
    }

    @Test
    @DisplayName("F-GWY-01 로그인이 필요한 요청 처리에서 사본이 없고 원본 확인도 실패하면 전달하지 않는다")
    void unavailableSession() throws Exception {
        redis.delete("account:session:" + USER).block();

        var failure = upstream.stubFor(post(urlEqualTo("/internal/account/session-checks"))
                .atPriority(1)
                .willReturn(aResponse().withStatus(503)));
        try {
            var response = send(request("/central/tenant/tenants").header("Authorization", token(300)));
            assertThat(response.statusCode()).isEqualTo(503);
            assertThat(response.body()).contains("GWY_SESSION_CHECK_UNAVAILABLE");
            upstream.verify(0, getRequestedFor(urlEqualTo("/central/tenant/tenants")));
        } finally {
            upstream.removeStub(failure);
        }
    }

    @Test
    @DisplayName("F-GWY-02 공개 요청 처리에서 지역을 구분하고 F-GWY-01 로그인이 필요한 요청 처리에서 타 관할은 차단한다")
    void regionalPaths() throws Exception {
        String path = "/station/maps";
        assertThat(send(request(path).setHeader("X-Tenant-ID", "000")).statusCode())
                .isEqualTo(400);
        assertThat(send(request(path)).statusCode()).isEqualTo(410);
        assertThat(send(request(path).setHeader("X-Tenant-ID", "001")).body()).isEqualTo(path);
        assertThat(forwarded().getHeader("X-Tenant-ID")).isEqualTo("001");
        String tenant = SESSION.replace("CENTRAL_MASTER\"", "TENANT_MASTER\",\"tenantId\":\"002\"");
        redis.opsForValue().set("account:session:" + USER, tenant).block();
        var mismatch = send(request("/admin/station/stations")
                .setHeader("X-Tenant-ID", "001")
                .header("Authorization", token(300)));
        assertThat(mismatch.statusCode()).isEqualTo(403);
        assertThat(mismatch.body()).contains("GWY_TENANT_MISMATCH");
    }

    @Test
    @DisplayName("F-GWY-01 E6 소셜 연결 해제와 재인증을 같은 회원 한도에 합산하고 다른 경로는 제외한다")
    void sharedReauthenticationLimit() throws Exception {
        var key = "account:session:" + USER;
        var access = token(300);
        redis.opsForValue()
                .set(key, SESSION.replace("CENTRAL_MASTER", "CITIZEN"))
                .block();
        try {
            for (int i = 0; i < 7; i++) {
                var path = i % 2 == 0 ? "/me/account/security-reauths" : "/me/account/social-links/unlinks";
                var response = send(request(path)
                        .header("CloudFront-Viewer-Address", "192.0.2." + (i + 1) + ":44")
                        .header("Authorization", access)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{}")));
                if (i < 5) {
                    assertThat(response.statusCode()).isEqualTo(200);
                } else {
                    assertThat(response.statusCode()).isEqualTo(429);
                    assertThat(response.body()).contains("GWY_RATE_LIMITED");
                    assertThat(Integer.parseInt(
                                    response.headers().firstValue("Retry-After").orElseThrow()))
                            .isBetween(1, 60);
                }
            }
            upstream.verify(3, postRequestedFor(urlEqualTo("/me/account/security-reauths")));
            upstream.verify(2, postRequestedFor(urlEqualTo("/me/account/social-links/unlinks")));
            assertThat(send(request("/me/account").header("Authorization", access))
                            .statusCode())
                    .isEqualTo(200);
        } finally {
            redis.delete(key).block();
        }
    }

    @Test
    @DisplayName("F-GWY-01 E6 비밀번호 변경과 탈퇴 신청은 재인증·연결 해제와 회원별 한도를 공유한다")
    void sharedAccountLimit() throws Exception {
        var user = UUID.randomUUID().toString();
        var key = "account:session:" + user;
        var access = token(user, 300);
        redis.opsForValue()
                .set(key, SESSION.replace(USER, user).replace("CENTRAL_MASTER", "CITIZEN"))
                .block();
        var rejected = upstream.stubFor(put(urlEqualTo("/me/account/password"))
                .atPriority(1)
                .willReturn(aResponse().withStatus(400)));
        try {
            var paths = List.of(
                    "password",
                    "withdrawals",
                    "security-reauths",
                    "social-links/unlinks",
                    "withdrawals",
                    "password",
                    "withdrawals",
                    "security-reauths",
                    "social-links/unlinks");
            for (int i = 0; i < paths.size(); i++) {
                var path = paths.get(i);
                var response = send(request("/me/account/" + path)
                        .header("Authorization", access)
                        .header("Content-Type", "application/json")
                        .method(path.equals("password") ? "PUT" : "POST", HttpRequest.BodyPublishers.ofString("{}")));
                if (i < 5) {
                    assertThat(response.statusCode()).isEqualTo(i == 0 ? 400 : 200);
                } else {
                    assertThat(response.statusCode()).isEqualTo(429);
                    assertThat(response.body()).contains("GWY_RATE_LIMITED");
                    assertThat(response.headers().firstValue("Retry-After")).isPresent();
                }
            }
            upstream.verify(1, putRequestedFor(urlEqualTo("/me/account/password")));
            upstream.verify(2, postRequestedFor(urlEqualTo("/me/account/withdrawals")));
            upstream.verify(1, postRequestedFor(urlEqualTo("/me/account/security-reauths")));
            upstream.verify(1, postRequestedFor(urlEqualTo("/me/account/social-links/unlinks")));
            assertThat(send(request("/me/account/withdrawal-receipts")
                                    .header("Authorization", access)
                                    .POST(HttpRequest.BodyPublishers.noBody()))
                            .statusCode())
                    .isEqualTo(200);
            assertThat(send(request("/account/withdrawal-results").POST(HttpRequest.BodyPublishers.noBody()))
                            .statusCode())
                    .isEqualTo(200);
        } finally {
            upstream.removeStub(rejected);
            redis.delete(key).block();
        }
    }

    @Test
    @DisplayName("F-GWY-01 최초 변경 제한 세션은 비밀번호 변경만 허용하고 같은 회원별 한도를 적용한다")
    void initialPasswordLimit() throws Exception {
        var user = UUID.randomUUID().toString();
        var key = "account:session:" + user;
        var access = token(user, 300);
        redis.opsForValue()
                .set(key, SESSION.replace(USER, user).replace("NORMAL", "FIRST_CHANGE_RESTRICTED"))
                .block();
        try {
            assertThat(send(request("/me/account/withdrawals")
                                    .header("Authorization", access)
                                    .POST(HttpRequest.BodyPublishers.noBody()))
                            .statusCode())
                    .isEqualTo(403);
            for (int i = 0; i < 6; i++) {
                var response = send(request("/me/account/password")
                        .header("Authorization", access)
                        .PUT(HttpRequest.BodyPublishers.ofString("{}")));
                assertThat(response.statusCode()).isEqualTo(i < 5 ? 200 : 429);
            }
            upstream.verify(5, putRequestedFor(urlEqualTo("/me/account/password")));
            upstream.verify(0, postRequestedFor(urlEqualTo("/me/account/withdrawals")));
        } finally {
            redis.delete(key).block();
        }
    }

    @Test
    @DisplayName("F-GWY-01 E10 재인증 한도를 확인할 수 없으면 요청을 차단한다")
    void unavailableReauthenticationLimit() {
        for (var path : List.of("password", "withdrawals", "security-reauths", "social-links/unlinks")) {
            assertLimitUnavailable("/me/account/" + path, path.equals("password") ? "PUT" : "POST");
        }
    }

    private void assertLimitUnavailable(String path, String method) {
        var match = GatewayRules.resolve(rules.compile(), method, "/api" + path);
        var session = com.moduta.gateway.session.VerifiedSession.builder()
                .accountId(USER)
                .build();
        var request = new com.moduta.gateway.route.VerifiedRequest(
                "test",
                match,
                path,
                new com.moduta.gateway.route.Destinations.Target("http://127.0.0.1", null),
                session);
        var unavailable = org.mockito.Mockito.mock(ReactiveStringRedisTemplate.class, invocation -> {
            throw new IllegalStateException("redis unavailable");
        });
        var limits = new com.moduta.gateway.limit.RequestLimits(
                unavailable, new tools.jackson.databind.ObjectMapper(), "test");
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> limits.check(request, null, new byte[0]).block())
                .isInstanceOfSatisfying(com.moduta.gateway.error.GatewayFailure.class, failure -> {
                    assertThat(failure.getStatus()).isEqualTo(503);
                    assertThat(failure.getCode()).isEqualTo("GWY_LIMIT_UNAVAILABLE");
                });
    }

    @Test
    @DisplayName("F-GWY-02 공개 요청 처리에서 로그인 식별자를 정규화하고 IP와 조합해 여섯 번째 요청을 차단한다")
    void limits() throws Exception {
        for (int i = 0; i < 6; i++) {
            String id = i % 2 == 0 ? "test" : " TEST ";
            var response = send(request("/account/logins/admin")
                    .header("CloudFront-Viewer-Address", "192.0.2.1:44")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{\"loginId\":\"" + id + "\"}")));
            assertThat(response.statusCode()).as(response.body()).isEqualTo(i < 5 ? 200 : 429);
            if (i == 5) assertThat(response.headers().firstValue("Retry-After")).isPresent();
        }
    }

    @Autowired
    io.micrometer.core.instrument.MeterRegistry metrics;

    @Test
    @DisplayName("F-GWY-01 로그인이 필요한 요청 처리에서 거절된 요청도 규칙과 등록 경로별로 측정한다")
    void accessMetrics() throws Exception {
        var timer = metrics.timer(
                "moduta.gateway.requests", "rule", "RT-GWY-61", "path", "/central/tenant/**", "status", "401");
        long before = timer.count();
        assertThat(send(request("/central/tenant/tenants?keyword=sample")).statusCode())
                .isEqualTo(401);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(3)).until(() -> timer.count() > before);
    }
}
