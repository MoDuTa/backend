package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

@BillingTest
class AlertStalePassUsagesTest {

    @Autowired
    AlertStalePassUsages alertStalePassUsages;

    @Autowired
    BillingFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addPasses() {
        fixture.addPass("P1", "U1", "001");
        fixture.addPass("P2", "U2", "002");
    }

    @Test
    @DisplayName("F-BIL-15 2단계 24시간 넘게 남은 사용 표시를 지자체와 상관없이 한 건으로 묶어 ROOT에 알리고, 풀지는 않는다")
    void alertsOnce() {
        fixture.addUsage("001-RQ1", "P1", "U1", "001", "MARKED");
        fixture.addUsage("001-RQ2", "P1", "U1", "001", "MARKED");
        fixture.addUsage("002-RQ1", "P2", "U2", "002", "MARKED");
        clock.advance(Duration.ofHours(24).plusSeconds(1));

        alertStalePassUsages.execute();
        alertStalePassUsages.execute();

        List<OutboxEvents.Saved> alerts = OutboxEvents.ofType(jdbc, "EV-COM-01");
        // 두 pod가 함께 돌아도 원인 번호가 같아 받는 쪽은 한 건으로 본다
        assertThat(alerts).hasSize(2).allSatisfy(alert -> {
            JsonNode payload = alert.payload();
            assertThat(alert.tenantId()).isNull();
            assertThat(payload.get("alertType").asString()).isEqualTo("BIL_USAGE_MARK_STALE");
            assertThat(payload.get("causeId").asString()).isEqualTo("usage-stale:2026-12-25");
            assertThat(payload.get("params").get("usageCount").asInt()).isEqualTo(3);
            assertThat(payload.get("params").get("tenantIds").toString()).isEqualTo("[\"001\",\"002\"]");
        });
        assertThat(fixture.texts("SELECT DISTINCT status FROM pass_usage")).containsExactly("MARKED");
    }

    @Test
    @DisplayName("F-BIL-15 2단계 24시간이 되지 않았거나 끝난 사용 표시, 환불 중이라 보관한 확정은 알리지 않는다")
    void ignoresOthers() {
        fixture.addUsage("001-RQ1", "P1", "U1", "001", "RELEASED");
        fixture.addUsage("001-RQ2", "P1", "U1", "001", "USED");
        fixture.addUsage("001-RQ3", "P1", "U1", "001", "MARKED");
        hold("001-RQ3", START);
        clock.advance(Duration.ofHours(24));
        fixture.addUsage("002-RQ1", "P2", "U2", "002", "MARKED");

        alertStalePassUsages.execute();

        assertThat(fixture.count("outbox_event")).isZero();
    }

    private void hold(String rentRequestId, OffsetDateTime startedAt) {
        jdbc.sql("""
                UPDATE pass_usage SET rental_id = rent_request_id, ride_started_at = ?, is_confirm_held = true,
                       marked_at = marked_at - interval '1 day'
                WHERE rent_request_id = ?
                """).param(startedAt).param(rentRequestId).update();
    }
}
