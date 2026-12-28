package com.moduta.payment.application.payment;

import static com.moduta.payment.PaymentTestConfig.START;
import static com.moduta.payment.PaymentTestConfig.approval;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.event.testing.OutboxEvents;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.payment.dto.MyPaymentResult;
import com.moduta.payment.application.payment.dto.RequestPaymentApprovalCommand;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.MileageHoldResult;
import com.moduta.payment.application.port.MileagePort;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.MockCard;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

@PaymentTest
class RequestPaymentApprovalTest {

    @Autowired
    RequestPaymentApproval requestPaymentApproval;

    @Autowired
    CancelPayment cancelPayment;

    @Autowired
    MileagePort mileage;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    PaymentFixture fixture;

    @Autowired
    MovableClock clock;

    @Test
    @DisplayName("F-PAY-01 기본 흐름 마일리지를 보류하고 카드 결제액을 승인한 뒤 성공으로 끝내고 EV-PAY-01을 보낸다")
    void approves() {
        String paymentId = fixture.addPending(3000, 1000);
        holdAnswers(MileageHoldResult.HELD);
        cardAnswers(CardApprovalResult.APPROVED);
        clock.advance(Duration.ofSeconds(72));

        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.APPROVE));

        assertThat(result.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(result.getPendingReason()).isNull();
        assertThat(result.getAmount()).isEqualTo(4000);
        assertThat(result.getCardAmount()).isEqualTo(3000);
        assertThat(result.getMileageAmount()).isEqualTo(1000);
        assertThat(result.getExpiresAt()).isEqualTo(START.plusMinutes(3));
        assertThat(result.getClosedAt()).isEqualTo(START.plusSeconds(72));

        InOrder order = Mockito.inOrder(mileage, simulator);
        order.verify(mileage).hold(paymentId, 1, "U1", "001", 1000);
        order.verify(simulator).requestApproval(paymentId, 3000, MockCard.APPROVE);
        order.verifyNoMoreInteractions();
        assertThat(fixture.splits(paymentId)).containsExactly("750/2250", "250/750");
        assertThat(fixture.histories(paymentId))
                .containsExactly(">PENDING BILLING", "PENDING>APPROVING CITIZEN U1", "APPROVING>SUCCEEDED SYSTEM");
        assertThat(fixture.payment(paymentId)).containsEntry("next_check_at", null);
    }

    @Test
    @DisplayName("EV-PAY-01 결제 번호를 키로 결제와 항목, 마일리지 마지막 차수를 명세의 필드로 보낸다")
    void publishesClosed() {
        String paymentId = fixture.addPending(3000, 1000);
        holdAnswers(MileageHoldResult.HELD);
        cardAnswers(CardApprovalResult.APPROVED);

        requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.APPROVE));

        OutboxEvents.Saved event = onlyEvent();
        assertThat(event.topic()).isEqualTo("central.payment.payment-closed");
        assertThat(event.messageKey()).isEqualTo(paymentId);
        assertThat(event.schemaVersion()).isOne();
        assertThat(event.tenantId()).isEqualTo("001");
        JsonNode payload = event.payload();
        assertThat(payload.propertyNames())
                .containsExactlyInAnyOrder(
                        "paymentId",
                        "sourceType",
                        "sourceId",
                        "userId",
                        "tenantId",
                        "status",
                        "closedAt",
                        "items",
                        "mileageLastSeq");
        assertThat(payload.get("paymentId").isString()).isTrue();
        assertThat(payload.get("paymentId").asString()).isEqualTo(paymentId);
        assertThat(payload.get("sourceType").asString()).isEqualTo("ARREARS_PAYMENT");
        assertThat(payload.get("sourceId").asString()).isEqualTo("S1");
        assertThat(payload.get("userId").asString()).isEqualTo("U1");
        assertThat(payload.get("tenantId").asString()).isEqualTo("001");
        assertThat(payload.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(payload.get("closedAt").asString()).isEqualTo("2026-12-19T10:00:00+09:00");
        assertThat(payload.get("mileageLastSeq").asLong()).isOne();
        JsonNode first = payload.get("items").get(0);
        assertThat(first.propertyNames())
                .containsExactlyInAnyOrder(
                        "paymentItemId", "itemType", "sourceItemId", "amount", "cardAmount", "mileageAmount");
        assertThat(first.get("itemType").asString()).isEqualTo("ARREARS");
        assertThat(first.get("sourceItemId").asString()).isEqualTo("A1");
        assertThat(first.get("amount").asInt()).isEqualTo(3000);
        assertThat(first.get("cardAmount").asInt()).isEqualTo(2250);
        assertThat(first.get("mileageAmount").asInt()).isEqualTo(750);
        assertThat(payload.get("items").get(1).get("sourceItemId").asString()).isEqualTo("A2");
    }

    @Test
    @DisplayName("F-PAY-01 3단계 사용액이 0P면 mileage를 부르지 않고 승인하고 마일리지 마지막 차수를 비운다")
    void approvesWithoutMileage() {
        String paymentId = fixture.addPending(4000);
        cardAnswers(CardApprovalResult.APPROVED);

        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 0, MockCard.APPROVE));

        assertThat(result.getStatus()).isEqualTo("SUCCEEDED");
        verifyNoInteractions(mileage);
        assertThat(fixture.splits(paymentId)).containsExactly("0/4000");
        assertThat(onlyEvent().payload().get("mileageLastSeq").isNull()).isTrue();
    }

    @Test
    @DisplayName("F-PAY-01 A1 카드 결제액이 0원이면 결제 시뮬레이터 없이 보류만 하고 성공으로 끝낸다. 모의 카드는 없어도 된다")
    void approvesByMileageOnly() {
        String paymentId = fixture.addPending(3000, 1000);
        holdAnswers(MileageHoldResult.HELD);

        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 4000, null));

        assertThat(result.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(result.getCardAmount()).isZero();
        verifyNoInteractions(simulator);
        assertThat(fixture.splits(paymentId)).containsExactly("3000/0", "1000/0");
        assertThat(fixture.histories(paymentId)).containsExactly(">PENDING BILLING", "PENDING>SUCCEEDED CITIZEN U1");
        assertThat(onlyEvent().payload().get("mileageLastSeq").asLong()).isOne();
    }

    @Test
    @DisplayName("F-PAY-01 A2 끝난 결제에 다시 요청하면 새로 처리하지 않고 지금 상태를 답한다. 유효 시각이 지나도 같다")
    void answersClosed() {
        String paymentId = fixture.addPending(4000);
        cardAnswers(CardApprovalResult.APPROVED);
        requestPaymentApproval.execute(approval(paymentId, 0, MockCard.APPROVE));
        clock.advance(Duration.ofHours(1));

        MyPaymentResult again = requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.DECLINE));

        assertThat(again.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(again.getMileageAmount()).isZero();
        assertThat(again.getClosedAt()).isEqualTo(START);
        verify(simulator).requestApproval(anyString(), anyInt(), any());
        verifyNoInteractions(mileage);
        assertThat(fixture.payment(paymentId)).containsEntry("request_seq", 1L);
        onlyEvent();
    }

    @Test
    @DisplayName("F-PAY-01 A2·E5 답을 받지 못한 결제에 다시 요청해도 카드 승인을 두 번 보내지 않는다")
    void answersApproving() {
        String paymentId = fixture.addPending(4000);
        cardAnswers(CardApprovalResult.UNKNOWN);
        requestPaymentApproval.execute(approval(paymentId, 0, MockCard.NO_RESPONSE_APPROVE));

        MyPaymentResult again = requestPaymentApproval.execute(approval(paymentId, 0, MockCard.APPROVE));

        assertThat(again.getStatus()).isEqualTo("APPROVING");
        verify(simulator).requestApproval(anyString(), anyInt(), any());
        assertThat(fixture.payment(paymentId)).containsEntry("mock_card", "NO_RESPONSE_APPROVE");
    }

    @Test
    @DisplayName("F-PAY-01 E1 없는 결제와 다른 회원의 결제는 찾을 수 없다고 거절한다")
    void rejectsOthers() {
        String paymentId = fixture.addPending(4000);

        rejected(approval("없는 번호", 0, MockCard.APPROVE), PaymentErrorCode.PAY_PAYMENT_NOT_FOUND);
        rejected(
                RequestPaymentApprovalCommand.builder()
                        .paymentId(paymentId)
                        .userId("U2")
                        .mileageAmount(0)
                        .mockCard(MockCard.APPROVE)
                        .build(),
                PaymentErrorCode.PAY_PAYMENT_NOT_FOUND);

        notAccepted(paymentId);
    }

    @Test
    @DisplayName("F-PAY-01 E1 유효 시각이 되면 거절하고, 그 직전까지는 받는다")
    void rejectsExpired() {
        String paymentId = fixture.addPending(4000);
        cardAnswers(CardApprovalResult.APPROVED);

        clock.moveTo(START.plusMinutes(3).toZonedDateTime());
        rejected(approval(paymentId, 0, MockCard.APPROVE), PaymentErrorCode.PAY_PAYMENT_EXPIRED);
        notAccepted(paymentId);

        clock.moveTo(START.plusMinutes(3).minusNanos(1000).toZonedDateTime());
        assertThat(requestPaymentApproval
                        .execute(approval(paymentId, 0, MockCard.APPROVE))
                        .getStatus())
                .isEqualTo("SUCCEEDED");
    }

    @Test
    @DisplayName("F-PAY-01 E1 사용액이 결제 금액보다 크거나, 카드 결제액이 있는데 모의 카드가 없으면 거절한다")
    void rejectsWrongAmounts() {
        String paymentId = fixture.addPending(4000);

        rejected(approval(paymentId, 4001, MockCard.APPROVE), PaymentErrorCode.PAY_MILEAGE_EXCEEDS_AMOUNT);
        rejected(approval(paymentId, 3999, null), PaymentErrorCode.PAY_MOCK_CARD_REQUIRED);

        notAccepted(paymentId);
    }

    @ParameterizedTest
    @CsvSource({"INSUFFICIENT,MILEAGE_INSUFFICIENT", "UNAVAILABLE,MILEAGE_UNAVAILABLE"})
    @DisplayName("F-PAY-01 E2·E3 보류하지 못하면 카드 승인을 보내지 않고 결제 대기로 남겨 사유와 이번 금액을 답한다")
    void staysPending(MileageHoldResult hold, String pendingReason) {
        String paymentId = fixture.addPending(4000);
        holdAnswers(hold);

        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.APPROVE));

        assertThat(result.getStatus()).isEqualTo("PENDING");
        assertThat(result.getPendingReason()).isEqualTo(pendingReason);
        assertThat(result.getMileageAmount()).isEqualTo(1000);
        assertThat(result.getCardAmount()).isEqualTo(3000);
        assertThat(result.getClosedAt()).isNull();
        verifyNoInteractions(simulator);
        assertThat(fixture.splits(paymentId)).containsExactly("-/-");
        assertThat(fixture.histories(paymentId)).containsExactly(">PENDING BILLING");
        assertThat(fixture.closedEvents()).isEmpty();
    }

    @Test
    @DisplayName("API-PAY-01 mileage가 끝난 결제나 지난 차수라고 답했는데 결제가 대기면 사유 없이 지금 상태를 답한다")
    void answersOutdatedHold() {
        String paymentId = fixture.addPending(4000);
        holdAnswers(MileageHoldResult.OUTDATED);

        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.APPROVE));

        assertThat(result.getStatus()).isEqualTo("PENDING");
        assertThat(result.getPendingReason()).isNull();
        verifyNoInteractions(simulator);
    }

    @Test
    @DisplayName("F-PAY-01 E2 사용액을 고쳐 다시 요청하면 차수를 올려 보류하고 그 금액으로 승인한다")
    void retriesWithNewSeq() {
        String paymentId = fixture.addPending(4000);
        when(mileage.hold(anyString(), eq(1L), anyString(), anyString(), anyInt()))
                .thenReturn(MileageHoldResult.INSUFFICIENT);
        when(mileage.hold(anyString(), eq(2L), anyString(), anyString(), anyInt()))
                .thenReturn(MileageHoldResult.HELD);
        cardAnswers(CardApprovalResult.APPROVED);

        requestPaymentApproval.execute(approval(paymentId, 3000, MockCard.APPROVE));
        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 500, MockCard.APPROVE));

        assertThat(result.getStatus()).isEqualTo("SUCCEEDED");
        verify(mileage).hold(paymentId, 2, "U1", "001", 500);
        verify(simulator).requestApproval(paymentId, 3500, MockCard.APPROVE);
        assertThat(onlyEvent().payload().get("mileageLastSeq").asLong()).isEqualTo(2);
    }

    @Test
    @DisplayName("D-PAY-12 답을 받지 못한 뒤 0P로 다시 요청하면 mileage 없이 승인하고, 앞 보류가 풀리도록 마지막 차수를 담는다")
    void retriesWithoutMileage() {
        String paymentId = fixture.addPending(4000);
        holdAnswers(MileageHoldResult.UNAVAILABLE);
        cardAnswers(CardApprovalResult.APPROVED);

        requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.APPROVE));
        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 0, MockCard.APPROVE));

        assertThat(result.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(result.getMileageAmount()).isZero();
        verify(mileage).hold(paymentId, 1, "U1", "001", 1000);
        verifyNoMoreInteractions(mileage);
        verify(simulator).requestApproval(paymentId, 4000, MockCard.APPROVE);
        assertThat(fixture.payment(paymentId)).containsEntry("last_hold_seq", 1L);
        assertThat(onlyEvent().payload().get("mileageLastSeq").asLong()).isEqualTo(2);
    }

    @Test
    @DisplayName("F-PAY-01 E4 카드 승인을 거절하면 실패로 끝내고 EV-PAY-01을 보내며 다시 승인하지 않는다")
    void fails() {
        String paymentId = fixture.addPending(3000, 1000);
        holdAnswers(MileageHoldResult.HELD);
        cardAnswers(CardApprovalResult.DECLINED);

        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.DECLINE));

        assertThat(result.getStatus()).isEqualTo("FAILED");
        assertThat(result.getClosedAt()).isEqualTo(START);
        assertThat(fixture.payment(paymentId)).containsEntry("fail_reason", "DECLINED");
        assertThat(fixture.histories(paymentId)).endsWith("APPROVING>FAILED SYSTEM");
        JsonNode payload = onlyEvent().payload();
        assertThat(payload.get("status").asString()).isEqualTo("FAILED");
        assertThat(payload.get("mileageLastSeq").asLong()).isOne();

        assertThat(requestPaymentApproval
                        .execute(approval(paymentId, 0, MockCard.APPROVE))
                        .getStatus())
                .isEqualTo("FAILED");
        verify(simulator).requestApproval(anyString(), anyInt(), any());
        onlyEvent();
    }

    @Test
    @DisplayName("F-PAY-01 E5 카드 승인의 답이 없으면 실패로 끝내지 않고 승인 중으로 두며 1분 뒤 확인하도록 남긴다")
    void staysApproving() {
        String paymentId = fixture.addPending(3000, 1000);
        holdAnswers(MileageHoldResult.HELD);
        cardAnswers(CardApprovalResult.UNKNOWN);

        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.LATE_APPROVE));

        assertThat(result.getStatus()).isEqualTo("APPROVING");
        assertThat(result.getClosedAt()).isNull();
        assertThat(fixture.closedEvents()).isEmpty();
        assertThat(fixture.splits(paymentId)).containsExactly("750/2250", "250/750");
        assertThat(savedAt(paymentId, "approval_requested_at")).isEqualTo(START);
        assertThat(savedAt(paymentId, "next_check_at")).isEqualTo(START.plusMinutes(1));
    }

    @Test
    @DisplayName("F-PAY-01 E5 카드 승인을 부르다 예상하지 못한 예외가 나도 승인 중으로 남아 나중에 확인할 수 있다")
    void keepsApprovingOnUnexpectedError() {
        String paymentId = fixture.addPending(4000);
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenThrow(new IllegalStateException("시험"));

        assertThatExceptionOfType(IllegalStateException.class)
                .isThrownBy(() -> requestPaymentApproval.execute(approval(paymentId, 0, MockCard.APPROVE)));

        assertThat(fixture.payment(paymentId)).containsEntry("status", "APPROVING");
        assertThat(savedAt(paymentId, "next_check_at")).isEqualTo(START.plusMinutes(1));
    }

    @Test
    @DisplayName("F-PAY-01 E3 보류를 기다리는 사이 0P로 다시 요청해 끝났으면, 늦게 보류된 앞 요청은 승인을 보내지 않고 끝난 상태를 답한다")
    void yieldsToLaterRequest() {
        String paymentId = fixture.addPending(4000);
        cardAnswers(CardApprovalResult.APPROVED);
        whileHolding(
                () -> requestPaymentApproval.execute(approval(paymentId, 0, MockCard.APPROVE)), MileageHoldResult.HELD);

        MyPaymentResult first = requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.APPROVE));

        assertThat(first.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(first.getMileageAmount()).isZero();
        verify(simulator).requestApproval(paymentId, 4000, MockCard.APPROVE);
        verifyNoMoreInteractions(simulator);
        assertThat(onlyEvent().payload().get("mileageLastSeq").asLong()).isEqualTo(2);
    }

    @ParameterizedTest
    @EnumSource(MileageHoldResult.class)
    @DisplayName("F-PAY-02 보류를 기다리는 사이 취소했으면 보류의 답과 관계없이 승인을 보내지 않고 사용자 취소를 답한다")
    void yieldsToCancel(MileageHoldResult hold) {
        String paymentId = fixture.addPending(4000);
        whileHolding(() -> cancelPayment.execute(paymentId, "U1"), hold);

        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.APPROVE));

        assertThat(result.getStatus()).isEqualTo("CANCELED");
        assertThat(result.getPendingReason()).isNull();
        verify(simulator, never()).requestApproval(anyString(), anyInt(), any());
        assertThat(onlyEvent().payload().get("mileageLastSeq").asLong()).isOne();
    }

    @Test
    @DisplayName("F-PAY-02 E2 카드 승인의 답을 기다리는 사이 취소하면 취소만 거절하고, 답이 오면 승인대로 성공으로 끝낸다")
    void rejectsCancelWhileWaitingApproval() {
        String paymentId = fixture.addPending(4000);
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenAnswer(call -> {
            assertThatExceptionOfType(BusinessException.class)
                    .isThrownBy(() -> cancelPayment.execute(paymentId, "U1"))
                    .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_APPROVAL_IN_PROGRESS));
            return CardApprovalResult.APPROVED;
        });

        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 0, MockCard.APPROVE));

        assertThat(result.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(onlyEvent().payload().get("status").asString()).isEqualTo("SUCCEEDED");
    }

    @Test
    @DisplayName("R-PAY-03 카드 승인의 답보다 F-PAY-07이 먼저 끝냈으면 그 결과를 바꾸지 않고 이벤트도 더 보내지 않는다")
    void keepsClosedResult() {
        String paymentId = fixture.addPending(4000);
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenAnswer(call -> {
            fixture.jdbc().sql("""
                    UPDATE payment SET status = 'FAILED', fail_reason = 'NO_TRANSACTION', closed_at = :now, next_check_at = NULL
                    WHERE payment_id = :id AND status = 'APPROVING'
                    """).param("now", START).param("id", paymentId).update();
            return CardApprovalResult.APPROVED;
        });

        MyPaymentResult result = requestPaymentApproval.execute(approval(paymentId, 0, MockCard.APPROVE));

        assertThat(result.getStatus()).isEqualTo("FAILED");
        assertThat(fixture.payment(paymentId)).containsEntry("fail_reason", "NO_TRANSACTION");
        assertThat(fixture.closedEvents()).isEmpty();
    }

    /** 보류의 답을 기다리는 동안 다른 요청이 끝까지 처리된 상황을 만든다. */
    private void whileHolding(Runnable other, MileageHoldResult hold) {
        when(mileage.hold(anyString(), anyLong(), anyString(), anyString(), anyInt()))
                .thenAnswer(call -> {
                    other.run();
                    return hold;
                });
    }

    private void holdAnswers(MileageHoldResult result) {
        when(mileage.hold(anyString(), anyLong(), anyString(), anyString(), anyInt()))
                .thenReturn(result);
    }

    private void cardAnswers(CardApprovalResult result) {
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenReturn(result);
    }

    private OutboxEvents.Saved onlyEvent() {
        assertThat(fixture.closedEvents()).hasSize(1);
        return fixture.closedEvents().getFirst();
    }

    private OffsetDateTime savedAt(String paymentId, String column) {
        return fixture.jdbc()
                .sql("SELECT " + column + " FROM payment WHERE payment_id = ?")
                .param(paymentId)
                .query(OffsetDateTime.class)
                .single();
    }

    private void notAccepted(String paymentId) {
        verifyNoInteractions(mileage, simulator);
        assertThat(fixture.payment(paymentId)).containsEntry("request_seq", 0L).containsEntry("status", "PENDING");
    }

    private void rejected(RequestPaymentApprovalCommand command, PaymentErrorCode expected) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> requestPaymentApproval.execute(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
