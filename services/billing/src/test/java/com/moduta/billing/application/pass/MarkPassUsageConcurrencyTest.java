package com.moduta.billing.application.pass;

import static com.moduta.billing.application.pass.MarkPassUsageTest.command;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.dto.PassUsageResult;
import com.moduta.billing.application.port.PaymentPort;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

/** 두 pod에 함께 온 요청. */
@BillingTest
class MarkPassUsageConcurrencyTest {

    @Autowired
    MarkPassUsage markPassUsage;

    @Autowired
    BillingFixture fixture;

    @Autowired
    RefundPass refundPass;

    @Autowired
    PaymentPort payments;

    @RepeatedTest(10)
    @DisplayName("F-BIL-11 2번 쓰임 같은 요청이 함께 와도 한 번만 표시하고 둘 다 같은 결과를 받는다")
    void marksOnce() {
        fixture.addPass("P1", "U1", "001");

        List<Outcome<PassUsageResult>> outcomes =
                ConcurrentCalls.twice(() -> markPassUsage.execute(command("RQ1", "U1", "001", "P1")));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(outcomes)
                .extracting(outcome -> Objects.requireNonNull(outcome.value()).getMarkedAt())
                .doesNotContainNull();
        assertThat(fixture.count("pass_usage")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("API-BIL-21 같은 번호가 다른 회원으로 함께 오면 먼저 저장한 쪽만 표시하고 다른 쪽은 번호 충돌로 거절한다")
    void rejectsSameNumberOfOtherMember() {
        fixture.addPass("P1", "U1", "001");
        fixture.addPass("P2", "U2", "001");

        List<Outcome<PassUsageResult>> outcomes = ConcurrentCalls.together(
                () -> markPassUsage.execute(command("RQ1", "U1", "001", "P1")),
                () -> markPassUsage.execute(command("RQ1", "U2", "001", "P2")));

        assertThat(outcomes).filteredOn(outcome -> outcome.error() == null).hasSize(1);
        assertThat(outcomes)
                .extracting(Outcome::error)
                .filteredOn(Objects::nonNull)
                .singleElement()
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(BillingErrorCode.BIL_KEY_CONFLICT));
        assertThat(fixture.count("pass_usage")).isOne();
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-11 E1·F-BIL-04 E1·NF-BIL-01 환불 접수와 겹치면 둘 가운데 하나만 되고, 못 한 쪽은 그 사유로 거절된다")
    void doesNotOverlapRefund() {
        fixture.addPaidPass("P1", "U1", "001", null);
        when(payments.requestRefund(any(), any(), any(), anyInt())).thenReturn(Optional.empty());

        List<Outcome<String>> outcomes = ConcurrentCalls.together(
                () -> markPassUsage.execute(command("RQ1", "U1", "001", "P1")).getStatus(),
                () -> refundPass.execute(RefundPassTest.command("K1", "P1")).getStatus());

        boolean isMarked = "MARKED".equals(outcomes.getFirst().value());
        boolean isRefunding = "CHECKING".equals(outcomes.getLast().value());
        assertThat(isMarked).isNotEqualTo(isRefunding);
        assertThat((isMarked ? outcomes.getLast() : outcomes.getFirst()).error())
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode())
                                .isEqualTo(
                                        isMarked
                                                ? BillingErrorCode.BIL_PASS_IN_USE
                                                : BillingErrorCode.BIL_PASS_REFUNDING));
        assertThat(fixture.count("pass_usage")).isEqualTo(isMarked ? 1 : 0);
        assertThat(fixture.count("pass_refund")).isEqualTo(isRefunding ? 1 : 0);
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("status", isMarked ? "ISSUED" : "REFUNDING");
    }
}
