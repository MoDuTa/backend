package com.moduta.payment.application.payment;

import static com.moduta.payment.TransactionRows.split;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.TransactionRows;
import com.moduta.payment.application.payment.dto.ListTenantPaymentsCommand;
import com.moduta.payment.application.payment.dto.TenantPaymentResult;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.PaymentStatus;
import com.moduta.payment.domain.payment.SourceType;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-PAY-04 지자체 결제 내역 조회의 결제 목록. */
@PaymentTest
class ListTenantPaymentsTest {

    @Autowired
    ListTenantPayments listTenantPayments;

    @Autowired
    JdbcClient jdbc;

    TransactionRows rows;

    @BeforeEach
    void setUp() {
        rows = new TransactionRows(jdbc);
    }

    @Test
    @DisplayName("F-PAY-04 기본 흐름 소속 지자체의 결제만 생성 시각의 최신순으로 답한다")
    void listsOwnTenant() {
        rows.addSucceeded("P1", "001", "2026-12-01T10:01:00+09:00", split(2100, 900));
        rows.addSucceeded("P2", "002", "2026-12-02T10:01:00+09:00", split(1000, 0));
        rows.addSucceeded("P3", "001", "2026-12-03T10:01:00+09:00", split(3000, 0), split(0, 1000));

        PageSlice<TenantPaymentResult, String> page = list(december("001").build());

        assertThat(ids(page)).containsExactly("P3", "P1");
        TenantPaymentResult arrears = page.items().getFirst();
        assertThat(arrears.getUserId()).isEqualTo("U1");
        assertThat(arrears.getSourceType()).isEqualTo("ARREARS_PAYMENT");
        assertThat(arrears.getItemType()).isEqualTo("ARREARS");
        assertThat(arrears.getItemCount()).isEqualTo(2);
        assertThat(arrears.getAmount()).isEqualTo(4000);
        assertThat(arrears.getCardAmount()).isEqualTo(3000);
        assertThat(arrears.getMileageAmount()).isEqualTo(1000);
        assertThat(arrears.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(arrears.getCreatedAt()).isEqualTo("2026-12-03T10:00:00+09:00");
        assertThat(arrears.getClosedAt()).isEqualTo("2026-12-03T10:01:00+09:00");
        assertThat(ids(list(december("003").build()))).isEmpty();
    }

    @Test
    @DisplayName("F-PAY-04 입력 기간은 생성 시각으로 고른다. 시작일 0시부터 종료일이 끝날 때까지다")
    void filtersByCreatedAt() {
        add("전날", "PENDING", "2026-11-30T23:59:59.999999+09:00");
        add("첫날", "PENDING", "2026-12-01T00:00:00+09:00");
        add("끝날", "PENDING", "2026-12-31T23:59:59.999999+09:00");
        add("다음날", "PENDING", "2027-01-01T00:00:00+09:00");

        assertThat(ids(list(december("001").build()))).containsExactly("끝날", "첫날");
    }

    @Test
    @DisplayName("F-PAY-04 입력 결제 상태와 원 업무 종류를 고르면 그 결제만 답한다")
    void filtersByStatusAndSource() {
        rows.addSucceeded("이용권", "001", "2026-12-01T10:01:00+09:00", split(1000, 0));
        rows.addSucceeded("미납", "001", "2026-12-02T10:01:00+09:00", split(1000, 0), split(1000, 0));
        add("대기", "PENDING", "2026-12-03T10:00:00+09:00");

        assertThat(ids(list(december("001").status(PaymentStatus.SUCCEEDED).build())))
                .containsExactly("미납", "이용권");
        assertThat(ids(list(december("001").sourceType(SourceType.PASS_PURCHASE).build())))
                .containsExactly("대기", "이용권");
        assertThat(ids(list(december("001")
                        .status(PaymentStatus.SUCCEEDED)
                        .sourceType(SourceType.PASS_PURCHASE)
                        .build())))
                .containsExactly("이용권");
    }

    @Test
    @DisplayName("API 명세서 1.2 모의 거래 표시는 카드 결제액만 보고 정한다. 승인을 요청하지 않고 끝난 결제도 같다")
    void marksMock() {
        rows.addSucceeded("카드", "001", "2026-12-04T10:01:00+09:00", split(1, 999));
        rows.addSucceeded("마일리지", "001", "2026-12-03T10:01:00+09:00", split(0, 1000));
        add("취소", "CANCELED", "2026-12-02T10:00:00+09:00");
        add("대기", "PENDING", "2026-12-01T10:00:00+09:00");

        assertThat(list(december("001").build()).items())
                .extracting(TenantPaymentResult::getPaymentId, TenantPaymentResult::isMock)
                .containsExactly(tuple("카드", true), tuple("마일리지", false), tuple("취소", true), tuple("대기", true));
    }

    @Test
    @DisplayName("API-PAY-04 나눠 받아도 생성 시각이 같은 결제가 빠지거나 겹치지 않는다")
    void pagesThroughSameTime() {
        for (int number = 1; number <= 5; number++) {
            add("P" + number, "PENDING", "2026-12-01T10:00:00.123456+09:00");
        }
        add("P6", "PENDING", "2026-12-01T10:00:00.123457+09:00");

        List<String> all = new ArrayList<>();
        @Nullable String cursor = null;
        do {
            PageSlice<TenantPaymentResult, String> page =
                    list(december("001").size(2).cursor(cursor).build());
            assertThat(page.size()).isEqualTo(2);
            all.addAll(ids(page));
            cursor = page.nextKey();
        } while (cursor != null);

        assertThat(all).containsExactly("P6", "P5", "P4", "P3", "P2", "P1");
    }

    @Test
    @DisplayName("API-PAY-04 조회 조건을 바꾸거나 서버가 주지 않은 커서를 보내면 거절한다")
    void rejectsForeignCursor() {
        add("P1", "PENDING", "2026-12-01T10:00:00+09:00");
        add("P2", "PENDING", "2026-12-02T10:00:00+09:00");
        String cursor = list(december("001").size(1).build()).nextKey();

        for (ListTenantPaymentsCommand command : List.of(
                december("002").cursor(cursor).build(),
                december("001").cursor(cursor).to("2026-12-30").build(),
                december("001").cursor(cursor).from("2026-12-02").build(),
                december("001").cursor(cursor).status(PaymentStatus.PENDING).build(),
                december("001")
                        .cursor(cursor)
                        .sourceType(SourceType.PASS_PURCHASE)
                        .build(),
                december("001").cursor("abc").build())) {
            rejected(command, PaymentErrorCode.PAY_CURSOR_INVALID);
        }
    }

    @Test
    @DisplayName("F-PAY-04 입력 기간이 없거나 12개월을 넘으면 거절한다")
    void rejectsWrongPeriod() {
        rejected(december("001").from("").build(), PaymentErrorCode.PAY_PERIOD_INVALID);
        rejected(december("001").from("2025-12-31").build(), PaymentErrorCode.PAY_PERIOD_INVALID);
    }

    private void add(String paymentId, String status, String createdAt) {
        OffsetDateTime created = OffsetDateTime.parse(createdAt);
        rows.addPayment(paymentId, "001", status, created, status.equals("PENDING") ? null : created, split(1000, 0));
    }

    private static ListTenantPaymentsCommand.ListTenantPaymentsCommandBuilder december(String tenantId) {
        return ListTenantPaymentsCommand.builder()
                .tenantId(tenantId)
                .from("2026-12-01")
                .to("2026-12-31")
                .size(20);
    }

    private PageSlice<TenantPaymentResult, String> list(ListTenantPaymentsCommand command) {
        return listTenantPayments.execute(command);
    }

    private static List<String> ids(PageSlice<TenantPaymentResult, String> page) {
        return page.items().stream().map(TenantPaymentResult::getPaymentId).toList();
    }

    private void rejected(ListTenantPaymentsCommand command, PaymentErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> list(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
