package com.moduta.payment.application.refund;

import static com.moduta.payment.TransactionRows.split;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.TransactionRows;
import com.moduta.payment.application.refund.dto.ListTenantRefundsCommand;
import com.moduta.payment.application.refund.dto.TenantRefundResult;
import com.moduta.payment.domain.PaymentErrorCode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** F-PAY-04 지자체 결제 내역 조회의 환불 목록. */
@PaymentTest
class ListTenantRefundsTest {

    @Autowired
    ListTenantRefunds listTenantRefunds;

    @Autowired
    JdbcClient jdbc;

    TransactionRows rows;

    @BeforeEach
    void setUp() {
        rows = new TransactionRows(jdbc);
        rows.addSucceeded("P1", "001", "2026-11-01T10:01:00+09:00", split(50000, 50000));
        rows.addSucceeded("P2", "002", "2026-11-01T10:01:00+09:00", split(50000, 50000));
    }

    @Test
    @DisplayName("F-PAY-04 기본 흐름 소속 지자체의 환불만 상태와 관계없이 접수 시각의 최신순으로 답한다")
    void listsOwnTenant() {
        rows.addCompletedRefund("완료", "P1", "2026-12-05T09:00:03+09:00", split(700, 300));
        rows.addCompletedRefund("다른 지자체", "P2", "2026-12-06T09:00:03+09:00", split(700, 300));
        add("처리 중", "PROCESSING", "2026-12-07T09:00:00+09:00");
        add("실패", "FAILED", "2026-12-08T09:00:00+09:00");

        PageSlice<TenantRefundResult, String> page = list(december("001").build());

        assertThat(page.items())
                .extracting(TenantRefundResult::getRefundId, TenantRefundResult::getStatus)
                .containsExactly(tuple("실패", "FAILED"), tuple("처리 중", "PROCESSING"), tuple("완료", "COMPLETED"));
        assertThat(page.items().get(1).getCompletedAt()).isNull();
        TenantRefundResult completed = page.items().getLast();
        assertThat(completed.getPaymentId()).isEqualTo("P1");
        assertThat(completed.getPaymentItemId()).isEqualTo("P1-1");
        assertThat(completed.getAmount()).isEqualTo(1000);
        assertThat(completed.getCardCancelAmount()).isEqualTo(700);
        assertThat(completed.getMileageRestoreAmount()).isEqualTo(300);
        assertThat(completed.getAcceptedAt()).isEqualTo("2026-12-05T09:00:00+09:00");
        assertThat(completed.getCompletedAt()).isEqualTo("2026-12-05T09:00:03+09:00");
    }

    @Test
    @DisplayName("API-PAY-05 기간은 접수 시각으로 고르고, 모의 거래 표시는 카드 취소액으로 정한다")
    void filtersByAcceptedAt() {
        rows.addCompletedRefund("11월 접수", "P1", "2026-12-01T00:00:02+09:00", split(1000, 0));
        rows.addCompletedRefund("첫날", "P1", "2026-12-01T00:00:00+09:00", split(0, 1000));
        rows.addCompletedRefund("1월 완료", "P1", "2027-01-01T00:00:02+09:00", split(1000, 0));
        rows.addCompletedRefund("1월 접수", "P1", "2027-01-01T00:00:00+09:00", split(0, 1000));

        assertThat(list(december("001").build()).items())
                .extracting(TenantRefundResult::getRefundId, TenantRefundResult::isMock)
                .containsExactly(tuple("1월 완료", true), tuple("첫날", false));
    }

    @Test
    @DisplayName("API-PAY-05 나눠 받아도 접수 시각이 같은 환불이 빠지거나 겹치지 않는다")
    void pagesThroughSameTime() {
        for (int number = 1; number <= 5; number++) {
            add("R" + number, "PROCESSING", "2026-12-01T10:00:00.123456+09:00");
        }

        List<String> all = new ArrayList<>();
        @Nullable String cursor = null;
        do {
            PageSlice<TenantRefundResult, String> page =
                    list(december("001").size(2).cursor(cursor).build());
            page.items().forEach(refund -> all.add(refund.getRefundId()));
            cursor = page.nextKey();
        } while (cursor != null);

        assertThat(all).containsExactly("R5", "R4", "R3", "R2", "R1");
    }

    @Test
    @DisplayName("API-PAY-05 다른 지자체나 다른 기간의 커서와 틀린 기간을 거절한다")
    void rejectsWrongInput() {
        add("R1", "PROCESSING", "2026-12-01T10:00:00+09:00");
        add("R2", "PROCESSING", "2026-12-02T10:00:00+09:00");
        String cursor = list(december("001").size(1).build()).nextKey();

        rejected(december("002").cursor(cursor).build(), PaymentErrorCode.PAY_CURSOR_INVALID);
        rejected(december("001").cursor(cursor).to("2026-12-30").build(), PaymentErrorCode.PAY_CURSOR_INVALID);
        rejected(december("001").to("").build(), PaymentErrorCode.PAY_PERIOD_INVALID);
    }

    private void add(String refundId, String status, String acceptedAt) {
        rows.addRefund(refundId, "P1", status, OffsetDateTime.parse(acceptedAt), null, split(700, 300));
    }

    private static ListTenantRefundsCommand.ListTenantRefundsCommandBuilder december(String tenantId) {
        return ListTenantRefundsCommand.builder()
                .tenantId(tenantId)
                .from("2026-12-01")
                .to("2026-12-31")
                .size(20);
    }

    private PageSlice<TenantRefundResult, String> list(ListTenantRefundsCommand command) {
        return listTenantRefunds.execute(command);
    }

    private void rejected(ListTenantRefundsCommand command, PaymentErrorCode code) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> list(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(code));
    }
}
