package com.moduta.settlement.application.closing;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static com.moduta.settlement.SettlementTestConfig.payment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.spy;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.domain.monthly.MonthlySettlementRepository;
import com.moduta.settlement.domain.reconciliation.ReconciliationResultRepository;
import com.moduta.settlement.domain.refund.PendingRefundRepository;
import com.moduta.settlement.fake.FakePayment;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/** 비교를 마치고 저장하기 직전에 다른 처리가 끼어드는 경우. 끼어드는 때를 정하려고 월 정산을 읽은 바로 뒤에 실행한다. */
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

        closerInterruptedBy(() -> reflectCollection.execute(payment("PAY-2", "ITEM-2")))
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

        closerInterruptedBy(() -> fixture.closeMonth("001", DECEMBER)).compare(target());

        assertThat(fixture.month("001", DECEMBER)).containsEntry("status", "CLOSED");
        assertThat(fixture.count("reconciliation_result")).isZero();
    }

    private static ClosingTarget target() {
        return new ClosingTarget("001", DECEMBER, LocalDate.of(2027, 1, 1));
    }

    /** 월 정산을 처음 읽은 바로 뒤에 다른 처리를 한 번 실행한다. */
    private MonthCloser closerInterruptedBy(Runnable other) {
        AtomicBoolean isInterrupted = new AtomicBoolean();
        MonthlySettlementRepository interrupted =
                spy(AopTestUtils.<MonthlySettlementRepository>getUltimateTargetObject(months));
        doAnswer(call -> {
                    Object read = call.callRealMethod();
                    if (isInterrupted.compareAndSet(false, true)) {
                        other.run();
                    }
                    return read;
                })
                .when(interrupted)
                .find(any(), any());
        return new MonthCloser(payment, filler, interrupted, pendingRefunds, results, databaseTime, transaction);
    }
}
