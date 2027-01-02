package com.moduta.billing.application.withdrawal;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.charge.ApplyCharge;
import com.moduta.billing.application.charge.dto.ApplyChargeCommand;
import com.moduta.billing.application.pass.ConfirmPassUsage;
import com.moduta.billing.application.pass.dto.ConfirmPassUsageCommand;
import com.moduta.billing.application.withdrawal.dto.ConfirmWithdrawalCommand;
import com.moduta.common.core.testing.MovableClock;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 1일권을 다 쓰고 만료된 뒤에 탈퇴가 확정된 회원의 대여가 요금 없이 끝날 때. 두 이벤트의 순서를 바꿔도 결과가 같다.
 *
 * <p>탈퇴가 먼저 확정되면 rental은 회원 번호를 비워 보낸다.
 */
@BillingTest
class NoChargeAfterWithdrawalTest {

    private static final OffsetDateTime CONFIRMED_AT = START.plusHours(30);
    private static final String PASS = """
            SELECT concat_ws(' ', status, valid_use_count, to_char(expires_at AT TIME ZONE 'Asia/Seoul', 'DD"T"HH24:MI'),
                             to_char(ended_at AT TIME ZONE 'Asia/Seoul', '"끝남" DD"T"HH24:MI'))
            FROM pass
            """;

    @Autowired
    ConfirmWithdrawal confirmWithdrawal;

    @Autowired
    ConfirmPassUsage confirmPassUsage;

    @Autowired
    ApplyCharge applyCharge;

    @Autowired
    MovableClock clock;

    @Autowired
    BillingFixture fixture;

    @BeforeEach
    void addPass() {
        fixture.addPass("P1", "U1", "001");
        fixture.addWithdrawalLock("U1", "W1", "PROCESSING");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-BIL-17 2단계·D-BIL-64 하나뿐인 대여가 요금 없이 끝나면 탈퇴 확정보다 늦게 와도 확정 시각으로 소멸한다")
    void voidsUnusedPass(boolean isWithdrawnFirst) {
        ride("R1", START);

        inOrder(isWithdrawnFirst, () -> endWithoutCharge("R1", START, isWithdrawnFirst));

        assertThat(fixture.texts(PASS)).containsExactly("VOID 0 끝남 25T15:00");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-BIL-12 2단계·D-BIL-64 도난 요금이 요금 없이 종료로 정정되면 탈퇴 확정보다 늦게 와도 확정 시각으로 소멸한다")
    void voidsCorrectedPass(boolean isWithdrawnFirst) {
        ride("R1", START);
        applyCharge.execute(charge("R1", START, false)
                .revision(1)
                .amount(30_000)
                .endReason("THEFT_CONVERTED")
                .build());

        inOrder(
                isWithdrawnFirst,
                () -> applyCharge.execute(charge("R1", START, isWithdrawnFirst)
                        .revision(2)
                        .amount(0)
                        .endReason("RETURNED")
                        .correctionCause("THEFT_RECOVERED")
                        .isNoCharge(true)
                        .build()));

        assertThat(fixture.texts(PASS)).containsExactly("VOID 0 끝남 25T15:00");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-BIL-17 2단계·D-BIL-64 첫 대여만 빠져 만료가 탈퇴 확정보다 늦어지면 어느 쪽이 먼저 와도 확정 시각으로 소멸한다")
    void voidsExtendedPass(boolean isWithdrawnFirst) {
        ride("R1", START);
        ride("R2", START.plusHours(20));

        inOrder(isWithdrawnFirst, () -> endWithoutCharge("R1", START, isWithdrawnFirst));

        assertThat(fixture.texts(PASS)).containsExactly("VOID 1 26T05:00 끝남 25T15:00");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("F-BIL-17 2단계·D-BIL-64 첫 대여가 빠져도 탈퇴 확정 전에 만료된 이용권이면 어느 쪽이 먼저 와도 그대로 둔다")
    void keepsExpiredPass(boolean isWithdrawnFirst) {
        ride("R1", START);
        ride("R2", START.plusHours(1));

        inOrder(isWithdrawnFirst, () -> endWithoutCharge("R1", START, isWithdrawnFirst));

        assertThat(fixture.texts(PASS)).containsExactly("ISSUED 1 25T10:00");
    }

    @Test
    @DisplayName("F-BIL-17 2단계·D-BIL-15 탈퇴 처리 중이면 소멸시키지 않고 사용 전으로 돌린다")
    void keepsPassWhileWithdrawing() {
        ride("R1", START);
        clock.moveTo(CONFIRMED_AT.toZonedDateTime());

        endWithoutCharge("R1", START, false);

        assertThat(fixture.texts(PASS)).containsExactly("ISSUED 0");
    }

    private void inOrder(boolean isWithdrawnFirst, Runnable end) {
        clock.moveTo(CONFIRMED_AT.plusHours(1).toZonedDateTime());
        if (!isWithdrawnFirst) {
            end.run();
        }
        confirmWithdrawal.execute(ConfirmWithdrawalCommand.builder()
                .userId("U1")
                .withdrawalRequestId("W1")
                .confirmedAt(CONFIRMED_AT)
                .occurredAt(CONFIRMED_AT)
                .build());
        if (isWithdrawnFirst) {
            assertThat(fixture.texts("SELECT status FROM pass")).containsExactly("ISSUED");
            end.run();
        }
    }

    private void ride(String rental, OffsetDateTime startedAt) {
        confirmPassUsage.execute(ConfirmPassUsageCommand.builder()
                .tenantId("001")
                .rentalId("001-" + rental)
                .rentRequestId("001-" + rental)
                .userId("U1")
                .passId("P1")
                .startedAt(startedAt)
                .build());
    }

    private void endWithoutCharge(String rental, OffsetDateTime startedAt, boolean isWithdrawn) {
        applyCharge.execute(charge(rental, startedAt, isWithdrawn)
                .revision(1)
                .amount(0)
                .endReason("RETURNED")
                .isNoCharge(true)
                .build());
    }

    private static ApplyChargeCommand.ApplyChargeCommandBuilder charge(
            String rental, OffsetDateTime startedAt, boolean isWithdrawn) {
        return ApplyChargeCommand.builder()
                .tenantId("001")
                .rentalId("001-" + rental)
                .rentRequestId("001-" + rental)
                .userId(isWithdrawn ? null : "U1")
                .passId("P1")
                .startedAt(startedAt);
    }
}
