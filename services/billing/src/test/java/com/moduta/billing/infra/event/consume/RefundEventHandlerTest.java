package com.moduta.billing.infra.event.consume;

import static com.moduta.billing.BillingTestConfig.START;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 받은 내용은 Payment API 명세서의 EV-PAY-02·03 예시를 차액 환불로 옮긴 것이다. */
@BillingTest
class RefundEventHandlerTest {

    private static final String COMPLETED = """
            {"refundId":"REF-1","refundReasonId":"A1:2:1","paymentId":"PAY-A1","paymentItemId":"ITEM-A1","userId":"U1",
             "tenantId":"001","itemType":"ARREARS","amount":100,"cardCancelAmount":70,"mileageRestoreAmount":30,
             "completedAt":"2026-12-05T09:00:03+09:00"}""";
    private static final String FAILED = """
            {"refundId":"REF-1","refundReasonId":"A1:2:1","paymentId":"PAY-A1","paymentItemId":"ITEM-A1",
             "failReason":"CANCEL_DECLINED","declineReason":"ANOMALY"}""";

    @Autowired
    RefundCompletedHandler refundCompleted;

    @Autowired
    RefundFailedHandler refundFailed;

    @Autowired
    BillingFixture fixture;

    @BeforeEach
    void addDiffRefund() {
        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addDiffRefund("A1", "REQUESTED", 0, START);
    }

    @Test
    @DisplayName("EV-PAY-02 차액 환불의 완료를 받아 반영하고, 같은 이벤트가 다시 와도 한 번이다")
    void completes() {
        refundCompleted.handle(EventEnvelopes.of("EV-PAY-02", "001", COMPLETED));
        refundCompleted.handle(EventEnvelopes.of("EV-PAY-02", "001", COMPLETED));

        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("status", "COMPLETED")
                .containsEntry("card_cancel_amount", 70)
                .containsEntry("mileage_restore_amount", 30);
        assertThat(fixture.row("SELECT * FROM arrears")).containsEntry("refunded_total", 100);
        assertThat(fixture.count("ops_case")).isZero();
    }

    @Test
    @DisplayName("EV-PAY-03 차액 환불의 실패를 받아 수동 확인으로 남기며, 취소 거절 사유가 없어도 받는다")
    void fails() {
        refundFailed.handle(EventEnvelopes.of("EV-PAY-03", "001", FAILED.replace("\"ANOMALY\"", "null")));

        assertThat(fixture.row("SELECT * FROM diff_refund"))
                .containsEntry("status", "FAILED")
                .containsEntry("fail_reason", "CANCEL_DECLINED")
                .containsEntry("decline_reason", null);
        assertThat(fixture.row("SELECT * FROM charge_correction")).containsEntry("status", "MANUAL");
    }

    @Test
    @DisplayName("EV-PAY-03 봉투의 지자체가 저장한 시도와 다르면 반영하지 않고 확인할 건으로 남긴다")
    void holdsOtherTenant() {
        refundFailed.handle(EventEnvelopes.of("EV-PAY-03", "002", FAILED));

        assertThat(fixture.row("SELECT * FROM diff_refund")).containsEntry("status", "REQUESTED");
        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("case_type", "RESULT_MISMATCH");
    }

    @Test
    @DisplayName("EV-PAY-02·03 요청한 적이 없는 이용권 환불이나 계약과 다른 내용은 처리한 것으로 끝내지 않고 실패 토픽으로 보낸다")
    void refusesUnreadable() {
        for (String payload : List.of(
                COMPLETED.replace("ARREARS", "PASS"),
                COMPLETED.replace("\"REF-1\"", "null"),
                COMPLETED.replace("\"U1\"", "null"),
                COMPLETED.replace("\"tenantId\":\"001\"", "\"tenantId\":\"002\""),
                COMPLETED.replace("\"amount\":100", "\"amount\":null"),
                COMPLETED.replace("\"2026-12-05T09:00:03+09:00\"", "null"))) {
            assertThatExceptionOfType(UnreadableEventException.class)
                    .as(payload)
                    .isThrownBy(() -> refundCompleted.handle(EventEnvelopes.of("EV-PAY-02", "001", payload)));
        }
        for (String payload : List.of(
                FAILED.replace("A1:2:1", "0193d4e7-1da0-7fa4-a501-f4c7b1632020"),
                FAILED.replace("\"A1:2:1\"", "null"),
                FAILED.replace("\"CANCEL_DECLINED\"", "null"))) {
            assertThatExceptionOfType(UnreadableEventException.class)
                    .as(payload)
                    .isThrownBy(() -> refundFailed.handle(EventEnvelopes.of("EV-PAY-03", "001", payload)));
        }
        assertThat(fixture.row("SELECT * FROM diff_refund")).containsEntry("status", "REQUESTED");
        assertThat(fixture.count("ops_case")).isZero();
    }
}
