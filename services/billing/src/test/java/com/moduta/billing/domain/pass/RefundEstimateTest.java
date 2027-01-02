package com.moduta.billing.domain.pass;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.domain.copy.CurrentPolicy;
import com.moduta.billing.domain.copy.PassProduct;
import com.moduta.billing.domain.copy.PolicyVersion.PartialRefund;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.test.util.ReflectionTestUtils;

/** 값은 기능명세서 R-BIL-04의 예시를 따른다. */
class RefundEstimateTest {

    private static final OffsetDateTime PAID_AT = OffsetDateTime.parse("2026-12-01T10:00:00+09:00");

    @ParameterizedTest
    @CsvSource({"2026-12-01T10:00:00+09:00", "2026-12-08T09:59:59+09:00"})
    @DisplayName("R-BIL-04 쓰지 않은 이용권은 결제 성공 시각부터 기한 일수 × 24시간이 되기 직전까지 전액이다")
    void refundsAllWithinWindow(OffsetDateTime now) {
        assertThat(estimate(pass(30_000, PartialRefund.NONE), now))
                .isEqualTo(new RefundEstimate(RefundRule.FULL, 30_000, null));
    }

    @ParameterizedTest
    @CsvSource({"NONE", "PRORATED"})
    @DisplayName("R-BIL-04 쓰지 않은 이용권은 기한이 되면 부분환불을 하는 지자체여도 환불하지 않는다")
    void refusesAfterWindow(PartialRefund partialRefund) {
        assertThat(estimate(pass(30_000, partialRefund), OffsetDateTime.parse("2026-12-08T10:00:00+09:00")))
                .isEqualTo(blocked(RefundBlockReason.WINDOW_PASSED));
    }

    @ParameterizedTest
    @CsvSource({
        "2026-12-20T10:00:00+09:00, 2026-12-22T10:00:00+09:00, 2000",
        "2026-12-20T10:00:00+09:00, 2026-12-22T09:00:00+09:00, 1000",
        "2026-12-02T10:00:00+09:00, 2027-01-01T10:00:00+09:00, 30000",
    })
    @DisplayName("R-BIL-04 쓴 이용권은 남은 시간을 24시간으로 나눈 일수만큼 비례해 계산하고 1원 아래는 버린다")
    void refundsRemainingDays(OffsetDateTime now, OffsetDateTime expiresAt, int amount) {
        assertThat(estimate(used(pass(30_000, PartialRefund.PRORATED), expiresAt), now))
                .isEqualTo(new RefundEstimate(RefundRule.PRORATED, amount, null));
        assertThat(estimate(used(pass(30_029, PartialRefund.PRORATED), expiresAt), now)
                        .amount())
                .isEqualTo((int) (30_029L * (amount / 1_000) / 30));
    }

    @Test
    @DisplayName("R-BIL-04 쓴 이용권은 남은 일수가 하루가 안 되거나 부분환불을 하지 않는 지자체면 환불하지 않는다")
    void refusesUsedPass() {
        OffsetDateTime now = OffsetDateTime.parse("2026-12-20T10:00:00+09:00");
        assertThat(estimate(
                        used(
                                pass(30_000, PartialRefund.PRORATED),
                                now.plusDays(1).minusSeconds(1)),
                        now))
                .isEqualTo(blocked(RefundBlockReason.ZERO_AMOUNT));
        assertThat(estimate(used(pass(30_000, PartialRefund.NONE), now.plusDays(9)), now))
                .isEqualTo(blocked(RefundBlockReason.NO_PARTIAL_REFUND));
        assertThat(estimate(used(pass(30_000, PartialRefund.PRORATED), now), now))
                .isEqualTo(blocked(RefundBlockReason.EXPIRED));
    }

    @Test
    @DisplayName("R-BIL-04 환불 중이거나 무료 이용권, 대여 중, 탈퇴 처리 중이면 환불하지 않는다")
    void refusesByState() {
        Pass refunding = pass(30_000, PartialRefund.NONE);
        ReflectionTestUtils.setField(refunding, "status", PassStatus.REFUNDING);
        assertThat(estimate(refunding, PAID_AT)).isEqualTo(blocked(RefundBlockReason.NOT_ISSUED));

        assertThat(estimate(Pass.issueFree("P1", order(0, PartialRefund.NONE), PAID_AT), PAID_AT))
                .isEqualTo(blocked(RefundBlockReason.FREE_PASS));

        Pass paid = pass(30_000, PartialRefund.NONE);
        assertThat(RefundEstimate.of(paid, true, false, PAID_AT.toInstant()))
                .isEqualTo(blocked(RefundBlockReason.IN_USE));
        assertThat(RefundEstimate.of(paid, false, true, PAID_AT.toInstant()))
                .isEqualTo(blocked(RefundBlockReason.WITHDRAWAL_IN_PROGRESS));
    }

    @Test
    @DisplayName("R-BIL-04 비싼 이용권의 비례 금액도 넘치지 않는다")
    void doesNotOverflow() {
        OffsetDateTime now = OffsetDateTime.parse("2026-12-02T10:00:00+09:00");
        assertThat(estimate(used(pass(2_000_000_000, PartialRefund.PRORATED), now.plusDays(29)), now)
                        .amount())
                .isEqualTo(1_933_333_333);
    }

    private static RefundEstimate estimate(Pass pass, OffsetDateTime now) {
        return RefundEstimate.of(pass, false, false, now.toInstant());
    }

    private static RefundEstimate blocked(@Nullable RefundBlockReason reason) {
        return new RefundEstimate(null, null, reason);
    }

    private static Pass pass(int price, PartialRefund partialRefund) {
        return Pass.issuePaid("P1", order(price, partialRefund), "PAY-1", "ITEM-1", PAID_AT, PAID_AT.plusSeconds(5));
    }

    /** 유효기간의 시작은 첫 유효 대여가 정한다. 그 기능이 아직 없어 필드에 바로 넣는다. */
    private static Pass used(Pass pass, OffsetDateTime expiresAt) {
        ReflectionTestUtils.setField(pass, "validUseCount", 1);
        ReflectionTestUtils.setField(pass, "startedAt", expiresAt.minusDays(30));
        ReflectionTestUtils.setField(pass, "expiresAt", expiresAt);
        return pass;
    }

    private static PurchaseOrder order(int price, PartialRefund partialRefund) {
        PassProduct product = new PassProduct("PASS_30D", "30일권", price, 60, 30, true);
        return PurchaseOrder.create(
                "O1", "U1", "001", "K1", new CurrentPolicy("V12", 12, 7, partialRefund, product), PAID_AT);
    }
}
