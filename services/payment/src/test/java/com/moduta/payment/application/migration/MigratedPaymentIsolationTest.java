package com.moduta.payment.application.migration;

import static com.moduta.payment.TransactionRows.split;
import static com.moduta.payment.application.migration.MigratedPaymentCommands.refunded;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.core.error.BusinessException;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.TransactionRows;
import com.moduta.payment.application.payment.CancelPayment;
import com.moduta.payment.application.payment.GetMyPayment;
import com.moduta.payment.application.payment.ListPaymentStatuses;
import com.moduta.payment.application.payment.ListTenantPayments;
import com.moduta.payment.application.payment.dto.ListTenantPaymentsCommand;
import com.moduta.payment.application.payment.dto.PaymentStatusResult;
import com.moduta.payment.application.payment.dto.TenantPaymentResult;
import com.moduta.payment.application.reconciliation.GetDailyRefundSummary;
import com.moduta.payment.application.reconciliation.GetMonthlySummary;
import com.moduta.payment.application.reconciliation.ListDailyRefunds;
import com.moduta.payment.application.reconciliation.ListMonthlyRecords;
import com.moduta.payment.application.reconciliation.ListMonthlyTenants;
import com.moduta.payment.application.reconciliation.dto.DailyRefundResult;
import com.moduta.payment.application.reconciliation.dto.ListDailyRefundsCommand;
import com.moduta.payment.application.reconciliation.dto.ListMonthlyRecordsCommand;
import com.moduta.payment.application.reconciliation.dto.MonthlyRecordResult;
import com.moduta.payment.application.reconciliation.dto.MonthlySummaryResult;
import com.moduta.payment.application.reconciliation.dto.RecordType;
import com.moduta.payment.application.refund.ListTenantRefunds;
import com.moduta.payment.application.refund.RefundPayment;
import com.moduta.payment.application.refund.dto.ListTenantRefundsCommand;
import com.moduta.payment.application.refund.dto.RefundPaymentCommand;
import com.moduta.payment.application.refund.dto.TenantRefundResult;
import com.moduta.payment.domain.PaymentErrorCode;
import java.util.List;
import java.util.Objects;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * R-PAY-07 기존 서비스 결제는 내 결제·환불 내역에만 나온다.
 *
 * <p>같은 날에 모두타 결제 P1(3,000원)과 그 환불 F1(1,000원), 환불한 기존 서비스 결제가 한 건씩 있다. 지자체 002에는 기존 서비스 결제뿐이다.
 */
@PaymentTest
class MigratedPaymentIsolationTest {

    private static final String DATE = "2026-12-02";
    private static final String MONTH = "2026-12";

    @Autowired
    SaveMigratedPayment saveMigratedPayment;

    @Autowired
    ListTenantPayments listTenantPayments;

    @Autowired
    ListTenantRefunds listTenantRefunds;

    @Autowired
    GetMyPayment getMyPayment;

    @Autowired
    CancelPayment cancelPayment;

    @Autowired
    ListPaymentStatuses listPaymentStatuses;

    @Autowired
    RefundPayment refundPayment;

    @Autowired
    ListMonthlyTenants listMonthlyTenants;

    @Autowired
    GetMonthlySummary getMonthlySummary;

    @Autowired
    ListMonthlyRecords listMonthlyRecords;

    @Autowired
    GetDailyRefundSummary getDailyRefundSummary;

    @Autowired
    ListDailyRefunds listDailyRefunds;

    @Autowired
    PaymentFixture fixture;

    @Autowired
    JdbcClient jdbc;

    String migratedId = "";

    @BeforeEach
    void setUp() {
        TransactionRows rows = new TransactionRows(jdbc);
        rows.addSucceeded("P1", "001", DATE + "T10:01:00+09:00", split(2000, 1000));
        rows.addCompletedRefund("F1", "P1", DATE + "T11:00:00+09:00", split(700, 300));
        migratedId = save("R1", "001");
        save("R2", "002");
    }

    @Test
    @DisplayName("R-PAY-07 관리자의 결제 목록과 환불 목록에 나오지 않는다")
    void hidesFromAdmin() {
        assertThat(listTenantPayments
                        .execute(ListTenantPaymentsCommand.builder()
                                .tenantId("001")
                                .from(DATE)
                                .to(DATE)
                                .size(20)
                                .build())
                        .items())
                .extracting(TenantPaymentResult::getPaymentId)
                .containsExactly("P1");
        assertThat(listTenantRefunds
                        .execute(ListTenantRefundsCommand.builder()
                                .tenantId("001")
                                .from(DATE)
                                .to(DATE)
                                .size(20)
                                .build())
                        .items())
                .extracting(TenantRefundResult::getRefundId)
                .containsExactly("F1");
    }

    @Test
    @DisplayName("R-PAY-07 결제 상태로 조회하면 없는 결제이고 취소하거나 환불할 수 없다")
    void isNotPayment() {
        rejected(() -> getMyPayment.execute(migratedId, "U1"));
        rejected(() -> cancelPayment.execute(migratedId, "U1"));
        rejected(() -> refundPayment.execute(RefundPaymentCommand.builder()
                .refundReasonId("R1")
                .paymentId(migratedId)
                .paymentItemId("P1-1")
                .amount(1000)
                .build()));
        assertThat(listPaymentStatuses.execute(List.of(migratedId)))
                .singleElement()
                .extracting(PaymentStatusResult::isFound)
                .isEqualTo(false);
        assertThat(fixture.count("refund")).isOne();
    }

    @Test
    @DisplayName("R-PAY-07 월 대사 자료에 들어가지 않고, 기존 서비스 결제만 있는 지자체는 대사 대상이 아니다")
    void leavesOutOfMonthlyReconciliation() {
        assertThat(listMonthlyTenants.execute(MONTH).getTenantIds()).containsExactly("001");
        MonthlySummaryResult summary = getMonthlySummary.execute("001", MONTH);
        assertThat(summary.getPaymentItemCount()).isOne();
        assertThat(summary.getItemAmountTotal()).isEqualTo(3000);
        assertThat(summary.getRefundCount()).isOne();
        assertThat(summary.getRefundAmountTotal()).isEqualTo(1000);
        assertThat(records(RecordType.PAYMENT_ITEM)).hasSize(1);
        assertThat(records(RecordType.REFUND)).hasSize(1);
        assertThat(getMonthlySummary.execute("002", MONTH).getPaymentItemCount())
                .isZero();
    }

    @Test
    @DisplayName("R-PAY-07 마일리지의 하루 환불 대조 자료에 들어가지 않는다")
    void leavesOutOfDailyRefunds() {
        assertThat(getDailyRefundSummary.execute("001", DATE).getRefundCount()).isOne();
        assertThat(getDailyRefundSummary.execute("002", DATE).getRefundCount()).isZero();
        assertThat(listDailyRefunds
                        .execute(ListDailyRefundsCommand.builder()
                                .tenantId("001")
                                .date(DATE)
                                .size(20)
                                .build())
                        .items())
                .extracting(DailyRefundResult::getRefundId)
                .containsExactly("F1");
    }

    private String save(String requestId, String tenantId) {
        return Objects.requireNonNull(saveMigratedPayment
                        .execute(refunded(requestId, DATE + "T09:00:00+09:00", DATE)
                                .tenantId(tenantId)
                                .build())
                        .saved())
                .getPaymentId();
    }

    private List<MonthlyRecordResult> records(RecordType type) {
        return listMonthlyRecords
                .execute(ListMonthlyRecordsCommand.builder()
                        .tenantId("001")
                        .month(MONTH)
                        .recordType(type)
                        .size(20)
                        .build())
                .items();
    }

    private static void rejected(ThrowingCallable call) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(call)
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_PAYMENT_NOT_FOUND));
    }
}
