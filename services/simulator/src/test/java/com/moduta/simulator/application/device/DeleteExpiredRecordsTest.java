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
    @DisplayName("ERD 6장 승인된 결제가 없는 취소 기록은 90일, 조작 기록은 1년이 지난 것만 지운다")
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
    @DisplayName("ERD 6장 거절은 90일이 지나면 지우고, 승인은 지우지 않아 늦은 환불이 거절되지 않는다")
    void keepsApprovedPayment() {
        OffsetDateTime now = moveToStart();
        OffsetDateTime expired = now.minusDays(90).minusSeconds(1);
        addPayment("DECLINED", "DECLINE", 0, expired);
        addPayment("DECLINED_RECENT", "DECLINE", 0, now.minusDays(90));
        addPayment("UNTOUCHED", "APPROVE", 0, expired);
        addPayment("PARTLY_CANCELED", "APPROVE", 999, expired);
        addPayment("CANCELED", "APPROVE", 1000, expired);

        deleteExpiredRecords.execute();

        assertThat(all("SELECT payment_id FROM mock_payment"))
                .containsExactlyInAnyOrder("DECLINED_RECENT", "UNTOUCHED", "PARTLY_CANCELED", "CANCELED");
        CancelPaymentResult refund = cancelPayment
                .execute(CancelPaymentCommand.builder()
                        .refundId("R3")
                        .paymentId("UNTOUCHED")
                        .cancelAmount(700)
                        .build())
                .orElseThrow();
        assertThat(refund.getResult()).isEqualTo("CANCELED");
    }

    @Test
    @DisplayName("ERD 6장 90일이 지난 뒤 같은 환불 번호로 다시 취소를 요청해도 처음 결과를 답하고 취소 누계가 늘지 않는다")
    void answersFirstResultAfterRetention() {
        OffsetDateTime now = moveToStart();
        addPayment("PARTLY", "APPROVE", 0, now);
        addPayment("FULLY", "APPROVE", 0, now);
        CancelPaymentResult partly = cancel("R1", "PARTLY", 300);
        CancelPaymentResult fully = cancel("R2", "FULLY", 1000);
        CancelPaymentResult declined = cancel("R3", "PARTLY", 701);
        clock.moveTo(now.plusDays(91).toZonedDateTime());

        deleteExpiredRecords.execute();

        List<CancelPaymentResult> again =
                List.of(cancel("R1", "PARTLY", 300), cancel("R2", "FULLY", 1000), cancel("R3", "PARTLY", 701));

        assertThat(all("SELECT payment_id || ' ' || canceled_total FROM mock_payment"))
                .containsExactlyInAnyOrder("PARTLY 300", "FULLY 1000");
        assertThat(again).usingRecursiveFieldByFieldElementComparator().containsExactly(partly, fully, declined);
    }

    @Test
    @DisplayName("ERD 6장 D-SIM-27 요청 기록은 하루가 지나도 그 대여의 세션이 유효하면 남기고, 세션이 만료되면 지운다")
    void keepsSessionRequestWhileSessionIsValid() {
        moveToStart();
        String deviceId = fixture.linked("001-000001");
        OffsetDateTime expiresAt = DeviceTestConfig.START.plusHours(49);
        fixture.addSession(deviceId, "R1", true, expiresAt);
        fixture.addSessionRequest(deviceId, "R1", DeviceTestConfig.START.plusHours(1));

        clock.moveTo(expiresAt.toZonedDateTime());
        deleteExpiredRecords.execute();
        assertThat(fixture.count("session_request")).isOne();

        clock.moveTo(expiresAt.plusNanos(1000).toZonedDateTime());
        deleteExpiredRecords.execute();
        deleteExpiredRecords.execute();
        assertThat(fixture.count("session_request")).isZero();
    }

    @Test
    @DisplayName("ERD 6장 D-SIM-27 하루가 지난 요청 기록은 세션이 없거나, 다른 대여의 세션이거나, 재부팅으로 키를 버린 세션이면 지운다")
    void deletesSessionRequestWithoutValidSession() {
        OffsetDateTime now = moveToStart();
        OffsetDateTime expired = now.minusDays(1).minusNanos(1000);
        OffsetDateTime later = now.plusHours(1);
        fixture.addSessionRequest(fixture.linked("001-000001"), "NO_SESSION", expired);
        String replaced = fixture.linked("001-000002");
        fixture.addSession(replaced, "NEXT", true, later);
        fixture.addSessionRequest(replaced, "REPLACED", expired);
        String rebooted = fixture.linked("001-000003");
        fixture.addSession(rebooted, "REBOOTED", false, later);
        fixture.addSessionRequest(rebooted, "REBOOTED", expired);
        String valid = fixture.linked("001-000004");
        fixture.addSession(valid, "VALID", true, later);
        fixture.addSessionRequest(valid, "VALID", expired);

        deleteExpiredRecords.execute();

        assertThat(all("SELECT rental_id FROM session_request")).containsExactly("VALID");
    }

    @Test
    @DisplayName("ERD 6장 난수를 낸 지 하루가 지난 행은 난수만 냈거나 해제를 실행했거나 모두 지우고, 하루가 되지 않은 행은 남긴다")
    void deletesOldUnlockAttempts() {
        OffsetDateTime now = moveToStart();
        String deviceId = fixture.linked("001-000001");
        OffsetDateTime expired = now.minusDays(1).minusNanos(1000);
        addUnlockAttempt(deviceId, "ISSUED_OLD", false, expired);
        addUnlockAttempt(deviceId, "EXECUTED_OLD", true, expired);
        addUnlockAttempt(deviceId, "ISSUED", false, now.minusDays(1));
        addUnlockAttempt(deviceId, "EXECUTED", true, now.minusDays(1));

        deleteExpiredRecords.execute();
        deleteExpiredRecords.execute();

        assertThat(all("SELECT request_id FROM unlock_attempt")).containsExactlyInAnyOrder("ISSUED", "EXECUTED");
    }

    @Test
    @DisplayName("ERD 6장 F-SIM-07 A2 rental이 확인하지 않은 해제의 행은 하루가 지나도 남기고, 확인받으면 지운다")
    void keepsUnlockAttemptUntilAcknowledged() {
        OffsetDateTime now = moveToStart();
        String deviceId = fixture.linked("001-000001");
        addUnlockAttempt(deviceId, "WAITING", true, now.minusDays(2));
        fixture.addPendingEvent(deviceId);

        deleteExpiredRecords.execute();
        assertThat(all("SELECT request_id FROM unlock_attempt")).containsExactly("WAITING");

        fixture.jdbc().sql("DELETE FROM pending_event").update();
        deleteExpiredRecords.execute();
        assertThat(all("SELECT request_id FROM unlock_attempt")).isEmpty();
    }

    @Test
    @DisplayName("F-SIM-09 A3 세션이 끝났어도 하루가 지나지 않은 요청 기록은 남겨 처음 증거를 돌려줄 수 있게 한다")
    void keepsRecentSessionRequestAfterSessionEnds() {
        OffsetDateTime now = moveToStart();
        fixture.addSessionRequest(fixture.linked("001-000001"), "R1", now.minusDays(1));

        deleteExpiredRecords.execute();

        assertThat(all("SELECT rental_id FROM session_request")).containsExactly("R1");
    }

    private CancelPaymentResult cancel(String refundId, String paymentId, int amount) {
        return cancelPayment
                .execute(CancelPaymentCommand.builder()
                        .refundId(refundId)
                        .paymentId(paymentId)
                        .cancelAmount(amount)
                        .build())
                .orElseThrow();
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

    private void addUnlockAttempt(String deviceId, String requestId, boolean isExecuted, OffsetDateTime issuedAt) {
        fixture.jdbc()
                .sql("""
                INSERT INTO unlock_attempt
                    (device_id, request_id, purpose, issue_no, nonce, ephemeral_private_key_enc, nonce_issued_at,
                     nonce_expires_at, boot_no, status, rental_id, executed_at, exec_event_seq)
                VALUES (:deviceId, :requestId, 'RENT', 1, :nonce, :key, :issuedAt, :issuedAt + interval '10 seconds', 1,
                        :status, :rentalId, :executedAt, :eventSeq)
                """)
                .param("deviceId", deviceId)
                .param("requestId", requestId)
                .param("nonce", isExecuted ? null : new byte[16])
                .param("key", isExecuted ? null : new byte[60])
                .param("issuedAt", issuedAt)
                .param("status", isExecuted ? "EXECUTED" : "ISSUED")
                .param("rentalId", isExecuted ? "R1" : null)
                .param("executedAt", isExecuted ? issuedAt.plusSeconds(1) : null)
                .param("eventSeq", isExecuted ? 1 : null)
                .update();
    }
}
