package com.moduta.station.application.beacon;

import static com.moduta.common.core.testing.TestNumbers.*;
import static com.moduta.common.core.user.UserRole.*;
import static com.moduta.station.application.station.ApplyBeaconMapping.Action.*;
import static com.moduta.station.application.station.ApplyBeaconMapping.Outcome.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.number.BusinessNumbers;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import com.moduta.station.application.port.EventOutbox;
import com.moduta.station.application.station.ApplyBeaconMapping;
import com.moduta.station.application.station.ApplyBeaconMapping.Row;
import com.moduta.station.domain.StationErrorCode;
import java.util.List;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
class BeaconIntegrationTest {
    static final String A = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001",
            B = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002",
            ADMIN = "0193d4e7-1da0-7fa4-a501-f4c7b1632010";
    static final String LIST = "/admin/station/beacon-installations",
            GET = "/admin/station/stations/{id}/beacon-installations",
            CLOSE = "/admin/station/inspections/{id}/closures";

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    BusinessNumbers numbers;

    @Autowired
    ReceiveInspection receive;

    @Autowired
    RecoverInspections recover;

    @Autowired
    ApplyBeaconMapping mapping;

    @Autowired
    CloseInspection close;

    @Autowired
    MockMvc mvc;

    @MockitoSpyBean
    EventOutbox outbox;

    @Test
    @DisplayName("F-STN-08 E4 알림 저장 실패는 접수와 함께 롤백하고 같은 원문으로 한 번만 재처리한다")
    void rollback() {
        String raw = event("20");
        doThrow(new IllegalStateException("저장 실패"))
                .doCallRealMethod()
                .when(outbox)
                .append(eq("EV-STN-02"), anyString(), anyString(), any(), any());
        assertThatThrownBy(() -> receive.execute(raw)).isInstanceOf(IllegalStateException.class);
        assertThat(count("beacon_inspection")).isZero();
        assertThat(count("outbox_event")).isZero();
        receive.execute(raw);
        receive.execute(raw);
        assertThat(count("beacon_inspection")).isOne();
        assertThat(count("outbox_event")).isOne();
    }

    @Test
    @DisplayName("F-STN-08 E1·E3 보류한 원문은 다른 지점으로 바꾸지 않으며 실제 종료 후 재처리하지 않는다")
    void terminal() {
        String raw = event("20").replace(A, B);
        receive.execute(raw);
        receive.execute(raw.replace(B, A));
        assertThat(count("beacon_inspection")).isZero();
        jdbc.sql("update tenant_snapshot set current_status='ENDED',ended_at=now(),blocked_at=now()")
                .update();
        recover.execute(null);
        assertThat(count("deferred_event where status='UNPROCESSABLE'")).isOne();
        station(B);
        receive.execute(raw);
        assertThat(count("beacon_inspection")).isZero();
    }

    @BeforeEach
    void setup() {
        jdbc.sql(
                        "insert into admin_area(district_code,admin_dong_code,district_name,admin_dong_name,is_active) values('11110','1111051500','종로구','청운효자동',true)")
                .update();
        jdbc.sql(
                        "insert into tenant_snapshot(singleton_key,current_status,current_flags,applied_no,applied_at,latest_change_no) values(1,'ACTIVE','{}',1,now(),1)")
                .update();
        station(A);
    }

    private void station(String site) {
        jdbc.sql("""
 insert into station(station_id,station_name,address,latitude,longitude,district_code,admin_dong_code,rack_count,status)
 values(:id,'가람역','가람로 12',37.5665,126.978,'11110','1111051500',12,'WAIT_INSTALL')
 """).param("id", site).update();
    }

    private TrustedRequests admin() {
        return TrustedRequests.fromGateway()
                .tenant(SEOUL)
                .user(TENANT_GENERAL, ADMIN)
                .userTenant(SEOUL);
    }

    private String event(String day) {
        return """
 {"eventId":"%s","eventType":"EV-RNT-09","tenantId":"001","schemaVersion":1,"occurredAt":"2026-12-22T13:00:00+09:00",
 "payload":{"stationId":"%s","checkDate":"2026-12-%s","faultKind":"BEACON_UNKNOWN","caseCount":2,
 "evidence":["0193d4e7-1da0-7fa4-a501-f4c7b1632801","0193d4e7-1da0-7fa4-a501-f4c7b1632802"]}}
 """.formatted(numbers.next(), A, day);
    }

    private int count(String where) {
        return jdbc.sql("select count(*) from " + where).query(Integer.class).single();
    }

    private String id() {
        return jdbc.sql("select inspection_id from beacon_inspection")
                .query(String.class)
                .single();
    }

    @Test
    @DisplayName("F-STN-08 기준일 중복과 지연 도착은 한 건만 알리고 원문과 팝업 판단을 분리한다")
    void delayed() {
        receive.execute(event("21"));
        receive.execute(event("21"));
        receive.execute(event("22").replace("BEACON_UNKNOWN", "NO_BEACON"));
        assertThat(count("beacon_inspection")).isEqualTo(2);
        assertThat(count("beacon_inspection where issue_type='UNVERIFIED' and not is_prior_open"))
                .isOne();
        assertThat(count(
                        "outbox_event where event_type='EV-STN-02' and payload->'params'->>'hadOpenInspection'='true'"))
                .isOne();
        assertThat(
                        count(
                                "outbox_event where topic='001.station.beacon-inspection-received' and payload->>'causeId'=message_key and cast(payload->>'validUntil' as timestamptz)=occurred_at+interval '24 hours' and payload::text not like '%evidence%'"))
                .isEqualTo(2);
    }

    @Test
    @DisplayName("F-STN-04 빈 설치 목록, 관할 조회, 수동 종료와 종료 후 알림 재조회")
    void queryAndClose() throws Exception {
        station(B);
        receive.execute(event("20"));
        String id = id();
        mvc.perform(get(LIST).with(admin()).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].beacons").isEmpty())
                .andExpect(jsonPath("$.data[0].openInspections[0].evidence").doesNotExist())
                .andExpect(jsonPath("$.page.nextCursor").isNotEmpty())
                .andExpect(jsonPath("$.data[0].openInspections[0].evidenceSummary")
                        .value("2026-12-20 · 최근 1시간 비콘 확인 불가 2건"));
        mvc.perform(get(GET, B).with(admin()).param("inspectionId", id)).andExpect(status().isNotFound());
        mvc.perform(get(GET, B).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.openInspections").isEmpty());
        String body = "{\"resolution\":\"OTHER\",\"memo\":\"현장 확인\"}";
        mvc.perform(post(CLOSE, id)
                        .with(admin())
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"));
        mvc.perform(post(CLOSE, id)
                        .with(admin())
                        .contentType("application/json")
                        .content(body))
                .andExpect(status().isConflict());
        receive.execute(event("20"));
        mvc.perform(get(GET, A).with(admin()).param("inspectionId", id))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.selectedInspection.resolution").value("OTHER"))
                .andExpect(jsonPath("$.data.openInspections").isEmpty());
        assertThat(count("outbox_event")).isOne();
    }

    @Test
    @DisplayName("F-STN-04 권한 밖·잘못된 메모·자동 처리 코드·잘못된 페이지 크기 차단")
    void guard() throws Exception {
        receive.execute(event("21"));
        mvc.perform(get(LIST).with(TrustedRequests.fromGateway().tenant(SEOUL).user(CITIZEN, ADMIN)))
                .andExpect(status().isForbidden());
        mvc.perform(get(LIST).with(admin()).param("size", "101")).andExpect(status().isBadRequest());
        mvc.perform(get(LIST).with(admin()).param("cursor", "invalid")).andExpect(status().isBadRequest());
        for (String input : List.of(
                "{\"resolution\":\"OTHER\",\"memo\":123}",
                "{\"resolution\":\"NO_ISSUE\",\"memo\":false}",
                "{\"resolution\":\"REPLACED\",\"memo\":\"교체\"}",
                "{\"resolution\":\"OTHER\",\"memo\":\"  \"}")) {
            mvc.perform(post(CLOSE, id())
                            .with(admin())
                            .contentType("application/json")
                            .content(input))
                    .andExpect(status().isBadRequest());
        }
        assertThat(count("beacon_inspection where status='OPEN'")).isOne();
    }

    @Test
    @DisplayName("F-STN-08 지점 등록 전 보류한 원문은 최초 기준일로 복구한다")
    void deferred() {
        receive.execute(event("19").replace(A, B));
        assertThat(count("deferred_event where status='PENDING'")).isOne();
        station(B);
        recover.execute(B);
        recover.execute(null);
        assertThat(count("deferred_event where status='APPLIED'")).isOne();
        assertThat(count("beacon_inspection where inspection_date='2026-12-19'"))
                .isOne();
    }

    @ParameterizedTest
    @ValueSource(strings = {"region", "fault", "count", "evidence", "date", "station"})
    @DisplayName("F-STN-08 원문 누락과 관할 불일치는 원문·사유만 보존하고 마감한다")
    void invalid(String kind) {
        String e = event("19");
        String bad = switch (kind) {
            case "region" -> e.replace("\"001\"", "\"002\"");
            case "fault" -> e.replace("\"BEACON_UNKNOWN\"", "[\"NO_BEACON\",\"BEACON_UNKNOWN\"]");
            case "count" -> e.replace("Count\":2", "Count\":0");
            case "evidence" -> e.replace("evidence", "other");
            case "date" -> e.replace("2026-12-19", "2026-02-30");
            default -> e.replace(A, "x".repeat(42));
        };
        receive.execute(bad);
        receive.execute(bad);
        assertThat(count("deferred_event where status='UNPROCESSABLE'")).isOne();
        assertThat(count("beacon_inspection")).isZero();
        assertThat(count("outbox_event")).isZero();
    }

    @Test
    @DisplayName("F-STN-08 같은 지점 동시 접수는 최초 미해결 없음이 한 건이다")
    void parallel() throws Exception {
        var barrier = new CyclicBarrier(4);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var requests = List.of("19", "19", "20", "21").stream()
                    .map(day -> pool.submit(() -> {
                        barrier.await(5, TimeUnit.SECONDS);
                        receive.execute(event(day));
                        return true;
                    }))
                    .toList();
            for (var result : requests)
                assertThat(result.get(15, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(count("beacon_inspection where not is_prior_open")).isOne();
        assertThat(count("outbox_event")).isEqualTo(3);
    }

    @Test
    @DisplayName("F-STN-10 E2·E4 미등록 장치의 설치 오류와 마지막 비콘 철거 오류를 구분하고 기존 설치를 유지한다")
    void preservesRowFailures() {
        register("001-X");
        mapping.execute(numbers.next(), A, List.of(new Row("001-X", INSTALL)));
        receive.execute(event("19"));

        var result = mapping.execute(numbers.next(), A, List.of(new Row("001-X", REMOVE), new Row("001-Z", INSTALL)));

        assertThat(result)
                .hasSize(2)
                .containsEntry("001-X", STN_LAST_BEACON_REQUIRED)
                .containsEntry("001-Z", STN_BEACON_UNAVAILABLE);
        assertThat(jdbc.sql("select station_id from beacon where beacon_id='001-X' and removed_at is null")
                        .query(String.class)
                        .single())
                .isEqualTo(A);
        assertThat(count("beacon where beacon_id='001-Z'")).isZero();
        assertThat(count("beacon_inspection where status='OPEN'")).isOne();
        assertThat(count("outbox_event where topic='001.station.station-changed-bulk'"))
                .isOne();
    }

    @ParameterizedTest
    @CsvSource({"NO_ISSUE,true", "NO_ISSUE,false", "REPLACED,true", "REPLACED,false"})
    @DisplayName("F-STN-04·08·10 접수와 수동 종료 또는 교체가 겹치면 처리 순서에 맞게 점검과 알림을 한 번씩 남긴다")
    void receiveWhileClosing(String resolution, boolean receiveFirst) {
        boolean replace = resolution.equals("REPLACED");
        register("001-X");
        mapping.execute(numbers.next(), A, List.of(new Row("001-X", INSTALL)));
        if (replace) register("001-Y");
        receive.execute(event("19"));
        String original = id();
        String incoming = event("20");

        Runnable accept = () -> receive.execute(incoming);
        Runnable finish = () -> {
            if (replace) {
                assertThat(mapping.execute(
                                numbers.next(), A, List.of(new Row("001-X", REMOVE), new Row("001-Y", INSTALL))))
                        .containsEntry("001-X", REMOVED)
                        .containsEntry("001-Y", INSTALLED);
            } else {
                close.execute(original, resolution, "확인", ADMIN);
            }
        };
        runConcurrently(accept, finish, receiveFirst);

        assertThat(jdbc.sql("select resolution from beacon_inspection where inspection_id=:id and status='CLOSED'")
                        .param("id", original)
                        .query(String.class)
                        .single())
                .isEqualTo(resolution);
        // 수동 종료는 기존 건만, 교체는 그때까지 접수된 열린 건 모두를 닫는다.
        boolean prior = jdbc.sql("select is_prior_open from beacon_inspection where inspection_date='2026-12-20'")
                .query(Boolean.class)
                .single();
        assertThat(prior).isEqualTo(receiveFirst);
        assertThat(count("beacon_inspection where inspection_date='2026-12-20' and "
                        + (replace && receiveFirst ? "status='CLOSED' and resolution='REPLACED'" : "status='OPEN'")))
                .isOne();
        assertThat(count("outbox_event where event_type='EV-STN-02'")).isEqualTo(2);
        assertThat(count("""
                beacon_inspection i join outbox_event o on o.message_key=i.inspection_id
                where o.event_type='EV-STN-02' and i.inspection_date='2026-12-20'
                and (o.payload->'params'->>'hadOpenInspection')::boolean=i.is_prior_open
                """)).isOne();
    }

    private void runConcurrently(Runnable accept, Runnable finish, boolean receiveFirst) {
        var locked = new CountDownLatch(1);
        if (receiveFirst) {
            // 접수는 REQUIRES_NEW이므로 접수 자체가 지점을 잠근 뒤 알림을 기록하는 시점에 기다린다.
            doAnswer(invocation -> {
                        waitForStationLock(locked);
                        return invocation.callRealMethod();
                    })
                    .when(outbox)
                    .append(eq("EV-STN-02"), anyString(), anyString(), any(), any());
        }
        var calls = ConcurrentCalls.together(
                () -> {
                    if (receiveFirst) {
                        accept.run();
                    } else {
                        // 수동 종료와 교체가 획득한 지점 잠금을 커밋 전까지 유지한다.
                        transaction.executeWithoutResult(tx -> {
                            finish.run();
                            waitForStationLock(locked);
                        });
                    }
                    return true;
                },
                () -> {
                    assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
                    if (receiveFirst) finish.run();
                    else accept.run();
                    return true;
                });
        for (var call : calls) assertThat(call.error()).isNull();
    }

    private void waitForStationLock(CountDownLatch locked) {
        locked.countDown();
        // 잠금을 보유한 연결에서 상대 거래가 실제로 이 연결을 기다리는지 확인한다.
        org.awaitility.Awaitility.await()
                .pollInSameThread()
                .atMost(10, TimeUnit.SECONDS)
                .until(() -> jdbc.sql("""
                        SELECT EXISTS (SELECT FROM pg_locks
                          WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                        """).query(Boolean.class).single());
    }

    private void register(String device) {
        mapping.execute(numbers.next(), null, List.of(new Row(device, REGISTER)));
    }

    @Test
    @DisplayName("F-STN-10 목록과 설치 분리, 교체 시 열린 점검 전부 자동 종료, 철거 장치 재사용 금지")
    void install() throws Exception {
        register("001-X");
        register("001-Y");
        assertThat(count("station where status='WAIT_INSTALL'")).isOne();
        var x = new Row("001-X", INSTALL);
        mapping.execute(numbers.next(), A, List.of(x));
        receive.execute(event("19"));
        String id = id();
        receive.execute(event("20"));
        mapping.execute(numbers.next(), A, List.of(x));
        assertThat(count("beacon_inspection where status='OPEN'")).isEqualTo(2);
        assertThat(mapping.execute(numbers.next(), A, List.of(new Row("001-X", REMOVE))))
                .containsEntry("001-X", STN_LAST_BEACON_REQUIRED);
        mapping.execute(numbers.next(), A, List.of(new Row("001-X", REMOVE), new Row("001-Y", INSTALL)));
        assertThat(count("beacon_inspection where resolution='REPLACED'")).isEqualTo(2);
        assertThatThrownBy(() -> close.execute(id, "NO_ISSUE", "확인", ADMIN))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(StationErrorCode.STN_INSPECTION_CLOSED));
        assertThat(mapping.execute(numbers.next(), A, List.of(x)).get("001-X")).isEqualTo(STN_BEACON_UNAVAILABLE);
        assertThat(count("station where status='OPERATING' and station_version=3"))
                .isOne();
        assertThat(count("outbox_event where topic='001.station.station-changed-bulk'"))
                .isEqualTo(2);
        mvc.perform(get(GET, A).with(admin()))
                .andExpect(jsonPath("$.data.beacons.length()").value(1))
                .andExpect(jsonPath("$.data.beacons[0].beaconId").value("001-Y"));
    }

    @Test
    @DisplayName("F-STN-10 다른 지역 장치와 실제 종료 뒤 추가 저장 차단")
    void ended() {
        assertThat(mapping.execute(numbers.next(), null, List.of(new Row("002-X", REGISTER))))
                .containsValue(STN_BEACON_REGION_MISMATCH);
        jdbc.sql("update tenant_snapshot set current_status='ENDED',ended_at=now(),blocked_at=now()")
                .update();
        assertThat(mapping.execute(numbers.next(), null, List.of(new Row("001-X", REGISTER))))
                .containsValue(STN_WRITE_BLOCKED);
        receive.execute(event("22").replace(A, B));
        assertThat(count("deferred_event where status='UNPROCESSABLE'")).isOne();
    }
}
