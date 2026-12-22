package com.moduta.station.application.copy;

import static com.moduta.station.domain.StationErrorCode.STN_TENANT_UNAVAILABLE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.station.application.port.TenantQuery;
import com.moduta.station.infra.event.consume.TenantChangeHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.messaging.converter.MessageConversionException;
import tools.jackson.databind.json.JsonMapper;

/** F-STN-12 지자체 상태·정보 변경 반영. 사본과 발행 기록을 PostgreSQL에서 함께 검증한다. */
@IntegrationTest
@SpringBootTest
class TenantSnapshotIntegrationTest {
    private static final String FLAGS = """
            {"isSelectable":false,"isMapVisible":true,"isPurchaseAllowed":false,"isRentalAllowed":false,
            "isPolicySaveAllowed":false,"isAccountManageAllowed":true,"isAssetRegistrationAllowed":true}
            """;
    private static final String PAUSED = """
            {"tenantId":"001","operationStatus":"PAUSED","flags":%s,
             "appliedAt":"2026-12-20T12:00:00+09:00","checkedAt":"2026-12-20T12:00:01+09:00",
             "appliedNo":4,"latestChangeNo":4,"reservation":null}
            """.formatted(FLAGS);
    private static final String NAME = """
            {"tenantId":"001","infoChangeNo":3,"tenantName":"가람시"}
            """;

    @Autowired
    JsonMapper json;

    @Autowired
    DeploymentNames names;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    ApplyTenantSnapshot status;

    @Autowired
    ApplyTenantName name;

    private final TenantQuery tenant = mock(TenantQuery.class);
    private ReconcileTenantSnapshot reconcile;
    private TenantChangeHandler events;

    @BeforeEach
    void setUp() {
        clean();
        reconcile = new ReconcileTenantSnapshot(tenant, status, name);
        events = new TenantChangeHandler(json, names, status, name, reconcile);
    }

    @AfterEach
    void clean() {
        jdbc.sql("DELETE FROM outbox_event WHERE event_type='EV-STN-03'").update();
        jdbc.sql("DELETE FROM tenant_snapshot").update();
    }

    @Test
    @DisplayName("F-STN-12 기본·E1 중지 중에는 등록을 유지하고 다른 지역·역순 통지는 무시한다")
    void storesReservationButOnlyEndsOnApply() {
        status.execute(json.readTree(PAUSED), true);
        String schedule = """
                {"tenantId":"001","changeType":"SCHEDULE","operationStatus":"PAUSED","flags":%s,
                 "appliedAt":"2026-12-20T12:00:00+09:00","appliedNo":4,"changeNo":5,
                 "reservation":{"reservationNo":5,"targetStatus":"ENDED","flags":%s,
                 "effectiveAt":"2026-12-21T12:00:00+09:00"}}
                """.formatted(FLAGS, endedFlags());
        String apply = """
                {"tenantId":"001","changeType":"APPLY","operationStatus":"ENDED","flags":%s,
                 "appliedAt":"2026-12-21T12:00:00+09:00","appliedNo":6,"changeNo":6,"previousAppliedNo":4,
                 "endedAt":"2026-12-21T12:00:00+09:00","reservation":null,"closedReservationNo":5}
                """.formatted(endedFlags());
        events.onStatus(envelope("EV-TNT-02", schedule));
        events.onStatus(envelope("EV-TNT-02", apply).replace("001", "002"));
        assertSnapshot("""
                current_status='PAUSED' AND (current_flags->>'isAssetRegistrationAllowed')::boolean
                AND reservation_no=5 AND scheduled_status='ENDED' AND blocked_at IS NULL
                """);
        events.onStatus(envelope("EV-TNT-02", apply));
        events.onStatus(envelope("EV-TNT-02", schedule));
        status.execute(json.readTree(PAUSED), true);
        assertSnapshot("""
                current_status='ENDED' AND applied_no=6 AND reservation_no IS NULL
                AND ended_at='2026-12-21T03:00:00Z' AND blocked_at IS NOT NULL
                """);
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-STN-12 E2·E3 불완전한 통지는 원본으로 복구하고 조회가 실패해도 다른 사본은 대조한다")
    void recoversStatusIndependently() {
        when(tenant.status(null))
                .thenReturn(json.readTree(PAUSED))
                .thenThrow(new BusinessException(STN_TENANT_UNAVAILABLE));
        when(tenant.information()).thenReturn(json.readTree(list(NAME)));
        assertThatThrownBy(() -> events.onStatus(envelope("EV-TNT-02", "{\"tenantId\":\"001\"}")))
                .isInstanceOf(MessageConversionException.class)
                .hasMessageContaining("EV-TNT-02");
        assertSnapshot("current_status='PAUSED' AND applied_no=4 AND region_name IS NULL");
        reconcile.execute(true);
        assertSnapshot("current_status='PAUSED' AND region_name='가람시' AND info_change_no=3");
    }

    @Test
    @DisplayName("F-STN-12 E1·E4 관할 이름 통지 오류는 실패로 넘기고 다른 지역은 무시하며 사본을 유지한다")
    void rejectsMalformedLocalNotifications() {
        events.onName(envelope("EV-TNT-03", NAME));
        events.onName(envelope("EV-TNT-03", NAME).replace("001", "002"));
        assertThatThrownBy(() -> events.onName(envelope("EV-TNT-03", NAME.replace("가람시", ""))))
                .isInstanceOf(MessageConversionException.class)
                .hasMessageContaining("EV-TNT-03");
        assertThatThrownBy(() -> events.onName(envelope("EV-TNT-03", NAME.replace("001", "002"))))
                .isInstanceOf(MessageConversionException.class)
                .hasMessageContaining("지자체 번호");
        assertThatThrownBy(() -> events.onName(envelope("EV-TNT-03", NAME).replace("Version\":1", "Version\":2")))
                .isInstanceOf(MessageConversionException.class)
                .hasMessageContaining("schemaVersion");
        assertThatThrownBy(() -> events.onName("{"))
                .isInstanceOf(MessageConversionException.class)
                .hasMessageContaining("JSON");
        assertSnapshot("region_name='가람시' AND info_change_no=3 AND NOT is_name_conflict");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type='EV-STN-03'")
                        .query(Integer.class)
                        .single())
                .isZero();
        verifyNoInteractions(tenant);
    }

    @Test
    @DisplayName("F-STN-12 E3·E4 통지로는 경보를 만들지 않고 일일 대조에서 같은 번호의 이름 충돌을 한 번만 발행한다")
    void confirmsNameConflictOncePerVersion() {
        String conflict = NAME.replace("가람시", "다른시");
        events.onName(envelope("EV-TNT-03", NAME));
        events.onName(envelope("EV-TNT-03", conflict));
        assertSnapshot("region_name='가람시' AND NOT is_name_conflict");
        when(tenant.status(null)).thenReturn(json.readTree(PAUSED));
        when(tenant.information())
                .thenReturn(json.readTree(list(conflict).replace("Count\":1", "Count\":2")))
                .thenReturn(json.readTree(list(conflict)));
        reconcile.execute(true);
        assertSnapshot("region_name='가람시' AND NOT is_name_conflict AND current_status='PAUSED'");
        reconcile.execute(true);
        reconcile.execute(true);
        assertSnapshot("region_name='가람시' AND is_name_conflict");
        assertThat(jdbc.sql("""
                SELECT COUNT(*) FROM outbox_event WHERE event_type='EV-STN-03'
                  AND topic='001.station.tenant-name-conflict' AND message_key='001'
                  AND payload = '{"tenantId":"001","infoChangeNo":3}'::jsonb
                """).query(Integer.class).single()).isEqualTo(1);

        events.onName(envelope("EV-TNT-03", conflict.replace(":3", ":4")));
        reconcile.execute(true);
        assertSnapshot("region_name='다른시' AND info_change_no=4 AND NOT is_name_conflict");

        // 정정한 번호에서 재발하면 Tenant가 후속 경보를 맡는다. Station은 새 번호의 충돌만 한 건 보낸다.
        when(tenant.information()).thenReturn(json.readTree(list(NAME.replace(":3", ":4"))));
        reconcile.execute(true);
        reconcile.execute(true);
        assertSnapshot("region_name='다른시' AND info_change_no=4 AND is_name_conflict");
        assertThat(jdbc.sql("SELECT COUNT(*) FROM outbox_event WHERE event_type='EV-STN-03'")
                        .query(Integer.class)
                        .single())
                .isEqualTo(2);
    }

    private void assertSnapshot(String predicate) {
        assertThat(jdbc.sql("SELECT " + predicate + " FROM tenant_snapshot")
                        .query(Boolean.class)
                        .single())
                .isTrue();
    }

    private static String envelope(String type, String payload) {
        return """
                {"eventType":"%s","schemaVersion":1,"tenantId":"001","payload":%s}
                """.formatted(type, payload);
    }

    private static String list(String row) {
        return """
                {"totalCount":1,"tenants":[%s]}
                """.formatted(row);
    }

    private static String endedFlags() {
        return FLAGS.replace("Allowed\":true", "Allowed\":false");
    }
}
