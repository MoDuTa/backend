package com.moduta.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.tenant.application.port.TenantStatusCache;
import com.moduta.tenant.application.port.TenantStatusCache.Snapshot;
import com.moduta.tenant.application.tenant.RefreshTenantStatus;
import com.moduta.tenant.application.tenant.RegisterTenant;
import com.moduta.tenant.application.tenant.TenantRegistration;
import com.moduta.tenant.domain.tenant.TenantQueries;
import com.moduta.tenant.domain.tenant.TenantStatus;
import com.moduta.tenant.infra.scheduler.TenantStatusScheduler;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-TNT-13 Redis 지자체 상태 갱신·복구. PostgreSQL 원본과 Redis의 실제 저장값을 비교한다. */
@IntegrationTest
// Testcontainers 첫 연결 대기 시간은 Policy 통합 시험과 같다. 운영 연결 제한과 분리한다.
@SpringBootTest(properties = {"spring.data.redis.connect-timeout=3s", "spring.data.redis.timeout=3s"})
@Import(TenantStatusRefreshTestConfiguration.class)
class TenantStatusCacheIntegrationTest {
    private static final String KEY = "tenant:status:001";
    private static final String OTHER = "tenant:status:002";

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    RegisterTenant register;

    @Autowired
    RefreshTenantStatus refresh;

    @Autowired
    TenantStatusScheduler scheduler;

    @MockitoSpyBean
    TenantStatusCache cache;

    @MockitoSpyBean
    TenantQueries queries;

    @Test
    @DisplayName("F-TNT-13 E1 전체 대조의 번호 목록을 읽지 못하면 같은 회차에 다시 조회한다")
    void retryListing() {
        seed();
        doThrow(new DataAccessResourceFailureException("test"))
                .doCallRealMethod()
                .when(queries)
                .tenantIds();
        scheduler.run();
        verify(queries, times(2)).tenantIds();
        assertThat(redis.hasKey(KEY)).isTrue();
        assertThat(redis.hasKey(OTHER)).isTrue();
    }

    @BeforeEach
    void clear() {
        redis.delete(List.of(KEY, OTHER));
    }

    private void registerOne() {
        var bounds = new TenantRegistration.Bounds(
                BigDecimal.valueOf(35), BigDecimal.valueOf(125), BigDecimal.valueOf(36), BigDecimal.valueOf(126));
        register.execute(
                new TenantRegistration.Form(
                        "테스트시", "0123456789", bounds, "DOC-01", LocalDate.of(2026, 12, 23), List.of(), null, null),
                "central");
    }

    private JsonNode current() {
        return json.readTree(redis.opsForValue().get(KEY));
    }

    @Test
    @DisplayName("F-TNT-13 등록을 커밋해야 최초 상태와 판정값 7개를 기록하고 롤백하면 기록하지 않는다")
    void onlyAfterCommit() {
        transaction.executeWithoutResult(tx -> {
            registerOne();
            assertThat(redis.hasKey(KEY)).isFalse();
            tx.setRollbackOnly();
        });
        assertThat(jdbc.sql("SELECT count(*) FROM tenant").query(Integer.class).single())
                .isZero();
        registerOne();
        await().atMost(Duration.ofSeconds(5)).until(() -> redis.hasKey(KEY));
        verify(cache, times(1)).update(any());
        var value = current();
        assertThat(value.path("tenantId").asString()).isEqualTo("001");
        assertThat(value.path("operationStatus").asString()).isEqualTo("REGISTERED");
        assertThat(value.path("appliedNo").asLong()).isOne();
        assertThat(value.path("latestChangeNo").asLong()).isOne();
        assertThat(value.path("flags")).isEqualTo(json.readTree("""
                {"isSelectable":false,"isMapVisible":false,"isPurchaseAllowed":false,"isRentalAllowed":false,
                 "isPolicySaveAllowed":false,"isAccountManageAllowed":false,"isAssetRegistrationAllowed":false}
                """));
        assertThat(value.path("firstActivatedAt").isNull()).isTrue();
        assertThat(value.path("endedAt").isNull()).isTrue();
        assertThat(value.path("cleanupCompletedAt").isNull()).isTrue();
        assertThat(redis.getExpire(KEY)).isBetween(170L, 180L);
    }

    @Test
    @DisplayName("F-TNT-13 E1 등록 뒤 Redis 장애가 계속돼도 등록은 유지하고 다음 대조가 복구한다")
    void failureKeepsRegistration() {
        doThrow(new RedisConnectionFailureException("test")).when(cache).update(any());
        registerOne();
        verify(cache, timeout(5000).times(3)).update(any());
        assertThat(redis.hasKey(KEY)).isFalse();
        assertThat(jdbc.sql("SELECT operation_status FROM tenant")
                        .query(String.class)
                        .single())
                .isEqualTo("REGISTERED");
        doCallRealMethod().when(cache).update(any());
        scheduler.run();
        assertThat(current().path("appliedNo").asLong()).isOne();
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-TNT-13 E2 첫 지역이 실패해도 다음 지역을 갱신하고 실패한 지역만 원본을 다시 읽는다")
    void retryOnlyFailed() {
        seed();
        doAnswer(call -> {
                    jdbc.sql("UPDATE tenant SET latest_status_change_no=5 WHERE tenant_id='001'")
                            .update();
                    throw new RedisConnectionFailureException("test");
                })
                .doCallRealMethod()
                .when(cache)
                .update(any());

        scheduler.run();
        var order = inOrder(cache);
        order.verify(cache).update(argThat(s -> s.tenantId().equals("001") && s.latestChangeNo() == 1));
        order.verify(cache).update(argThat(s -> s.tenantId().equals("002")));
        order.verify(cache).initialize(argThat(s -> s.tenantId().equals("002")), any());
        order.verify(cache).update(argThat(s -> s.tenantId().equals("001") && s.latestChangeNo() == 5));
        order.verify(cache).initialize(argThat(s -> s.tenantId().equals("001") && s.latestChangeNo() == 5), any());
        order.verifyNoMoreInteractions();
        assertThat(current().path("latestChangeNo").asLong()).isEqualTo(5);
        assertThat(redis.hasKey(OTHER)).isTrue();
    }

    @Test
    @DisplayName("F-TNT-13 E2 전체 유실·손상과 같은 번호의 모순을 복구하고 일치할 때만 만료를 연장한다")
    void rebuild() {
        seed();
        scheduler.run();
        String original = redis.opsForValue().get(KEY);
        assertThat(original).isNotNull();
        redis.opsForValue().set(KEY, original.replace("REGISTERED", "ACTIVE"));
        redis.opsForValue().set(OTHER, "{");
        scheduler.run();
        assertThat(redis.opsForValue().get(KEY)).isEqualTo(original);
        assertThat(json.readTree(redis.opsForValue().get(OTHER))
                        .path("tenantId")
                        .asString())
                .isEqualTo("002");
        redis.expire(KEY, Duration.ofSeconds(10));
        refresh.execute("001");
        assertThat(redis.getExpire(KEY)).isBetween(170L, 180L);
        assertThat(jdbc.sql("SELECT count(*) FROM outbox_event")
                        .query(Integer.class)
                        .single())
                .isZero();
    }

    @Test
    @DisplayName("F-TNT-13 E2 변경 없는 지자체의 키가 만료되면 다음 전체 갱신에서 원본을 다시 읽고 만료 시간을 복구한다")
    void restoreExpiredStatus() {
        seed();
        scheduler.run();
        String original = redis.opsForValue().get(KEY);
        assertThat(original).isNotNull();
        assertThat(redis.getExpire(KEY)).isBetween(170L, 180L);

        // 180초를 기다리지 않고 이 키의 만료 시각만 과거로 옮긴다.
        assertThat(redis.expireAt(KEY, Instant.EPOCH.plusSeconds(1))).isTrue();
        assertThat(redis.hasKey(KEY)).isFalse();
        assertThat(redis.hasKey(OTHER)).isTrue();
        clearInvocations(queries);
        scheduler.run();

        verify(queries, times(2)).status("001", null);
        verify(queries).status("002", null);
        assertThat(redis.opsForValue().get(KEY)).isEqualTo(original);
        assertThat(redis.getExpire(KEY)).isBetween(170L, 180L);
    }

    @Test
    @DisplayName("F-TNT-13 E3 재개와 늦은 중지 쓰기가 겹쳐도 두 번호 중 하나라도 뒤진 값으로 덮거나 만료를 늘리지 않는다")
    void concurrentAndDelayed() throws Exception {
        var pause = snapshot("PAUSED", 7, 7);
        var resume = snapshot("ACTIVE", 8, 9);
        redis.opsForValue().set(KEY, json.writeValueAsString(snapshot("ACTIVE", 6, 6)));
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var other = pool.submit(() -> {
                barrier.await(5, TimeUnit.SECONDS);
                cache.update(pause);
                return null;
            });
            barrier.await(5, TimeUnit.SECONDS);
            cache.update(resume);
            other.get(5, TimeUnit.SECONDS);
        }
        redis.expire(KEY, Duration.ofSeconds(30));
        cache.update(pause);
        cache.update(snapshot("PAUSED", 7, 10));
        cache.update(snapshot("ACTIVE", 8, 8));
        assertThat(current().path("operationStatus").asString()).isEqualTo("ACTIVE");
        assertThat(current().path("appliedNo").asLong()).isEqualTo(8);
        assertThat(current().path("latestChangeNo").asLong()).isEqualTo(9);
        assertThat(redis.getExpire(KEY)).isBetween(1L, 30L);
    }

    @Test
    @DisplayName("F-TNT-13 E2·E3 재개를 반영한 키가 유실되면 늦게 도착한 중지 값 대신 원본을 다시 읽는다")
    void missingAfterResume() {
        var paused = status("PAUSED", 7, 7);
        var active = status("ACTIVE", 8, 9);
        doAnswer(call -> {
                    // 첫 조회 결과가 돌아오기 전에 다른 pod가 재개를 반영하고 키가 유실된다.
                    refresh.execute("001");
                    assertThat(current().path("operationStatus").asString()).isEqualTo("ACTIVE");
                    redis.delete(KEY);
                    return paused;
                })
                .doReturn(active)
                .when(queries)
                .status("001", null);

        refresh.execute("001");

        var restored = current();
        assertThat(restored.path("operationStatus").asString()).isEqualTo("ACTIVE");
        assertThat(restored.path("appliedNo").asLong()).isEqualTo(8);
        assertThat(restored.path("latestChangeNo").asLong()).isEqualTo(9);
        assertThat(redis.getExpire(KEY)).isBetween(170L, 180L);
    }

    @Test
    @DisplayName("F-TNT-13 E2·E3 키가 손상되어 변경 번호를 비교할 수 없어도 이전 조회값으로 복구하지 않는다")
    void damagedAfterResume() {
        redis.opsForValue().set(KEY, "{");
        doReturn(status("PAUSED", 7, 7), status("ACTIVE", 8, 9)).when(queries).status("001", null);

        refresh.execute("001");

        assertThat(current().path("operationStatus").asString()).isEqualTo("ACTIVE");
        assertThat(current().path("latestChangeNo").asLong()).isEqualTo(9);
    }

    @Test
    @DisplayName("F-TNT-13 E3 원본 재조회 중 다른 pod가 키를 채우면 두 번호를 비교하고 늦은 초기화로 만료를 늘리지 않는다")
    void concurrentInitialization() {
        var pause = snapshot("PAUSED", 7, 10);
        var resume = snapshot("ACTIVE", 8, 9);
        String attemptKey = "tenant:status:refresh:{" + KEY + "}";
        var first = cache.update(pause).orElseThrow();
        assertThat(redis.getExpire(attemptKey)).isBetween(170L, 180L);
        assertThat(redis.hasKey(KEY)).isFalse();
        var second = cache.update(resume).orElseThrow();
        cache.initialize(resume, second);
        assertThat(redis.hasKey(attemptKey)).isFalse();
        redis.expire(KEY, Duration.ofSeconds(30));

        cache.initialize(pause, first);

        assertThat(current().path("operationStatus").asString()).isEqualTo("ACTIVE");
        assertThat(redis.getExpire(KEY)).isBetween(1L, 30L);
    }

    @Test
    @DisplayName("F-TNT-13 E2·E3 재조회 중 채운 키가 다시 유실되면 이전 초기화를 버리고 해당 지자체만 재시도한다")
    void lostAgainWhileReloading() {
        var paused = status("PAUSED", 7, 7);
        var active = status("ACTIVE", 8, 9);
        doReturn(paused)
                .doAnswer(call -> {
                    refresh.execute("001");
                    assertThat(current().path("operationStatus").asString()).isEqualTo("ACTIVE");
                    redis.delete(KEY);
                    return paused;
                })
                .doReturn(active)
                .when(queries)
                .status("001", null);

        refresh.execute("001");

        assertThat(current().path("operationStatus").asString()).isEqualTo("ACTIVE");
        assertThat(current().path("latestChangeNo").asLong()).isEqualTo(9);
        verify(queries, never()).tenantIds();
    }

    private TenantStatus status(String status, long applied, long latest) {
        var state = new TenantStatus.Applied(status, applied, Instant.EPOCH, Instant.EPOCH);
        return new TenantStatus("001", state, latest, null, null, new TenantStatus.End(null, null, null));
    }

    private Snapshot snapshot(String status, long applied, long latest) {
        return new Snapshot(
                "001",
                status,
                Map.of("isMapVisible", true),
                applied,
                latest,
                Instant.EPOCH.atOffset(java.time.ZoneOffset.ofHours(9)),
                null,
                null);
    }

    private void seed() {
        jdbc.sql("""
                INSERT INTO tenant(tenant_id,tenant_name,official_code,south_latitude,west_longitude,north_latitude,east_longitude,
                    operation_status,deployment_status,master_issuance_status)
                VALUES ('001','A','100',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED'),
                       ('002','B','200',35,125,36,126,'REGISTERED','WAITING','NOT_ISSUED')
                """).update();
        jdbc.sql("""
                INSERT INTO operation_history(tenant_id,operation_type,actor_role,change_no,document_no,received_on)
                SELECT tenant_id,'REGISTER','SYSTEM',1,tenant_id,current_date FROM tenant
                """).update();
        jdbc.sql("""
                INSERT INTO status_history(history_id,tenant_id,applied_no,operation_status,applied_at)
                SELECT history_id,tenant_id,1,'REGISTERED',now() FROM operation_history
                """).update();
    }
}
