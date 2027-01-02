package com.moduta.billing.application.succession;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.succession.SuccessionTestData.successionPasses;
import static com.moduta.billing.application.succession.SuccessionTestData.successions;
import static com.moduta.billing.application.succession.SuccessionTestData.unused;
import static com.moduta.billing.application.succession.SuccessionTestData.used;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.succession.dto.RequestSuccessionCommand.RequestSuccessionCommandBuilder;
import com.moduta.billing.application.succession.dto.SuccessionResult;
import com.moduta.billing.application.withdrawal.CancelWithdrawal;
import com.moduta.billing.application.withdrawal.ConfirmWithdrawal;
import com.moduta.billing.application.withdrawal.dto.ConfirmWithdrawalCommand;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 막던 이용권 P1은 {@code FREED_AT}에 만료된다. */
@BillingTest
class IssueWaitingSuccessionsTest {

    private static final OffsetDateTime FREED_AT = START.plusHours(1);
    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    IssueWaitingSuccessions issueWaitingSuccessions;

    @Autowired
    RequestSuccession requestSuccession;

    @Autowired
    CancelWithdrawal cancelWithdrawal;

    @Autowired
    ConfirmWithdrawal confirmWithdrawal;

    @Autowired
    MovableClock clock;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("F-BIL-23 P1 막던 이용권이 끝나면 원래 만료 시각으로 한 번만 발급하고 유효기간이 흐르고 있다고 알린다")
    void issuesUsedPassOnce() {
        blockUntilFreed("U1");
        SuccessionResult waiting = request(used("S1"));
        issueWaitingSuccessions.execute();
        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>WAITING");

        clock.moveTo(FREED_AT.toZonedDateTime());
        issueWaitingSuccessions.execute();
        issueWaitingSuccessions.execute();

        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>ISSUED");
        assertThat(successionPasses(fixture)).containsExactly("S1 ISSUED 01-05 09:00");
        assertThat(fixture.row("SELECT * FROM pass WHERE issue_type = 'SUCCESSION'"))
                .containsEntry("issued_at", Timestamp.from(FREED_AT.toInstant()))
                .containsEntry("started_at", Timestamp.from(START.minusDays(18).toInstant()))
                .containsEntry("is_expiry_fixed", true)
                .containsEntry("ride_minutes", 90)
                .containsEntry("price", 0);
        assertThat(fixture.row("SELECT * FROM succession_request"))
                .containsEntry("issued_at", Timestamp.from(FREED_AT.toInstant()))
                .containsEntry("closed_at", null);
        String passId = fixture.texts("SELECT pass_id FROM pass WHERE issue_type = 'SUCCESSION'")
                .getFirst();
        assertThat(OutboxEvents.all(jdbc)).singleElement().satisfies(event -> {
            assertThat(event.eventType()).isEqualTo("EV-BIL-03");
            assertThat(event.tenantId()).isEqualTo("001");
            assertThat(event.payload()).isEqualTo(json("""
                    {"alertType":"BIL_SUCCESSION_PASS_ISSUED","target":"USER","targetUserId":"U1",
                     "occurredAt":"2026-12-24T10:00:00+09:00","validUntil":"2026-12-25T10:00:00+09:00",
                     "priority":"NORMAL","causeId":"%s","businessId":"%s",
                     "params":{"passId":"%s","isPeriodRunning":true,"expiresAt":"2027-01-05T09:00:00+09:00"}}
                    """.formatted(waiting.getSuccessionId(), passId, passId)));
        });
    }

    @Test
    @DisplayName("F-BIL-23 P1 쓰지 않은 이용권은 사용 전으로 발급하고 유효기간이 아직 시작되지 않았다고 알린다")
    void issuesUnusedPass() {
        blockUntilFreed("U1");
        request(unused("S1"));
        clock.moveTo(FREED_AT.plusDays(400).toZonedDateTime());

        issueWaitingSuccessions.execute();

        assertThat(successionPasses(fixture)).containsExactly("S1 ISSUED");
        assertThat(OutboxEvents.all(jdbc)).singleElement().satisfies(event -> {
            JsonNode params = event.payload().get("params");
            assertThat(params.get("isPeriodRunning").asBoolean()).isFalse();
            assertThat(params.get("expiresAt").isNull()).isTrue();
        });
    }

    @Test
    @DisplayName("F-BIL-23 P1·R-BIL-08 여러 건이면 받은 순서대로 한 장만 발급하고 나머지는 그 이용권이 끝날 때까지 둔다")
    void issuesInReceivedOrder() {
        blockUntilFreed("U1");
        request(used("S2").sourceExpiresAt(START.plusDays(2)));
        clock.moveTo(START.plusMinutes(1).toZonedDateTime());
        request(unused("S1"));
        clock.moveTo(FREED_AT.toZonedDateTime());

        issueWaitingSuccessions.execute();
        issueWaitingSuccessions.execute();
        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>WAITING", "S2 STORED WAITING>ISSUED");

        clock.moveTo(START.plusDays(2).toZonedDateTime());
        issueWaitingSuccessions.execute();
        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>ISSUED", "S2 STORED WAITING>ISSUED");
        assertThat(alertTypes()).containsExactly("BIL_SUCCESSION_PASS_ISSUED", "BIL_SUCCESSION_PASS_ISSUED");
    }

    @Test
    @DisplayName("F-BIL-23 P1 기다리는 동안 원래 만료 시각이 된 것은 발급과 알림 없이 끝내고 같은 확인에서 다음 건을 발급한다")
    void lapsesExpiredAndContinues() {
        blockUntilFreed("U1");
        request(used("S1").sourceExpiresAt(FREED_AT));
        request(used("S2").sourceExpiresAt(FREED_AT.plusSeconds(1)));
        clock.moveTo(FREED_AT.toZonedDateTime());

        issueWaitingSuccessions.execute();

        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>LAPSED", "S2 STORED WAITING>ISSUED");
        assertThat(successionPasses(fixture)).containsExactly("S2 ISSUED 12-24 10:00");
        assertThat(fixture.row("SELECT * FROM succession_request WHERE request_id = 'S1'"))
                .containsEntry("closed_at", Timestamp.from(FREED_AT.toInstant()))
                .containsEntry("issued_at", null);
        assertThat(alertTypes()).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-23 P1·D-BIL-65 지금 이용권이 남아 있어도 원래 만료 시각이 된 승계 대기는 그때 알림 없이 끝내고 나머지는 둔다")
    void lapsesExpiredBehindHeldPass() {
        OffsetDateTime expiresAt = FREED_AT.minusMinutes(30);
        blockUntilFreed("U1");
        request(unused("S1"));
        request(used("S2").sourceExpiresAt(expiresAt));
        clock.moveTo(expiresAt.minusSeconds(1).toZonedDateTime());
        issueWaitingSuccessions.execute();
        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>WAITING", "S2 STORED WAITING>WAITING");

        clock.moveTo(expiresAt.toZonedDateTime());
        issueWaitingSuccessions.execute();

        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>WAITING", "S2 STORED WAITING>LAPSED");
        assertThat(fixture.row("SELECT * FROM succession_request WHERE request_id = 'S2'"))
                .containsEntry("closed_at", Timestamp.from(expiresAt.toInstant()))
                .containsEntry("issued_at", null);
        assertThat(successionPasses(fixture)).isEmpty();
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-23 P1·E4 막던 이용권이 끝났어도 환불 중 이용권이나 결제 대기 주문이 있으면 승계 대기를 둔다")
    void keepsWhileBlocked() {
        blockUntilFreed("U1");
        request(used("S1"));
        blockUntilFreed("U2");
        request(used("S2").userId("U2"));
        fixture.addPass("P-REFUNDING", "U1", "001", "REFUNDING", null, START.minusDays(1));
        fixture.addPendingOrder("O1", "U2", "001", null, false);
        clock.moveTo(FREED_AT.toZonedDateTime());

        issueWaitingSuccessions.execute();
        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>WAITING", "S2 STORED WAITING>WAITING");

        jdbc.sql("UPDATE pass SET status = 'REFUNDED', ended_at = issued_at WHERE pass_id = 'P-REFUNDING'")
                .update();
        jdbc.sql("""
                UPDATE purchase_order SET status = 'CANCELED', closed_at = requested_at, next_check_at = NULL,
                                          cancel_reason = 'PAYMENT_NOT_COMPLETED'
                WHERE order_id = 'O1'
                """).update();
        issueWaitingSuccessions.execute();
        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>ISSUED", "S2 STORED WAITING>ISSUED");
    }

    @Test
    @DisplayName("F-BIL-23 P1 다른 지자체의 이용권은 막지 않고, 지자체마다 따로 발급한다")
    void issuesPerTenant() {
        blockUntilFreed("U1");
        fixture.addPass("P-OTHER", "U1", "002", "ISSUED", FREED_AT, START.minusDays(1));
        fixture.addPass("P-LEFT", "U1", "003");
        request(used("S1"));
        request(used("S2").tenantId("002"));
        request(used("S3").tenantId("003"));
        clock.moveTo(FREED_AT.toZonedDateTime());

        issueWaitingSuccessions.execute();

        assertThat(successions(fixture))
                .containsExactly("S1 STORED WAITING>ISSUED", "S2 STORED WAITING>ISSUED", "S3 STORED WAITING>WAITING");
    }

    @Test
    @DisplayName("F-BIL-23 P1·D-BIL-65 탈퇴 처리 중에는 발급도 만료 처리도 미루고, 취소되면 다음 확인 때 이어서 한다")
    void postponesWhileWithdrawing() {
        blockUntilFreed("U1");
        request(used("S1").sourceExpiresAt(FREED_AT));
        request(used("S2"));
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        clock.moveTo(FREED_AT.toZonedDateTime());

        issueWaitingSuccessions.execute();
        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>WAITING", "S2 STORED WAITING>WAITING");
        assertThat(OutboxEvents.all(jdbc)).isEmpty();

        cancelWithdrawal.execute("U1", "W1");
        issueWaitingSuccessions.execute();
        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>LAPSED", "S2 STORED WAITING>ISSUED");
        assertThat(successionPasses(fixture)).containsExactly("S2 ISSUED 01-05 09:00");
        assertThat(alertTypes()).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-23 E5·D-BIL-65 탈퇴 처리 중에 막던 이용권이 끝나고 확정이 늦게 와도 발급과 알림 없이 소멸한다")
    void voidsWhenConfirmedLate() {
        blockUntilFreed("U1");
        request(used("S1"));
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        clock.moveTo(FREED_AT.plusHours(1).toZonedDateTime());
        issueWaitingSuccessions.execute();

        confirmWithdrawal.execute(ConfirmWithdrawalCommand.builder()
                .userId("U1")
                .withdrawalRequestId("W1")
                .confirmedAt(FREED_AT.minusMinutes(1))
                .occurredAt(FREED_AT.minusMinutes(1))
                .build());
        issueWaitingSuccessions.execute();

        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>VOID");
        assertThat(successionPasses(fixture)).isEmpty();
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-23 P1·D-BIL-65 운영 종료된 지자체는 알림 없이 발급하고, 운영 중지된 지자체는 발급하고 알린다")
    void issuesSilentlyInEndedTenant() {
        fixture.addPass("P1", "U1", "001", "ISSUED", FREED_AT, START.minusDays(1));
        fixture.addPass("P2", "U1", "002", "ISSUED", FREED_AT, START.minusDays(1));
        request(used("S1"));
        request(used("S2").tenantId("002"));
        fixture.addTenant("001", "ENDED");
        fixture.addTenant("002", "PAUSED");
        clock.moveTo(FREED_AT.toZonedDateTime());

        issueWaitingSuccessions.execute();

        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>ISSUED", "S2 STORED WAITING>ISSUED");
        assertThat(OutboxEvents.all(jdbc))
                .extracting(OutboxEvents.Saved::tenantId)
                .containsExactly("002");
    }

    @Test
    @DisplayName("F-BIL-23 P1 한 회원의 발급이 실패해도 그 건만 두고 나머지 회원에게는 발급한다")
    void continuesAfterFailure() {
        blockUntilFreed("U1");
        request(used("S1"));
        blockUntilFreed("U2");
        request(used("S2").userId("U2"));
        // 이미 이용권이 연결된 요청이라 다시 넣으면 유일 제약에 걸린다
        jdbc.sql("""
                INSERT INTO pass
                    (pass_id, user_id, tenant_id, issue_type, succession_request_id, product_name, price, ride_minutes,
                     valid_days, issued_at, status, ended_at)
                VALUES ('P-BROKEN', 'U1', '001', 'SUCCESSION', 'S1', '옛 30일권', 0, 90, 30, :now, 'VOID', :now)
                """).param("now", START).update();
        clock.moveTo(FREED_AT.toZonedDateTime());

        issueWaitingSuccessions.execute();

        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>WAITING", "S2 STORED WAITING>ISSUED");
        assertThat(alertTypes()).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-23 P1 한 번에 읽는 수보다 많아도 한 회차에 모두 발급한다")
    void issuesAllBatches() {
        jdbc.sql("""
                INSERT INTO succession_request
                    (request_id, user_id, tenant_id, source_system_id, source_pass_id, content_hash, product_name,
                     is_used, ride_minutes, valid_days, source_status, outcome, succession_id, initial_state,
                     current_state, received_at)
                SELECT 'S' || n, 'U' || (n / 2), CASE WHEN n % 2 = 0 THEN '001' ELSE '002' END, 'OLD', 'S' || n, 'H',
                       '옛 1일권', false, 60, 1, 'ACTIVE', 'STORED', 'ID' || n, 'WAITING', 'WAITING', :now
                FROM generate_series(1, 205) AS n
                """).param("now", START).update();

        issueWaitingSuccessions.execute();

        assertThat(fixture.count("pass")).isEqualTo(205);
        assertThat(fixture.count("succession_request WHERE current_state = 'WAITING'"))
                .isZero();
    }

    private void blockUntilFreed(String userId) {
        fixture.addPass("P-" + userId, userId, "001", "ISSUED", FREED_AT, START.minusDays(1));
    }

    private SuccessionResult request(RequestSuccessionCommandBuilder command) {
        return requestSuccession.execute(command.build());
    }

    private List<String> alertTypes() {
        return OutboxEvents.ofType(jdbc, "EV-BIL-03").stream()
                .map(event -> event.payload().get("alertType").asString())
                .toList();
    }

    private static JsonNode json(String text) {
        return JSON.readTree(text);
    }
}
