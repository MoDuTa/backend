package com.moduta.settlement.infra.event.consume;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import com.moduta.settlement.application.collection.ReflectCollection;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 받은 내용은 Payment API 명세서의 EV-PAY-02 예시다. */
@SettlementTest
class RefundCompletedHandlerTest {

    private static final String PAYMENT_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    private static final String PAYMENT_ITEM_ID = "0193d4e7-1da0-7fa4-a501-f4c7b1632003";
    private static final String COMPLETED = """
            {"refundId":"0193d4e7-1da0-7fa4-a501-f4c7b1632004",
             "refundReasonId":"0193d4e7-1da0-7fa4-a501-f4c7b1632020",
             "paymentId":"0193d4e7-1da0-7fa4-a501-f4c7b1632001",
             "paymentItemId":"0193d4e7-1da0-7fa4-a501-f4c7b1632003",
             "userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632005","tenantId":"001","itemType":"PASS","amount":1000,
             "cardCancelAmount":700,"mileageRestoreAmount":300,"completedAt":"2026-12-05T09:00:03+09:00"}""";

    @Autowired
    RefundCompletedHandler handler;

    @Autowired
    ReflectCollection reflectCollection;

    @Autowired
    SettlementFixture fixture;

    @Test
    @DisplayName("EV-PAY-02 완료된 환불을 받아 빼고, 같은 이벤트가 다시 와도 한 번이다")
    void reflects() {
        reflectCollection.execute(SettlementTestConfig.payment(PAYMENT_ID, PAYMENT_ITEM_ID));
        EventEnvelope event = event(COMPLETED);

        handler.handle(event);
        handler.handle(event);
        handler.handle(event(COMPLETED));

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("refund_count", 1)
                .containsEntry("refund_amount", 1_000L)
                .containsEntry("refund_card_amount", 700L)
                .containsEntry("refund_mileage_amount", 300L);
        assertThat(fixture.row("SELECT * FROM refund_item"))
                .containsEntry("refund_id", "0193d4e7-1da0-7fa4-a501-f4c7b1632004")
                .containsEntry("source", "EVENT");
    }

    @Test
    @DisplayName("F-SET-05 E1 금액이 비어 있으면 실패 토픽이 아니라 이상 건으로 남긴다")
    void isolatesMissingAmount() {
        handler.handle(event(COMPLETED.replace("\"cardCancelAmount\":700", "\"cardCancelAmount\":null")));

        assertThat(fixture.row("SELECT * FROM anomaly_case")).containsEntry("reason", "INVALID_AMOUNT");
    }

    @Test
    @DisplayName("EV-PAY-02 계약과 다른 내용은 처리한 것으로 끝내지 않고 실패 토픽으로 보낸다")
    void refusesUnreadable() {
        for (String payload : List.of(
                COMPLETED.replace("\"0193d4e7-1da0-7fa4-a501-f4c7b1632004\"", "null"),
                COMPLETED.replace("\"" + PAYMENT_ID + "\"", "null"),
                COMPLETED.replace(PAYMENT_ITEM_ID, ""),
                COMPLETED.replace("\"PASS\"", "\"COUPON\""),
                COMPLETED.replace("\"tenantId\":\"001\"", "\"tenantId\":\"1\""),
                COMPLETED.replace("\"tenantId\":\"001\"", "\"tenantId\":\"002\""),
                COMPLETED.replace("\"2026-12-05T09:00:03+09:00\"", "null"),
                COMPLETED.replace("\"amount\":1000", "\"amount\":1000.5"))) {
            assertThatExceptionOfType(UnreadableEventException.class)
                    .as(payload)
                    .isThrownBy(() -> handler.handle(event(payload)));
        }
        assertThat(fixture.count("monthly_settlement")).isZero();
        assertThat(fixture.count("anomaly_case")).isZero();
    }

    private static EventEnvelope event(String payload) {
        return EventEnvelopes.of("EV-PAY-02", "001", payload);
    }
}
