package com.moduta.fieldops.api;

import static com.moduta.common.core.testing.TestNumbers.DAEJEON;
import static com.moduta.common.core.testing.TestNumbers.SEOUL;
import static com.moduta.common.core.user.UserRole.CENTRAL_MASTER;
import static com.moduta.common.core.user.UserRole.DRIVER;
import static com.moduta.common.core.user.UserRole.TENANT_GENERAL;
import static com.moduta.common.core.user.UserRole.TENANT_MASTER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.core.user.UserRole;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.common.web.testing.TrustedRequests;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-04 재배치 출발 시간 조회·설정·수정(API-FOP-41·42) 및 D-FOP-37 통합·동시성 검증. */
@IntegrationTest
@SpringBootTest
@AutoConfigureMockMvc
@Import(DepartureTimeIntegrationTest.ClockConfig.class)
class DepartureTimeIntegrationTest {
    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean
        MovableClock testClock() {
            return MovableClock.at("2026-12-28T08:30:00");
        }
    }

    private static final String PATH = "/admin/field-ops/departure-times";
    private static final String ADMIN_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632011";
    private static final String ADMIN_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632012";
    private static final String CENTER_A = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";
    private static final String CENTER_B = "0193d4e7-1da0-7fa4-a501-f4c7b1632052";
    private static final String CENTER_DISABLED = "0193d4e7-1da0-7fa4-a501-f4c7b1632053";
    private static final String DRIVER_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632061";
    private static final String DRIVER_2 = "0193d4e7-1da0-7fa4-a501-f4c7b1632062";
    private static final String STATION_1 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String VISIT_1 = "0193d4e7-1da0-7fa4-a501-f4c7b1632071";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @Autowired
    MovableClock clock;

    static TrustedRequests admin(UserRole role, String userId) {
        return TrustedRequests.fromGateway().tenant(SEOUL).user(role, userId).userTenant(SEOUL);
    }

    static TrustedRequests driver(String driverId) {
        return TrustedRequests.fromGateway()
                .tenant(SEOUL)
                .user(DRIVER, driverId)
                .userTenant(SEOUL);
    }

    @BeforeEach
    void prepare() {
        clock.moveTo(ZonedDateTime.parse("2026-12-28T08:30:00+09:00"));
        for (String table : List.of(
                "outbox_event",
                "scan",
                "intake",
                "not_found_report",
                "task_assignment_change",
                "task_bike",
                "visit_task",
                "visit",
                "carried_bike",
                "driver_session",
                "driver_stop_lock",
                "driver",
                "station_copy",
                "center_region",
                "region_district",
                "center_state",
                "center_copy",
                "relocation_departure_time",
                "tenant_active_period",
                "tenant_snapshot",
                "copy_sync",
                "assignment_audit")) {
            jdbc.sql("delete from " + table).update();
        }
        insertCenter(CENTER_A, "ENABLED");
        insertCenter(CENTER_B, "ENABLED");
        insertCenter(CENTER_DISABLED, "DISABLED");
    }

    @Test
    @DisplayName("F-FOP-04 A1-1 API-FOP-41 출발 시간 미설정 시 빈 목록과 isConfigured false를 반환한다")
    void unconfiguredDepartureTimes() throws Exception {
        for (UserRole role : List.of(TENANT_MASTER, TENANT_GENERAL)) {
            mvc.perform(get(PATH).with(admin(role, ADMIN_1)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.departureTimes").isArray())
                    .andExpect(jsonPath("$.data.departureTimes.length()").value(0))
                    .andExpect(jsonPath("$.data.isConfigured").value(false))
                    .andExpect(jsonPath("$.data.updatedBy").doesNotExist())
                    .andExpect(jsonPath("$.data.updatedAt").doesNotExist());
        }
    }

    @Test
    @DisplayName("F-FOP-04 A1-2 API-FOP-42 출발 시간을 오름차순으로 전체 교체 저장하고 감사 기록과 센터 재계산을 요청한다")
    void replaceAndGetDepartureTimes() throws Exception {
        putTimes(TENANT_MASTER, ADMIN_1, """
                {"departureTimes":["17:00","09:00","13:00"]}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departureTimes[0]").value("09:00"))
                .andExpect(jsonPath("$.data.departureTimes[1]").value("13:00"))
                .andExpect(jsonPath("$.data.departureTimes[2]").value("17:00"))
                .andExpect(jsonPath("$.data.isConfigured").value(true))
                .andExpect(jsonPath("$.data.updatedBy").value(ADMIN_1))
                .andExpect(jsonPath("$.data.updatedAt").value("2026-12-28T08:30:00+09:00"));

        mvc.perform(get(PATH).with(admin(TENANT_GENERAL, ADMIN_2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departureTimes[0]").value("09:00"))
                .andExpect(jsonPath("$.data.departureTimes[1]").value("13:00"))
                .andExpect(jsonPath("$.data.departureTimes[2]").value("17:00"))
                .andExpect(jsonPath("$.data.isConfigured").value(true))
                .andExpect(jsonPath("$.data.updatedBy").value(ADMIN_1))
                .andExpect(jsonPath("$.data.updatedAt").value("2026-12-28T08:30:00+09:00"));

        assertThat(recalcSeq(CENTER_A)).isEqualTo(1L);
        assertThat(recalcSeq(CENTER_B)).isEqualTo(1L);
        assertThat(recalcSeq(CENTER_DISABLED)).isNull();

        assertThat(count("assignment_audit")).isEqualTo(1);
        assertThat(jdbc.sql("""
                select before_value::text || ' -> ' || after_value::text
                  from assignment_audit
                 where target_type = 'DEPARTURE_TIMES'
                   and target_id = '001'
                   and operator_id = ?
                   and request_id <> ''
                """).param(ADMIN_1).query(String.class).single())
                .isEqualTo("[] -> [\"09:00\", \"13:00\", \"17:00\"]");

        clock.moveTo(ZonedDateTime.parse("2026-12-28T08:35:00+09:00"));

        putTimes(TENANT_GENERAL, ADMIN_2, """
                {"departureTimes":["14:00","08:30"]}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departureTimes.length()").value(2))
                .andExpect(jsonPath("$.data.departureTimes[0]").value("08:30"))
                .andExpect(jsonPath("$.data.departureTimes[1]").value("14:00"))
                .andExpect(jsonPath("$.data.isConfigured").value(true))
                .andExpect(jsonPath("$.data.updatedBy").value(ADMIN_2))
                .andExpect(jsonPath("$.data.updatedAt").value("2026-12-28T08:35:00+09:00"));

        assertThat(count("relocation_departure_time")).isEqualTo(2);
        assertThat(recalcSeq(CENTER_A)).isEqualTo(2L);
        assertThat(recalcSeq(CENTER_B)).isEqualTo(2L);
        assertThat(count("assignment_audit")).isEqualTo(2);

        // 같은 목록 재저장에서도 PK 중복 오류 없이 갱신된다.
        clock.moveTo(ZonedDateTime.parse("2026-12-28T08:40:00+09:00"));
        putTimes(TENANT_MASTER, ADMIN_1, """
                {"departureTimes":["08:30","14:00"]}
                """)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.departureTimes.length()").value(2))
                .andExpect(jsonPath("$.data.updatedBy").value(ADMIN_1))
                .andExpect(jsonPath("$.data.updatedAt").value("2026-12-28T08:40:00+09:00"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"departureTimes\":[]}",
                "{}",
                "{\"departureTimes\":[null]}",
                "{\"departureTimes\":[\"9:00\"]}",
                "{\"departureTimes\":[\"24:00\"]}",
                "{\"departureTimes\":[\"09:60\"]}",
                "{\"departureTimes\":[\"09:00:00\"]}",
                "{\"departureTimes\":[\" 09:00\"]}",
                "{\"departureTimes\":[\"09:00\",\"09:00\"]}"
            })
    @DisplayName("F-FOP-04 E1 API-FOP-42 빈 목록·잘못된 형식·중복 시각은 400 FOP_DEPARTURE_TIME_INVALID로 거절한다")
    void rejectInvalidDepartureTimes(String body) throws Exception {
        putTimes(TENANT_MASTER, ADMIN_1, """
                {"departureTimes":["09:00"]}
                """).andExpect(status().isOk());

        putTimes(TENANT_MASTER, ADMIN_1, body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("FOP_DEPARTURE_TIME_INVALID"));

        assertThat(count("relocation_departure_time")).isEqualTo(1);
        assertThat(count("assignment_audit")).isEqualTo(1);
    }

    @Test
    @DisplayName("F-FOP-04 R-FOP-01 API-FOP-41·42 타 지자체 관리자나 비관리자 역할은 403 FOP_ACCESS_DENIED로 거절한다")
    void rejectUnauthorizedAccess() throws Exception {
        List<TrustedRequests> unauthorized = List.of(
                TrustedRequests.fromGateway()
                        .tenant(SEOUL)
                        .user(TENANT_MASTER, ADMIN_1)
                        .userTenant(DAEJEON),
                TrustedRequests.fromGateway()
                        .tenant(SEOUL)
                        .user(TENANT_GENERAL, ADMIN_1)
                        .userTenant(DAEJEON),
                TrustedRequests.fromGateway()
                        .tenant(SEOUL)
                        .user(DRIVER, DRIVER_1)
                        .userTenant(SEOUL),
                TrustedRequests.fromGateway().tenant(SEOUL).user(CENTRAL_MASTER, ADMIN_1));

        for (TrustedRequests request : unauthorized) {
            mvc.perform(get(PATH).with(request))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FOP_ACCESS_DENIED"));

            mvc.perform(put(PATH)
                            .with(request)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"departureTimes\":[\"09:00\"]}"))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("FOP_ACCESS_DENIED"));
        }
    }

    @Test
    @DisplayName("D-FOP-37 출발 시간 교체 즉시 새 업무 시작은 새 최솟값 - 30분 기준을 따르고 기존 활성 세션과 작업 중 방문은 보호된다")
    void immediateEffectAndActiveProtection() throws Exception {
        insertActiveTenantSnapshot();
        insertDriver(DRIVER_1, CENTER_DISABLED);
        insertDriver(DRIVER_2, CENTER_A);
        insertStation(STATION_1, CENTER_DISABLED);

        clock.moveTo(ZonedDateTime.parse("2026-12-28T08:40:00+09:00"));
        putTimes(TENANT_MASTER, ADMIN_1, """
                {"departureTimes":["09:00","14:00"]}
                """).andExpect(status().isOk());

        String sessionId = json.readTree(mvc.perform(post("/driver/field-ops/sessions/start")
                                .with(driver(DRIVER_1))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{}"))
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.data.scheduledDepartureAt").value("2026-12-28T09:00:00+09:00"))
                        .andReturn()
                        .getResponse()
                        .getContentAsString())
                .path("data")
                .path("sessionId")
                .asString();

        jdbc.sql("""
                insert into visit(visit_id, driver_id, session_id, center_id, place_type, station_id,
                    visit_seq, status, origin, plan_version, started_at)
                values (?, ?, ?, ?, 'STATION', ?, 1, 'WORKING', 'AUTO', 1, now())
                """)
                .params(VISIT_1, DRIVER_1, sessionId, CENTER_DISABLED, STATION_1)
                .update();

        // 출발 시간을 11:00으로 늦추면 활성 세션·작업 중 방문은 유지되고, 비활성 센터라도 활성 세션이 있어 재계산 순번이 오른다.
        clock.moveTo(ZonedDateTime.parse("2026-12-28T09:00:00+09:00"));
        Long disabledBefore = recalcSeq(CENTER_DISABLED);
        putTimes(TENANT_MASTER, ADMIN_1, """
                {"departureTimes":["11:00","15:00"]}
                """).andExpect(status().isOk());

        assertThat(recalcSeq(CENTER_DISABLED)).isEqualTo((disabledBefore == null ? 0L : disabledBefore) + 1L);
        assertThat(jdbc.sql("select status from driver_session where session_id = ?")
                        .param(sessionId)
                        .query(String.class)
                        .single())
                .isEqualTo("ACTIVE");
        assertThat(jdbc.sql("select status from visit where visit_id = ?")
                        .param(VISIT_1)
                        .query(String.class)
                        .single())
                .isEqualTo("WORKING");

        // 교체 즉시 새 최솟값 11:00 - 30분 = 10:30 이전의 새 업무 시작은 거절된다.
        clock.moveTo(ZonedDateTime.parse("2026-12-28T09:05:00+09:00"));
        mvc.perform(post("/driver/field-ops/sessions/start")
                        .with(driver(DRIVER_2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("FOP_BEFORE_DEPARTURE_TIME"));

        // 10:30이 되면 새 출발 시각 11:00 기준으로 업무 시작이 허용된다.
        clock.moveTo(ZonedDateTime.parse("2026-12-28T10:30:00+09:00"));
        mvc.perform(post("/driver/field-ops/sessions/start")
                        .with(driver(DRIVER_2))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.scheduledDepartureAt").value("2026-12-28T11:00:00+09:00"));
    }

    @Test
    @DisplayName("D-FOP-37 API-FOP-42 동시 교체 요청을 직렬화해 시각이 섞이거나 PK 중복 오류 없이 저장한다")
    void concurrentReplaceIsSerialized() throws Exception {
        // 서로 다른 목록 동시 요청
        runConcurrently(
                "{\"departureTimes\":[\"08:00\",\"12:00\"]}", "{\"departureTimes\":[\"09:00\",\"13:00\",\"17:00\"]}");

        List<String> storedAfterDifferent = jdbc.sql("""
                select to_char(departure_time, 'HH24:MI')
                  from relocation_departure_time
                 order by departure_time asc
                """).query(String.class).list();
        assertThat(storedAfterDifferent).isIn(List.of("08:00", "12:00"), List.of("09:00", "13:00", "17:00"));
        assertThat(count("assignment_audit")).isEqualTo(2);

        // 같은 목록 동시 재요청
        runConcurrently("{\"departureTimes\":[\"10:00\",\"15:00\"]}", "{\"departureTimes\":[\"10:00\",\"15:00\"]}");

        List<String> storedAfterSame = jdbc.sql("""
                select to_char(departure_time, 'HH24:MI')
                  from relocation_departure_time
                 order by departure_time asc
                """).query(String.class).list();
        assertThat(storedAfterSame).containsExactly("10:00", "15:00");
        assertThat(count("assignment_audit")).isEqualTo(4);
    }

    private void runConcurrently(String body1, String body2) throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<Integer> call1 = () -> {
            ready.countDown();
            assertThat(go.await(10, TimeUnit.SECONDS)).isTrue();
            return putTimes(TENANT_MASTER, ADMIN_1, body1)
                    .andReturn()
                    .getResponse()
                    .getStatus();
        };
        Callable<Integer> call2 = () -> {
            ready.countDown();
            assertThat(go.await(10, TimeUnit.SECONDS)).isTrue();
            return putTimes(TENANT_GENERAL, ADMIN_2, body2)
                    .andReturn()
                    .getResponse()
                    .getStatus();
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(call1);
            var second = pool.submit(call2);
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            go.countDown();
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(200);
            assertThat(second.get(20, TimeUnit.SECONDS)).isEqualTo(200);
        }
    }

    private ResultActions putTimes(UserRole role, String actor, String body) throws Exception {
        return mvc.perform(put(PATH)
                .with(admin(role, actor))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private void insertCenter(String centerId, String useStatus) {
        jdbc.sql("""
                insert into center_copy(center_id, center_name, address, latitude, longitude, use_status, center_version)
                values (?, ?, '센터길', 37.5, 127.0, ?, 1)
                """).params(centerId, centerId, useStatus).update();
    }

    private void insertActiveTenantSnapshot() {
        jdbc.sql("""
                insert into tenant_snapshot(singleton_id, current_status, applied_no, applied_at, latest_change_no, history_checked_no)
                values (1, 'ACTIVE', 1, now(), 1, 1)
                """).update();
    }

    private void insertDriver(String driverId, String centerId) {
        jdbc.sql("""
                insert into driver(driver_id, driver_name, account_status, account_version, center_id)
                values (?, '기사', 'ACTIVE', 1, ?)
                """).params(driverId, centerId).update();
    }

    private void insertStation(String stationId, String centerId) {
        jdbc.sql("""
                insert into station_copy(station_id, district_code, admin_dong_code, latitude, longitude,
                    rack_count, status, station_version, center_id)
                values (?, '11110', '1111051500', 37.5, 127.0, 20, 'OPERATING', 1, ?)
                """).params(stationId, centerId).update();
    }

    private Long recalcSeq(String centerId) {
        return jdbc.sql("select recalc_requested_seq from center_state where center_id = ?")
                .param(centerId)
                .query(Long.class)
                .optional()
                .orElse(null);
    }

    private int count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Integer.class).single();
    }
}
