package com.moduta.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.*;

import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.moduta.common.testsupport.RedisTestConfiguration;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** F-GWY-01 로그인이 필요한 요청 처리. 지역 설정만 교체하며 같은 시민 세션으로 전달 대상을 확인한다. */
@Tag("integration")
class RegionRoutingIntegrationTest {
    @RegisterExtension
    static final WireMockExtension ACCOUNT = WireMockExtension.newInstance().build();

    @RegisterExtension
    static final WireMockExtension SEOUL = WireMockExtension.newInstance().build();

    @RegisterExtension
    static final WireMockExtension DAEJEON = WireMockExtension.newInstance().build();

    @RegisterExtension
    static final WireMockExtension CENTRAL = WireMockExtension.newInstance().build();

    private static final String REGIONAL = "/me/rental/rides/";
    private static final String HISTORY = "/me/rental-history/rides/";
    private static final String RIDE = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String OTHER_RIDE = "002-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    private final String citizen = UUID.randomUUID().toString();
    private final String session = UUID.randomUUID().toString();

    @Test
    @DisplayName("F-GWY-01·02 D-GWY-30 차단·원복·철거·재기동마다 RT-GWY-06과 14의 전달 대상과 다른 지자체의 격리를 확인한다")
    void restart(@TempDir Path directory) throws Exception {
        var tokens = new GatewayTestTokens();
        ACCOUNT.stubFor(tokens.signingKeys());
        String access = tokens.issue(citizen, session, 3L, 900);
        String admin = UUID.randomUUID().toString();
        String adminSession = UUID.randomUUID().toString();
        String adminAccess = tokens.issue(admin, adminSession, 3L, 900);
        stubRide(SEOUL, REGIONAL + RIDE, "001", "seoul");
        stubRide(CENTRAL, HISTORY + RIDE, "001", "central");
        stubRide(DAEJEON, REGIONAL + OTHER_RIDE, "002", "daejeon");
        DAEJEON.stubFor(get(urlEqualTo(REGIONAL + RIDE))
                .withHeader("X-Tenant-ID", equalTo("002"))
                .willReturn(jsonResponse("{\"code\":\"RNT_TENANT_MISMATCH\"}", 403)));
        CENTRAL.stubFor(get(urlEqualTo(HISTORY + OTHER_RIDE))
                .withHeader("X-Tenant-ID", equalTo("001"))
                .willReturn(jsonResponse("{\"code\":\"RNT_RIDE_NOT_FOUND\"}", 404)));
        CENTRAL.stubFor(get(urlEqualTo(HISTORY + OTHER_RIDE))
                .withHeader("X-Tenant-ID", equalTo("002"))
                .willReturn(jsonResponse("{\"code\":\"RNT_DETAIL_NOT_SWITCHED\"}", 409)));

        Path file = directory.resolve("routes.yaml");
        try (var redis = new RedisTestConfiguration().redisContainer()) {
            redis.start();
            for (String state : List.of("BLOCKED", "ACTIVE", "BLOCKED", "REMOVED", "REMOVED")) {
                Files.writeString(file, """
                        moduta:
                          gateway:
                            regions:
                              "001": %s
                              "002": ACTIVE
                        """.formatted(state));
                SEOUL.resetRequests();
                DAEJEON.resetRequests();
                CENTRAL.resetRequests();
                try (var gateway = new SpringApplicationBuilder(GatewayApplication.class)
                        .run(
                                "--moduta.gateway.regions-file=" + file,
                                "--server.address=127.0.0.1",
                                "--moduta.local.ports[gateway.central]=0",
                                "--moduta.local.ports[account.central]=" + ACCOUNT.getPort(),
                                "--moduta.local.ports[rental.region-001]=" + SEOUL.getPort(),
                                "--moduta.local.ports[rental.region-002]=" + DAEJEON.getPort(),
                                "--moduta.local.ports[rental.region-003]=" + DAEJEON.getPort(),
                                "--moduta.local.ports[rental.central]=" + CENTRAL.getPort(),
                                "--moduta.internal.token=test-gateway",
                                "--spring.data.redis.host=" + redis.getHost(),
                                "--spring.data.redis.port=" + redis.getMappedPort(6379))) {
                    var sessions = gateway.getBean(ReactiveStringRedisTemplate.class);
                    saveSession(sessions, citizen, session, "CITIZEN", null);
                    saveSession(sessions, admin, adminSession, "TENANT_MASTER", "002");
                    var client = WebTestClient.bindToServer()
                            .baseUrl("http://127.0.0.1:"
                                    + gateway.getEnvironment().getRequiredProperty("local.server.port"))
                            .build();
                    verifyRoutes(client, access, adminAccess, state);
                }
            }
        }
    }

    private static void verifyRoutes(WebTestClient client, String access, String adminAccess, String state) {
        var regional = request(client, access, "001", REGIONAL + RIDE);
        if ("ACTIVE".equals(state)) {
            regional.expectStatus().isOk().expectBody(String.class).isEqualTo("seoul");
        } else {
            regional.expectHeader().doesNotExist("Location");
            denied(regional, 410, "GWY_TENANT_REMOVED");
        }
        CENTRAL.verify(0, anyRequestedFor(anyUrl()));
        request(client, access, "001", HISTORY + RIDE)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .isEqualTo("central");
        request(client, access, "002", REGIONAL + OTHER_RIDE)
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .isEqualTo("daejeon");
        for (String path : List.of(REGIONAL, HISTORY))
            denied(request(client, access, "003", path + "003-R3"), 404, "GWY_TENANT_NOT_FOUND");
        for (String path : List.of("/admin/rental/rentals/", "/admin/rental-history/rentals/"))
            denied(request(client, adminAccess, "001", path + RIDE), 403, "GWY_TENANT_MISMATCH");
        // F-GWY-02 E5 공개 요청에도 번호 검증을 적용한다.
        denied(client.get().uri("/api/station/maps").exchange(), 400, "GWY_TENANT_ID_INVALID");
        denied(
                client.get()
                        .uri("/api/station/maps")
                        .header("X-Tenant-ID", "003")
                        .exchange(),
                404,
                "GWY_TENANT_NOT_FOUND");
        // D-GWY-22 상세는 헤더로 전달하고 번호 일치와 소유 여부는 Rental이 판정한다.
        denied(request(client, access, "002", REGIONAL + RIDE), 403, "RNT_TENANT_MISMATCH");
        denied(request(client, access, "001", HISTORY + OTHER_RIDE), 404, "RNT_RIDE_NOT_FOUND");
        denied(request(client, access, "002", HISTORY + OTHER_RIDE), 409, "RNT_DETAIL_NOT_SWITCHED");
        SEOUL.verify("ACTIVE".equals(state) ? 1 : 0, anyRequestedFor(anyUrl()));
        DAEJEON.verify(2, anyRequestedFor(anyUrl()));
        CENTRAL.verify(3, anyRequestedFor(anyUrl()));
    }

    private void stubRide(WireMockExtension rental, String path, String tenant, String body) {
        rental.stubFor(get(urlEqualTo(path))
                .withHeader("X-User-ID", equalTo(citizen))
                .withHeader("X-Session-ID", equalTo(session))
                .withHeader("X-Tenant-ID", equalTo(tenant))
                .withHeader("Authorization", absent())
                .willReturn(ok(body)));
    }

    private static void saveSession(
            ReactiveStringRedisTemplate redis, String user, String sid, String role, String tenant) {
        String value = """
                {"result":"VALID","accountId":"%s","roleCode":"%s","accountStatus":"ACTIVE",
                "sessionId":"%s","sessionVersion":3,"sessionType":"NORMAL","isLogoutOnly":false,
                "sessionAbsoluteExpiresAt":"%s","recordNo":3,"tenantId":%s}
                """.formatted(
                user, role, sid, Instant.now().plusSeconds(900), tenant == null ? "null" : "\"" + tenant + "\"");
        redis.opsForValue().set("account:session:" + user, value).block(Duration.ofSeconds(10));
    }

    private static WebTestClient.ResponseSpec request(WebTestClient client, String token, String tenant, String path) {
        return client.get()
                .uri("/api" + path)
                .header("Authorization", token)
                .header("X-Tenant-ID", tenant)
                .exchange();
    }

    private static void denied(WebTestClient.ResponseSpec result, int status, String code) {
        result.expectStatus().isEqualTo(status).expectBody().jsonPath("$.code").isEqualTo(code);
    }
}
