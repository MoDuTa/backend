package com.moduta.settlement.application.closing;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static com.moduta.settlement.SettlementTestConfig.item;
import static com.moduta.settlement.SettlementTestConfig.payment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.domain.monthly.MonthlySettlementRepository;
import com.moduta.settlement.domain.reconciliation.ReconciliationResultRepository;
import com.moduta.settlement.domain.refund.PendingRefundRepository;
import com.moduta.settlement.fake.FakePayment;
import java.time.Duration;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

/** 한 지자체를 저장하다 한 번 실패하고 다음 날은 되는 경우(F-SET-03 E3). 저장소만 바꾼 확정 기능을 만들어 쓴다. */
@SettlementTest
class ConfirmMonthlySettlementsSaveErrorTest {

    @Autowired
    FakePayment payment;

    @Autowired
    MissingRecordFiller filler;

    @Autowired
    OverdueAlerter alerter;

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

    @Autowired
    MovableClock clock;

    private MonthlySettlementRepository broken;
    private ConfirmMonthlySettlements confirm;

    @BeforeEach
    void prepare() {
        clock.moveTo(ZonedDateTime.parse("2027-01-01T02:00:00+09:00"));
        broken = spy(AopTestUtils.<MonthlySettlementRepository>getUltimateTargetObject(months));
        MonthCloser closer =
                new MonthCloser(payment, filler, broken, pendingRefunds, results, databaseTime, transaction);
        confirm = new ConfirmMonthlySettlements(payment, closer, alerter, broken, databaseTime, Duration.ofMillis(1));
    }

    @Test
    @DisplayName("F-SET-03 E3 1단계에서 월 정산을 만들지 못한 지자체만 빠지고 다음 날 지자체 목록에서 다시 찾는다")
    void findsTenantAgain() {
        payment.hasPaid(paymentOf("001"));
        payment.hasPaid(paymentOf("002"));
        doThrow(new DataAccessResourceFailureException("시험"))
                .doCallRealMethod()
                .when(broken)
                .createIfAbsent("001", DECEMBER);

        confirm.execute();

        assertThat(fixture.count("monthly_settlement")).isEqualTo(1);
        assertThat(fixture.month("002", DECEMBER)).containsEntry("status", "CLOSED");

        clock.advance(Duration.ofDays(1));
        confirm.execute();

        assertThat(fixture.month("001", DECEMBER)).containsEntry("status", "CLOSED");
    }

    @Test
    @DisplayName("F-SET-03 E3 월말에 월 정산을 만들지 못했고 나머지를 모두 확정했어도 다음 달 1일에 다시 찾는다")
    void findsTenantAgainNextMonth() {
        clock.moveTo(ZonedDateTime.parse("2027-01-31T02:00:00+09:00"));
        payment.hasPaid(paymentOf("001"));
        payment.hasPaid(paymentOf("002"));
        doThrow(new DataAccessResourceFailureException("시험"))
                .doCallRealMethod()
                .when(broken)
                .createIfAbsent("001", DECEMBER);

        confirm.execute();

        assertThat(fixture.count("monthly_settlement")).isEqualTo(1);
        assertThat(fixture.month("002", DECEMBER)).containsEntry("status", "CLOSED");

        clock.moveTo(ZonedDateTime.parse("2027-02-01T02:00:00+09:00"));
        confirm.execute();

        assertThat(fixture.month("001", DECEMBER)).containsEntry("status", "CLOSED");
    }

    @Test
    @DisplayName("F-SET-03 E3 4단계에서 확정을 저장하지 못한 지자체는 집계 중으로 두고 다음 날 확정한다")
    void closesNextDay() {
        for (String tenantId : new String[] {"001", "002"}) {
            payment.hasPaid(paymentOf(tenantId));
            reflectCollection.execute(paymentOf(tenantId));
        }
        doThrow(new DataAccessResourceFailureException("시험"))
                .doCallRealMethod()
                .when(broken)
                .closeIfUnchanged(
                        argThat(month -> month != null && month.tenantId().equals("001")), any());

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("status", "OPEN")
                .containsEntry("last_compared_at", null);
        assertThat(fixture.month("002", DECEMBER)).containsEntry("status", "CLOSED");

        clock.advance(Duration.ofDays(1));
        confirm.execute();

        assertThat(fixture.month("001", DECEMBER)).containsEntry("status", "CLOSED");
    }

    private static ReflectCollectionCommand paymentOf(String tenantId) {
        return payment("PAY-" + tenantId, item("ITEM-" + tenantId, 3_000, 2_100, 900))
                .tenantId(tenantId)
                .build();
    }
}
