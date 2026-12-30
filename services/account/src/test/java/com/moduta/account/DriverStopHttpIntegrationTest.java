package com.moduta.account;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.moduta.account.application.staff.*;
import com.moduta.common.core.deployment.ServiceAddresses;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** API-ACC-40·API-FOP-35 실제 HTTP 클라이언트와 모의 지역 서버. */
class DriverStopHttpIntegrationTest extends StaffIntegrationSupport {
    @Autowired
    StopDriver stop;

    @Autowired
    RecheckDriverStop recheck;

    @MockitoBean
    ServiceAddresses addresses;

    @Test
    @DisplayName("F-ACC-17 P1·S5 E1 3초 무응답 뒤 같은 지역과 멱등 키·요청 본문으로 재확인한다")
    void timeout() {
        var server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        try {
            var started = new java.util.concurrent.atomic.AtomicReference<Instant>();
            when(addresses.baseUrl(org.mockito.ArgumentMatchers.argThat(
                            d -> d.address().equals("field-ops.region-001"))))
                    .thenAnswer(call -> {
                        started.set(Instant.now());
                        return server.baseUrl();
                    });
            var master = staff("TENANT_MASTER", "001", "담당자");
            String driver = staff("DRIVER", "001", "배송기사").id();
            var input = new StopDriver.Command(driver, id(), "배송 업무 종료 요청");
            String path = "/internal/field-ops/drivers/" + driver + "/stop-locks";
            server.stubFor(post(urlEqualTo(path))
                    .willReturn(aResponse().withFixedDelay(5500).withStatus(503)));
            // 접수·Redis 준비 시간은 FieldOps의 응답 제한 시간에 포함하지 않는다.
            var result = stop.execute(master, input);
            assertThat(Duration.between(started.get(), Instant.now()))
                    .isBetween(Duration.ofMillis(2900), Duration.ofSeconds(5));
            assertThat(result.status()).isEqualTo("PENDING");
            String key = result.stopRequestId();
            server.stubFor(post(urlEqualTo(path)).willReturn(okJson("""
                {"data":{"stopRequestId":"%s","driverId":"%s","result":"LOCKED","rejectCode":null,
                 "activeSessionCount":0,"loadCount":0,"decidedAt":"2026-12-29T10:00:00+09:00"}}
                """.formatted(key, driver))));
            jdbc.sql("UPDATE driver_stop_request SET next_check_at=now()").update();
            recheck.execute();
            assertThat(stop.execute(master, input).stopReason()).isEqualTo("ADMIN");
            server.verify(
                    2,
                    postRequestedFor(urlEqualTo(path))
                            .withHeader("Idempotency-Key", equalTo(key))
                            .withHeader("X-Tenant-ID", equalTo("001"))
                            .withHeader("X-Internal-Service", equalTo("account"))
                            .withRequestBody(equalToJson("""
                    {"stopRequestId":"%s","requestType":"LOCK_CHECK"}
                    """.formatted(key))));
        } finally {
            server.stop();
        }
    }
}
