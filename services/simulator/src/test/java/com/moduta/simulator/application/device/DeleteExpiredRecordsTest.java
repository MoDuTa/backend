package com.moduta.simulator.application.device;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.testsupport.IntegrationTest;
import com.moduta.simulator.application.device.DeviceTestConfig.DeviceFixture;
import com.moduta.simulator.application.pg.CancelPayment;
import com.moduta.simulator.application.pg.dto.CancelPaymentCommand;
import com.moduta.simulator.application.pg.dto.CancelPaymentResult;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@IntegrationTest
@SpringBootTest
@Import(DeviceTestConfig.class)
class DeleteExpiredRecordsTest {

    @Autowired
    DeleteExpiredRecords deleteExpiredRecords;

    @Autowired
    CancelPayment cancelPayment;

    @Autowired
    DeviceFixture fixture;

    @Autowired
    MovableClock clock;

    @Test
    @DisplayName("ERD 6장 취소 기록은 90일, 조작 기록은 1년이 지난 것만 지운다")
    void deletesExpiredOnly() {
        OffsetDateTime now = moveToStart();
        addCancel("OLD", "P1", now.minusDays(90).minusSeconds(1));
        addCancel("KEPT", "P1", now.minusDays(90));
        addAction("OLD", now.minusYears(1).minusSeconds(1));
        addAction("KEPT", now.minusYears(1));

        deleteExpiredRecords.execute();
        deleteExpiredRecords.execute();

        assertThat(all("SELECT refund_id FROM mock_cancel")).containsExactly("KEPT");
        assertThat(all("SELECT operator_id FROM console_action")).containsExactly("KEPT");
    }

    @Test
    @DisplayName("ERD 6장 90일이 지나도 취소할 금액이 남은 승인은 지우지 않아 환불이 거절되지 않는다")
    void keepsCancelablePayment() {
        OffsetDateTime now = moveToStart();
        OffsetDateTime expired = now.minusDays(90).minusSeconds(1);
        addPayment("DECLINED", "DECLINE", 0, expired);
        addPayment("DECLINED_RECENT", "DECLINE", 0, now.minusDays(90));
        addPayment("UNTOUCHED", "APPROVE", 0, expired);
        addPayment("PARTLY_CANCELED", "APPROVE", 999, expired);
        addPayment("CANCELED", "APPROVE", 1000, expired);
        addCancel("R1", "CANCELED", expired);
        addPayment("CANCELED_RECENTLY", "APPROVE", 1000, expired);
        addCancel("R2", "CANCELED_RECENTLY", now);

        deleteExpiredRecords.execute();

        assertThat(all("SELECT payment_id FROM mock_payment"))
                .containsExactlyInAnyOrder("DECLINED_RECENT", "UNTOUCHED", "PARTLY_CANCELED", "CANCELED_RECENTLY");
        CancelPaymentResult refund = cancelPayment
                .execute(CancelPaymentCommand.builder()
                        .refundId("R3")
                        .paymentId("UNTOUCHED")
                        .cancelAmount(700)
                        .build())
                .orElseThrow();
        assertThat(refund.getResult()).isEqualTo("CANCELED");
    }

    private OffsetDateTime moveToStart() {
        clock.moveTo(DeviceTestConfig.START.toZonedDateTime());
        return DeviceTestConfig.START;
    }

    private List<String> all(String sql) {
        return fixture.jdbc().sql(sql).query(String.class).list();
    }

    private void addPayment(String id, String card, int canceledTotal, OffsetDateTime at) {
        fixture.jdbc()
                .sql("""
                INSERT INTO mock_payment
                    (payment_id, amount, mock_card, result, is_responded, canceled_total, requested_at, visible_at)
                VALUES (?, 1000, ?, ?, true, ?, ?, ?)
                """)
                .param(id)
                .param(card)
                .param(card.equals("APPROVE") ? "APPROVED" : "DECLINED")
                .param(canceledTotal)
                .param(at)
                .param(at)
                .update();
    }

    private void addCancel(String id, String paymentId, OffsetDateTime at) {
        fixture.jdbc().sql("""
                INSERT INTO mock_cancel (refund_id, payment_id, cancel_amount, result, is_responded, processed_at)
                VALUES (?, ?, 1000, 'CANCELED', true, ?)
                """).param(id).param(paymentId).param(at).update();
    }

    private void addAction(String operatorId, OffsetDateTime at) {
        fixture.jdbc().sql("""
                INSERT INTO console_action (operator_id, action_type, target_type, detail, acted_at)
                VALUES (?, 'KEY_LOAD', 'NONE', '{}', ?)
                """).param(operatorId).param(at).update();
    }
}
