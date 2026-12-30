package com.moduta.billing.infra.event.consume;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 받은 내용은 Payment API 명세서의 EV-PAY-01 예시에서 번호와 금액만 바꾼 것이다. */
@BillingTest
class PaymentClosedHandlerTest {

    private static final String CLOSED = """
            {"paymentId":"PAY-1","sourceType":"PASS_PURCHASE","sourceId":"O1","userId":"U1","tenantId":"001",
             "status":"SUCCEEDED","closedAt":"2026-12-01T10:01:12+09:00",
             "items":[{"paymentItemId":"ITEM-1","itemType":"PASS","sourceItemId":"O1","amount":30000,
                       "cardAmount":21000,"mileageAmount":9000}],
             "mileageLastSeq":1}""";

    @Autowired
    PaymentClosedHandler handler;

    @Autowired
    BillingFixture fixture;

    @BeforeEach
    void order() {
        fixture.addPendingOrder("O1", "U1", "001", "PAY-1", false);
    }

    @Test
    @DisplayName("EV-PAY-01 구매 결제의 성공을 받아 발급하고, 같은 이벤트가 다시 와도 한 장이다")
    void issues() {
        EventEnvelope event = event(CLOSED);

        handler.handle(event);
        handler.handle(event);
        handler.handle(event(CLOSED));

        assertThat(fixture.row("SELECT * FROM purchase_order")).containsEntry("status", "COMPLETED");
        assertThat(fixture.row("SELECT * FROM pass"))
                .containsEntry("payment_id", "PAY-1")
                .containsEntry("payment_item_id", "ITEM-1");
        assertThat(fixture.count("ops_case")).isZero();
    }

    @Test
    @DisplayName("EV-PAY-01 성공하지 못한 결제를 받으면 주문을 취소한다")
    void cancels() {
        handler.handle(event(CLOSED.replace("SUCCEEDED", "FAILED")));

        assertThat(fixture.row("SELECT * FROM purchase_order"))
                .containsEntry("status", "CANCELED")
                .containsEntry("cancel_reason", "PAYMENT_NOT_COMPLETED");
    }

    @Test
    @DisplayName("EV-PAY-01 저장한 주문과 금액이 다르면 다시 받지 않고 확인할 건으로 남긴다")
    void holdsMismatch() {
        handler.handle(event(CLOSED.replace("30000", "29000")));

        assertThat(fixture.row("SELECT * FROM ops_case")).containsEntry("case_type", "RESULT_MISMATCH");
        assertThat(fixture.row("SELECT * FROM purchase_order")).containsEntry("status", "PENDING");
    }

    @Test
    @DisplayName("EV-PAY-01 모르는 원 업무나 계약과 다른 내용은 처리한 것으로 끝내지 않고 실패 토픽으로 보낸다")
    void refusesUnreadable() {
        for (String payload : List.of(
                CLOSED.replace("PASS_PURCHASE", "OTHER"),
                CLOSED.replaceAll("\"items\":\\[\\{[^]]*]", "\"items\":[null]"),
                CLOSED.replace("SUCCEEDED", "UNKNOWN"),
                CLOSED.replace("\"PAY-1\"", "null"),
                CLOSED.replace("\"tenantId\":\"001\"", "\"tenantId\":\"002\""),
                CLOSED.replace("\"2026-12-01T10:01:12+09:00\"", "null"),
                CLOSED.replace("\"amount\":30000", "\"amount\":null"))) {
            assertThatExceptionOfType(UnreadableEventException.class).isThrownBy(() -> handler.handle(event(payload)));
        }
        assertThat(fixture.row("SELECT * FROM purchase_order")).containsEntry("status", "PENDING");
        assertThat(fixture.count("ops_case")).isZero();
    }

    @Test
    @DisplayName("EV-PAY-01 미납 결제의 성공을 받아 납부로 반영하고, 같은 이벤트가 다시 와도 한 번이다")
    void paysArrears() {
        fixture.addArrears("A1", "U1", "001", 3_000);
        fixture.addArrearsPayment("Q1", "U1", "001", "PAY-2", false, "A1");
        String closed = """
                {"paymentId":"PAY-2","sourceType":"ARREARS_PAYMENT","sourceId":"Q1","userId":"U1","tenantId":"001",
                 "status":"SUCCEEDED","closedAt":"2026-12-01T10:01:12+09:00",
                 "items":[{"paymentItemId":"ITEM-1","itemType":"ARREARS","sourceItemId":"A1","amount":3000,
                           "cardAmount":3000,"mileageAmount":0}],
                 "mileageLastSeq":null}""";

        handler.handle(event(closed));
        handler.handle(event(closed));

        assertThat(fixture.row("SELECT * FROM arrears"))
                .containsEntry("status", "PAID")
                .containsEntry("payment_item_id", "ITEM-1");
        assertThat(fixture.row("SELECT * FROM member")).containsEntry("unpaid_count", 0);
        assertThat(fixture.row("SELECT * FROM purchase_order")).containsEntry("status", "PENDING");
        assertThat(fixture.count("ops_case")).isZero();
    }

    private static EventEnvelope event(String payload) {
        return EventEnvelopes.of("EV-PAY-01", "001", payload);
    }
}
