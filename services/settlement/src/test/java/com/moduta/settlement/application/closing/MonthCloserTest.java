package com.moduta.settlement.application.closing;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static com.moduta.settlement.SettlementTestConfig.payment;
import static com.moduta.settlement.SettlementTestConfig.refund;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.application.refund.ReflectRefund;
import com.moduta.settlement.application.refund.RefundRecorder;
import com.moduta.settlement.domain.collection.CollectionItemRepository;
import com.moduta.settlement.domain.monthly.MonthlySettlementRepository;
import com.moduta.settlement.domain.monthly.MonthlyTotals;
import com.moduta.settlement.domain.reconciliation.ReconciliationResultRepository;
import com.moduta.settlement.domain.refund.PendingRefundRepository;
import com.moduta.settlement.domain.refund.RefundItemRepository;
import com.moduta.settlement.fake.FakePayment;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/** 읽고 나서 저장하기 전에 다른 처리가 끼어드는 경우. 끼어드는 때를 정하려고 저장소가 읽은 바로 뒤에 실행한다. */
@SettlementTest
class MonthCloserTest {

    @Autowired
    FakePayment payment;

    @Autowired
    MissingRecordFiller filler;

    @Autowired
    MonthlySettlementRepository months;

    @Autowired
    PendingRefundRepository pendingRefunds;

    @Autowired
    CollectionItemRepository collections;

    @Autowired
    RefundItemRepository refunds;

    @Autowired
    ReflectRefund reflectRefund;

    @Autowired
    RefundRecorder refundRecorder;

    @Autowired
    ReconciliationResultRepository results;

    @Autowired
    DatabaseTime databaseTime;

    @Autowired
    TransactionTemplate transaction;

    @Autowired
    ReflectCollection reflectCollection;

    @Autowired
    SettlementFixture fixture;

    @Test
    @DisplayName("F-SET-03 4단계 비교한 뒤 새 수납이 들어오면 확정하지 않고 다음 날로 넘긴다")
    void defersWhenChanged() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));
        payment.hasPaid(payment("PAY-1", "ITEM-1"));

        closerInterruptedAfter(1, () -> reflectCollection.execute(payment("PAY-2", "ITEM-2")))
                .compare(target());

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "OPEN")
                .containsEntry("collect_count", 2);
        assertThat(fixture.row("SELECT * FROM reconciliation_result"))
                .containsEntry("outcome", "DEFERRED")
                .containsEntry("pay_collect_count", 1);
    }

    @Test
    @DisplayName("F-SET-03 5단계 비교한 뒤 다른 pod가 확정했으면 보류로 되돌리지 않고 기록도 남기지 않는다")
    void keepsMonthClosedByOther() {
        reflectCollection.execute(payment("PAY-1", "ITEM-1"));

        closerInterruptedAfter(1, () -> fixture.closeMonth("001", DECEMBER)).compare(target());

        assertThat(fixture.month("001", DECEMBER)).containsEntry("status", "CLOSED");
        assertThat(fixture.count("reconciliation_result")).isZero();
    }

    @Test
    @DisplayName("ERD 3.7 두 pod가 같은 빠진 수납을 찾은 뒤 함께 보류해도 채운 건수는 저장한 만큼만 센다")
    void countsFilledCollectionOnce() {
        hasDifferentTotals();
        CollectionItemRepository interrupted =
                spy(AopTestUtils.<CollectionItemRepository>getUltimateTargetObject(collections));
        doAnswer(interruptedAfter(1, this::compareInOtherPod)).when(interrupted).findAll(any());

        closer(filler(interrupted, refunds), months).compare(target());

        assertFilledOnceAndHeld();
    }

    @Test
    @DisplayName("ERD 3.7 두 pod가 같은 빠진 환불을 찾은 뒤 함께 보류해도 채운 건수는 저장한 만큼만 센다")
    void countsFilledRefundOnce() {
        hasDifferentTotals();
        RefundItemRepository interrupted = spy(AopTestUtils.<RefundItemRepository>getUltimateTargetObject(refunds));
        doAnswer(interruptedAfter(1, this::compareInOtherPod)).when(interrupted).findAllWithPending(any());

        closer(filler(collections, interrupted), months).compare(target());

        assertFilledOnceAndHeld();
    }

    @Test
    @DisplayName("ERD 3.7 채운 뒤 다른 pod가 먼저 확정해도 채운 건수는 그 기록에 더한다")
    void keepsFilledCountOfClosedMonth() {
        months.createIfAbsent("001", DECEMBER);
        payment.hasPaid(payment("PAY-1", "ITEM-1"));

        closerInterruptedAfter(2, this::compareInOtherPod).compare(target());

        assertThat(fixture.month("001", DECEMBER)).containsEntry("status", "CLOSED");
        assertThat(fixture.row("SELECT * FROM reconciliation_result"))
                .containsEntry("outcome", "CLOSED")
                .containsEntry("pay_collect_count", 1)
                .containsEntry("filled_collect_count", 1);
    }

    /** 채워도 합계가 달라 보류되는 달 */
    private void hasDifferentTotals() {
        months.createIfAbsent("001", DECEMBER);
        payment.hasPaid(payment("PAY-1", "ITEM-1"));
        payment.hasRefunded(refund("REF-1", "PAY-1", "ITEM-1").build());
        payment.answersTotals("001", new MonthlyTotals(9, 9, 9, 0, 0, 0, 0, 0));
    }

    private void compareInOtherPod() {
        closer(filler, months).compare(target());
    }

    private void assertFilledOnceAndHeld() {
        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "HOLD")
                .containsEntry("collect_count", 1)
                .containsEntry("refund_count", 1);
        assertThat(fixture.row("SELECT * FROM reconciliation_result"))
                .containsEntry("compare_count", 2)
                .containsEntry("filled_collect_count", 1)
                .containsEntry("filled_refund_count", 1);
    }

    private static ClosingTarget target() {
        return new ClosingTarget("001", DECEMBER, LocalDate.of(2027, 1, 1));
    }

    /** 월 정산을 이만큼 읽은 바로 뒤에 다른 처리를 한 번 실행한다. */
    private MonthCloser closerInterruptedAfter(int reads, Runnable other) {
        MonthlySettlementRepository interrupted =
                spy(AopTestUtils.<MonthlySettlementRepository>getUltimateTargetObject(months));
        doAnswer(interruptedAfter(reads, other)).when(interrupted).find(any(), any());
        return closer(filler, interrupted);
    }

    private static Answer<Object> interruptedAfter(int reads, Runnable other) {
        AtomicInteger left = new AtomicInteger(reads);
        return call -> {
            Object read = call.callRealMethod();
            if (left.decrementAndGet() == 0) {
                other.run();
            }
            return read;
        };
    }

    private MonthCloser closer(MissingRecordFiller filler, MonthlySettlementRepository months) {
        return new MonthCloser(payment, filler, months, pendingRefunds, results, databaseTime, transaction);
    }

    private MissingRecordFiller filler(CollectionItemRepository collections, RefundItemRepository refunds) {
        return new MissingRecordFiller(
                payment,
                reflectCollection,
                reflectRefund,
                refundRecorder,
                collections,
                refunds,
                pendingRefunds,
                transaction);
    }
}
