package com.moduta.billing.application.succession;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.succession.SuccessionTestData.describe;
import static com.moduta.billing.application.succession.SuccessionTestData.successionPasses;
import static com.moduta.billing.application.succession.SuccessionTestData.successions;
import static com.moduta.billing.application.succession.SuccessionTestData.unused;
import static com.moduta.billing.application.succession.SuccessionTestData.used;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.succession.dto.RequestSuccessionCommand;
import com.moduta.billing.application.succession.dto.RequestSuccessionCommand.RequestSuccessionCommandBuilder;
import com.moduta.billing.application.succession.dto.SuccessionResult;
import com.moduta.billing.application.withdrawal.CancelWithdrawal;
import com.moduta.billing.application.withdrawal.ConfirmWithdrawal;
import com.moduta.billing.application.withdrawal.dto.ConfirmWithdrawalCommand;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.succession.SourcePassStatus;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

@BillingTest
class RequestSuccessionTest {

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
    @DisplayName("F-BIL-23 3단계·R-BIL-08 쓰던 이용권은 0원으로 바로 발급하고 원래 시작·만료 시각을 그대로 둔다")
    void issuesUsedPass() {
        SuccessionResult result = request(used("S1"));

        assertThat(describe(result)).isEqualTo("S1 STORED ISSUED 저장 번호");
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("user_id", "U1")
                .containsEntry("tenant_id", "001")
                .containsEntry("issue_type", "SUCCESSION")
                .containsEntry("order_id", null)
                .containsEntry("succession_request_id", "S1")
                .containsEntry("payment_id", null)
                .containsEntry("product_name", "옛 30일권")
                .containsEntry("price", 0)
                .containsEntry("ride_minutes", 90)
                .containsEntry("valid_days", 30)
                .containsEntry("refund_window_days", null)
                .containsEntry("partial_refund", null)
                .containsEntry("issued_at", timestamp(START))
                .containsEntry("started_at", timestamp(START.minusDays(18)))
                .containsEntry("expires_at", timestamp(START.plusDays(12)))
                .containsEntry("is_expiry_fixed", true)
                .containsEntry("valid_use_count", 0)
                .containsEntry("status", "ISSUED");
        assertThat(fixture.row("SELECT * FROM succession_request"))
                .containsEntry("succession_id", result.getSuccessionId())
                .containsEntry("initial_state", "ISSUED")
                .containsEntry("current_state", "ISSUED")
                .containsEntry("source_system_id", "SYS_0001")
                .containsEntry("source_pass_id", "OLD-S1")
                .containsEntry("received_at", timestamp(START))
                .containsEntry("issued_at", timestamp(START))
                .containsEntry("closed_at", null);
        assertThat(result.getSuccessionId())
                .isNotEqualTo(fixture.texts("SELECT pass_id FROM pass").getFirst());
        assertNoAlert();
    }

    @Test
    @DisplayName("F-BIL-23 3단계·R-BIL-08 쓰지 않은 이용권은 만료 시각 없이 발급한다")
    void issuesUnusedPass() {
        assertThat(describe(request(unused("S1")))).isEqualTo("S1 STORED ISSUED 저장 번호");

        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("started_at", null)
                .containsEntry("expires_at", null)
                .containsEntry("is_expiry_fixed", false);
        assertNoAlert();
    }

    @ParameterizedTest
    @EnumSource(names = "ACTIVE", mode = EnumSource.Mode.EXCLUDE)
    @DisplayName("F-BIL-23 4단계·D-BIL-32 이미 만료·취소·환불된 이용권은 기록만 남기고 발급도 알림도 하지 않는다")
    void recordsFinishedPass(SourcePassStatus status) {
        assertThat(describe(request(unused("S1").sourceStatus(status)))).isEqualTo("S1 STORED EXPIRED 저장 번호");

        assertThat(fixture.count("pass")).isZero();
        assertNoAlert();
    }

    @ParameterizedTest
    @CsvSource({"-1, EXPIRED", "0, EXPIRED", "1, ISSUED"})
    @DisplayName("F-BIL-23 3단계·R-BIL-08 쓰던 이용권은 요청을 받은 때 원래 만료 시각이 됐으면 상태와 관계없이 만료 미발급이다")
    void comparesSourceExpiry(int secondsLeft, String expected) {
        SuccessionResult result = request(used("S1").sourceExpiresAt(START.plusSeconds(secondsLeft)));

        assertThat(result.getInitialState()).isEqualTo(expected);
    }

    @Test
    @DisplayName("F-BIL-23 3단계·R-BIL-08 같은 지자체에 만료 전 이용권이 있으면 승계 대기로 보관한다")
    void waitsForHeldPass() {
        fixture.addPass("P1", "U1", "001");

        assertThat(describe(request(used("S1")))).isEqualTo("S1 STORED WAITING 저장 번호");

        assertThat(successionPasses(fixture)).isEmpty();
        assertThat(fixture.row("SELECT * FROM succession_request")).containsEntry("issued_at", null);
        assertNoAlert();
    }

    @Test
    @DisplayName("F-BIL-23 3단계·R-BIL-08 환불 중 이용권이 있어도 승계 대기로 보관한다")
    void waitsForRefundingPass() {
        fixture.addPass("P1", "U1", "001", "REFUNDING", null, START.minusDays(1));

        assertThat(request(used("S1")).getInitialState()).isEqualTo("WAITING");
    }

    @Test
    @DisplayName("F-BIL-23 3단계·R-BIL-08 결제 대기 구매 주문이 있어도 승계 대기로 보관한다")
    void waitsForPendingOrder() {
        fixture.addPendingOrder("O1", "U1", "001", null, false);

        assertThat(request(used("S1")).getInitialState()).isEqualTo("WAITING");
    }

    @Test
    @DisplayName("F-BIL-23 3단계·R-BIL-08 만료·환불된 이용권, 다른 지자체의 이용권, 다른 회원의 이용권은 막지 않는다")
    void ignoresOtherPasses() {
        fixture.addPass("P1", "U1", "001", "ISSUED", START, START.minusDays(2));
        fixture.addPass("P2", "U1", "001", "REFUNDED", null, START.minusDays(3));
        fixture.addPass("P3", "U1", "002");
        fixture.addPass("P4", "U2", "001");
        fixture.addPendingOrder("O1", "U1", "002", null, false);

        assertThat(request(used("S1")).getInitialState()).isEqualTo("ISSUED");
    }

    @Test
    @DisplayName("F-BIL-23 3단계·D-BIL-65 먼저 받은 승계 대기가 남아 있으면 막던 이용권이 끝난 뒤에 온 요청도 승계 대기다")
    void waitsBehindEarlierWaiting() {
        fixture.addPass("P1", "U1", "001", "ISSUED", START.plusHours(1), START.minusDays(1));
        request(unused("S1"));
        moveTo(START.plusHours(1));

        assertThat(request(unused("S2")).getInitialState()).isEqualTo("WAITING");
        assertThat(successionPasses(fixture)).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-23 3단계·D-BIL-65 먼저 받은 승계 대기의 원래 기한이 지났으면 기다리지 않고 발급한다")
    void ignoresExpiredWaiting() {
        fixture.addPass("P1", "U1", "001", "ISSUED", START.plusHours(1), START.minusDays(1));
        request(used("S1").sourceExpiresAt(START.plusHours(1)));
        moveTo(START.plusHours(1));

        assertThat(request(unused("S2")).getInitialState()).isEqualTo("ISSUED");
    }

    @Test
    @DisplayName("F-BIL-23 3단계 운영 중지된 지자체와 사본이 없는 지자체의 승계도 받는다")
    void acceptsPausedAndUnknownTenant() {
        fixture.addTenant("001", "PAUSED");

        assertThat(request(used("S1")).getInitialState()).isEqualTo("ISSUED");
        assertThat(request(used("S2").tenantId("002")).getInitialState()).isEqualTo("ISSUED");
    }

    @Test
    @DisplayName("F-BIL-23 1단계 저장한 건이 다시 오면 그사이 발급되거나 소멸했어도 처음 저장 번호와 처음 상태를 답한다")
    void repeatsStoredResult() {
        fixture.addPass("P1", "U1", "001");
        SuccessionResult first = request(used("S1"));
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        confirm("W1");
        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>VOID");

        assertThat(request(used("S1"))).usingRecursiveComparison().isEqualTo(first);
        assertThat(successions(fixture)).containsExactly("S1 STORED WAITING>VOID");
    }

    @Test
    @DisplayName("F-BIL-23 1단계 같은 요청은 운영이 종료된 뒤에 다시 와도 처음 결과를 답하고 한 장만 발급한다")
    void repeatsResultAfterTenantEnded() {
        SuccessionResult first = request(used("S1"));
        fixture.addTenant("001", "ENDED");

        assertThat(request(used("S1"))).usingRecursiveComparison().isEqualTo(first);
        assertThat(fixture.count("pass")).isOne();
    }

    @Test
    @DisplayName("F-BIL-23 1단계 시각의 시간대나 나노초, 조건의 순서만 다르면 같은 내용이다")
    void comparesContentByMeaning() {
        List<String> conditions = List.of("시간대 제한", "횟수 제한");
        SuccessionResult first = request(used("S1").unsupportedConditions(conditions));

        SuccessionResult again = request(used("S1")
                .unsupportedConditions(conditions.reversed())
                .sourceStartedAt(START.minusDays(18).withOffsetSameInstant(ZoneOffset.UTC))
                .sourceExpiresAt(START.plusDays(12).plusNanos(400)));

        assertThat(again).usingRecursiveComparison().isEqualTo(first);
    }

    @Test
    @DisplayName("F-BIL-23 1단계·D-BIL-41·48 번호가 달라도 같은 회원의 같은 원본이면 처음 결과를 답하고 새 번호를 처음 건에 연결한다")
    void linksSameOrigin() {
        SuccessionResult first = request(used("S1"));

        SuccessionResult second = request(used("S2").sourcePassId("OLD-S1"));

        assertThat(describe(second)).isEqualTo("S2 STORED ISSUED 저장 번호 S1");
        assertThat(second.getSuccessionId()).isEqualTo(first.getSuccessionId());
        assertThat(request(used("S2").sourcePassId("OLD-S1")))
                .usingRecursiveComparison()
                .isEqualTo(second);
        assertThat(successions(fixture)).containsExactly("S1 STORED ISSUED>ISSUED");
        assertThat(aliases()).containsExactly("S2>S1");
        assertThat(fixture.count("pass")).isOne();
    }

    @Test
    @DisplayName("F-BIL-23 1단계·D-BIL-41 원천 시스템이나 지자체가 다르면 원 이용권 번호가 같아도 다른 원본이다")
    void separatesOrigins() {
        request(used("S1"));

        assertThat(describe(request(used("S2").sourcePassId("OLD-S1").sourceSystemId("SYS_0002"))))
                .isEqualTo("S2 STORED WAITING 저장 번호");
        assertThat(describe(request(used("S3").sourcePassId("OLD-S1").tenantId("002"))))
                .isEqualTo("S3 STORED ISSUED 저장 번호");
    }

    static Stream<UnaryOperator<RequestSuccessionCommandBuilder>> otherContents() {
        return Stream.of(
                command -> command.userId("U2"),
                command -> command.tenantId("002"),
                command -> command.sourceSystemId("SYS_0002"),
                command -> command.sourcePassId("OLD-S9"),
                command -> command.productName("옛 1일권"),
                command -> command.isUsed(false).sourceStartedAt(null).sourceExpiresAt(null),
                command -> command.rideMinutes(60),
                command -> command.validDays(31),
                command -> command.sourceStartedAt(START.minusDays(17)),
                command -> command.sourceExpiresAt(START.plusDays(13)),
                command -> command.sourceStatus(SourcePassStatus.CANCELED),
                command -> command.unsupportedConditions(List.of("횟수 제한")));
    }

    @ParameterizedTest
    @MethodSource("otherContents")
    @DisplayName("F-BIL-23 E1 같은 번호로 다른 내용이 오면 거절하고 기록을 바꾸지 않는다")
    void rejectsOtherContentOfSameNumber(UnaryOperator<RequestSuccessionCommandBuilder> change) {
        request(used("S1"));
        Map<String, Object> before = fixture.row("SELECT * FROM succession_request");

        assertRejected(change.apply(used("S1")), BillingErrorCode.BIL_SUCCESSION_CONTENT_MISMATCH);

        assertThat(fixture.row("SELECT * FROM succession_request")).isEqualTo(before);
        assertThat(fixture.count("pass")).isOne();
    }

    @Test
    @DisplayName("F-BIL-23 E1 줄바꿈이 든 조건 하나와 나뉜 조건 둘은 다른 내용이라 거절한다")
    void rejectsSplitCondition() {
        request(used("S1").unsupportedConditions(List.of("시간대 제한\n횟수 제한")));

        assertRejected(
                used("S1").unsupportedConditions(List.of("시간대 제한", "횟수 제한")),
                BillingErrorCode.BIL_SUCCESSION_CONTENT_MISMATCH);
    }

    @Test
    @DisplayName("F-BIL-23 E1 번호가 달라도 같은 회원의 같은 원본에 다른 내용이 오면 거절하고 연결하지 않는다")
    void rejectsOtherContentOfSameOrigin() {
        request(used("S1"));

        assertRejected(
                used("S2").sourcePassId("OLD-S1").validDays(31), BillingErrorCode.BIL_SUCCESSION_CONTENT_MISMATCH);

        assertThat(successions(fixture)).containsExactly("S1 STORED ISSUED>ISSUED");
        assertThat(aliases()).isEmpty();
    }

    @Test
    @DisplayName("F-BIL-23 E1 연결한 번호와 보류한 번호도 다른 내용으로 다시 오면 거절한다")
    void rejectsOtherContentOfLinkedAndHeld() {
        request(used("S1"));
        request(used("S2").sourcePassId("OLD-S1"));
        request(used("S3").validDays(0));

        assertRejected(
                used("S2").sourcePassId("OLD-S1").validDays(31), BillingErrorCode.BIL_SUCCESSION_CONTENT_MISMATCH);
        assertRejected(used("S3").validDays(30), BillingErrorCode.BIL_SUCCESSION_CONTENT_MISMATCH);
    }

    @Test
    @DisplayName("F-BIL-23 E2 탈퇴 처리 중이면 저장하지 않고 탈퇴 요청 번호를 답하며, 취소되기 전에 다시 와도 같다")
    void refusesWhileWithdrawing() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");

        assertThat(describe(request(used("S1")))).isEqualTo("S1 WITHDRAWING W1");
        assertThat(describe(request(used("S1")))).isEqualTo("S1 WITHDRAWING W1");

        assertThat(successions(fixture)).containsExactly("S1 WITHDRAWING W1");
        assertThat(fixture.count("pass")).isZero();
    }

    @Test
    @DisplayName("F-BIL-23 E2 취소 뒤 다시 오면 그때의 상태로 새로 판정하고, 받은 순서는 처음 받은 시각을 지킨다")
    void decidesAgainAfterCancellation() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        request(used("S1"));
        cancelWithdrawal.execute("U1", "W1");
        fixture.addPass("P1", "U1", "001");
        moveTo(START.plusHours(1));
        request(unused("S2"));

        assertThat(describe(request(used("S1")))).isEqualTo("S1 STORED WAITING 저장 번호");

        assertThat(fixture.texts("SELECT request_id FROM succession_request ORDER BY received_at"))
                .containsExactly("S1", "S2");
        assertThat(request(used("S1")).getInitialState()).isEqualTo("WAITING");
    }

    @Test
    @DisplayName("F-BIL-23 E2 취소 뒤 다시 오면 한 장만 발급하고, 쓰던 이용권의 기한이 그사이 지났으면 만료 미발급이다")
    void issuesOnceAfterCancellation() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        request(used("S1").sourceExpiresAt(START.plusHours(1)));
        request(unused("S2"));
        cancelWithdrawal.execute("U1", "W1");
        moveTo(START.plusHours(1));

        assertThat(describe(request(used("S1").sourceExpiresAt(START.plusHours(1)))))
                .isEqualTo("S1 STORED EXPIRED 저장 번호");
        SuccessionResult issued = request(unused("S2"));
        assertThat(describe(issued)).isEqualTo("S2 STORED ISSUED 저장 번호");
        assertThat(request(unused("S2"))).usingRecursiveComparison().isEqualTo(issued);

        assertThat(successionPasses(fixture)).containsExactly("S2 ISSUED");
        assertThat(fixture.row("SELECT * FROM succession_request WHERE request_id = 'S2'"))
                .containsEntry("received_at", timestamp(START))
                .containsEntry("issued_at", timestamp(START.plusHours(1)));
    }

    @Test
    @DisplayName("F-BIL-23 E2 취소 뒤 새 탈퇴가 접수돼 있으면 새 탈퇴 요청 번호로 다시 거절한다")
    void refusesWithNewWithdrawal() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        request(used("S1"));
        cancelWithdrawal.execute("U1", "W1");
        fixture.addWithdrawalLock("U1", "W2", "PROCESSING");

        assertThat(describe(request(used("S1")))).isEqualTo("S1 WITHDRAWING W2");
        assertThat(successions(fixture)).containsExactly("S1 WITHDRAWING W2");
    }

    @Test
    @DisplayName("F-BIL-23 E2 탈퇴가 확정되면 거절했던 요청도 처음 온 요청도 최종 거절하고, 다시 와도 같다")
    void rejectsAfterConfirmation() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        request(used("S1"));
        confirm("W1");

        assertThat(describe(request(used("S1")))).isEqualTo("S1 REJECTED WITHDRAWAL_CONFIRMED");
        assertThat(describe(request(used("S2")))).isEqualTo("S2 REJECTED WITHDRAWAL_CONFIRMED");
        assertThat(describe(request(used("S2")))).isEqualTo("S2 REJECTED WITHDRAWAL_CONFIRMED");

        assertThat(fixture.row("SELECT * FROM succession_request WHERE request_id = 'S2'"))
                .containsEntry("closed_at", timestamp(START));
        assertThat(fixture.count("pass")).isZero();
        assertNoAlert();
    }

    @Test
    @DisplayName("F-BIL-23 1단계·E2 같은 원본의 두 번호가 모두 탈퇴 처리 중으로 거절됐다가 다시 오면 먼저 저장된 건에 나머지를 연결한다")
    void linksRefusedNumbersOfSameOrigin() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        request(used("S1"));
        request(used("S2").sourcePassId("OLD-S1"));
        cancelWithdrawal.execute("U1", "W1");

        SuccessionResult first = request(used("S2").sourcePassId("OLD-S1"));
        SuccessionResult second = request(used("S1"));

        assertThat(describe(first)).isEqualTo("S2 STORED ISSUED 저장 번호");
        assertThat(describe(second)).isEqualTo("S1 STORED ISSUED 저장 번호 S2");
        assertThat(second.getSuccessionId()).isEqualTo(first.getSuccessionId());
        assertThat(successions(fixture)).containsExactly("S2 STORED ISSUED>ISSUED");
        assertThat(aliases()).containsExactly("S1>S2");
        assertThat(fixture.count("pass")).isOne();
    }

    @Test
    @DisplayName("F-BIL-23 E2·E3 탈퇴 처리 중으로 거절했던 요청도 취소 뒤 다시 판정해 조건 오류나 다른 회원의 원본이면 보류한다")
    void holdsAfterCancellation() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        request(used("S1").unsupportedConditions(List.of("횟수 제한")));
        request(used("S2"));
        request(used("S3").userId("U2").sourcePassId("OLD-S2"));
        cancelWithdrawal.execute("U1", "W1");

        assertThat(describe(request(used("S1").unsupportedConditions(List.of("횟수 제한")))))
                .isEqualTo("S1 HELD UNSUPPORTED_CONDITION");
        assertThat(describe(request(used("S2")))).isEqualTo("S2 HELD OWNED_BY_OTHER");

        assertThat(successions(fixture))
                .containsExactly("S1 HELD UNSUPPORTED_CONDITION", "S2 HELD OWNED_BY_OTHER", "S3 STORED ISSUED>ISSUED");
        assertThat(fixture.texts("SELECT user_id FROM pass")).containsExactly("U2");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(ints = {0, -1})
    @DisplayName("F-BIL-23 E3 이용 시간이나 유효기간이 없거나 0 이하면 그 건만 보류하고 같은 요청에 같은 사유를 답한다")
    void holdsInvalidTerms(Integer value) {
        assertThat(describe(request(used("S1").rideMinutes(value)))).isEqualTo("S1 HELD INVALID_TERMS");
        assertThat(describe(request(used("S2").validDays(value)))).isEqualTo("S2 HELD INVALID_TERMS");
        assertThat(describe(request(used("S1").rideMinutes(value)))).isEqualTo("S1 HELD INVALID_TERMS");

        assertThat(request(used("S3")).getInitialState()).isEqualTo("ISSUED");
        assertThat(successionPasses(fixture)).containsExactly("S3 ISSUED 01-05 09:00");
    }

    @Test
    @DisplayName("F-BIL-23 E3·D-BIL-66 유효기간이 36,500일을 넘으면 보류하고 36,500일까지는 받은 값대로 발급한다")
    void holdsTooLongValidity() {
        assertThat(describe(request(unused("S1").validDays(36_501)))).isEqualTo("S1 HELD INVALID_TERMS");
        assertThat(describe(request(unused("S2").validDays(Integer.MAX_VALUE)))).isEqualTo("S2 HELD INVALID_TERMS");
        assertThat(fixture.count("pass")).isZero();

        assertThat(describe(request(unused("S3").validDays(36_500)))).isEqualTo("S3 STORED ISSUED 저장 번호");
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("valid_days", 36_500);
    }

    @Test
    @DisplayName("F-BIL-23 E3 조건 값이 틀린 건은 탈퇴 처리 중이거나 탈퇴가 확정됐어도 보류한다")
    void holdsInvalidTermsBeforeWithdrawal() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        fixture.addWithdrawalLock("U2", "W2", "CONFIRMED");

        assertThat(describe(request(used("S1").rideMinutes(null)))).isEqualTo("S1 HELD INVALID_TERMS");
        assertThat(describe(request(used("S2").userId("U2").validDays(0)))).isEqualTo("S2 HELD INVALID_TERMS");
    }

    @Test
    @DisplayName("F-BIL-23 E3·D-BIL-34 지원하지 않는 조건이 붙은 건은 보류하고, 이미 끝난 이용권이면 만료 미발급으로 저장한다")
    void holdsUnsupportedCondition() {
        List<String> conditions = List.of("횟수 제한");

        assertThat(describe(request(used("S1").unsupportedConditions(conditions))))
                .isEqualTo("S1 HELD UNSUPPORTED_CONDITION");
        assertThat(describe(request(
                        unused("S2").unsupportedConditions(conditions).sourceStatus(SourcePassStatus.REFUNDED))))
                .isEqualTo("S2 STORED EXPIRED 저장 번호");
        assertThat(fixture.count("pass")).isZero();
    }

    @Test
    @DisplayName("F-BIL-23 E3·D-BIL-41 같은 원본이 다른 회원에게 이미 승계됐으면 보류하고 두 회원의 기록을 바꾸지 않는다")
    void holdsOriginOfOtherUser() {
        request(used("S1"));

        assertThat(describe(request(used("S2").userId("U2").sourcePassId("OLD-S1"))))
                .isEqualTo("S2 HELD OWNED_BY_OTHER");

        assertThat(successions(fixture)).containsExactly("S1 STORED ISSUED>ISSUED", "S2 HELD OWNED_BY_OTHER");
        assertThat(aliases()).isEmpty();
        assertThat(fixture.texts("SELECT user_id FROM pass")).containsExactly("U1");
    }

    @Test
    @DisplayName("F-BIL-23 E3·D-BIL-50 보류한 원본을 바로잡아 새 번호로 보내면 새로 판정한다")
    void decidesCorrectedOrigin() {
        request(used("S1").rideMinutes(null));

        assertThat(describe(request(used("S2").sourcePassId("OLD-S1")))).isEqualTo("S2 STORED ISSUED 저장 번호");
        assertThat(successions(fixture)).containsExactly("S1 HELD INVALID_TERMS", "S2 STORED ISSUED>ISSUED");
    }

    @Test
    @DisplayName("API-BIL-24 운영이 종료된 지자체의 새 요청과 탈퇴 처리 중이던 요청은 받지 않고 기록을 바꾸지 않는다")
    void rejectsEndedTenant() {
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
        request(used("S1"));
        cancelWithdrawal.execute("U1", "W1");
        fixture.addTenant("001", "ENDED");

        assertRejected(used("S1"), BillingErrorCode.BIL_SUCCESSION_CLOSED);
        assertRejected(used("S2"), BillingErrorCode.BIL_SUCCESSION_CLOSED);

        assertThat(successions(fixture)).containsExactly("S1 WITHDRAWING W1");
        assertThat(fixture.count("pass")).isZero();
    }

    private SuccessionResult request(RequestSuccessionCommandBuilder command) {
        return requestSuccession.execute(command.build());
    }

    private void assertRejected(RequestSuccessionCommandBuilder builder, BillingErrorCode code) {
        RequestSuccessionCommand command = builder.build();
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> requestSuccession.execute(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }

    private void confirm(String withdrawalRequestId) {
        confirmWithdrawal.execute(ConfirmWithdrawalCommand.builder()
                .userId("U1")
                .withdrawalRequestId(withdrawalRequestId)
                .confirmedAt(START)
                .build());
    }

    private void moveTo(OffsetDateTime time) {
        clock.moveTo(time.toZonedDateTime());
    }

    private void assertNoAlert() {
        assertThat(OutboxEvents.all(jdbc)).isEmpty();
    }

    private List<String> aliases() {
        return fixture.texts("SELECT alias_request_id || '>' || request_id FROM succession_alias ORDER BY 1");
    }

    private static Timestamp timestamp(OffsetDateTime time) {
        return Timestamp.from(time.toInstant());
    }
}
