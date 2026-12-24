package com.moduta.billing.application.pass;

import static com.moduta.billing.application.pass.MarkPassUsageTest.command;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.dto.PassUsageResult;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 두 pod에 함께 온 요청. */
@BillingTest
class MarkPassUsageConcurrencyTest {

    @Autowired
    MarkPassUsage markPassUsage;

    @Autowired
    BillingFixture fixture;

    @Autowired
    TransactionTemplate transaction;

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
    @DisplayName("F-BIL-11 E1 NF-BIL-01 회원 행을 잡은 환불 접수와 겹치면 둘 가운데 하나만 된다")
    void doesNotOverlapRefund() {
        fixture.addPass("P1", "U1", "001");
        fixture.jdbc().sql("INSERT INTO member (user_id) VALUES ('U1')").update();

        // 환불 접수(F-BIL-04)와 같은 순서: 회원 행을 잡고, 사용 표시가 없을 때만 환불 중으로 바꾼다
        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> markPassUsage
                        .execute(command("RQ1", "U1", "001", "P1"))
                        .getStatus()
                        .equals("MARKED"),
                () -> transaction.execute(status -> {
                    fixture.row("SELECT * FROM member WHERE user_id = 'U1' FOR UPDATE");
                    return fixture.jdbc().sql("""
                            UPDATE pass SET status = 'REFUNDING'
                            WHERE pass_id = 'P1' AND NOT EXISTS (SELECT 1 FROM pass_usage WHERE status = 'MARKED')
                            """).update() == 1;
                }));

        assertThat(outcomes.getLast().error()).isNull();
        if (outcomes.getFirst().error() != null) {
            assertThat(outcomes.getFirst().error())
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(BillingErrorCode.BIL_PASS_REFUNDING));
        }
        boolean isMarked = Boolean.TRUE.equals(outcomes.getFirst().value());
        boolean isRefunding = Boolean.TRUE.equals(outcomes.getLast().value());
        assertThat(isMarked).isNotEqualTo(isRefunding);
        assertThat(fixture.count("pass_usage")).isEqualTo(isMarked ? 1 : 0);
    }
}
