package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.dto.ConfirmPassUsageCommand;
import com.moduta.billing.application.pass.dto.ReleasePassUsageCommand;
import com.moduta.billing.domain.UnprocessableEventException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@BillingTest
class ConfirmPassUsageTest {

    @Autowired
    ConfirmPassUsage confirmPassUsage;

    @Autowired
    ReleasePassUsage releasePassUsage;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @Test
    @DisplayName("F-BIL-16 1단계 처음 확정된 대여의 시작 시각부터 이용권의 유효기간을 시작하고, 다시 와도 한 번만 센다")
    void startsPeriod() {
        fixture.addPass("P1", "U1", "001");
        fixture.addUsage("001-RQ1", "P1", "U1", "001", "MARKED");

        confirm("RQ1", START.minusMinutes(3));
        confirm("RQ1", START.minusMinutes(3));

        assertThat(fixture.row("SELECT * FROM pass_usage"))
                .containsEntry("status", "USED")
                .containsEntry("rental_id", "001-RQ1")
                .containsEntry("ride_started_at", at(START.minusMinutes(3)))
                .containsEntry("closed_at", at(START));
        assertPass(1, START.minusMinutes(3));
    }

    @Test
    @DisplayName("F-BIL-16 1단계 여러 대여의 확정이 순서를 바꿔 와도 가장 이른 시작 시각부터 센다")
    void usesEarliest() {
        fixture.addPass("P1", "U1", "001");

        confirm("RQ2", START.plusHours(2));
        assertPass(1, START.plusHours(2));
        confirm("RQ3", START.plusHours(5));
        assertPass(2, START.plusHours(2));
        confirm("RQ1", START);

        assertPass(3, START);
    }

    @Test
    @DisplayName("F-BIL-16 E1 해제된 요청에 대여 확정이 오면 확정이 이기고, 그 뒤의 해제는 버린다")
    void winsOverRelease() {
        fixture.addPass("P1", "U1", "001");
        fixture.addUsage("001-RQ1", "P1", "U1", "001", "RELEASED");

        confirm("RQ1", START);
        releasePassUsage.execute(ReleasePassUsageCommand.builder()
                .tenantId("001")
                .rentRequestId("001-RQ1")
                .passId("P1")
                .userId("U1")
                .build());

        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "USED");
        assertPass(1, START);
    }

    @Test
    @DisplayName("F-BIL-16·D-BIL-15 요금 없이 끝나 무효가 된 대여의 확정이 늦게 와도 유효기간을 시작하지 않는다")
    void ignoresInvalid() {
        fixture.addPass("P1", "U1", "001");
        fixture.addUsage("001-RQ1", "P1", "U1", "001", "INVALID");

        confirm("RQ1", START);

        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "INVALID");
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("valid_use_count", 0)
                .containsEntry("started_at", null);
    }

    @Test
    @DisplayName("F-BIL-16·D-BIL-30 만료 시각이 고정된 승계 이용권은 횟수만 세고 기간을 바꾸지 않는다")
    void keepsFixedExpiry() {
        addSuccessionPass(START.plusHours(3));

        confirm("RQ1", START);

        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("valid_use_count", 1)
                .containsEntry("started_at", at(START.minusHours(21)))
                .containsEntry("expires_at", at(START.plusHours(3)));
    }

    @Test
    @DisplayName("F-BIL-16·D-BIL-18 환불 중인 이용권의 대여 확정은 보관하고, 이용권은 환불 결과가 올 때까지 바꾸지 않는다")
    void holdsWhileRefunding() {
        fixture.addPass("P1", "U1", "001", "REFUNDING", null, START.minusDays(1));

        confirm("RQ1", START);
        confirm("RQ1", START);

        assertThat(fixture.row("SELECT * FROM pass_usage"))
                .containsEntry("status", "RELEASED")
                .containsEntry("is_confirm_held", true)
                .containsEntry("rental_id", "001-RQ1")
                .containsEntry("ride_started_at", at(START));
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("status", "REFUNDING")
                .containsEntry("valid_use_count", 0)
                .containsEntry("started_at", null);
    }

    @Test
    @DisplayName("F-BIL-16 E2·D-BIL-18·D-BIL-70 이미 환불된 이용권의 대여 확정은 되살리지 않고 기록으로만 한 번 남긴다")
    void recordsAfterRefund() {
        fixture.addPass("P1", "U1", "001", "REFUNDED", null, START.minusDays(1));

        confirm("RQ1", START);
        confirm("RQ1", START);

        assertThat(fixture.row("SELECT * FROM ops_case"))
                .containsEntry("case_type", "REFUNDED_PASS_RIDE")
                .containsEntry("handling", "RECORD")
                .containsEntry("target_type", "PASS_USAGE")
                .containsEntry("target_id", "001-RQ1")
                .containsEntry("user_id", "U1");
        assertThat(fixture.cases()).containsExactly("001-RQ1=CLOSED/09:00 OPENED:SYSTEM,CLOSED:SYSTEM");
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("status", "REFUNDED")
                .containsEntry("valid_use_count", 0);
        assertThat(fixture.count("outbox_event")).isZero();
    }

    @ParameterizedTest
    @CsvSource({"001, 002-RQ1, P1, U1", "002, 002-RQ1, P1, U1", "001, 001-RQ1, P9, U1", "001, 001-RQ1, P1, U2"})
    @DisplayName("F-BIL-16 대여 번호, 이용권, 회원의 지자체가 어긋난 확정은 반영하지 않는다")
    void refusesMismatch(String tenantId, String rentalId, String passId, String userId) {
        fixture.addPass("P1", "U1", "001");

        assertThatExceptionOfType(UnprocessableEventException.class)
                .isThrownBy(() -> confirmPassUsage.execute(ConfirmPassUsageCommand.builder()
                        .tenantId(tenantId)
                        .rentalId(rentalId)
                        .rentRequestId(rentalId)
                        .userId(userId)
                        .passId(passId)
                        .startedAt(START)
                        .build()));

        assertThat(fixture.count("pass_usage")).isZero();
    }

    private void confirm(String request, OffsetDateTime startedAt) {
        confirmPassUsage.execute(ConfirmPassUsageCommand.builder()
                .tenantId("001")
                .rentalId("001-" + request)
                .rentRequestId("001-" + request)
                .userId("U1")
                .passId("P1")
                .startedAt(startedAt)
                .build());
    }

    /** 옛 시스템에서 이미 쓰기 시작해 만료 시각이 고정된 하루짜리 이용권 */
    private void addSuccessionPass(OffsetDateTime expiresAt) {
        jdbc.sql("""
                INSERT INTO succession_request
                    (request_id, user_id, tenant_id, source_system_id, source_pass_id, content_hash, product_name,
                     is_used, ride_minutes, valid_days, source_started_at, source_expires_at, source_status, outcome,
                     succession_id, initial_state, current_state, received_at, issued_at)
                VALUES ('RQ', 'U1', '001', 'OLD', 'RQ', 'H', '옛 1일권', true, 60, 1, :startedAt, :expiresAt, 'ACTIVE',
                        'STORED', 'S1', 'ISSUED', 'ISSUED', :startedAt, :startedAt)
                """)
                .param("startedAt", expiresAt.minusDays(1))
                .param("expiresAt", expiresAt)
                .update();
        jdbc.sql("""
                INSERT INTO pass
                    (pass_id, user_id, tenant_id, issue_type, succession_request_id, product_name, price, ride_minutes,
                     valid_days, is_expiry_fixed, issued_at, started_at, expires_at, valid_use_count, status)
                VALUES ('P1', 'U1', '001', 'SUCCESSION', 'RQ', '옛 1일권', 0, 60, 1, true, :startedAt, :startedAt,
                        :expiresAt, 0, 'ISSUED')
                """)
                .param("startedAt", expiresAt.minusDays(1))
                .param("expiresAt", expiresAt)
                .update();
    }

    /** 유효기간 하루짜리 이용권의 상태 */
    private void assertPass(int useCount, OffsetDateTime startedAt) {
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("valid_use_count", useCount)
                .containsEntry("started_at", at(startedAt))
                .containsEntry("expires_at", at(startedAt.plusHours(24)));
    }

    private static Timestamp at(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
