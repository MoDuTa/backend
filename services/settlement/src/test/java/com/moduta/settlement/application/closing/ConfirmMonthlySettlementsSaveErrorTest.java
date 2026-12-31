package com.moduta.settlement.application.closing;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static com.moduta.settlement.SettlementTestConfig.PAID_AT;
import static com.moduta.settlement.SettlementTestConfig.item;
import static com.moduta.settlement.SettlementTestConfig.payment;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import com.moduta.settlement.application.collection.ReflectCollection;
import com.moduta.settlement.application.collection.dto.ReflectCollectionCommand;
import com.moduta.settlement.domain.monthly.MonthlySettlementRepository;
import com.moduta.settlement.domain.monthly.MonthlyTenantListRepository;
import com.moduta.settlement.domain.reconciliation.ReconciliationResultRepository;
import com.moduta.settlement.domain.refund.PendingRefundRepository;
import com.moduta.settlement.fake.FakePayment;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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
    MonthlyTenantListRepository tenantLists;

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
    private MonthlyTenantListRepository brokenLists;
    private ConfirmMonthlySettlements confirm;

    @BeforeEach
    void prepare() {
        clock.moveTo(ZonedDateTime.parse("2027-01-01T02:00:00+09:00"));
        broken = spy(AopTestUtils.<MonthlySettlementRepository>getUltimateTargetObject(months));
        brokenLists = spy(AopTestUtils.<MonthlyTenantListRepository>getUltimateTargetObject(tenantLists));
        MonthCloser closer =
                new MonthCloser(payment, filler, broken, pendingRefunds, results, databaseTime, transaction);
        confirm = new ConfirmMonthlySettlements(
                payment, closer, alerter, broken, brokenLists, databaseTime, Duration.ofMillis(1));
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

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-01", "2026-11-01", "2026-08-01"})
    @DisplayName("F-SET-03 E3 월말에 월 정산을 만들지 못했으면 나머지를 모두 확정했고 오래된 달이어도 다음 달 1일에 다시 찾는다")
    void findsTenantAgainNextMonth(LocalDate month) {
        OffsetDateTime paidAt = month.atTime(12, 0).atOffset(ZoneOffset.ofHours(9));
        clock.moveTo(ZonedDateTime.parse("2027-01-31T02:00:00+09:00"));
        payment.hasPaid(paymentOf("001", paidAt));
        payment.hasPaid(paymentOf("002", paidAt));
        reflectCollection.execute(paymentOf("002", paidAt));
        doThrow(new DataAccessResourceFailureException("시험"))
                .doCallRealMethod()
                .when(broken)
                .createIfAbsent("001", month);

        confirm.execute();

        assertThat(fixture.count("monthly_settlement")).isEqualTo(1);
        assertThat(fixture.month("002", month)).containsEntry("status", "CLOSED");

        clock.moveTo(ZonedDateTime.parse("2027-02-01T02:00:00+09:00"));
        confirm.execute();

        assertThat(fixture.month("001", month)).containsEntry("status", "CLOSED");
    }

    @ParameterizedTest
    @CsvSource({
        "2026-12-01, 2027-02-01T02:00:00+09:00",
        "2026-11-01, 2027-02-01T02:00:00+09:00",
        "2026-11-01, 2027-06-01T02:00:00+09:00"
    })
    @DisplayName("F-SET-03 E3 월 정산이 하나도 없는 달에서 월말에 만들지 못했어도 달이 바뀐 뒤에 다시 찾는다")
    void findsOnlyTenantAgainNextMonth(LocalDate month, String nextRunAt) {
        clock.moveTo(ZonedDateTime.parse("2027-01-31T02:00:00+09:00"));
        payment.hasPaid(paymentOf("001", month.atTime(12, 0).atOffset(ZoneOffset.ofHours(9))));
        doThrow(new DataAccessResourceFailureException("시험"))
                .doCallRealMethod()
                .when(broken)
                .createIfAbsent("001", month);
        confirm.execute();
        assertThat(fixture.count("monthly_settlement")).isZero();

        clock.moveTo(ZonedDateTime.parse(nextRunAt));
        confirm.execute();

        assertThat(fixture.month("001", month)).containsEntry("status", "CLOSED");
    }

    @Test
    @DisplayName("F-SET-03 E3 확인할 달을 남기지 못한 날에도 집계 중인 달은 확정하고, 남기지 못한 달은 다음 날 확인한다")
    void addsMonthsNextDay() {
        payment.hasPaid(paymentOf("001"));
        reflectCollection.execute(paymentOf("001"));
        payment.hasPaid(paymentOf("002", PAID_AT.minusMonths(1)));
        doThrow(new DataAccessResourceFailureException("시험"))
                .doCallRealMethod()
                .when(brokenLists)
                .addMonthsUntil(any());

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER)).containsEntry("status", "CLOSED");
        assertThat(fixture.count("monthly_settlement")).isEqualTo(1);

        clock.advance(Duration.ofDays(1));
        confirm.execute();

        assertThat(fixture.month("002", DECEMBER.minusMonths(1))).containsEntry("status", "CLOSED");
    }

    @Test
    @DisplayName("F-SET-03 E3 지자체 목록을 모두 저장했다고 남기지 못해도 확정하고 다음 날 목록을 다시 본다")
    void listsAgainWithoutMark() {
        payment.hasPaid(paymentOf("001"));
        doThrow(new DataAccessResourceFailureException("시험"))
                .doCallRealMethod()
                .when(brokenLists)
                .markSaved(eq(DECEMBER), any());

        confirm.execute();

        assertThat(fixture.month("001", DECEMBER)).containsEntry("status", "CLOSED");
        assertThat(tenantLists.isSaved(DECEMBER)).isFalse();

        clock.advance(Duration.ofDays(1));
        confirm.execute();

        assertThat(payment.countCalls("tenants 2026-12-01")).isEqualTo(2);
        assertThat(tenantLists.isSaved(DECEMBER)).isTrue();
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
        return paymentOf(tenantId, PAID_AT);
    }

    private static ReflectCollectionCommand paymentOf(String tenantId, OffsetDateTime paidAt) {
        return payment("PAY-" + tenantId, item("ITEM-" + tenantId, 3_000, 2_100, 900))
                .tenantId(tenantId)
                .closedAt(paidAt)
                .build();
    }
}
