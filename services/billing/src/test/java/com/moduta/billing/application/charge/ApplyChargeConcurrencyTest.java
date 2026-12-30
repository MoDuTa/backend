package com.moduta.billing.application.charge;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.charge.ApplyChargeTest.charge;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.application.pass.ConfirmPassUsage;
import com.moduta.billing.application.pass.ReleasePassUsage;
import com.moduta.billing.application.pass.dto.ConfirmPassUsageCommand;
import com.moduta.billing.application.pass.dto.ReleasePassUsageCommand;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 두 pod에 함께 온 대여 이벤트. 토픽이 달라 같은 대여의 이벤트도 함께 처리된다. */
@BillingTest
class ApplyChargeConcurrencyTest {

    @Autowired
    ApplyCharge applyCharge;

    @Autowired
    ConfirmPassUsage confirmPassUsage;

    @Autowired
    ReleasePassUsage releasePassUsage;

    @Autowired
    BillingFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @BeforeEach
    void addPass() {
        fixture.addPass("P1", "U1", "001");
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-17 1단계·E1 처음 청구받는 회원의 같은 확정이 함께 와도 미납은 하나이고 둘 다 결과를 답한다")
    void chargesOnce() {
        List<Outcome<Boolean>> outcomes = ConcurrentCalls.twice(() -> apply("R1"));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(fixture.count("arrears")).isOne();
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 1);
        assertThat(OutboxEvents.ofType(jdbc, "EV-BIL-01")).hasSize(2);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-17 1단계 한 회원의 다른 대여가 함께 확정돼도 미납 건수가 맞는다")
    void countsBoth() {
        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(() -> apply("R1"), () -> apply("R2"));

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(fixture.count("arrears")).isEqualTo(2);
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 2);
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("valid_use_count", 2);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-16·17 같은 대여의 대여 확정과 요금 확정이 함께 와도 한 번만 쓴 것으로 센다")
    void usesOnce() {
        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(() -> apply("R1"), () -> {
            confirmPassUsage.execute(confirmation());
            return true;
        });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "USED");
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("valid_use_count", 1);
    }

    @RepeatedTest(10)
    @DisplayName("F-BIL-15 E1·F-BIL-16 E1 같은 요청의 해제와 확정이 함께 오면 순서와 관계없이 확정이 이긴다")
    void confirmWins() {
        fixture.addUsage("001-R1", "P1", "U1", "001", "MARKED");

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> {
                    releasePassUsage.execute(ReleasePassUsageCommand.builder()
                            .tenantId("001")
                            .rentRequestId("001-R1")
                            .passId("P1")
                            .userId("U1")
                            .build());
                    return true;
                },
                () -> {
                    confirmPassUsage.execute(confirmation());
                    return true;
                });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(fixture.row("SELECT * FROM pass_usage")).containsEntry("status", "USED");
        assertThat(fixture.row("SELECT * FROM pass")).containsEntry("valid_use_count", 1);
    }

    private boolean apply(String rental) {
        applyCharge.execute(charge(rental, 1, 3_000).build());
        return true;
    }

    private static ConfirmPassUsageCommand confirmation() {
        return ConfirmPassUsageCommand.builder()
                .tenantId("001")
                .rentalId("001-R1")
                .rentRequestId("001-R1")
                .userId("U1")
                .passId("P1")
                .startedAt(START)
                .build();
    }
}
