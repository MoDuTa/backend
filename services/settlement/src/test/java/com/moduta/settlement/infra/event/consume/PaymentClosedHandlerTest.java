package com.moduta.settlement.infra.event.consume;

import static com.moduta.settlement.SettlementTestConfig.DECEMBER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.common.event.testing.EventEnvelopes;
import com.moduta.settlement.SettlementTest;
import com.moduta.settlement.SettlementTestConfig.SettlementFixture;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** 받은 내용은 Payment API 명세서의 EV-PAY-01 예시다. */
@SettlementTest
class PaymentClosedHandlerTest {

    private static final String CLOSED = """
            {"paymentId":"0193d4e7-1da0-7fa4-a501-f4c7b1632001","sourceType":"PASS_PURCHASE",
             "sourceId":"0193d4e7-1da0-7fa4-a501-f4c7b1632002","userId":"0193d4e7-1da0-7fa4-a501-f4c7b1632005",
             "tenantId":"001","status":"SUCCEEDED","closedAt":"2026-12-01T10:01:12+09:00",
             "items":[{"paymentItemId":"0193d4e7-1da0-7fa4-a501-f4c7b1632003","itemType":"PASS",
                       "sourceItemId":"0193d4e7-1da0-7fa4-a501-f4c7b1632002","amount":3000,"cardAmount":2100,
                       "mileageAmount":900}],
             "mileageLastSeq":1}""";

    @Autowired
    PaymentClosedHandler handler;

    @Autowired
    SettlementFixture fixture;

    @Test
    @DisplayName("EV-PAY-01 성공한 결제를 받아 더하고, 같은 이벤트가 다시 와도 한 번이다")
    void reflects() {
        EventEnvelope event = event(CLOSED);

        handler.handle(event);
        handler.handle(event);
        handler.handle(event(CLOSED));

        assertThat(fixture.month("001", DECEMBER))
                .containsEntry("collect_count", 1)
                .containsEntry("collect_amount", 3_000L)
                .containsEntry("collect_card_amount", 2_100L)
                .containsEntry("collect_mileage_amount", 900L);
        assertThat(fixture.row("SELECT * FROM collection_item"))
                .containsEntry("payment_id", "0193d4e7-1da0-7fa4-a501-f4c7b1632001")
                .containsEntry("payment_item_id", "0193d4e7-1da0-7fa4-a501-f4c7b1632003")
                .containsEntry("source", "EVENT");
    }

    @ParameterizedTest
    @ValueSource(strings = {"FAILED", "CANCELED", "EXPIRED"})
    @DisplayName("F-SET-04 1단계 성공하지 않은 결제는 아무것도 저장하지 않는다")
    void ignoresNotSucceeded(String status) {
        handler.handle(event(CLOSED.replace("SUCCEEDED", status)
                .replace("\"cardAmount\":2100", "\"cardAmount\":null")
                .replace("\"mileageAmount\":900", "\"mileageAmount\":null")));

        assertThat(fixture.count("monthly_settlement")).isZero();
        assertThat(fixture.count("anomaly_case")).isZero();
    }

    @Test
    @DisplayName("F-SET-04 E1 성공한 결제에 금액이 비어 있으면 실패 토픽이 아니라 이상 건으로 남긴다")
    void isolatesMissingAmount() {
        handler.handle(event(CLOSED.replace("\"cardAmount\":2100", "\"cardAmount\":null")));

        assertThat(fixture.row("SELECT * FROM anomaly_case")).containsEntry("reason", "INVALID_AMOUNT");
    }

    @Test
    @DisplayName("EV-PAY-01 계약과 다른 내용은 처리한 것으로 끝내지 않고 실패 토픽으로 보낸다")
    void refusesUnreadable() {
        for (String payload : List.of(
                CLOSED.replace("SUCCEEDED", "UNKNOWN"),
                CLOSED.replace("\"SUCCEEDED\"", "null"),
                CLOSED.replace("\"PASS\"", "\"COUPON\""),
                CLOSED.replace("\"PASS\"", "null"),
                CLOSED.replace("\"2026-12-01T10:01:12+09:00\"", "null"),
                CLOSED.replace("2026-12-01T10:01:12+09:00", "2026-12-01"),
                CLOSED.replace("\"tenantId\":\"001\"", "\"tenantId\":\"002\""),
                CLOSED.replace("\"tenantId\":\"001\"", "\"tenantId\":null"),
                CLOSED.replace("\"0193d4e7-1da0-7fa4-a501-f4c7b1632001\"", "null"),
                CLOSED.replace("0193d4e7-1da0-7fa4-a501-f4c7b1632003", " "),
                CLOSED.replace("0193d4e7-1da0-7fa4-a501-f4c7b1632003", "A".repeat(41)),
                CLOSED.replaceAll("\"items\":\\[\\{[^]]*]", "\"items\":[]"),
                CLOSED.replaceAll("\"items\":\\[\\{[^]]*]", "\"items\":[null]"),
                CLOSED.replaceAll("\"items\":\\[\\{[^]]*]", "\"items\":null"),
                CLOSED.replace("\"amount\":3000", "\"amount\":3000.5"),
                CLOSED.replace("\"amount\":3000", "\"amount\":\"3000\""))) {
            assertThatExceptionOfType(UnreadableEventException.class)
                    .as(payload)
                    .isThrownBy(() -> handler.handle(event(payload)));
        }
        assertThat(fixture.count("monthly_settlement")).isZero();
        assertThat(fixture.count("anomaly_case")).isZero();
    }

    private static EventEnvelope event(String payload) {
        return EventEnvelopes.of("EV-PAY-01", "001", payload);
    }
}
