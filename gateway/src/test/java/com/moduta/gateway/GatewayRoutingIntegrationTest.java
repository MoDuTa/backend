package com.moduta.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import com.moduta.gateway.limit.RequestLimits;
import com.moduta.gateway.route.GatewayRules;
import com.moduta.gateway.session.VerifiedSession;
import java.io.IOException;
import java.net.*;
import java.net.http.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.cloud.gateway.config.HttpClientCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.*;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("integration")
@ActiveProfiles("local")
@org.springframework.context.annotation.Import(com.moduta.common.testsupport.RedisTestConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class GatewayRoutingIntegrationTest {
    static final String USER = UUID.randomUUID().toString(),
            SID = UUID.randomUUID().toString();
    static final HttpClient CLIENT = HttpClient.newHttpClient();
    static GatewayTestTokens tokens;
    static WireMockServer upstream;

    private static final String DEPARTURE_TIMES = "/admin/field-ops/departure-times";
    private static final String CONFLICTS = "/ops/integration/ended/asset-conflicts";
    private static final String RESOLUTION = CONFLICTS + "/E-17/resolution";
    private static final String TIMES = "{\"departureTimes\":[\"09:00\",\"13:00\",\"17:00\"]}";
    private static final Socket unavailable = new Socket();
    private static final AtomicInteger attempts = new AtomicInteger();

    @BeforeAll
    static void reservePort() throws IOException {
        // 다른 프로세스가 쓰지 못하도록 포트만 점유하고 연결은 받지 않는다.
        unavailable.bind(new InetSocketAddress("localhost", 0));
    }

    @TestConfiguration
    static class ConnectionProbe {
        @Bean
        HttpClientCustomizer countAttempts() {
            return client -> client.doOnConnect(config -> attempts.incrementAndGet());
        }
    }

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
        tokens = new GatewayTestTokens();
        upstream = new WireMockServer(wireMockConfig().dynamicPort().bindAddress("127.0.0.1"));
        upstream.start();
        upstream.stubFor(tokens.signingKeys());
        upstream.stubFor(
                post(urlEqualTo("/internal/account/session-checks")).willReturn(okJson("{\"data\":" + SESSION + "}")));
        upstream.stubFor(any(urlMatching("/(?!internal/).*"))
                .willReturn(ok("{{{request.url}}}").withTransformers("response-template")));
        upstream.stubFor(post(urlEqualTo(RESOLUTION)).willReturn(noContent()));
        props.add("moduta.local.ports[gateway.central]", () -> 0);
        props.add("moduta.local.ports[account.central]", upstream::port);
        props.add("moduta.local.ports[tenant.central]", upstream::port);
        props.add("moduta.gateway.regions[001]", () -> "ACTIVE");
        props.add("moduta.gateway.regions[002]", () -> "REMOVED");
        props.add("moduta.local.ports[station.region-001]", upstream::port);
        props.add("moduta.local.ports[rental.region-001]", upstream::port);
        props.add("moduta.gateway.regions[003]", () -> "ACTIVE");
        props.add("moduta.gateway.regions[004]", () -> "BLOCKED");
        props.add("moduta.local.ports[integration.region-001]", upstream::port);
        props.add("moduta.local.ports[field-ops.region-001]", upstream::port);
        props.add("moduta.local.ports[field-ops.region-003]", unavailable::getLocalPort);
        props.add("moduta.local.ports[rental.region-003]", upstream::port);
        props.add("moduta.internal.token", () -> "test-gateway");
        props.add("moduta.gateway.limit-key", () -> UUID.randomUUID().toString());
    }

    @BeforeEach
    void resetRequests() {
        upstream.resetRequests();
    }

    @AfterAll
    static void stop() throws IOException {
        unavailable.close();
        if (upstream != null) upstream.stop();
    }

    @LocalServerPort
    int port;

    @Autowired
    ObjectMapper json;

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
        return token(user, SID, 3L, seconds);
    }

    private String token(String user, String session, long version, int seconds) throws Exception {
        return tokens.issue(user, session, version, seconds);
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
        assertThat(rules.rules())
                .filteredOn(rule -> !rule.service().equals("gateway"))
                .hasSize(89);
        assertThat(rules.rules())
                .filteredOn(rule -> rule.service().equals("gateway"))
                .extracting(GatewayRules.Rule::id)
                .containsExactly("RT-GWY-89");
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
    @DisplayName("RT-GWY-68 F-ACC-08 내 정보 조회는 일반 시민 세션의 회원 번호만 전달한다")
    void citizenProfile() throws Exception {
        String path = "/me/account";
        String access = token(300);
        assertThat(send(request(path)).statusCode()).isEqualTo(401);
        redis.opsForValue().set(SESSION_KEY, SESSION).block();
        assertThat(send(request(path).header("Authorization", access)).statusCode())
                .isEqualTo(403);
        String citizen = SESSION.replace("CENTRAL_MASTER", "CITIZEN");
        redis.opsForValue()
                .set(
                        SESSION_KEY,
                        citizen.replace("NORMAL", "PROCESSING_RESTRICTED").replace("ACTIVE", "WITHDRAWING"))
                .block();
        assertThat(send(request(path).header("Authorization", access)).statusCode())
                .isEqualTo(403);
        upstream.verify(0, getRequestedFor(urlEqualTo(path)));

        redis.opsForValue().set(SESSION_KEY, citizen).block();
        var response = send(request(path)
                .header("Authorization", access)
                .header("X-User-ID", UUID.randomUUID().toString()));
        assertThat(response.statusCode()).isEqualTo(200);
        upstream.verify(1, getRequestedFor(urlEqualTo(path)));
        assertThat(forwarded().getHeaders().getHeader("X-User-ID").values()).containsExactly(USER);
    }

    @Test
    @DisplayName("RT-GWY-68 API-ACC-82 번호 변경 재전송은 종료된 세션을 거절하고 새 세션으로 같은 키와 본문을 전달한다")
    void phoneChangeReplay() throws Exception {
        String path = "/me/account/phone-changes";
        String key = UUID.randomUUID().toString();
        String body = """
                {"newPhone":"01000000002","verificationId":"%s","reauthProof":"fixture"}
                """.formatted(UUID.randomUUID());
        var retry = request(path)
                .header("Idempotency-Key", key)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        String user = UUID.randomUUID().toString();
        String sessionKey = "account:session:" + user;
        String previous = token(user, 300);
        var ended = Map.of("accountId", user, "result", "BLOCKED", "blockReason", "SESSION_MISMATCH");
        redis.opsForValue().set(sessionKey, json.writeValueAsString(ended)).block();

        var denied = send(retry.copy().header("Authorization", previous));
        assertThat(denied.statusCode()).isEqualTo(401);
        assertThat(denied.body()).contains("GWY_SESSION_ENDED");
        upstream.verify(0, postRequestedFor(urlEqualTo(path)));

        String session = UUID.randomUUID().toString();
        var current = sessionFor("CITIZEN")
                .put("accountId", user)
                .put("sessionId", session)
                .put("sessionVersion", 5L);
        redis.opsForValue().set(sessionKey, current.toString()).block();
        var accepted = send(retry.copy().header("Authorization", token(user, session, 5L, 300)));
        assertThat(accepted.statusCode()).isEqualTo(200);
        upstream.verify(
                1,
                postRequestedFor(urlEqualTo(path))
                        .withHeader("X-User-ID", equalTo(user))
                        .withHeader("X-Session-ID", equalTo(session))
                        .withHeader("X-Session-Version", equalTo("5"))
                        .withHeader("Idempotency-Key", equalTo(key))
                        .withRequestBody(equalTo(body)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "?size=20&cursor=a%2Bb%2Fc%3D", "?cursor=c%2Fd%2Be%3D&size=5"})
    @DisplayName("F-GWY-01 RT-GWY-90 일반 ROOT가 선택한 ACTIVE 지역에 미해결 목록 조회의 쿼리 순서와 인코딩을 그대로 전달한다")
    void readAssetConflicts(String query) throws Exception {
        redis.opsForValue().set(SESSION_KEY, sessionFor("ROOT").toString()).block();
        String path = CONFLICTS + query;
        var response = send(request(path).header("Authorization", token(300)).setHeader("X-Tenant-ID", "001"));
        assertThat(response.statusCode()).isEqualTo(200);
        upstream.verify(
                1,
                getRequestedFor(urlEqualTo(path))
                        .withHeader("X-User-ID", equalTo(USER))
                        .withHeader("X-User-Role", equalTo("ROOT"))
                        .withHeader("X-Tenant-ID", equalTo("001")));
    }

    @Test
    @DisplayName("F-GWY-01 RT-GWY-90 일반 ROOT의 자산 모순 해결 요청을 정리 중인 ACTIVE 지역에 한 번 전달한다")
    void resolveAssetConflict() throws Exception {
        redis.opsForValue().set(SESSION_KEY, sessionFor("ROOT").toString()).block();
        String evidence = "{\"serviceRecordId\":\"record-17\"}";
        client(USER)
                .post()
                .uri(RESOLUTION)
                .header("X-Tenant-ID", "001")
                .header("X-User-Role", "TENANT_MASTER")
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(evidence)
                .exchange()
                .expectStatus()
                .isNoContent();
        upstream.verify(
                1,
                postRequestedFor(urlEqualTo(RESOLUTION))
                        .withHeader("X-User-ID", equalTo(USER))
                        .withHeader("X-User-Role", equalTo("ROOT"))
                        .withHeader("X-Tenant-ID", equalTo("001"))
                        .withRequestBody(equalToJson(evidence)));
    }

    @ParameterizedTest
    @ValueSource(strings = {CONFLICTS, RESOLUTION})
    @DisplayName("F-GWY-01 E2·E5 RT-GWY-90 조회와 해결 모두 미인증과 제한 세션, ROOT 이외의 역할을 거절한다")
    void rejectConflictCaller(String path) throws Exception {
        var call = request(path).setHeader("X-Tenant-ID", "001");
        if (path.equals(RESOLUTION)) call.POST(HttpRequest.BodyPublishers.noBody());
        assertIntegrationDenied(call, 401, "GWY_AUTH_REQUIRED");
        call.header("Authorization", token(300)).header("X-User-Role", "ROOT");
        for (String role : List.of(
                "TENANT_MASTER",
                "CENTRAL_MASTER",
                "TENANT_GENERAL",
                "CENTRAL_GENERAL",
                "ACCOUNT_OPERATOR",
                "BILLING_OPERATOR",
                "CITIZEN",
                "DRIVER")) {
            redis.opsForValue().set(SESSION_KEY, sessionFor(role).toString()).block();
            assertIntegrationDenied(call, 403, "GWY_FORBIDDEN");
        }
        var restricted = sessionFor("ROOT").put("sessionType", "FIRST_CHANGE_RESTRICTED");
        redis.opsForValue().set(SESSION_KEY, restricted.toString()).block();
        assertIntegrationDenied(call, 403, "GWY_PASSWORD_CHANGE_REQUIRED");
    }

    @ParameterizedTest
    @CsvSource({
        ", 400, GWY_TENANT_ID_INVALID",
        "01, 400, GWY_TENANT_ID_INVALID",
        "000, 400, GWY_TENANT_ID_INVALID",
        "999, 404, GWY_TENANT_NOT_FOUND",
        "004, 410, GWY_TENANT_REMOVED",
        "002, 410, GWY_TENANT_REMOVED"
    })
    @DisplayName("F-GWY-01 E8 RT-GWY-90 지역 누락·형식 오류·미등록·차단·철거 시 조회와 해결을 전달하지 않는다")
    void rejectConflictTenant(String tenant, int status, String code) throws Exception {
        redis.opsForValue().set(SESSION_KEY, sessionFor("ROOT").toString()).block();
        var client = client(USER);
        for (var call : List.of(client.get().uri(CONFLICTS), client.post().uri(RESOLUTION))) {
            if (tenant != null) call.header("X-Tenant-ID", tenant);
            call.exchange()
                    .expectStatus()
                    .isEqualTo(status)
                    .expectBody()
                    .jsonPath("$.code")
                    .isEqualTo(code);
        }
        upstream.verify(0, anyRequestedFor(urlMatching("/(?!internal/).*")));
    }

    @Test
    @DisplayName("F-GWY-01 E1 RT-GWY-90 목록 GET과 예외 번호 한 조각을 받는 해결 POST만 허용한다")
    void rejectOtherConflictPaths() throws Exception {
        redis.opsForValue().set(SESSION_KEY, sessionFor("ROOT").toString()).block();
        String access = token(300);
        for (String path : List.of(CONFLICTS, RESOLUTION)) {
            for (String method : List.of("GET", "POST", "PUT", "PATCH", "DELETE")) {
                if (method.equals(path.equals(CONFLICTS) ? "GET" : "POST")) continue;
                assertConflictRouteMissing(access, method, path);
            }
        }
        for (String path : List.of(
                CONFLICTS + "/",
                CONFLICTS + "/E-17",
                CONFLICTS + "/resend",
                RESOLUTION + "/retry",
                RESOLUTION.replace("E-17/", ""),
                RESOLUTION.replace("E-17", "E/17"),
                RESOLUTION.replace("E-17", "E%2F17"),
                RESOLUTION.replace("resolution", "resend"))) {
            assertConflictRouteMissing(access, "GET", path);
            assertConflictRouteMissing(access, "POST", path);
        }
    }

    private void assertConflictRouteMissing(String access, String method, String path) throws Exception {
        var call = request(path)
                .header("Authorization", access)
                .setHeader("X-Tenant-ID", "001")
                .method(method, HttpRequest.BodyPublishers.noBody());
        assertIntegrationDenied(call, 404, "GWY_ROUTE_NOT_FOUND");
    }

    private void assertIntegrationDenied(HttpRequest.Builder request, int status, String code) throws Exception {
        var response = send(request);
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.body()).contains(code);
        upstream.verify(0, anyRequestedFor(urlMatching("/(?!internal/).*")));
    }

    @Test
    @DisplayName("F-GWY-01 E5·E8 RT-GWY-56 일반 조치는 소속 지자체 MASTER만 허용하고 ROOT와 타 지역은 거절한다")
    void integrationActionsRemainTenantOnly() throws Exception {
        String path = "/admin/integration/exceptions/E-17/actions";
        var post = request(path)
                .header("Authorization", token(300))
                .setHeader("X-Tenant-ID", "001")
                .POST(HttpRequest.BodyPublishers.noBody());
        redis.opsForValue().set(SESSION_KEY, sessionFor("ROOT").toString()).block();
        assertIntegrationDenied(post, 403, "GWY_FORBIDDEN");
        redis.opsForValue()
                .set(SESSION_KEY, sessionFor("TENANT_MASTER").toString())
                .block();
        assertIntegrationDenied(post.setHeader("X-Tenant-ID", "003"), 403, "GWY_TENANT_MISMATCH");
        assertThat(send(post.setHeader("X-Tenant-ID", "001")).statusCode()).isEqualTo(200);
        upstream.verify(1, postRequestedFor(urlEqualTo(path)).withHeader("X-User-Role", equalTo("TENANT_MASTER")));
    }

    private static final String CURRENT = "/me/gateway/sessions/current";
    private static final String SESSION_KEY = "account:session:" + USER;

    private ObjectNode sessionFor(String role) {
        var session = json.readValue(SESSION, ObjectNode.class).put("roleCode", role);
        if (role.startsWith("TENANT_") || role.equals("DRIVER")) session.put("tenantId", "001");
        if (role.equals("BILLING_OPERATOR")) session.put("loginStateVersion", 1);
        return session;
    }

    private void assertCurrent(HttpRequest.Builder request, int status, String code) throws Exception {
        assertCurrent(send(request), status, code);
    }

    private void assertCurrent(HttpResponse<String> response, int status, String code) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(response.headers().allValues("Cache-Control")).containsExactly("no-store");
        assertThat(response.headers().allValues("Set-Cookie")).isEmpty();
        assertThat(response.headers().allValues("Authorization")).isEmpty();
        var body = json.readTree(response.body());
        if (status == 200) {
            assertThat(body).isEqualTo(json.readTree("{\"data\":{\"isValid\":true}}"));
        } else {
            assertThat(body.path("code").asString()).isEqualTo(code);
            assertThat(body.propertyNames()).containsExactlyInAnyOrder("code", "message", "requestId");
            assertThat(response.body()).doesNotContain(USER, SID, "Bearer ");
        }
        upstream.verify(0, anyRequestedFor(urlMatching("/(?!internal/account/(signing-keys|session-checks)$).*")));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ROOT",
                "ACCOUNT_OPERATOR",
                "BILLING_OPERATOR",
                "CENTRAL_MASTER",
                "CENTRAL_GENERAL",
                "TENANT_MASTER",
                "TENANT_GENERAL"
            })
    @DisplayName("F-GWY-01 A2 관리자 7개 역할은 토큰과 세션 절대 만료를 바꾸지 않고 본인 세션을 반복 확인한다")
    void currentAdminSession(String role) throws Exception {
        String snapshot = sessionFor(role).toString();
        redis.opsForValue().set(SESSION_KEY, snapshot).block();
        var current = request(CURRENT).header("Authorization", token(300));
        assertCurrent(current, 200, "");
        assertCurrent(current, 200, "");
        assertThat(redis.opsForValue().get(SESSION_KEY).block()).isEqualTo(snapshot);
        assertThat(checks()).isZero();
    }

    @Test
    @DisplayName("F-GWY-01 A2 E2 본인 세션 확인은 토큰 누락·서명 오류와 만료를 구분한다")
    void currentTokenErrors() throws Exception {
        assertCurrent(request(CURRENT), 401, "GWY_AUTH_REQUIRED");
        String access = token(300);
        int start = access.lastIndexOf('.') + 1;
        String invalid =
                access.substring(0, start) + (access.charAt(start) == 'A' ? 'B' : 'A') + access.substring(start + 1);
        assertCurrent(request(CURRENT).header("Authorization", invalid), 401, "GWY_AUTH_REQUIRED");
        assertCurrent(request(CURRENT).header("Authorization", token(-1)), 401, "GWY_TOKEN_EXPIRED");
        assertThat(checks()).isZero();
    }

    @Test
    @DisplayName("F-GWY-01 A2 E3 다른 기기 로그인·로그아웃·계정 중지 후 같은 토큰을 즉시 거절한다")
    void currentSessionEnded() throws Exception {
        var current = request(CURRENT).header("Authorization", token(300));
        var root = sessionFor("ROOT");
        redis.opsForValue().set(SESSION_KEY, root.toString()).block();
        assertCurrent(current, 200, "");
        root.put("sessionId", UUID.randomUUID().toString()).put("sessionVersion", 4);
        redis.opsForValue().set(SESSION_KEY, root.toString()).block();
        assertCurrent(current, 401, "GWY_SESSION_ENDED");
        for (String reason : List.of("SESSION_MISMATCH", "ACCOUNT_NOT_USABLE")) {
            var blocked = Map.of("accountId", USER, "result", "BLOCKED", "blockReason", reason);
            redis.opsForValue()
                    .set(SESSION_KEY, json.writeValueAsString(blocked))
                    .block();
            assertCurrent(current, 401, "GWY_SESSION_ENDED");
        }
        assertThat(checks()).isZero();
    }

    @Test
    @DisplayName("F-GWY-01 A2 E5 본인 세션 확인은 시민과 배송기사, 최초 변경 제한과 준비 확인 대기를 구분한다")
    void currentSessionForbidden() throws Exception {
        var current = request(CURRENT).header("Authorization", token(300));
        for (String role : List.of("CITIZEN", "DRIVER")) {
            redis.opsForValue().set(SESSION_KEY, sessionFor(role).toString()).block();
            assertCurrent(current, 403, "GWY_FORBIDDEN");
        }
        var master = sessionFor("TENANT_MASTER");
        redis.opsForValue()
                .set(
                        SESSION_KEY,
                        master.put("sessionType", "FIRST_CHANGE_RESTRICTED").toString())
                .block();
        assertCurrent(current, 403, "GWY_PASSWORD_CHANGE_REQUIRED");
        redis.opsForValue()
                .set(
                        SESSION_KEY,
                        master.put("sessionType", "READY_CHECK_PENDING").toString())
                .block();
        assertCurrent(current, 403, "GWY_READY_CHECK_PENDING");
        assertThat(checks()).isZero();
    }

    @ParameterizedTest
    @CsvSource({
        "CITIZEN, WITHDRAWING, false, GWY_WITHDRAWAL_IN_PROGRESS",
        "DRIVER, STOPPING, false, GWY_DRIVER_STOP_IN_PROGRESS",
        "DRIVER, STOPPING, true, GWY_PASSWORD_CHANGE_REQUIRED"
    })
    @DisplayName("F-GWY-01 A2 E5 처리 중 제한이면 역할 거절보다 제한 사유가 우선한다")
    void currentProcessingSession(String role, String status, boolean logoutOnly, String code) throws Exception {
        var session = sessionFor(role)
                .put("accountStatus", status)
                .put("sessionType", "PROCESSING_RESTRICTED")
                .put("isLogoutOnly", logoutOnly);
        redis.opsForValue().set(SESSION_KEY, session.toString()).block();
        assertCurrent(request(CURRENT).header("Authorization", token(300)), 403, code);
        assertThat(checks()).isZero();
    }

    @Test
    @DisplayName("F-GWY-01 E5·E3 준비 대기 중 API-TNT-02 소속 지자체 상세만 조회해도 세션 종료를 감지한다")
    void pendingTenantSessionEnded() throws Exception {
        var detail = request("/admin/tenant/tenants/001").header("Authorization", token(300));
        var master = sessionFor("TENANT_MASTER").put("sessionType", "READY_CHECK_PENDING");
        redis.opsForValue().set(SESSION_KEY, master.toString()).block();
        var pending = send(detail);
        assertThat(pending.statusCode()).isEqualTo(403);
        assertThat(pending.body()).contains("GWY_READY_CHECK_PENDING");
        redis.opsForValue()
                .set(SESSION_KEY, master.put("sessionVersion", 4).toString())
                .block();
        var ended = send(detail);
        assertThat(ended.statusCode()).isEqualTo(401);
        assertThat(ended.body()).contains("GWY_SESSION_ENDED");
        assertThat(checks()).isZero();
        upstream.verify(0, getRequestedFor(urlEqualTo("/admin/tenant/tenants/001")));
    }

    @Test
    @DisplayName("F-GWY-01 A1·A2 본인 세션 사본 누락·원본 확인 표시·Redis 읽기 오류마다 원본을 한 번씩 확인한다")
    void currentSessionFallback() throws Exception {
        var current = request(CURRENT).header("Authorization", token(300));
        redis.delete(SESSION_KEY).block();
        assertCurrent(current, 200, "");
        assertThat(checks()).isOne();
        var marker = sessionFor("ROOT").put("needsSourceCheck", true).put("result", "BLOCKED");
        redis.opsForValue().set(SESSION_KEY, marker.toString()).block();
        assertCurrent(current, 200, "");
        assertThat(checks()).isEqualTo(2);
        redis.delete(SESSION_KEY).block();
        try {
            // GET이 Redis WRONGTYPE 오류를 받도록 한다.
            redis.opsForList().leftPush(SESSION_KEY, "wrong-type").block();
            assertCurrent(current, 200, "");
            assertThat(checks()).isEqualTo(3);
        } finally {
            redis.delete(SESSION_KEY).block();
        }
    }

    @Test
    @DisplayName("F-GWY-01 A1·A2 사본이 없으면 같은 토큰의 동시 요청도 원본 판정을 공유하지 않는다")
    void concurrentSessionChecks() throws Exception {
        redis.delete(SESSION_KEY).block();
        var current = request(CURRENT).header("Authorization", token(300)).build();
        var stub = upstream.stubFor(post(urlEqualTo("/internal/account/session-checks"))
                .atPriority(1)
                .willReturn(okJson("{\"data\":" + SESSION + "}").withFixedDelay(200)));
        try {
            var first = CLIENT.sendAsync(current, HttpResponse.BodyHandlers.ofString());
            var second = CLIENT.sendAsync(current, HttpResponse.BodyHandlers.ofString());
            assertCurrent(first.join(), 200, "");
            assertCurrent(second.join(), 200, "");
            assertThat(checks()).isEqualTo(2);
        } finally {
            upstream.removeStub(stub);
        }
    }

    @ParameterizedTest
    @CsvSource({"401,GWY_SESSION_ENDED", "503,GWY_SESSION_CHECK_UNAVAILABLE"})
    @DisplayName("F-GWY-01 A1·A2 E3·E4 원본 차단은 종료로, 1초를 넘긴 정상 응답은 일시 장애로 답하고 재조회하지 않는다")
    void currentSessionSourceErrors(int status, String code) throws Exception {
        redis.delete(SESSION_KEY).block();
        var blocked = Map.of("accountId", USER, "result", "BLOCKED", "blockReason", "SESSION_MISMATCH");
        var response = status == 401
                ? okJson(json.writeValueAsString(Map.of("data", blocked)))
                : okJson("{\"data\":" + SESSION + "}").withFixedDelay(1500);
        var stub = upstream.stubFor(post(urlEqualTo("/internal/account/session-checks"))
                .atPriority(1)
                .willReturn(response));
        try {
            assertCurrent(request(CURRENT).header("Authorization", token(300)), status, code);
            assertThat(checks()).isOne();
        } finally {
            upstream.removeStub(stub);
        }
    }

    private WebTestClient client(String user) throws Exception {
        return WebTestClient.bindToServer()
                .baseUrl("http://127.0.0.1:" + port + "/api")
                .defaultHeader("Authorization", token(user, 300))
                .responseTimeout(Duration.ofSeconds(10))
                .build();
    }

    @Test
    @DisplayName("F-GWY-01 A1 필수값이 빠진 VALID 사본은 요청마다 세션 원본으로 확인한다")
    void incompleteSession() throws Exception {
        var client = client(USER);
        int expected = 0;
        for (var field : List.of(
                "accountId",
                "sessionId",
                "sessionVersion",
                "sessionType",
                "isLogoutOnly",
                "recordNo",
                "sessionAbsoluteExpiresAt",
                "accountStatus",
                "roleCode")) {
            var partial = json.readValue(SESSION, ObjectNode.class);
            partial.remove(field);
            redis.opsForValue()
                    .set("account:session:" + USER, partial.toString())
                    .block();
            client.get()
                    .uri("/central/tenant/tenants")
                    .exchange()
                    .expectStatus()
                    .isOk();
            assertThat(checks()).as(field).isEqualTo(++expected);
        }
    }

    @Test
    @DisplayName("F-GWY-01 A1 지자체 소속이나 청구 담당자 로그인 버전이 없는 사본은 원본을 확인한다")
    void incompleteRoleFields() throws Exception {
        var client = client(USER);
        for (var role : List.of("DRIVER", "TENANT_MASTER", "TENANT_GENERAL", "BILLING_OPERATOR")) {
            redis.opsForValue()
                    .set("account:session:" + USER, SESSION.replace("CENTRAL_MASTER", role))
                    .block();
            client.get()
                    .uri("/central/tenant/tenants")
                    .exchange()
                    .expectStatus()
                    .isOk();
        }
        assertThat(checks()).isEqualTo(4);
    }

    @Test
    @DisplayName("F-GWY-01 E4 사본과 원본 모두 불완전하면 요청을 전달하거나 재조회하지 않는다")
    void incompleteSource() throws Exception {
        var partial = json.readValue(SESSION, ObjectNode.class);
        partial.remove("recordNo");
        redis.opsForValue().set("account:session:" + USER, partial.toString()).block();
        var stub = upstream.stubFor(post(urlEqualTo("/internal/account/session-checks"))
                .atPriority(1)
                .willReturn(okJson("{\"data\":" + partial + "}")));
        try {
            client(USER)
                    .get()
                    .uri("/central/tenant/tenants")
                    .exchange()
                    .expectStatus()
                    .isEqualTo(503)
                    .expectBody()
                    .jsonPath("$.code")
                    .isEqualTo("GWY_SESSION_CHECK_UNAVAILABLE");
            assertThat(checks()).isOne();
            upstream.verify(0, getRequestedFor(urlEqualTo("/central/tenant/tenants")));
        } finally {
            upstream.removeStub(stub);
        }
    }

    @Test
    @DisplayName("F-GWY-01 E3 차단·불일치·만료가 확실한 세션은 원본 조회 없이 거절한다")
    void rejectedSessions() throws Exception {
        var client = client(USER);
        for (var value : List.of(
                "{\"result\":\"BLOCKED\",\"accountId\":\"" + USER + "\",\"blockReason\":\"SESSION_EXPIRED\"}",
                SESSION.replace(SID, UUID.randomUUID().toString()),
                SESSION.replace("\"sessionVersion\":3", "\"sessionVersion\":2"),
                SESSION.replaceFirst(
                        "\"sessionAbsoluteExpiresAt\":\"[^\"]+\"",
                        "\"sessionAbsoluteExpiresAt\":\"2020-01-01T00:00:00Z\""))) {
            redis.opsForValue().set("account:session:" + USER, value).block();
            client.get()
                    .uri("/central/tenant/tenants")
                    .exchange()
                    .expectStatus()
                    .isUnauthorized()
                    .expectBody()
                    .jsonPath("$.code")
                    .isEqualTo("GWY_SESSION_ENDED");
        }
        assertThat(checks()).isZero();
        upstream.verify(0, getRequestedFor(urlEqualTo("/central/tenant/tenants")));
    }

    @Test
    @DisplayName("F-GWY-01 E6·E8 대여 사전 조회는 지자체 오류도 한 번만 세고 한도 초과를 먼저 알린다")
    void rentalLimitBeforeTenant() throws Exception {
        var user = UUID.randomUUID().toString();
        var client = client(user);
        var path = "/me/rental/rent-tickets";
        redis.opsForValue()
                .set("account:session:" + user, SESSION.replace(USER, user).replace("CENTRAL_MASTER", "CITIZEN"))
                .block();
        client.post().uri(path).exchange().expectStatus().isBadRequest();
        for (int i = 0; i < 9; i++) {
            client.post()
                    .uri(path)
                    .header("X-Tenant-ID", "001")
                    .exchange()
                    .expectStatus()
                    .isOk();
        }
        client.post()
                .uri(path)
                .exchange()
                .expectStatus()
                .isEqualTo(429)
                .expectHeader()
                .value("Retry-After", v -> assertThat(Integer.parseInt(v)).isBetween(1, 60))
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo("GWY_RATE_LIMITED")
                .jsonPath("$.message")
                .isEqualTo("요청이 많습니다. 잠시 후 다시 시도해 주세요.");
        upstream.verify(9, postRequestedFor(urlEqualTo(path)));
    }

    @Test
    @DisplayName("F-GWY-01 E8 일반·중지 처리 중 배송기사는 소속 지자체의 자전거 증거만 전달한다")
    void driverEvidence() throws Exception {
        String home = "/me/rental/bikes/001-000001/device-evidences";
        String other = "/me/rental/bikes/003-000001/device-evidences";
        var client = client(USER);
        var driver = SESSION.replace("CENTRAL_MASTER", "DRIVER\",\"tenantId\":\"001");
        for (var value : List.of(
                driver, driver.replace("NORMAL", "PROCESSING_RESTRICTED").replace("ACTIVE", "STOPPING"))) {
            redis.opsForValue().set("account:session:" + USER, value).block();
            client.post()
                    .uri(home)
                    .header("X-Tenant-ID", "001")
                    .exchange()
                    .expectStatus()
                    .isOk();
            client.post()
                    .uri(other)
                    .header("X-Tenant-ID", "003")
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody()
                    .jsonPath("$.code")
                    .isEqualTo("GWY_TENANT_MISMATCH")
                    .jsonPath("$.message")
                    .isEqualTo("이 지역의 업무를 할 수 없습니다.");
            client.post()
                    .uri(other)
                    .header("X-Tenant-ID", "001")
                    .exchange()
                    .expectStatus()
                    .isForbidden();
        }
        assertThat(checks()).isZero();
        upstream.verify(2, postRequestedFor(urlEqualTo(home)).withHeader("X-User-Tenant-ID", equalTo("001")));
        upstream.verify(0, postRequestedFor(urlEqualTo(other)));
    }

    @Test
    @DisplayName("F-GWY-01 일반·탈퇴 처리 중 시민은 대상 지자체와 자전거 번호가 일치하면 증거를 전달한다")
    void citizenEvidence() throws Exception {
        var client = client(USER);
        var path = "/me/rental/bikes/003-000001/device-evidences";
        var citizen = SESSION.replace("CENTRAL_MASTER", "CITIZEN");
        for (var value : List.of(
                citizen, citizen.replace("NORMAL", "PROCESSING_RESTRICTED").replace("ACTIVE", "WITHDRAWING"))) {
            redis.opsForValue().set("account:session:" + USER, value).block();
            client.post()
                    .uri(path)
                    .header("X-Tenant-ID", "003")
                    .exchange()
                    .expectStatus()
                    .isOk();
            client.post()
                    .uri(path)
                    .header("X-Tenant-ID", "001")
                    .exchange()
                    .expectStatus()
                    .isForbidden();
        }
        assertThat(checks()).isZero();
        upstream.verify(2, postRequestedFor(urlEqualTo(path)));
    }

    @Test
    @DisplayName("F-GWY-01 E7 FieldOps 연결이 거절되면 한 번만 시도하고 503으로 답한다")
    void departureTimesUnavailable() throws Exception {
        attempts.set(0);
        replaceDepartureTimes("003", TIMES, 503, "GWY_UPSTREAM_UNAVAILABLE");
        assertThat(attempts.get()).isOne();
        upstream.verify(0, putRequestedFor(urlEqualTo(DEPARTURE_TIMES)));
    }

    @Test
    @DisplayName("F-GWY-01 E7 FieldOps 응답이 10초를 넘기면 504로 답하고 출발 시간 교체를 다시 보내지 않는다")
    void departureTimesTimeout() throws Exception {
        var delayed =
                upstream.stubFor(put(urlEqualTo(DEPARTURE_TIMES)).atPriority(1).willReturn(ok().withFixedDelay(12000)));
        try {
            long start = System.nanoTime();
            replaceDepartureTimes("001", TIMES, 504, "GWY_UPSTREAM_TIMEOUT");
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofSeconds(10));
            upstream.verify(1, putRequestedFor(urlEqualTo(DEPARTURE_TIMES)));
            assertThat(forwarded().getBodyAsString()).isEqualTo(TIMES);
        } finally {
            upstream.removeStub(delayed);
        }
    }

    @Test
    @DisplayName("F-GWY-01 E9 출발 시간 교체 본문이 1MB를 넘으면 413으로 거절하고 FieldOps에 전달하지 않는다")
    void departureTimesTooLarge() throws Exception {
        String oversized = TIMES + " ".repeat(1024 * 1024 + 1 - TIMES.length());
        replaceDepartureTimes("001", oversized, 413, "GWY_BODY_TOO_LARGE");
        upstream.verify(0, putRequestedFor(urlEqualTo(DEPARTURE_TIMES)));
    }

    private void replaceDepartureTimes(String tenant, String body, int status, String code) throws Exception {
        var admin = sessionFor("TENANT_MASTER").put("tenantId", tenant);
        redis.opsForValue().set(SESSION_KEY, admin.toString()).block();
        client(USER)
                .mutate()
                .responseTimeout(Duration.ofSeconds(20))
                .build()
                .put()
                .uri(DEPARTURE_TIMES)
                .header("X-Tenant-ID", tenant)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody()
                .jsonPath("$.code")
                .isEqualTo(code);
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

    private RequestLimits unavailableLimits() {
        var unavailable = org.mockito.Mockito.mock(ReactiveStringRedisTemplate.class, invocation -> {
            throw new IllegalStateException("redis unavailable");
        });
        return new RequestLimits(unavailable, json, "test");
    }

    @Test
    @DisplayName("F-GWY-01 D-GWY-06 대여 사전 조회는 카운터 장애가 있어도 한도 검사에서 막지 않는다")
    void unavailableRentalLimit() {
        var match = GatewayRules.resolve(rules.compile(), "POST", "/api/me/rental/rent-tickets");
        assertThat(match.limit()).isEqualTo(GatewayRules.Limit.RENTAL);
        var session = VerifiedSession.builder().accountId(USER).build();
        unavailableLimits().check(match, session, null, new byte[0]).block();
    }

    private void assertLimitUnavailable(String path, String method) {
        var match = GatewayRules.resolve(rules.compile(), method, "/api" + path);
        var session = VerifiedSession.builder().accountId(USER).build();
        var limits = unavailableLimits();
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> limits.check(match, session, null, new byte[0]).block())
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

    @Test
    @DisplayName("F-GWY-01 F-ACC-23 API-TNT-02 준비 확인 전 403에서 같은 토큰으로 확인 후 200으로 전환한다")
    void sameMasterSessionAfterReady() throws Exception {
        var detail = request("/admin/tenant/tenants/001").header("Authorization", token(300));
        var master = sessionFor("TENANT_MASTER").put("sessionType", "READY_CHECK_PENDING");
        redis.opsForValue().set(SESSION_KEY, master.toString()).block();
        var waiting = send(detail);
        assertThat(waiting.statusCode()).isEqualTo(403);
        assertThat(waiting.body()).contains("GWY_READY_CHECK_PENDING");
        redis.opsForValue()
                .set(SESSION_KEY, master.put("sessionType", "NORMAL").toString())
                .block();
        assertThat(send(detail).statusCode()).isEqualTo(200);
        upstream.verify(1, getRequestedFor(urlEqualTo("/admin/tenant/tenants/001")));
        assertThat(checks()).isZero();
    }
}
