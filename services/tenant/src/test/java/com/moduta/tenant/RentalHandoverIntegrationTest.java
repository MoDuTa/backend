package com.moduta.tenant;

import static com.moduta.common.core.user.UserRole.CENTRAL_MASTER;
import static com.moduta.tenant.RentalHandoverCheckTest.*;
import static com.moduta.tenant.application.tenant.RefreshRentalHandover.Purpose.*;
import static com.moduta.tenant.domain.tenant.RentalHandoverCheck.Status.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.moduta.common.core.deployment.ServiceAddresses;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.tenant.api.internal.RentalRefreshAfterResponse;
import com.moduta.tenant.application.tenant.*;
import com.moduta.tenant.domain.tenant.RentalHandoverCheck;
import com.moduta.tenant.domain.tenant.RentalHandoverChecks;
import com.moduta.tenant.infra.client.RentalHandoverClient;
import com.sun.net.httpserver.HttpServer;
import jakarta.servlet.ServletRequestEvent;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

/** F-TNT-12 정리 확인. 실제 HTTP 클라이언트와 PostgreSQL, 격리된 중앙 Rental 모의 응답. */
@SpringBootTest(properties = {"spring.data.redis.connect-timeout=3s", "spring.data.redis.timeout=3s"})
@IntegrationTest
@Import(TenantStatusRefreshTestConfiguration.class)
class RentalHandoverIntegrationTest {
    @Autowired
    JdbcClient jdbc;

    @Autowired
    RegisterTenant register;

    @Autowired
    ManageEndReservation end;

    @Autowired
    ApplyStatusReservations apply;

    @Autowired
    GetRentalHandoverCheck get;

    @Autowired
    RefreshRentalHandover refresh;

    @Autowired
    RentalHandoverChecks checks;

    @Autowired
    RentalHandoverClient rental;

    @Autowired
    RentalRefreshAfterResponse listener;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    DatabaseTime clock;

    @MockitoBean
    ServiceAddresses addresses;

    private HttpServer server;
    private final AtomicInteger calls = new AtomicInteger();
    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private volatile boolean pauseFirst;
    private volatile String data = DATA;
    private volatile int code = 200;
    private volatile boolean headers;

    @BeforeEach
    void setup() throws Exception {
        server = HttpServer.create(
                new InetSocketAddress(java.net.InetAddress.getByAddress(new byte[] {127, 0, 0, 1}), 0), 0);
        server.setExecutor(threads);
        var route = server.createContext("/internal/rental-history/handovers/001", exchange -> {
            try (exchange) {
                int index = calls.incrementAndGet();
                var request = exchange.getRequestHeaders();
                headers = "GET".equals(exchange.getRequestMethod())
                        && !request.containsKey("X-Tenant-ID")
                        && "tenant".equals(request.getFirst("X-Internal-Service"))
                        && request.containsKey("X-Internal-Token")
                        && request.containsKey("X-Request-ID");
                var body = (code == 200 && !data.isEmpty() ? "{\"data\":" + data + "}" : data)
                        .getBytes(StandardCharsets.UTF_8);
                entered.countDown();
                if (pauseFirst && index == 1) {
                    try {
                        release.await(8, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(code, body.length);
                exchange.getResponseBody().write(body);
            }
        });
        server.createContext("/internal/rental-history/handovers/002", route.getHandler());
        server.start();
        when(addresses.baseUrl(argThat(d -> d.address().equals("rental.central"))))
                .thenReturn("http://127.0.0.1:" + server.getAddress().getPort());
        registerAndEnd("001", "시험시", "0123456789", false);
    }

    private void registerAndEnd(String id, String name, String officialCode, boolean replace) {
        var bounds = new TenantRegistration.Bounds(
                BigDecimal.valueOf(35), BigDecimal.valueOf(125), BigDecimal.valueOf(36), BigDecimal.valueOf(126));
        register.execute(
                new TenantRegistration.Form(
                        name, officialCode, bounds, "DOC", LocalDate.of(2026, 12, 23), List.of(), null, null),
                "central");
        assertThat(get.execute(id, 1)).isEmpty();
        var scheduled = end.execute(new StatusReservations.Command(
                id,
                "central",
                CENTRAL_MASTER,
                null,
                StatusReservations.Action.SCHEDULE,
                null,
                new StatusReservations.Form(1L, "종료", null, "END", LocalDate.of(2026, 12, 27), id)));
        if (replace) {
            end.execute(new StatusReservations.Command(
                    id,
                    "central",
                    CENTRAL_MASTER,
                    null,
                    StatusReservations.Action.REPLACE,
                    scheduled.reservation().reservationNo(),
                    new StatusReservations.Form(
                            scheduled.version(), "종료 변경", null, "END2", LocalDate.of(2026, 12, 28), id)));
        }
        jdbc.sql(
                        "UPDATE status_reservation SET effective_at=clock_timestamp()-interval '1 second' WHERE tenant_id=? AND status='RESERVED'")
                .param(id)
                .update();
        apply.execute();
    }

    @AfterEach
    void close() {
        release.countDown();
        server.stop(0);
        threads.shutdownNow();
    }

    private RentalHandoverCheck read() {
        return get.execute("001", 3).orElseThrow();
    }

    @Test
    @DisplayName("F-TNT-12 전환 후 증빙 없이 최초 확인하고 승인·재승인 전에는 같은 차수도 다시 확인한다")
    void prepareAndApprove() {
        assertThat(get.execute("002", 3)).isEmpty();
        assertThat(get.execute("001", 2)).isEmpty();
        assertThat(read().status()).isEqualTo(ABSENT);
        long start = System.nanoTime();
        var first = refresh.execute(read(), GATEWAY_PREPARATION).orElseThrow();
        System.out.println("F-TNT-12 isolated HTTP + PostgreSQL refresh ms = "
                + Duration.ofNanos(System.nanoTime() - start).toMillis());
        assertThat(headers).isTrue();
        assertThat(first.status()).isEqualTo(CHECKED);
        assertThat(read()).isEqualTo(first);
        assertThat(first.usableAt(first.rentalCheckedAt())).isTrue();
        assertThat(refresh.execute(first, AFTER_RESPONSE)).isEmpty();
        data = DATA.replace("ViewableRides\":true", "ViewableRides\":false");
        var second = refresh.execute(first, BEFORE_APPROVAL).orElseThrow();
        assertThat(second.verification().hasViewableRides()).isFalse();
        assertThat(second.verification().verifyRound()).isOne();
        data = data.replace("LinkedRides\":true", "LinkedRides\":false");
        var last = refresh.execute(second, BEFORE_APPROVAL).orElseThrow();
        assertThat(last.verification().requiresNewRound()).isTrue();
        assertThat(last.usableAt(last.rentalCheckedAt())).isFalse();
        assertThat(calls).hasValue(3);
        data = DATA;
        assertThat(refresh.execute(read(), BEFORE_APPROVAL).orElseThrow().status())
                .isEqualTo(INVALID);
        assertThat(read().rentalCheckedAt()).isEqualTo(last.rentalCheckedAt());
        data = DATA.replace("Switched\":true", "Switched\":false")
                .replace("\"2025-12-19T06:00:00+09:00\"", "null")
                .replace("invalidatedAt\":null", "invalidatedAt\":\"2025-12-19T07:00:00+09:00\"");
        var invalidated = refresh.execute(read(), GATEWAY_PREPARATION).orElseThrow();
        assertThat(invalidated.status()).isEqualTo(CHECKED);
        assertThat(invalidated.usableAt(invalidated.rentalCheckedAt())).isFalse();
        data = DATA.replace("Round\":1", "Round\":2");
        assertThat(refresh.execute(read(), GATEWAY_PREPARATION)
                        .orElseThrow()
                        .verification()
                        .verifyRound())
                .isEqualTo(2);
        assertThat(jdbc.sql("SELECT count(*) FROM infrastructure_job WHERE job_type='TEARDOWN'")
                        .query(Long.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-TNT-12 이전 정상 시각을 연장하지 않고 기록 없음·타 종료·모순·통신 오류를 구분하고 재시도로 복구한다")
    void retry() {
        data = NONE;
        assertThat(refresh.execute(read(), GATEWAY_PREPARATION).orElseThrow().status())
                .isEqualTo(NO_RECORD);
        assertThat(read().rentalCheckedAt()).isNull();
        data = DATA;
        var first = refresh.execute(read(), AFTER_RESPONSE).orElseThrow();
        assertThat(first.status()).isEqualTo(CHECKED);
        data = DATA.replace("No\":3", "No\":4");
        assertThat(refresh.execute(read(), BEFORE_APPROVAL).orElseThrow().status())
                .isEqualTo(MISMATCH);
        data = DATA.replace("isSuccess", "other");
        assertThat(refresh.execute(read(), AFTER_RESPONSE).orElseThrow().status())
                .isEqualTo(INVALID);
        data = DATA.replace("2025", "2099");
        assertThat(refresh.execute(read(), AFTER_RESPONSE).orElseThrow().status())
                .isEqualTo(INVALID);
        code = 503;
        assertThat(refresh.execute(read(), AFTER_RESPONSE).orElseThrow().status())
                .isEqualTo(FAILED);
        assertThat(read().rentalCheckedAt()).isEqualTo(first.rentalCheckedAt());
        assertThat(read().verification()).isNull();
        assertThat(read().usableAt(first.rentalCheckedAt())).isFalse();
        code = 200;
        data = DATA;
        assertThat(refresh.execute(read(), AFTER_RESPONSE).orElseThrow().status())
                .isEqualTo(CHECKED);
        assertThat(calls).hasValue(7);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "/internal/tenant/tenants/001/gateway-verification",
                "/internal/tenant/tenants/001/teardown-jobs/job/approval"
            })
    @DisplayName("F-TNT-12 두 GET의 응답 종료 전에는 호출하지 않고 종료 뒤에만 비동기로 갱신한다")
    void afterResponse(String uri) throws Exception {
        var request = new MockHttpServletRequest("GET", uri);
        var observed = read();
        listener.schedule(request, observed);
        assertThat(calls).hasValue(0);
        assertThat(read().status()).isEqualTo(ABSENT);
        listener.requestDestroyed(new ServletRequestEvent(request.getServletContext(), request));
        assertThat(entered.await(6, TimeUnit.SECONDS)).isTrue();
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(6)).until(() -> read().status() == CHECKED);
        assertThat(refresh.execute(observed, AFTER_RESPONSE)).isEmpty();
        assertThat(calls).hasValue(1);
    }

    @Test
    @DisplayName("F-TNT-12 두 Pod의 동시 갱신은 하나로 합치고 선점 만료 뒤 늦은 응답은 새 차수를 덮지 않는다")
    void race() throws Exception {
        pauseFirst = true;
        var observed = read();
        var waiting = threads.submit(() -> refresh.execute(observed, AFTER_RESPONSE));
        assertThat(entered.await(6, TimeUnit.SECONDS)).isTrue();
        assertThat(read().status()).isEqualTo(CHECKING);
        assertThat(refresh.execute(read(), AFTER_RESPONSE)).isEmpty();
        assertThat(calls).hasValue(1);
        jdbc.sql("UPDATE rental_handover_check SET attempt_started_at=now()-interval '4 seconds'")
                .update();
        data = DATA.replace("Round\":1", "Round\":2");
        assertThat(refresh.execute(read(), AFTER_RESPONSE).orElseThrow().status())
                .isEqualTo(CHECKED);
        release.countDown();
        assertThat(waiting.get(6, TimeUnit.SECONDS)).isEmpty();
        assertThat(read().verification().verifyRound()).isEqualTo(2);
        data = DATA;
        assertThat(refresh.execute(read(), BEFORE_APPROVAL).orElseThrow().status())
                .isEqualTo(INVALID);
        assertThat(jdbc.sql("SELECT verify_round FROM rental_handover_check")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-TNT-12 실제 종료 이력의 관할·번호를 바꿀 수 없고 만료 후 같은 건을 한 번 갱신한다")
    void expired() {
        var first = refresh.execute(read(), GATEWAY_PREPARATION).orElseThrow();
        assertThat(first.status()).isEqualTo(CHECKED);
        assertThatThrownBy(() -> jdbc.sql("UPDATE rental_handover_check SET tenant_id='002'")
                        .update())
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.sql("UPDATE rental_handover_check SET end_applied_no=2")
                        .update())
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        jdbc.sql("UPDATE rental_handover_check SET rental_checked_at=now()-interval '11 minutes'")
                .update();
        var expired = read();
        assertThat(expired.usableAt(first.rentalCheckedAt())).isFalse();
        assertThat(refresh.execute(expired, AFTER_RESPONSE).orElseThrow().attemptNo())
                .isEqualTo(2);
        assertThat(refresh.execute(expired, AFTER_RESPONSE)).isEmpty();
        assertThat(calls).hasValue(2);
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,false", "true,true", "false,true"})
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-TNT-12 대기 중 실제 종료 번호가 바뀌거나 정리 완료 조건이 사라지면 결과를 반영하지 않는다")
    void changed(boolean differentEnd, boolean rejected, CapturedOutput output) throws Exception {
        if (rejected) data = differentEnd ? DATA.replace("001", "999") : "null";
        pauseFirst = true;
        var before = read();
        var pending = threads.submit(() -> refresh.execute(before, GATEWAY_PREPARATION));
        assertThat(entered.await(6, TimeUnit.SECONDS)).isTrue();
        if (differentEnd) {
            jdbc.sql("UPDATE tenant SET latest_status_change_no=4,applied_status_change_no=4 WHERE tenant_id='001'")
                    .update();
        } else {
            jdbc.sql("UPDATE tenant SET termination_type='NORMAL',cleanup_completed_at=null WHERE tenant_id='001'")
                    .update();
        }
        release.countDown();
        assertThat(pending.get(6, TimeUnit.SECONDS)).isEmpty();
        assertThat(output.getAll()).doesNotContain("API-RNT-55 ");
        assertThat(get.execute("001", 3)).isEmpty();
        assertThat(jdbc.sql("SELECT count(*) FROM rental_handover_check WHERE rental_checked_at IS NOT NULL")
                        .query(Long.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-TNT-12 한국 자정에 걸친 갱신은 전날 응답을 오늘 정상 확인한 것으로 저장하지 않는다")
    void refreshAcrossMidnight() {
        var midnight = Instant.parse("2027-01-15T15:00:00Z");
        var clock = mock(DatabaseTime.class);
        when(clock.now())
                .thenReturn(
                        midnight.minusSeconds(30),
                        midnight.minusSeconds(29),
                        midnight.minusMillis(500),
                        midnight.plusMillis(500),
                        midnight.plusSeconds(1),
                        midnight.plusSeconds(2));
        var timed = new RefreshRentalHandover(checks, rental, clock, transaction);
        var first = timed.execute(read(), GATEWAY_PREPARATION).orElseThrow();
        assertThat(first.status()).isEqualTo(CHECKED);
        var crossed = timed.execute(first, BEFORE_APPROVAL).orElseThrow();
        assertThat(crossed.status()).isEqualTo(INVALID);
        assertThat(read().rentalCheckedAt()).isEqualTo(midnight.minusSeconds(29));
        assertThat(read().usableAt(midnight.plusSeconds(1))).isFalse();
        data = DATA.replace("ViewableRides\":true", "ViewableRides\":false");
        var next = timed.execute(read(), AFTER_RESPONSE).orElseThrow();
        assertThat(next.status()).isEqualTo(CHECKED);
        assertThat(next.rentalCheckedAt()).isEqualTo(midnight.plusSeconds(2));
        assertThat(next.verification().hasViewableRides()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(ints = {200, 503})
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-TNT-12 자정에 MISMATCH가 INVALID로 바뀌면 저장 결과만, 호출 실패면 기존 경고만 남긴다")
    void finalStatusLog(int httpStatus, CapturedOutput output) {
        var midnight = Instant.parse("2027-01-15T15:00:00Z");
        var time = mock(DatabaseTime.class);
        when(time.now()).thenReturn(midnight.minusMillis(500), midnight.plusMillis(500));
        var timed = new RefreshRentalHandover(checks, rental, time, transaction);
        code = httpStatus;
        data = code == 200 ? DATA.replace("001", "999") : "{\"code\":\"RNT_TEMPORARILY_UNAVAILABLE\"}";
        assertThat(timed.execute(read(), GATEWAY_PREPARATION).orElseThrow().status())
                .isEqualTo(INVALID);
        assertThat(read().status()).isEqualTo(INVALID);
        String reason = code == 200 ? "reason=INVALID" : "status=503 code=RNT_TEMPORARILY_UNAVAILABLE";
        assertSingleWarning(output.getAll(), "API-RNT-55 " + reason + " tenantId=001 endAppliedNo=3");
    }

    private RentalHandoverCheck firstCheck(String id, long endNo) {
        if (id.equals("002")) {
            registerAndEnd(id, "두번째시", "0123456790", true);
            data = DATA.replace("001", id).replace("No\":3", "No\":" + endNo);
        }
        var first = refresh.execute(get.execute(id, endNo).orElseThrow(), GATEWAY_PREPARATION)
                .orElseThrow();
        assertThat(first.status()).isEqualTo(CHECKED);
        return first;
    }

    @ParameterizedTest
    @CsvSource({"001,3", "002,4"})
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-TNT-12 API-RNT-55의 200 응답 검증 실패는 저장한 상태와 조회한 종료 건만 한 번 경고한다")
    void rejectedResponseLog(String id, long endNo, CapturedOutput output) throws Exception {
        var first = firstCheck(id, endNo);
        String valid = data;
        data = NONE.replace("001", id);
        assertRefreshStatus(refresh, first, BEFORE_APPROVAL, NO_RECORD);
        assertThat(output.getAll()).doesNotContain("API-RNT-55 ");

        for (String invalid :
                List.of("", "null", valid.replace("isSuccess", "PRIVATE_DETAIL"), valid.replace("2025", "2099"))) {
            assertRejectedResponse(first, invalid, INVALID, output);
        }
        assertRejectedResponse(first, valid.replace(id, "999"), MISMATCH, output);
        assertRejectedResponse(first, valid.replace("No\":" + endNo, "No\":987654"), MISMATCH, output);
    }

    private void assertRejectedResponse(
            RentalHandoverCheck first, String body, RentalHandoverCheck.Status status, CapturedOutput output)
            throws Exception {
        data = body;
        int offset = output.getAll().length();
        assertRefreshStatus(refresh, first, AFTER_RESPONSE, status);
        String logs = output.getAll().substring(offset);
        assertThat(logs)
                .doesNotContain(
                        "PRIVATE_DETAIL", "X-Internal-Token", "prevTenantId", "/internal/rental-history/handovers/");
        assertSingleWarning(
                logs,
                "API-RNT-55 reason=" + status + " tenantId=" + first.tenantId() + " endAppliedNo="
                        + first.endAppliedNo());
    }

    private void assertSingleWarning(String logs, String message) {
        assertThat(logs.lines().filter(line -> line.contains("API-RNT-55 ")))
                .singleElement()
                .asString()
                .contains("WARN")
                .endsWith(message);
    }

    @ParameterizedTest
    @CsvSource({"001,3", "002,4"})
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("F-TNT-12 요청 문맥 없이 API-RNT-55 실패 원인과 종료 건을 구분하고 원문을 남기지 않는다")
    void safeFailureLog(String id, long endNo, CapturedOutput output) throws Exception {
        var first = firstCheck(id, endNo);
        code = 401;
        data = "{\"code\":\"RNT_INTERNAL_AUTH_REQUIRED\",\"message\":\"PRIVATE_DETAIL\"}";
        assertFailedRefresh(refresh, first, BEFORE_APPROVAL);
        code = 403;
        data = "{\"code\":\"RNT_ACCESS_DENIED\",\"message\":\"PRIVATE_DETAIL\"}";
        assertFailedRefresh(refresh, first, GATEWAY_PREPARATION);
        code = 400;
        data = "{\"code\":\"RNT_INVALID_REQUEST\"}";
        assertFailedRefresh(refresh, first, AFTER_RESPONSE);
        code = 503;
        data = "{\"code\":\"RNT_TEMPORARILY_UNAVAILABLE\"}";
        assertFailedRefresh(refresh, first, AFTER_RESPONSE);
        data = "{\"code\":\"RNT_PRIVATE_DETAIL\"}";
        assertFailedRefresh(refresh, first, AFTER_RESPONSE);
        code = 200;
        data = "PRIVATE_DETAIL";
        assertFailedRefresh(refresh, first, AFTER_RESPONSE);

        var client = mock(RentalHandoverClient.class);
        when(client.current(id))
                .thenThrow(RemoteCallException.noResponse("rental.central", new TimeoutException("PRIVATE_DETAIL")))
                .thenThrow(new IllegalStateException("X-Internal-Token: PRIVATE_TOKEN"));
        var failing = new RefreshRentalHandover(checks, client, clock, transaction);
        assertFailedRefresh(failing, first, AFTER_RESPONSE);
        assertFailedRefresh(failing, first, AFTER_RESPONSE);

        String scope = " tenantId=" + id + " endAppliedNo=" + endNo;
        assertThat(output.getAll())
                .contains(
                        "API-RNT-55 status=401 code=RNT_INTERNAL_AUTH_REQUIRED" + scope,
                        "API-RNT-55 status=403 code=RNT_ACCESS_DENIED" + scope,
                        "API-RNT-55 status=400 code=RNT_INVALID_REQUEST" + scope,
                        "API-RNT-55 status=503 code=RNT_TEMPORARILY_UNAVAILABLE" + scope,
                        "API-RNT-55 status=503 code=UNKNOWN" + scope,
                        "API-RNT-55 reason=UNREADABLE_RESPONSE" + scope,
                        "API-RNT-55 reason=NO_RESPONSE" + scope,
                        "API-RNT-55 reason=CLIENT_FAILURE" + scope)
                .doesNotContain(
                        "PRIVATE_DETAIL", "PRIVATE_TOKEN", "X-Internal-Token", "/internal/rental-history/handovers/");
    }

    private void assertFailedRefresh(
            RefreshRentalHandover service, RentalHandoverCheck first, RefreshRentalHandover.Purpose purpose)
            throws Exception {
        assertRefreshStatus(service, first, purpose, FAILED);
    }

    private void assertRefreshStatus(
            RefreshRentalHandover service,
            RentalHandoverCheck first,
            RefreshRentalHandover.Purpose purpose,
            RentalHandoverCheck.Status expected)
            throws Exception {
        var observed = get.execute(first.tenantId(), first.endAppliedNo()).orElseThrow();
        var failed = threads.submit(() -> {
                    assertThat(LogContext.requestId()).isNull();
                    assertThat(MDC.get(LogContext.TENANT_ID)).isNull();
                    return service.execute(observed, purpose).orElseThrow();
                })
                .get(6, TimeUnit.SECONDS);
        assertThat(failed.status()).isEqualTo(expected);
        assertThat(failed.usableAt(first.rentalCheckedAt())).isFalse();
        var saved =
                checks.current(first.tenantId(), first.endAppliedNo(), false).orElseThrow();
        assertThat(saved.check()).isEqualTo(failed);
        assertThat(saved.check().rentalCheckedAt()).isEqualTo(first.rentalCheckedAt());
        assertThat(saved.last()).isEqualTo(first.verification());
    }

    @Test
    @DisplayName("F-TNT-12 트랜잭션 내부 호출을 차단하고 HTTP 무응답은 한 번만 시도한다")
    @ExtendWith(OutputCaptureExtension.class)
    void timeout(CapturedOutput output) {
        var observed = read();
        assertThatThrownBy(() -> transaction.execute(s -> refresh.execute(observed, GATEWAY_PREPARATION)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(calls).hasValue(0);
        pauseFirst = true;
        assertThat(refresh.execute(observed, GATEWAY_PREPARATION).orElseThrow().status())
                .isEqualTo(FAILED);
        assertThat(calls).hasValue(1);
        assertThat(read().rentalCheckedAt()).isNull();
        assertThat(output.getAll()).contains("API-RNT-55 reason=NO_RESPONSE");
    }
}
