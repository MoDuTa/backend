package com.moduta.settlement.application;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static com.moduta.settlement.SettlementTestConfig.item;
import static com.moduta.settlement.SettlementTestConfig.payment;
import static com.moduta.settlement.SettlementTestConfig.refund;
import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.common.persistence.testing.ConcurrentCalls;
import com.moduta.common.persistence.testing.ConcurrentCalls.Outcome;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.application.refund.ReflectRefund;
import com.moduta.settlement.application.refund.dto.ReflectRefundCommand;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 두 pod에 함께 온 결제와 환불. 토픽과 메시지 키가 달라 같은 달, 같은 항목의 이벤트도 함께 처리된다. */
@SettlementTest
class ReflectConcurrencyTest {

    @Autowired
    ReflectCollection reflectCollection;

    @Autowired
    ReflectRefund reflectRefund;

    @Autowired
    SettlementFixture fixture;

    @Autowired
    JdbcClient jdbc;

    @RepeatedTest(10)
    @DisplayName("F-SET-04 E1 같은 결제가 함께 와도 한 번만 더한다")
    void collectsOnce() {
        together(() -> collect(payment("PAY-1", "ITEM-1")), () -> collect(payment("PAY-1", "ITEM-1")));

        assertThat(fixture.month("001", DECEMBER)).containsEntry("collect_count", 1);
        assertThat(fixture.count("anomaly_case")).isZero();
    }

    @RepeatedTest(10)
    @DisplayName("F-SET-04 3단계 같은 달의 첫 결제 둘이 함께 와도 둘 다 더한다")
    void collectsBothIntoNewMonth() {
        together(() -> collect(payment("PAY-1", "ITEM-1")), () -> collect(payment("PAY-2", "ITEM-2")));

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("collect_count", 2)
                .containsEntry("revision", 2L);
    }

    @RepeatedTest(20)
    @DisplayName("D-SET-16 수납과 그 환불이 함께 와도 대기로 남지 않고 한 번 뺀다")
    void refundNeverStaysPending() {
        together(
                () -> collect(payment("PAY-1", "ITEM-1")),
                () -> refundOf(refund("REF-1", "PAY-1", "ITEM-1").build()));

        assertThat(fixture.count("pending_refund")).isZero();
        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("collect_count", 1)
                .containsEntry("refund_count", 1)
                .containsEntry("pending_refund_count", 0);
    }

    @RepeatedTest(20)
    @DisplayName("D-SET-22 항목이 여럿인 결제와 그 뒤쪽 항목의 환불이 함께 와도 서로 기다리다 멈추지 않는다")
    void manyItemsDoNotDeadlock() {
        ReflectCollectionCommand.Item[] items = {
            item("ITEM-1", 1_000, 1_000, 0), item("ITEM-2", 1_000, 1_000, 0), item("ITEM-3", 3_000, 2_100, 900)
        };

        together(
                () -> collect(payment("PAY-1", items).build()),
                () -> refundOf(refund("REF-1", "PAY-1", "ITEM-3").build()));

        assertThat(fixture.count("pending_refund")).isZero();
        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("collect_count", 3)
                .containsEntry("refund_count", 1);
    }

    @RepeatedTest(10)
    @DisplayName("F-SET-05 E1 합쳐서 원 금액을 넘는 환불 둘이 함께 오면 하나만 빼고 다른 하나는 격리한다")
    void refundsWithinLimit() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));

        together(() -> refundOf(large("REF-1")), () -> refundOf(large("REF-2")));

        assertThat(fixture.month("001", DECEMBER)).containsEntry("refund_count", 1);
        assertThat(fixture.row("SELECT * FROM anomaly_case")).containsEntry("reason", "OVER_LIMIT");
    }

    @RepeatedTest(10)
    @DisplayName("D-SET-15 같은 이상 건이 함께 와도 경보는 한 번이다")
    void alertsOnce() {
        ReflectCollectionCommand invalid =
                payment("PAY-1", item("ITEM-1", 3_000, 2_100, 0)).build();

        together(() -> collect(invalid), () -> collect(invalid));

        assertThat(fixture.row("SELECT * FROM anomaly_case")).containsEntry("seen_count", 2);
        assertThat(OutboxEvents.all(jdbc)).hasSize(1);
    }

    @RepeatedTest(20)
    @DisplayName("F-SET-04 E2 수납과 월 확정이 함께 오면 확정에 들어가거나, 확정하지 못하거나, 격리된다")
    void closesOrReflects() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));

        boolean isClosed = closeTogetherWith(() -> collect(payment("PAY-2", "ITEM-2")));

        assertThat(fixture.month("001", DECEMBER)).containsEntry("collect_count", isClosed ? 1 : 2);
    }

    @RepeatedTest(20)
    @DisplayName("F-SET-05 E3 환불과 월 확정이 함께 오면 확정하지 못하거나, 환불이 격리되고 원 수납의 누계도 그대로다")
    void closesOrRefunds() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));

        boolean isClosed = closeTogetherWith(
                () -> refundOf(refund("REF-1", "PAY-1", "ITEM-1").build()));

        assertThat(fixture.month("001", DECEMBER)).containsEntry("refund_count", isClosed ? 0 : 1);
        assertThat(fixture.row("SELECT * FROM collection_item"))
                .containsEntry("refunded_card_amount", isClosed ? 0 : 700);
    }

    @RepeatedTest(20)
    @DisplayName("D-SET-14 대기 환불과 월 확정이 함께 와도 확정한 달에 대기 환불이 남지 않는다")
    void closesOrWaits() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));

        boolean isClosed = closeTogetherWith(
                () -> refundOf(refund("REF-1", "PAY-2", "ITEM-2").build()));

        assertThat(fixture.month("001", DECEMBER)).containsEntry("pending_refund_count", isClosed ? 0 : 1);
        assertThat(fixture.count("pending_refund")).isEqualTo(isClosed ? 0 : 1);
    }

    /** 비교를 마친 월 확정과 함께 실행한다. 확정했으면 함께 온 건은 격리되고, 확정하지 못했으면 반영된다. */
    private boolean closeTogetherWith(Runnable reflection) {
        List<Outcome<Integer>> outcomes = ConcurrentCalls.together(
                () -> {
                    reflection.run();
                    return 0;
                },
                this::closeComparedMonth);

        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
        boolean isClosed = Integer.valueOf(1).equals(outcomes.get(1).value());
        assertThat(fixture.month("001", DECEMBER)).containsEntry("status", isClosed ? "CLOSED" : "OPEN");
        assertThat(jdbc.sql("SELECT reason FROM anomaly_case")
                        .query(String.class)
                        .list())
                .isEqualTo(isClosed ? List.of("CLOSED_MONTH") : List.of());
        return isClosed;
    }

    /** 합계가 한 건일 때 비교를 마친 월 확정(ERD 3.1의 조건을 건 갱신) */
    private int closeComparedMonth() {
        return jdbc.sql("""
                UPDATE monthly_settlement
                SET status = 'CLOSED', closed_at = now(), net_card_amount = 2100, net_mileage_amount = 900,
                    settlement_amount = 3000
                WHERE tenant_id = '001' AND settlement_month = '2026-12-01' AND status IN ('OPEN', 'HOLD')
                  AND revision = 1 AND pending_refund_count = 0
                """).update();
    }

    private static ReflectRefundCommand large(String refundId) {
        return refund(refundId, "PAY-1", "ITEM-1")
                .amount(2_000)
                .cardCancelAmount(1_500)
                .mileageRestoreAmount(500)
                .build();
    }

    private void collect(ReflectCollectionCommand payment) {
        reflectCollection.execute(payment);
    }

    private void refundOf(ReflectRefundCommand refund) {
        reflectRefund.execute(refund);
    }

    private static void together(Runnable first, Runnable second) {
        List<Outcome<Boolean>> outcomes = ConcurrentCalls.together(
                () -> {
                    first.run();
                    return true;
                },
                () -> {
                    second.run();
                    return true;
                });
        assertThat(outcomes).extracting(Outcome::error).containsOnlyNulls();
    }
}
