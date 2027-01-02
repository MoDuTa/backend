package com.moduta.billing.application.withdrawal;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.withdrawal.dto.ConfirmWithdrawalCommand;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/** account가 {@code CONFIRMED_AT}에 확정한 탈퇴를 한 시간 뒤에 받는다. */
@BillingTest
class ConfirmWithdrawalTest {

    static final OffsetDateTime CONFIRMED_AT = START.plusHours(1);
    private static final JsonMapper JSON = new JsonMapper();

    @Autowired
    ConfirmWithdrawal confirmWithdrawal;

    @Autowired
    CancelWithdrawal cancelWithdrawal;

    @Autowired
    MovableClock clock;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("F-BIL-20 2단계·D-BIL-64 확정되면 확정 시각에 만료 전이던 전국의 이용권만 소멸시키고, 이미 끝난 이용권은 그대로 둔다")
    void voidsUnexpiredPasses() {
        fixture.addPass("P1", "U1", "001");
        fixture.addPass("P2", "U1", "002", "ISSUED", START.plusDays(1), START.minusDays(1));
        fixture.addPass("P3", "U1", "003", "ISSUED", CONFIRMED_AT.plusMinutes(30), START.minusDays(2));
        fixture.addPass("P4", "U1", "003", "ISSUED", CONFIRMED_AT, START.minusDays(3));
        fixture.addPass("P5", "U1", "001", "REFUNDED", null, START.minusDays(4));
        fixture.addPass("P6", "U1", "001", "VOID", null, START.minusDays(5));
        fixture.addPass("P7", "U2", "001");
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        confirm("W1");

        assertThat(passes())
                .containsExactly(
                        "P1=VOID/10:00",
                        "P2=VOID/10:00",
                        "P3=VOID/10:00",
                        "P4=ISSUED",
                        "P5=REFUNDED/09:00",
                        "P6=VOID/09:00",
                        "P7=ISSUED");
        assertThat(fixture.row("SELECT * FROM withdrawal_lock"))
                .containsEntry("status", "CONFIRMED")
                .containsEntry("closed_at", Timestamp.from(CONFIRMED_AT.toInstant()));
        assertNoConflict();
    }

    @Test
    @DisplayName("F-BIL-20 2단계·D-BIL-35 확정되면 승계 대기를 소멸로, 탈퇴 처리 중 거절은 앞 탈퇴 때 것까지 최종 거절로 끝낸다")
    void endsSuccessions() {
        addStored("S1", "U1", "WAITING");
        addStored("S2", "U1", "EXPIRED");
        addStored("S3", "U2", "WAITING");
        addNotStored("S4", "U1", "WITHDRAWING", "W1", null);
        addNotStored("S5", "U1", "WITHDRAWING", "W0", null);
        addNotStored("S6", "U1", "HELD", null, "UNSUPPORTED_CONDITION");
        addNotStored("S7", "U2", "WITHDRAWING", "W9", null);
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        confirm("W1");

        assertThat(successions())
                .containsExactly(
                        "S1 STORED WAITING>VOID 10:00",
                        "S2 STORED EXPIRED>EXPIRED",
                        "S3 STORED WAITING>WAITING",
                        "S4 REJECTED W1 WITHDRAWAL_CONFIRMED 10:00",
                        "S5 REJECTED W0 WITHDRAWAL_CONFIRMED 10:00",
                        "S6 HELD",
                        "S7 WITHDRAWING W9");
    }

    @Test
    @DisplayName("F-BIL-20 E1 같은 확정이 다시 와도 처음 결과를 바꾸지 않고 충돌로 보지 않는다")
    void ignoresRepeatedConfirmation() {
        fixture.addPass("P1", "U1", "001");
        addStored("S1", "U1", "WAITING");
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        confirm("W1");
        List<Map<String, Object>> before = snapshot();

        confirm("W1");

        assertThat(snapshot()).isEqualTo(before);
        assertNoConflict();
    }

    @Test
    @DisplayName("F-BIL-20 E1·D-BIL-40 진행 중인 잠금과 번호가 다른 확정은 소멸시키지 않고 두 번호를 ROOT에 한 번만 알린다")
    void reportsOtherRequest() {
        fixture.addPass("P1", "U1", "001");
        addStored("S1", "U1", "WAITING");
        fixture.addWithdrawalLock("U1", "W2", "PROCESSING");

        confirm("W1");
        confirm("W1");

        assertThat(passes()).containsExactly("P1=ISSUED");
        assertThat(successions()).containsExactly("S1 STORED WAITING>WAITING");
        assertThat(statuses()).containsExactly("W2=PROCESSING");
        assertConflict("W1", "W2");
    }

    @Test
    @DisplayName("F-BIL-20 2단계·D-BIL-40·D-BIL-70 충돌을 알린 뒤 맞는 확정이 오면 소멸시키고 충돌 건을 닫으며 다시 알리지 않는다")
    void appliesMatchingConfirmationAfterConflict() {
        fixture.addPass("P1", "U1", "001");
        fixture.addWithdrawalLock("U1", "W2", "PROCESSING");
        confirm("W1");

        confirm("W2");

        assertThat(passes()).containsExactly("P1=VOID/10:00");
        assertThat(statuses()).containsExactly("W2=CONFIRMED");
        assertConflict("W1", "W2", "CLOSED");
        assertThat(fixture.cases()).containsExactly("W1=CLOSED/11:00 OPENED:SYSTEM,CLOSED:SYSTEM");
    }

    @Test
    @DisplayName("F-BIL-20 2단계·D-BIL-70 맞는 확정이 오면 그 회원의 열린 충돌 건을 모두 닫고 다른 회원과 다른 종류의 건은 그대로 둔다")
    void closesOnlyOwnConflicts() {
        confirm("W1");
        confirm("W3");
        confirmWithdrawal.execute(command("W9", CONFIRMED_AT).userId("U2").build());
        fixture.addCase("C1", "LATE_SUCCESS", "ORDER", "O1");
        fixture.addWithdrawalLock("U1", "W2", "PROCESSING");

        confirm("W2");

        assertThat(fixture.texts("SELECT target_id || '=' || status FROM ops_case ORDER BY target_id"))
                .containsExactly("O1=OPEN", "W1=CLOSED", "W3=CLOSED", "W9=OPEN");
    }

    @Test
    @DisplayName("F-BIL-20 E1·D-BIL-40 충돌 건이 열린 채 account 담당자가 다시 보낸 확정도 충돌이면 지금 잠긴 번호로 한 번 더 알린다")
    void alertsAgainWhenReplayed() {
        fixture.addPass("P1", "U1", "001");
        fixture.addWithdrawalLock("U1", "W2", "PROCESSING");
        confirm("W1");
        String caseId = fixture.texts("SELECT case_id FROM ops_case").getFirst();
        cancelWithdrawal.execute("U1", "W2");

        replay("W1", CONFIRMED_AT.plusHours(3));
        replay("W1", CONFIRMED_AT.plusHours(3));
        replay("W1", CONFIRMED_AT.plusHours(2));
        confirm("W1");

        assertThat(alerts())
                .containsExactly(
                        caseId + " W1 {\"lockedWithdrawalRequestId\":\"W2\"}",
                        caseId + ":2026-12-24T13:00:00+09:00 W1 {\"lockedWithdrawalRequestId\":null}");
        assertThat(fixture.cases()).containsExactly("W1=OPEN OPENED:SYSTEM");
        assertThat(passes()).containsExactly("P1=ISSUED");

        replay("W1", CONFIRMED_AT.plusHours(4));

        assertThat(alerts()).hasSize(3);
    }

    @Test
    @DisplayName("F-BIL-20 E1·D-BIL-40 담당자가 다시 보낸 확정이 진행 중인 잠금과 맞으면 소멸시키고 다시 알리지 않는다")
    void appliesReplayedConfirmation() {
        fixture.addPass("P1", "U1", "001");
        confirm("W1");
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        replay("W1", CONFIRMED_AT.plusHours(3));

        assertThat(passes()).containsExactly("P1=VOID/10:00");
        assertThat(fixture.cases()).containsExactly("W1=CLOSED/13:00 OPENED:SYSTEM,CLOSED:SYSTEM");
        assertThat(alerts()).hasSize(1);
    }

    @Test
    @DisplayName("F-BIL-20 E1·D-BIL-40 잠금 기록이 없는 확정은 진행 중인 번호를 비워 알리고, 잠긴 뒤 같은 확정이 다시 오면 소멸시킨다")
    void reportsConfirmationWithoutLock() {
        fixture.addPass("P1", "U1", "001");

        confirm("W1");

        assertThat(passes()).containsExactly("P1=ISSUED");
        assertThat(statuses()).isEmpty();
        assertConflict("W1", null);

        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        confirm("W1");

        assertThat(passes()).containsExactly("P1=VOID/10:00");
        assertConflict("W1", null, "CLOSED");
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELED", "REPLACED"})
    @DisplayName("F-BIL-20 E1 이미 취소되거나 교체된 요청의 확정은 소멸시키지 않고 충돌로 남긴다")
    void reportsClosedRequest(String status) {
        fixture.addPass("P1", "U1", "001");
        fixture.addWithdrawalLock("U1", "W1", status);

        confirm("W1");

        assertThat(passes()).containsExactly("P1=ISSUED");
        assertThat(statuses()).containsExactly("W1=" + status);
        assertConflict("W1", null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"CANCELED", "REPLACED"})
    @DisplayName("F-BIL-20 E1 앞 요청이 끝나고 새 요청이 잠근 뒤 앞 요청의 확정이 늦게 오면 새 잠금을 두고 두 번호를 알린다")
    void reportsLateConfirmationOfEarlierRequest(String status) {
        fixture.addPass("P1", "U1", "001");
        fixture.addWithdrawalLock("U1", "W1", status);
        fixture.addWithdrawalLock("U1", "W2", "PROCESSING");

        confirm("W1");

        assertThat(passes()).containsExactly("P1=ISSUED");
        assertThat(statuses()).containsExactly("W1=" + status, "W2=PROCESSING");
        assertConflict("W1", "W2");
    }

    @Test
    @DisplayName("F-BIL-20 1단계 취소되면 승계 대기와 탈퇴 처리 중 거절을 그대로 두어 integration의 재요청을 기다린다")
    void keepsSuccessionsWhenCanceled() {
        addStored("S1", "U1", "WAITING");
        addNotStored("S2", "U1", "WITHDRAWING", "W1", null);
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        cancelWithdrawal.execute("U1", "W1");

        assertThat(successions()).containsExactly("S1 STORED WAITING>WAITING", "S2 WITHDRAWING W1");
        assertThat(statuses()).containsExactly("W1=CANCELED");
    }

    @Test
    @DisplayName("F-BIL-20 E1·D-BIL-70 이미 다른 요청으로 탈퇴가 확정된 회원의 확정은 처음 결과를 두고 알림 없이 닫힌 기록만 남긴다")
    void reportsOtherRequestAfterConfirmation() {
        fixture.addWithdrawalLock("U1", "W1", "CONFIRMED");

        confirm("W2");
        replay("W2", CONFIRMED_AT.plusHours(3));

        assertThat(statuses()).containsExactly("W1=CONFIRMED");
        assertThat(fixture.cases()).containsExactly("W2=CLOSED/11:00 OPENED:SYSTEM,CLOSED:SYSTEM");
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    private void confirm(String requestId) {
        clock.moveTo(CONFIRMED_AT.plusHours(1).toZonedDateTime());
        confirmWithdrawal.execute(command(requestId, CONFIRMED_AT).build());
    }

    /** account 담당자가 다시 보낸 확정. 확정 시각은 처음과 같고 보낸 시각만 다르다. */
    private void replay(String requestId, OffsetDateTime sentAt) {
        clock.moveTo(sentAt.toZonedDateTime());
        confirmWithdrawal.execute(command(requestId, sentAt).build());
    }

    static ConfirmWithdrawalCommand.ConfirmWithdrawalCommandBuilder command(
            String requestId, OffsetDateTime occurredAt) {
        return ConfirmWithdrawalCommand.builder()
                .userId("U1")
                .withdrawalRequestId(requestId)
                .confirmedAt(CONFIRMED_AT)
                .occurredAt(occurredAt);
    }

    /** 경보마다 원인 번호, 업무 번호, 인자를 차례로 적는다. */
    private List<String> alerts() {
        return OutboxEvents.ofType(jdbc, "EV-COM-01").stream()
                .map(alert -> String.join(
                        " ",
                        alert.payload().get("causeId").asString(),
                        alert.payload().get("businessId").asString(),
                        alert.payload().get("params").toString()))
                .toList();
    }

    private void assertConflict(String confirmedRequestId, @Nullable String lockedRequestId) {
        assertConflict(confirmedRequestId, lockedRequestId, "OPEN");
    }

    /** 확인 건과 경보가 하나씩 있고 둘에 담긴 번호가 같다. */
    private void assertConflict(String confirmedRequestId, @Nullable String lockedRequestId, String status) {
        String locked = lockedRequestId == null ? "null" : "\"" + lockedRequestId + "\"";
        String detail = "{\"lockedWithdrawalRequestId\":" + locked + "}";
        Map<String, Object> opsCase = fixture.row("SELECT * FROM ops_case");
        assertThat(opsCase)
                .containsEntry("case_type", "WITHDRAWAL_CONFLICT")
                .containsEntry("handling", "ROOT")
                .containsEntry("target_type", "WITHDRAWAL")
                .containsEntry("target_id", confirmedRequestId)
                .containsEntry("tenant_id", null)
                .containsEntry("user_id", "U1")
                .containsEntry("status", status);
        assertThat(JSON.readTree(
                        fixture.texts("SELECT detail::text FROM ops_case").getFirst()))
                .isEqualTo(JSON.readTree(detail));
        assertThat(OutboxEvents.ofType(jdbc, "EV-COM-01")).singleElement().satisfies(alert -> {
            assertThat(alert.tenantId()).isNull();
            assertThat(alert.payload().get("alertType").asString()).isEqualTo("BIL_WITHDRAWAL_CONFLICT");
            assertThat(alert.payload().get("causeId").asString()).isEqualTo(opsCase.get("case_id"));
            assertThat(alert.payload().get("businessId").asString()).isEqualTo(confirmedRequestId);
            assertThat(alert.payload().get("params")).isEqualTo(JSON.readTree(detail));
        });
    }

    private void assertNoConflict() {
        assertThat(fixture.count("ops_case")).isZero();
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    /** 끝난 이용권은 끝난 시각을 함께 적는다. */
    private List<String> passes() {
        return fixture.texts("""
                SELECT concat(pass_id, '=', status, to_char(ended_at AT TIME ZONE 'Asia/Seoul', '/HH24:MI'))
                FROM pass ORDER BY pass_id
                """);
    }

    /** 저장한 건은 최초와 지금의 발급 상태를, 저장하지 않은 건은 탈퇴 요청 번호와 거절 사유를 적는다. */
    private List<String> successions() {
        return fixture.texts("""
                SELECT concat_ws(' ', request_id, outcome, initial_state || '>' || current_state, withdrawal_request_id,
                                 reject_reason, to_char(closed_at AT TIME ZONE 'Asia/Seoul', 'HH24:MI'))
                FROM succession_request ORDER BY request_id
                """);
    }

    private List<String> statuses() {
        return fixture.texts("""
                SELECT withdrawal_request_id || '=' || status FROM withdrawal_lock ORDER BY withdrawal_request_id
                """);
    }

    private List<Map<String, Object>> snapshot() {
        return List.of(
                fixture.row("SELECT * FROM pass"),
                fixture.row("SELECT * FROM succession_request"),
                fixture.row("SELECT * FROM withdrawal_lock"));
    }

    private void addStored(String requestId, String userId, String state) {
        addSuccession(requestId, userId, "STORED", requestId, state, null, null);
    }

    private void addNotStored(
            String requestId,
            String userId,
            String outcome,
            @Nullable String withdrawalRequestId,
            @Nullable String holdReason) {
        addSuccession(requestId, userId, outcome, null, null, withdrawalRequestId, holdReason);
    }

    private void addSuccession(
            String requestId,
            String userId,
            String outcome,
            @Nullable String successionId,
            @Nullable String state,
            @Nullable String withdrawalRequestId,
            @Nullable String holdReason) {
        jdbc.sql("""
                INSERT INTO succession_request
                    (request_id, user_id, tenant_id, source_system_id, source_pass_id, content_hash, product_name,
                     is_used, ride_minutes, valid_days, source_status, outcome, succession_id, initial_state,
                     current_state, withdrawal_request_id, hold_reason, received_at)
                VALUES (:requestId, :userId, '001', 'OLD', :requestId, 'H', '옛 1일권', false, 60, 1, 'ACTIVE',
                        :outcome, :successionId, :state, :state, :withdrawalRequestId, :holdReason, :now)
                """)
                .param("requestId", requestId)
                .param("userId", userId)
                .param("outcome", outcome)
                .param("successionId", successionId)
                .param("state", state)
                .param("withdrawalRequestId", withdrawalRequestId)
                .param("holdReason", holdReason)
                .param("now", START)
                .update();
    }
}
