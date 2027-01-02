package com.moduta.fieldops.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.when;

import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.fieldops.application.status.RefreshFieldStatus;
import com.moduta.fieldops.infra.client.RentalHttpClient;
import com.moduta.fieldops.infra.client.ReportHttpClient;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-FOP-09 흐름 2, E3: 10분 현장 현황(API-RNT-39)·회수 필요 신고(API-RPT-13) 조회·결합·저장 통합 테스트. */
@IntegrationTest
@SpringBootTest
class RefreshFieldStatusIntegrationTest {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final String CENTER_A = "0193d4e7-1da0-7fa4-a501-f4c7b1632051";
    private static final String S1 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String S2 = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002";
    private static final String S_UNKNOWN = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632099";

    @Autowired
    RefreshFieldStatus refresh;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    JsonMapper json;

    @MockitoBean
    RentalHttpClient rentalClient;

    @MockitoBean
    ReportHttpClient reportClient;

    @BeforeEach
    void setUp() {
        for (String table :
                List.of("recovery_target", "station_status", "station_copy", "center_state", "center_copy")) {
            jdbc.sql("delete from " + table).update();
        }
        jdbc.sql("""
                insert into center_copy(center_id, center_version, center_name, address, latitude, longitude, use_status)
                values(?, 1, 'A센터', '서울시 테스트구', 37.5665, 126.9780, 'ENABLED')
                """).param(CENTER_A).update();
        insertStation(S1, 15);
        insertStation(S2, 15);
    }

    @Test
    @DisplayName("F-FOP-09 흐름 2: rental 현장 현황과 report 다중 페이지 회수 신고를 자전거 번호로 결합해 저장하고 호출 시 활성 트랜잭션이 없음을 검증한다")
    void combinesRentalAndMultiPageReportOutsideTransaction() {
        OffsetDateTime baseAt = OffsetDateTime.of(2026, 12, 30, 10, 0, 0, 0, KST);
        AtomicBoolean rentalTxActive = new AtomicBoolean(true);
        AtomicBoolean reportTxActive = new AtomicBoolean(true);

        when(rentalClient.fieldStatus()).thenAnswer(inv -> {
            rentalTxActive.set(TransactionSynchronizationManager.isActualTransactionActive());
            return rentalResponse(baseAt, """
                    [{"stationId":"%s","availableCount":7},{"stationId":"%s","availableCount":0}]
                    """.formatted(S1, S2), """
                    [
                      {"bikeNo":"001-000101","stationId":"%s","reason":"INSPECTION"},
                      {"bikeNo":"001-000102","stationId":"%s","reason":"AUTO_LOST"}
                    ]
                    """.formatted(S1, S2), """
                    [
                      {"bikeNo":"001-000201","reason":"THEFT","latitude":37.5671,"longitude":126.9789,"locatedAt":"2026-12-30T09:55:00+09:00"}
                    ]
                    """);
        });

        when(reportClient.recoveryTargets(isNull(), eq(500))).thenAnswer(inv -> {
            reportTxActive.set(TransactionSynchronizationManager.isActualTransactionActive());
            return reportPage("""
                    [
                      {"reportId":"rpt-1","bikeNo":"001-000101","reportType":"BREAKDOWN","subType":"BRAKE","contentSummary":"브레이크 고장","receivedAt":"2026-12-30T09:40:00+09:00"}
                    ]
                    """, "cursor-2");
        });
        when(reportClient.recoveryTargets(eq("cursor-2"), eq(500))).thenReturn(reportPage("""
                        [
                          {"reportId":"rpt-2","bikeNo":"001-000201","reportType":"LOSS","subType":null,"contentSummary":"공원 앞 방치","receivedAt":"2026-12-30T09:50:00+09:00"}
                        ]
                        """, null));

        var result = refresh.execute();

        assertThat(result.succeeded()).isTrue();
        assertThat(result.applied()).isTrue();
        assertThat(result.updatedStations()).isEqualTo(2);
        assertThat(result.savedRecoveryTargets()).isEqualTo(3);
        assertThat(rentalTxActive.get()).isFalse();
        assertThat(reportTxActive.get()).isFalse();

        assertThat(jdbc.sql("select available_count from station_status where station_id = ?")
                        .param(S1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(7);
        assertThat(jdbc.sql("select available_count from station_status where station_id = ?")
                        .param(S2)
                        .query(Integer.class)
                        .single())
                .isZero();

        var bike101 = jdbc.sql(
                        "select location_type, station_id, reason, report_id, report_summary from recovery_target where bike_no = ?")
                .param("001-000101")
                .query((rs, i) -> List.of(
                        rs.getString("location_type"),
                        rs.getString("station_id"),
                        rs.getString("reason"),
                        rs.getString("report_id"),
                        rs.getString("report_summary")))
                .single();
        assertThat(bike101).containsExactly("STATION", S1, "INSPECTION", "rpt-1", "브레이크 고장");

        var bike102 = jdbc.sql("select location_type, report_id from recovery_target where bike_no = ?")
                .param("001-000102")
                .query((rs, i) -> rs.getString("location_type") + ":" + rs.getString("report_id"))
                .single();
        assertThat(bike102).isEqualTo("STATION:null");

        var bike201 = jdbc.sql(
                        "select location_type, station_id, reason, report_id, report_summary from recovery_target where bike_no = ?")
                .param("001-000201")
                .query((rs, i) -> rs.getString("location_type")
                        + ":"
                        + rs.getString("station_id")
                        + ":"
                        + rs.getString("reason")
                        + ":"
                        + rs.getString("report_id")
                        + ":"
                        + rs.getString("report_summary"))
                .single();
        assertThat(bike201).isEqualTo("OUTSIDE:null:THEFT:rpt-2:공원 앞 방치");
    }

    @Test
    @DisplayName("F-FOP-09 흐름 2: 새 회차(baseAt 증가) 갱신 시 목록에서 빠진 이전 recovery_target을 삭제하고 station_status의 기존 판단 컬럼은 보존한다")
    void replacesStaleRecoveryTargetsAndPreservesJudgmentColumns() {
        OffsetDateTime t0 = OffsetDateTime.of(2026, 12, 30, 9, 50, 0, 0, KST);
        OffsetDateTime t1 = OffsetDateTime.of(2026, 12, 30, 10, 0, 0, 0, KST);
        OffsetDateTime t2 = OffsetDateTime.of(2026, 12, 30, 10, 10, 0, 0, KST);

        // 기존 판단 결과가 있는 station_status(t0)와 t1 기준 recovery_target 2건
        jdbc.sql("""
                insert into station_status (station_id, available_count, stock_as_of, applied_rule, rule_reason, judged_round_at)
                values (?, 5, ?, 'LEGACY_RULE', 'TARGET_MISSING', ?)
                """).params(S1, t0, t0).update();

        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(t1, """
                        [{"stationId":"%s","availableCount":5}]
                        """.formatted(S1), """
                        [
                          {"bikeNo":"001-000101","stationId":"%s","reason":"INSPECTION"},
                          {"bikeNo":"001-000102","stationId":"%s","reason":"INSPECTION"}
                        ]
                        """.formatted(S1, S2), "[]"));
        when(reportClient.recoveryTargets(isNull(), eq(500))).thenReturn(reportPage("[]", null));
        refresh.execute();
        assertThat(count("recovery_target")).isEqualTo(2);

        // t2 회차에서는 001-000102만 남음 -> 001-000101은 삭제, S1의 재고는 9로 갱신되되 applied_rule은 보존
        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(t2, """
                        [{"stationId":"%s","availableCount":9}]
                        """.formatted(S1), """
                        [{"bikeNo":"001-000102","stationId":"%s","reason":"INSPECTION"}]
                        """.formatted(S2), "[]"));
        var result = refresh.execute();

        assertThat(result.succeeded()).isTrue();
        assertThat(jdbc.sql("select bike_no from recovery_target")
                        .query(String.class)
                        .list())
                .containsExactly("001-000102");

        var s1Status = jdbc.sql(
                        "select available_count, applied_rule, rule_reason from station_status where station_id = ?")
                .param(S1)
                .query((rs, i) -> rs.getInt("available_count")
                        + ":"
                        + rs.getString("applied_rule")
                        + ":"
                        + rs.getString("rule_reason"))
                .single();
        assertThat(s1Status).isEqualTo("9:LEGACY_RULE:TARGET_MISSING");
    }

    @Test
    @DisplayName("F-FOP-09 흐름 2: 더 오래되거나 같은 baseAt 응답은 station_status와 recovery_target을 덮어쓰지 않는다")
    void ignoresOlderOrEqualBaseAtSnapshots() {
        OffsetDateTime newer = OffsetDateTime.of(2026, 12, 30, 10, 20, 0, 0, KST);
        OffsetDateTime older = OffsetDateTime.of(2026, 12, 30, 10, 10, 0, 0, KST);

        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(newer, """
                        [{"stationId":"%s","availableCount":8}]
                        """.formatted(S1), """
                        [{"bikeNo":"001-000101","stationId":"%s","reason":"INSPECTION"}]
                        """.formatted(S1), "[]"));
        when(reportClient.recoveryTargets(isNull(), eq(500))).thenReturn(reportPage("[]", null));
        refresh.execute();

        // 같은 기준 시각(newer) 재호출도 무시
        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(newer, """
                        [{"stationId":"%s","availableCount":2}]
                        """.formatted(S1), """
                        [{"bikeNo":"001-000188","stationId":"%s","reason":"AUTO_LOST"}]
                        """.formatted(S1), "[]"));
        var equalResult = refresh.execute();
        assertThat(equalResult.succeeded()).isTrue();
        assertThat(equalResult.applied()).isFalse();

        // 더 오래된 기준 시각 응답 도착 -> 무시
        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(older, """
                        [{"stationId":"%s","availableCount":1}]
                        """.formatted(S1), """
                        [{"bikeNo":"001-000199","stationId":"%s","reason":"AUTO_LOST"}]
                        """.formatted(S1), "[]"));
        var olderResult = refresh.execute();

        assertThat(olderResult.succeeded()).isTrue();
        assertThat(olderResult.applied()).isFalse();
        assertThat(jdbc.sql("select available_count from station_status where station_id = ?")
                        .param(S1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(8);
        assertThat(jdbc.sql("select bike_no from recovery_target")
                        .query(String.class)
                        .list())
                .containsExactly("001-000101");

        // 최신 회차(t3)에서 회수 대상이 0건으로 비워진 뒤 이전 회차(older)가 도착해도 과거 대상이 되살아나지 않음
        OffsetDateTime t3 = OffsetDateTime.of(2026, 12, 30, 10, 30, 0, 0, KST);
        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(t3, """
                        [{"stationId":"%s","availableCount":9}]
                        """.formatted(S1), "[]", "[]"));
        assertThat(refresh.execute().applied()).isTrue();
        assertThat(count("recovery_target")).isZero();

        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(older, """
                        [{"stationId":"%s","availableCount":1}]
                        """.formatted(S1), """
                        [{"bikeNo":"001-000199","stationId":"%s","reason":"AUTO_LOST"}]
                        """.formatted(S1), "[]"));
        var staleAfterEmpty = refresh.execute();
        assertThat(staleAfterEmpty.succeeded()).isTrue();
        assertThat(staleAfterEmpty.applied()).isFalse();
        assertThat(count("recovery_target")).isZero();
    }

    @Test
    @DisplayName("F-FOP-09 흐름 2: station_copy에 없는 대여소는 건너뛰고 rental에 없는 report 전용 자전거는 저장하지 않으며 복수 신고는 최신 1건을 결합한다")
    void skipsUnknownStationsAndReportOnlyBikesAndPicksLatestReport() {
        OffsetDateTime baseAt = OffsetDateTime.of(2026, 12, 30, 10, 0, 0, 0, KST);
        when(rentalClient.fieldStatus())
                .thenReturn(rentalResponse(baseAt, """
                        [{"stationId":"%s","availableCount":4},{"stationId":"%s","availableCount":10}]
                        """.formatted(S1, S_UNKNOWN), """
                        [{"bikeNo":"001-000101","stationId":"%s","reason":"INSPECTION"}]
                        """.formatted(S1), "[]"));
        when(reportClient.recoveryTargets(isNull(), eq(500))).thenReturn(reportPage("""
                        [
                          {"reportId":"rpt-old","bikeNo":"001-000101","reportType":"BREAKDOWN","subType":"PEDAL","contentSummary":"이전 신고","receivedAt":"2026-12-30T09:10:00+09:00"},
                          {"reportId":"rpt-new","bikeNo":"001-000101","reportType":"BREAKDOWN","subType":"LOCK","contentSummary":"최신 신고","receivedAt":"2026-12-30T09:50:00+09:00"},
                          {"reportId":"rpt-only","bikeNo":"001-000999","reportType":"LOSS","subType":null,"contentSummary":"rental 목록에 없는 자전거","receivedAt":"2026-12-30T09:55:00+09:00"}
                        ]
                        """, null));

        var result = refresh.execute();

        assertThat(result.succeeded()).isTrue();
        assertThat(jdbc.sql("select station_id from station_status")
                        .query(String.class)
                        .list())
                .containsExactly(S1);
        assertThat(jdbc.sql("select bike_no from recovery_target")
                        .query(String.class)
                        .list())
                .containsExactly("001-000101");
        assertThat(jdbc.sql("select report_id, report_summary from recovery_target where bike_no = ?")
                        .param("001-000101")
                        .query((rs, i) -> rs.getString("report_id") + ":" + rs.getString("report_summary"))
                        .single())
                .isEqualTo("rpt-new:최신 신고");
    }

    @Test
    @DisplayName("F-FOP-09 E3: rental 조회 실패 시 기존 station_status와 recovery_target을 변경하지 않는다")
    void keepsExistingSnapshotWhenRentalFails() {
        OffsetDateTime t1 = OffsetDateTime.of(2026, 12, 30, 10, 0, 0, 0, KST);
        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(t1, """
                        [{"stationId":"%s","availableCount":6}]
                        """.formatted(S1), """
                        [{"bikeNo":"001-000101","stationId":"%s","reason":"INSPECTION"}]
                        """.formatted(S1), "[]"));
        when(reportClient.recoveryTargets(isNull(), eq(500))).thenReturn(reportPage("[]", null));
        refresh.execute();

        when(rentalClient.fieldStatus()).thenThrow(new IllegalStateException("rental 503"));
        var failed = refresh.execute();

        assertThat(failed.succeeded()).isFalse();
        assertThat(failed.failReason()).isEqualTo("RENTAL_FAILED");
        assertThat(jdbc.sql("select available_count from station_status where station_id = ?")
                        .param(S1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(6);
        assertThat(count("recovery_target")).isEqualTo(1);
    }

    @Test
    @DisplayName("F-FOP-09 E3: report 2페이지 조회 중 실패하거나 커서가 순환하면 기존 사본을 변경하지 않는다")
    void keepsExistingSnapshotWhenReportPartiallyFailsOrLoops() {
        OffsetDateTime t1 = OffsetDateTime.of(2026, 12, 30, 10, 0, 0, 0, KST);
        OffsetDateTime t2 = OffsetDateTime.of(2026, 12, 30, 10, 10, 0, 0, KST);

        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(t1, """
                        [{"stationId":"%s","availableCount":6}]
                        """.formatted(S1), """
                        [{"bikeNo":"001-000101","stationId":"%s","reason":"INSPECTION"}]
                        """.formatted(S1), "[]"));
        when(reportClient.recoveryTargets(isNull(), eq(500))).thenReturn(reportPage("[]", null));
        refresh.execute();

        // t2 조회에서 1페이지는 성공하고 2페이지에서 실패
        when(rentalClient.fieldStatus()).thenReturn(rentalResponse(t2, """
                        [{"stationId":"%s","availableCount":12}]
                        """.formatted(S1), "[]", "[]"));
        when(reportClient.recoveryTargets(isNull(), eq(500))).thenReturn(reportPage("""
                        [{"reportId":"rpt-1","bikeNo":"001-000101","reportType":"BREAKDOWN","subType":"BRAKE","contentSummary":"고장","receivedAt":"2026-12-30T10:05:00+09:00"}]
                        """, "cursor-2"));
        when(reportClient.recoveryTargets(eq("cursor-2"), eq(500)))
                .thenThrow(new IllegalStateException("report timeout"));

        var partialFail = refresh.execute();
        assertThat(partialFail.succeeded()).isFalse();
        assertThat(partialFail.failReason()).isEqualTo("REPORT_FAILED");

        // 커서 순환 응답도 실패로 처리
        when(reportClient.recoveryTargets(eq("cursor-2"), eq(500))).thenReturn(reportPage("""
                        [{"reportId":"rpt-2","bikeNo":"001-000101","reportType":"BREAKDOWN","subType":"BRAKE","contentSummary":"고장","receivedAt":"2026-12-30T10:06:00+09:00"}]
                        """, "cursor-2"));

        var loopFail = refresh.execute();
        assertThat(loopFail.succeeded()).isFalse();
        assertThat(loopFail.failReason()).isEqualTo("REPORT_FAILED");

        // 기존 t1 사본 그대로 유지
        assertThat(jdbc.sql("select available_count from station_status where station_id = ?")
                        .param(S1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(6);
        assertThat(jdbc.sql("select bike_no from recovery_target")
                        .query(String.class)
                        .list())
                .containsExactly("001-000101");
    }

    @Test
    @DisplayName("F-FOP-09 2-Pod 동시성: 서로 다른 baseAt의 두 현장 현황 갱신이 동시에 실행되어도 더 늦은 baseAt이 최종 유지된다")
    void concurrentRefreshesKeepLatestBaseAt() throws Exception {
        OffsetDateTime t1 = OffsetDateTime.of(2026, 12, 30, 10, 10, 0, 0, KST);
        OffsetDateTime t2 = OffsetDateTime.of(2026, 12, 30, 10, 20, 0, 0, KST);

        JsonNode olderResp = rentalResponse(t1, """
                [{"stationId":"%s","availableCount":3}]
                """.formatted(S1), """
                [{"bikeNo":"001-000101","stationId":"%s","reason":"INSPECTION"}]
                """.formatted(S1), "[]");
        JsonNode newerResp = rentalResponse(t2, """
                [{"stationId":"%s","availableCount":11}]
                """.formatted(S1), """
                [{"bikeNo":"001-000202","stationId":"%s","reason":"INSPECTION"}]
                """.formatted(S2), "[]");

        when(rentalClient.fieldStatus()).thenReturn(olderResp, newerResp);
        when(reportClient.recoveryTargets(any(), eq(500))).thenReturn(reportPage("[]", null));

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                ready.countDown();
                await(start);
                refresh.execute();
            });
            Future<?> f2 = pool.submit(() -> {
                ready.countDown();
                await(start);
                refresh.execute();
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            f1.get(10, TimeUnit.SECONDS);
            f2.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(jdbc.sql("select available_count from station_status where station_id = ?")
                        .param(S1)
                        .query(Integer.class)
                        .single())
                .isEqualTo(11);
        assertThat(jdbc.sql("select bike_no from recovery_target")
                        .query(String.class)
                        .list())
                .containsExactly("001-000202");
    }

    private void insertStation(String stationId, int rackCount) {
        jdbc.sql("""
                insert into station_copy(station_id, station_version, district_code, admin_dong_code, latitude, longitude, rack_count, status, center_id)
                values(?, 1, '01000', '9999911111', 37.5665, 126.9780, ?, 'OPERATING', ?)
                """).params(stationId, rackCount, CENTER_A).update();
    }

    private JsonNode rentalResponse(
            OffsetDateTime baseAt, String stationsJson, String stationTargetsJson, String outsideTargetsJson) {
        return json.readTree("""
                {
                  "data": {
                    "baseAt": "%s",
                    "stations": %s,
                    "stationTargets": %s,
                    "outsideTargets": %s
                  }
                }
                """.formatted(baseAt, stationsJson, stationTargetsJson, outsideTargetsJson));
    }

    private JsonNode reportPage(String dataJson, String nextCursor) {
        return json.readTree("""
                {
                  "data": %s,
                  "page": {
                    "size": 500,
                    "nextCursor": %s
                  }
                }
                """.formatted(dataJson, nextCursor == null ? "null" : "\"" + nextCursor + "\""));
    }

    private int count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Integer.class).single();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timeout");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
