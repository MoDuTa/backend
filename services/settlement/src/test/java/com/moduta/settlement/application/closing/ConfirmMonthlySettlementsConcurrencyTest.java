package com.moduta.settlement.application.closing;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static com.moduta.settlement.SettlementTestConfig.item;
import static com.moduta.settlement.SettlementTestConfig.payment;
import static com.moduta.settlement.SettlementTestConfig.refund;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.application.refund.ReflectRefund;
import com.moduta.settlement.fake.FakePayment;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 잠금이 풀려 두 pod가 함께 확정하거나, 확정이 채우는 사이 이벤트가 오는 경우 */
@SettlementTest
class ConfirmMonthlySettlementsConcurrencyTest {

    @Autowired
    ConfirmMonthlySettlements confirm;

    @Autowired
    ReflectCollection reflectCollection;

    @Autowired
    ReflectRefund reflectRefund;

    @Autowired
    FakePayment payment;

    @Autowired
    SettlementFixture fixture;

    @Autowired
    MovableClock clock;

    @Autowired
    JdbcClient jdbc;

    @RepeatedTest(10)
    @DisplayName("D-SET-11 두 pod가 함께 돌아도 한 번 채우고 한 번 확정하고, 확정하지 못한 달은 한 번 알린다")
    void runsTogether() {
        payment.hasPaid(payment("PAY-1", "ITEM-1"));
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        payment.hasPaid(payment("PAY-2", "ITEM-2"));
        payment.hasRefunded(refund("REF-1", "PAY-2", "ITEM-2").build());
        reflectCollection.execute(payment("PAY-3", item("ITEM-3", 3_000, 2_100, 900))
                .tenantId("002")
                .build());
        fixture.holdMonth("002", DECEMBER);
        jdbc.sql("UPDATE monthly_settlement SET hold_started_at = '2027-01-01T02:00:00+09:00' WHERE tenant_id = '002'")
                .update();
        clock.moveTo(ZonedDateTime.parse("2027-01-08T02:00:00+09:00"));

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.twice(() -> {
            confirm.execute();
            return true;
        });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "CLOSED")
                .containsEntry("settlement_amount", 5_000L);
        assertThat(fixture.row("SELECT * FROM reconciliation_result WHERE tenant_id = '001'"))
                .containsEntry("outcome", "CLOSED")
                .containsEntry("filled_collect_count", 1)
                .containsEntry("filled_refund_count", 1);
        assertThat(fixture.month("002", DECEMBER)).containsEntry("status", "HOLD");
        assertThat(fixture.count("monthly_tenant_list WHERE saved_at IS NOT NULL"))
                .isEqualTo(2);
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
        assertThat(fixture.count("anomaly_case")).isZero();
    }

    @RepeatedTest(20)
    @DisplayName("D-SET-16 채우는 사이 같은 수납과 환불의 이벤트가 와도 한 번만 더하고 대기로 남기지 않는다")
    void fillsTogetherWithEvents() {
        clock.moveTo(ZonedDateTime.parse("2027-01-01T02:00:00+09:00"));
        payment.hasPaid(payment("PAY-1", "ITEM-1"));
        payment.hasRefunded(refund("REF-1", "PAY-1", "ITEM-1").build());

        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> {
                    confirm.execute();
                    return true;
                },
                () -> {
                    reflectRefund.execute(refund("REF-1", "PAY-1", "ITEM-1").build());
                    reflectCollection.execute(payment("PAY-1", "ITEM-1"));
                    return true;
                });

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        assertThat(fixture.count("pending_refund")).isZero();
        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("collect_count", 1)
                .containsEntry("refund_count", 1);
        assertThat(fixture.count("anomaly_case")).isZero();
    }
}
