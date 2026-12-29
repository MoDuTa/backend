package com.moduta.payment.application.reconciliation;

import static com.moduta.payment.PaymentTestConfig.approval;
import static com.moduta.payment.TransactionRows.split;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.TransactionRows;
import com.moduta.payment.application.payment.RequestPaymentApproval;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.MileageHoldResult;
import com.moduta.payment.application.port.MileagePort;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.application.reconciliation.dto.DailyRefundResult;
import com.moduta.payment.application.reconciliation.dto.DailyRefundSummaryResult;
import com.moduta.payment.application.reconciliation.dto.ListDailyRefundsCommand;
import com.moduta.payment.application.reconciliation.dto.ListMonthlyRecordsCommand;
import com.moduta.payment.application.reconciliation.dto.MonthlyRecordResult;
import com.moduta.payment.application.reconciliation.dto.MonthlySummaryResult;
import com.moduta.payment.application.reconciliation.dto.RecordType;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.MockCard;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ToIntFunction;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;

/** F-PAY-09 월 대사·환불 대조 자료 제공. */
@PaymentTest
class ReconciliationTest {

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
    RequestPaymentApproval requestPaymentApproval;

    @Autowired
    MileagePort mileage;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    PaymentFixture fixture;

    @Autowired
    JdbcClient jdbc;

    TransactionRows rows;

    @BeforeEach
    void setUp() {
        rows = new TransactionRows(jdbc);
    }

    @Test
    @DisplayName("F-PAY-09 거래가 있는 지자체 성공한 결제나 완료된 환불이 있는 지자체를 번호 순서로 한 번씩 답한다")
    void listsTenants() {
        rows.addSucceeded("P2", "002", "2026-12-10T10:00:00+09:00", split(1000, 0));
        rows.addSucceeded("P1", "001", "2026-12-10T10:00:00+09:00", split(1000, 0));
        rows.addCompletedRefund("R1", "P1", "2026-12-11T10:00:00+09:00", split(1000, 0));
        // 12월에는 환불만 있다
        rows.addSucceeded("P3", "003", "2026-11-30T10:00:00+09:00", split(1000, 0));
        rows.addCompletedRefund("R3", "P3", "2026-12-01T00:00:00+09:00", split(1000, 0));
        // 12월에 끝난 성공 결제도 완료된 환불도 없다
        rows.addSucceeded("P4", "004", "2027-01-01T00:00:00+09:00", split(1000, 0));
        addUnsettled("005");

        assertThat(listMonthlyTenants.execute("2026-12").getMonth()).isEqualTo("2026-12");
        assertThat(listMonthlyTenants.execute("2026-12").getTenantIds()).containsExactly("001", "002", "003");
        assertThat(listMonthlyTenants.execute("2027-02").getTenantIds()).isEmpty();
    }

    @Test
    @DisplayName("F-PAY-09 월 합계 성공한 결제의 항목과 완료된 환불만 센다. 다른 지자체와 이상 취소는 넣지 않는다")
    void sumsMonth() {
        rows.addSucceeded("P1", "001", "2026-12-01T10:00:00+09:00", split(2100, 900));
        rows.addSucceeded("P2", "001", "2026-12-02T10:00:00+09:00", split(3000, 0), split(0, 1000));
        rows.addCompletedRefund("R1", "P1", "2026-12-05T09:00:03+09:00", split(700, 300));
        rows.addCompletedRefund("R2", "P2", "2026-12-06T09:00:03+09:00", split(500, 0));
        rows.addSucceeded("다른 지자체", "002", "2026-12-01T10:00:00+09:00", split(7000, 0));
        rows.addCompletedRefund("다른 지자체 환불", "다른 지자체", "2026-12-05T09:00:03+09:00", split(7000, 0));
        addUnsettled("001");

        MonthlySummaryResult summary = getMonthlySummary.execute("001", "2026-12");

        assertThat(summary.getTenantId()).isEqualTo("001");
        assertThat(summary.getMonth()).isEqualTo("2026-12");
        assertThat(summary.getPaymentItemCount()).isEqualTo(3);
        assertThat(summary.getItemAmountTotal()).isEqualTo(7000);
        assertThat(summary.getCardAmountTotal()).isEqualTo(5100);
        assertThat(summary.getMileageAmountTotal()).isEqualTo(1900);
        assertThat(summary.getRefundCount()).isEqualTo(2);
        assertThat(summary.getRefundAmountTotal()).isEqualTo(1500);
        assertThat(summary.getCardCancelAmountTotal()).isEqualTo(1200);
        assertThat(summary.getMileageRestoreAmountTotal()).isEqualTo(300);
    }

    @Test
    @DisplayName("API-PAY-11·13 거래가 없으면 오류가 아니라 0으로 답하고, 목록은 비어 있다")
    void answersZero() {
        assertThat(getMonthlySummary.execute("001", "2026-12"))
                .usingRecursiveComparison()
                .isEqualTo(MonthlySummaryResult.builder()
                        .tenantId("001")
                        .month("2026-12")
                        .build());
        assertThat(getDailyRefundSummary.execute("001", "2026-12-18"))
                .usingRecursiveComparison()
                .isEqualTo(DailyRefundSummaryResult.builder()
                        .tenantId("001")
                        .date("2026-12-18")
                        .build());
        for (RecordType type : RecordType.values()) {
            assertThat(records("001", "2026-12", type)).isEmpty();
        }
        assertThat(dailyRefunds("001", "2026-12-18")).isEmpty();
    }

    @Test
    @DisplayName("API-PAY-11 합계가 정수 범위를 넘어도 그대로 답한다")
    void sumsBeyondInteger() {
        rows.addSucceeded("P1", "001", "2026-12-01T10:00:00+09:00", split(2_000_000_000, 0));
        rows.addSucceeded("P2", "001", "2026-12-01T10:00:00+09:00", split(2_000_000_000, 0));

        assertThat(getMonthlySummary.execute("001", "2026-12").getItemAmountTotal())
                .isEqualTo(4_000_000_000L);
    }

    @Test
    @DisplayName("D-PAY-03 결제는 종료 시각, 환불은 완료 시각의 한국 날짜가 속한 달에만 들어간다")
    void splitsByKoreanMonth() {
        rows.addSucceeded("11월 끝", "001", "2026-11-30T23:59:59.999999+09:00", split(1000, 0));
        rows.addSucceeded("12월 처음", "001", "2026-12-01T00:00:00+09:00", split(1000, 0));
        rows.addSucceeded("12월 끝", "001", "2026-12-31T23:59:59.999999+09:00", split(1000, 0));
        rows.addSucceeded("1월 처음", "001", "2027-01-01T00:00:00+09:00", split(1000, 0));
        // 12월 31일 23시 59분 58초에 접수해 1월에 완료됐다
        rows.addCompletedRefund("1월 환불", "12월 끝", "2027-01-01T00:00:01+09:00", split(1000, 0));

        assertThat(records("001", "2026-12", RecordType.PAYMENT_ITEM))
                .extracting(MonthlyRecordResult::getPaymentId)
                .containsExactly("12월 처음", "12월 끝");
        assertThat(records("001", "2026-12", RecordType.REFUND)).isEmpty();
        assertThat(records("001", "2027-01", RecordType.REFUND))
                .extracting(MonthlyRecordResult::getRefundId)
                .containsExactly("1월 환불");
    }

    @Test
    @DisplayName("F-PAY-09 월 항목 목록 결제 항목은 EV-PAY-01에 담은 값과 같다")
    void matchesClosedEvent() {
        String paymentId = fixture.addPending(3000, 1000);
        when(mileage.hold(anyString(), anyLong(), anyString(), anyString(), anyInt()))
                .thenReturn(MileageHoldResult.HELD);
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenReturn(CardApprovalResult.APPROVED);
        requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.APPROVE));
        JsonNode event = fixture.closedEvents().getFirst().payload();

        List<MonthlyRecordResult> records = records("001", "2026-12", RecordType.PAYMENT_ITEM);

        assertThat(records).hasSize(2).allSatisfy(record -> {
            assertThat(record.getPaymentId()).isEqualTo(event.path("paymentId").asString());
            assertThat(record.getUserId()).isEqualTo(event.path("userId").asString());
            assertThat(record.getTenantId()).isEqualTo(event.path("tenantId").asString());
            assertThat(record.getSourceType())
                    .isEqualTo(event.path("sourceType").asString());
            assertThat(record.getSourceId()).isEqualTo(event.path("sourceId").asString());
            assertThat(record.getClosedAt()).isEqualTo(event.path("closedAt").asString());
        });
        assertThat(records)
                .extracting(
                        MonthlyRecordResult::getPaymentItemId,
                        MonthlyRecordResult::getItemType,
                        MonthlyRecordResult::getSourceItemId,
                        MonthlyRecordResult::getAmount,
                        MonthlyRecordResult::getCardAmount,
                        MonthlyRecordResult::getMileageAmount)
                .containsExactlyInAnyOrderElementsOf(event.path("items")
                        .valueStream()
                        .map(item -> tuple(
                                item.path("paymentItemId").asString(),
                                item.path("itemType").asString(),
                                item.path("sourceItemId").asString(),
                                item.path("amount").asInt(),
                                item.path("cardAmount").asInt(),
                                item.path("mileageAmount").asInt()))
                        .toList());
    }

    @Test
    @DisplayName("API-PAY-12 환불은 환불의 값만 담고, 결제 항목은 결제의 값만 담는다")
    void separatesRecordTypes() {
        rows.addSucceeded("P1", "001", "2026-12-01T10:00:00+09:00", split(2100, 900));
        rows.addCompletedRefund("R1", "P1", "2026-12-05T09:00:03+09:00", split(700, 300));

        assertThat(records("001", "2026-12", RecordType.REFUND).getFirst())
                .usingRecursiveComparison()
                .withComparatorForType(OffsetDateTime.timeLineOrder(), OffsetDateTime.class)
                .isEqualTo(MonthlyRecordResult.builder()
                        .paymentId("P1")
                        .paymentItemId("P1-1")
                        .userId("U1")
                        .tenantId("001")
                        .itemType("PASS")
                        .amount(1000)
                        .refundId("R1")
                        .refundReasonId("R-R1")
                        .cardCancelAmount(700)
                        .mileageRestoreAmount(300)
                        .completedAt(OffsetDateTime.parse("2026-12-05T09:00:03+09:00"))
                        .build());
        assertThat(records("001", "2026-12", RecordType.PAYMENT_ITEM).getFirst())
                .usingRecursiveComparison()
                .withComparatorForType(OffsetDateTime.timeLineOrder(), OffsetDateTime.class)
                .isEqualTo(MonthlyRecordResult.builder()
                        .paymentId("P1")
                        .paymentItemId("P1-1")
                        .userId("U1")
                        .tenantId("001")
                        .itemType("PASS")
                        .amount(3000)
                        .sourceType("PASS_PURCHASE")
                        .sourceId("S-P1")
                        .sourceItemId("A-P1-1")
                        .cardAmount(2100)
                        .mileageAmount(900)
                        .closedAt(OffsetDateTime.parse("2026-12-01T10:00:00+09:00"))
                        .build());
    }

    @Test
    @DisplayName("F-PAY-09 시각이 같은 거래를 나눠 받아도 월 항목 목록의 건수와 금액이 월 합계와 같다")
    void listMatchesMonthlySummary() {
        for (int number = 1; number <= 5; number++) {
            rows.addSucceeded(
                    "P" + number,
                    "001",
                    "2026-12-10T10:00:00.123456+09:00",
                    split(1000 * number, 10),
                    split(0, number));
            rows.addCompletedRefund("R" + number, "P" + number, "2026-12-11T10:00:00.123456+09:00", split(number, 1));
        }
        rows.addSucceeded("P0", "001", "2026-12-10T10:00:00.123457+09:00", split(500, 0));
        addUnsettled("001");

        MonthlySummaryResult summary = getMonthlySummary.execute("001", "2026-12");
        List<MonthlyRecordResult> items = records("001", "2026-12", RecordType.PAYMENT_ITEM);
        List<MonthlyRecordResult> refunds = records("001", "2026-12", RecordType.REFUND);

        assertThat(items)
                .extracting(MonthlyRecordResult::getPaymentItemId)
                .containsExactly(
                        "P1-1", "P1-2", "P2-1", "P2-2", "P3-1", "P3-2", "P4-1", "P4-2", "P5-1", "P5-2", "P0-1");
        assertThat(summary.getPaymentItemCount()).isEqualTo(items.size());
        assertThat(summary.getItemAmountTotal()).isEqualTo(sum(items, MonthlyRecordResult::getAmount));
        assertThat(summary.getCardAmountTotal()).isEqualTo(sum(items, MonthlyRecordResult::getCardAmount));
        assertThat(summary.getMileageAmountTotal()).isEqualTo(sum(items, MonthlyRecordResult::getMileageAmount));
        assertThat(refunds).extracting(MonthlyRecordResult::getRefundId).containsExactly("R1", "R2", "R3", "R4", "R5");
        assertThat(summary.getRefundCount()).isEqualTo(refunds.size());
        assertThat(summary.getRefundAmountTotal()).isEqualTo(sum(refunds, MonthlyRecordResult::getAmount));
        assertThat(summary.getCardCancelAmountTotal())
                .isEqualTo(sum(refunds, MonthlyRecordResult::getCardCancelAmount));
        assertThat(summary.getMileageRestoreAmountTotal())
                .isEqualTo(sum(refunds, MonthlyRecordResult::getMileageRestoreAmount));
    }

    @Test
    @DisplayName("F-PAY-09 하루 환불 마일리지 복구액이 1P 이상인 완료 환불만 세고, 목록의 건수와 금액이 합계와 같다")
    void listMatchesDailySummary() {
        rows.addSucceeded("P1", "001", "2026-12-01T10:00:00+09:00", split(50000, 50000));
        rows.addSucceeded("P2", "002", "2026-12-01T10:00:00+09:00", split(50000, 50000));
        rows.addCompletedRefund("전날", "P1", "2026-12-17T23:59:59.999999+09:00", split(0, 100));
        rows.addCompletedRefund("R1", "P1", "2026-12-18T00:00:00+09:00", split(0, 1));
        rows.addCompletedRefund("R2", "P1", "2026-12-18T09:00:00.123456+09:00", split(700, 300));
        rows.addCompletedRefund("R3", "P1", "2026-12-18T09:00:00.123456+09:00", split(700, 200));
        rows.addCompletedRefund("R4", "P1", "2026-12-18T23:59:59.999999+09:00", split(0, 50));
        rows.addCompletedRefund("다음 날", "P1", "2026-12-19T00:00:00+09:00", split(0, 100));
        rows.addCompletedRefund("카드만", "P1", "2026-12-18T10:00:00+09:00", split(1000, 0));
        rows.addCompletedRefund("다른 지자체", "P2", "2026-12-18T10:00:00+09:00", split(0, 100));
        OffsetDateTime accepted = OffsetDateTime.parse("2026-12-18T11:00:00+09:00");
        rows.addRefund("처리 중", "P1", "PROCESSING", accepted, null, split(700, 300));
        rows.addRefund("실패", "P1", "FAILED", accepted, null, split(700, 300));

        DailyRefundSummaryResult summary = getDailyRefundSummary.execute("001", "2026-12-18");
        List<DailyRefundResult> refunds = dailyRefunds("001", "2026-12-18");

        assertThat(refunds).extracting(DailyRefundResult::getRefundId).containsExactly("R1", "R2", "R3", "R4");
        assertThat(summary.getRefundCount()).isEqualTo(4);
        assertThat(summary.getMileageRestoreAmountTotal()).isEqualTo(551);
        assertThat(summary.getMileageRestoreAmountTotal())
                .isEqualTo(sum(refunds, DailyRefundResult::getMileageRestoreAmount));
        assertThat(refunds.get(1))
                .usingRecursiveComparison()
                .withComparatorForType(OffsetDateTime.timeLineOrder(), OffsetDateTime.class)
                .isEqualTo(DailyRefundResult.builder()
                        .refundId("R2")
                        .refundReasonId("R-R2")
                        .paymentId("P1")
                        .paymentItemId("P1-1")
                        .userId("U1")
                        .tenantId("001")
                        .itemType("PASS")
                        .amount(1000)
                        .cardCancelAmount(700)
                        .mileageRestoreAmount(300)
                        .completedAt(OffsetDateTime.parse("2026-12-18T09:00:00.123456+09:00"))
                        .build());
    }

    @Test
    @DisplayName("API-PAY-12·14 지자체, 기간, 받을 목록 가운데 하나라도 바꾼 커서는 거절한다")
    void rejectsForeignCursor() {
        rows.addSucceeded("P1", "001", "2026-12-18T10:00:00+09:00", split(1000, 1000), split(1000, 0));
        rows.addCompletedRefund("R1", "P1", "2026-12-18T11:00:00+09:00", split(0, 100));
        rows.addCompletedRefund("R2", "P1", "2026-12-18T11:00:00+09:00", split(0, 100));
        String items = page("001", "2026-12", RecordType.PAYMENT_ITEM, 1, null).nextKey();
        String daily = dailyPage("001", "2026-12-18", 1, null).nextKey();
        assertThat(items).isNotNull();
        assertThat(daily).isNotNull();

        rejected(PaymentErrorCode.PAY_CURSOR_INVALID, () -> page("001", "2026-12", RecordType.REFUND, 1, items));
        rejected(PaymentErrorCode.PAY_CURSOR_INVALID, () -> page("001", "2026-11", RecordType.PAYMENT_ITEM, 1, items));
        rejected(PaymentErrorCode.PAY_CURSOR_INVALID, () -> page("002", "2026-12", RecordType.PAYMENT_ITEM, 1, items));
        rejected(PaymentErrorCode.PAY_CURSOR_INVALID, () -> dailyPage("001", "2026-12-17", 1, daily));
        rejected(PaymentErrorCode.PAY_CURSOR_INVALID, () -> dailyPage("002", "2026-12-18", 1, daily));
        rejected(PaymentErrorCode.PAY_CURSOR_INVALID, () -> dailyPage("001", "2026-12-18", 1, items));
    }

    @Test
    @DisplayName("API-PAY-10~14 월이나 날짜가 없거나 형식이 틀리면 거절한다")
    void rejectsWrongPeriod() {
        rejected(PaymentErrorCode.PAY_PERIOD_INVALID, () -> listMonthlyTenants.execute(""));
        rejected(PaymentErrorCode.PAY_PERIOD_INVALID, () -> getMonthlySummary.execute("001", "2026-13"));
        rejected(PaymentErrorCode.PAY_PERIOD_INVALID, () -> page("001", "2026/12", RecordType.REFUND, 1, null));
        rejected(PaymentErrorCode.PAY_PERIOD_INVALID, () -> getDailyRefundSummary.execute("001", "2026-12"));
        rejected(PaymentErrorCode.PAY_PERIOD_INVALID, () -> dailyPage("001", "2026-02-30", 1, null));
    }

    /** 12월에 생겼지만 대조 자료에 들어가지 않는 거래. 끝나지 않았거나 실패한 결제와 환불, 이상 취소 */
    private void addUnsettled(String tenantId) {
        OffsetDateTime at = OffsetDateTime.parse("2026-12-15T10:00:00+09:00");
        rows.addPayment("대기", tenantId, "PENDING", at, null, split(9000, 0));
        rows.addPayment("승인 중", tenantId, "APPROVING", at, null, split(9000, 0));
        rows.addPayment("취소", tenantId, "CANCELED", at, at, split(9000, 0));
        rows.addPayment("만료", tenantId, "EXPIRED", at, at, split(9000, 0));
        rows.addPayment("실패", tenantId, "FAILED", at, at, split(9000, 0));
        rows.addAbnormalCancel("실패", "2026-12-15T10:10:00+09:00");
        rows.addSucceeded("지난달", tenantId, "2026-11-15T10:00:00+09:00", split(9000, 0));
        rows.addRefund("환불 처리 중", "지난달", "PROCESSING", at, null, split(4000, 0));
        rows.addRefund("환불 실패", "지난달", "FAILED", at, null, split(4000, 0));
    }

    /** 두 건씩 끝까지 받는다. */
    private List<MonthlyRecordResult> records(String tenantId, String month, RecordType type) {
        List<MonthlyRecordResult> all = new ArrayList<>();
        @Nullable String cursor = null;
        do {
            PageSlice<MonthlyRecordResult, String> page = page(tenantId, month, type, 2, cursor);
            all.addAll(page.items());
            cursor = page.nextKey();
        } while (cursor != null);
        return all;
    }

    private PageSlice<MonthlyRecordResult, String> page(
            String tenantId, String month, RecordType type, int size, @Nullable String cursor) {
        return listMonthlyRecords.execute(ListMonthlyRecordsCommand.builder()
                .tenantId(tenantId)
                .month(month)
                .recordType(type)
                .cursor(cursor)
                .size(size)
                .build());
    }

    /** 두 건씩 끝까지 받는다. */
    private List<DailyRefundResult> dailyRefunds(String tenantId, String date) {
        List<DailyRefundResult> all = new ArrayList<>();
        @Nullable String cursor = null;
        do {
            PageSlice<DailyRefundResult, String> page = dailyPage(tenantId, date, 2, cursor);
            all.addAll(page.items());
            cursor = page.nextKey();
        } while (cursor != null);
        return all;
    }

    private PageSlice<DailyRefundResult, String> dailyPage(
            String tenantId, String date, int size, @Nullable String cursor) {
        return listDailyRefunds.execute(ListDailyRefundsCommand.builder()
                .tenantId(tenantId)
                .date(date)
                .cursor(cursor)
                .size(size)
                .build());
    }

    private static <T> long sum(List<T> records, ToIntFunction<T> amount) {
        return records.stream().mapToInt(amount).sum();
    }

    private static void rejected(PaymentErrorCode code, ThrowingCallable call) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(call)
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
