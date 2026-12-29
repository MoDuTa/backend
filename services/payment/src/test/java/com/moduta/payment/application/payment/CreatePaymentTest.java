package com.moduta.payment.application.payment;

import static com.moduta.payment.PaymentTestConfig.START;
import static com.moduta.payment.PaymentTestConfig.arrears;
import static com.moduta.payment.PaymentTestConfig.command;
import static com.moduta.payment.PaymentTestConfig.item;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.payment.dto.CreatePaymentCommand;
import com.moduta.payment.application.payment.dto.CreatePaymentResult;
import com.moduta.payment.application.payment.dto.PaymentResult;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.ItemType;
import com.moduta.payment.domain.payment.MockCard;
import com.moduta.payment.domain.payment.SourceType;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;

@PaymentTest
class CreatePaymentTest {

    @Autowired
    CreatePayment createPayment;

    @Autowired
    RequestPaymentApproval requestPaymentApproval;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    PaymentFixture fixture;

    @Test
    @DisplayName("F-PAY-05 흐름 3 결제 대기로 기록하고 유효 시각을 3분 뒤로 정한다. 끝나지 않았으므로 이벤트는 없다")
    void creates() {
        CreatePaymentResult result = createPayment.execute(arrears("S1", 3000, 1000));

        assertThat(result.isCreated()).isTrue();
        PaymentResult payment = result.getPayment();
        assertThat(payment.getStatus()).isEqualTo("PENDING");
        assertThat(payment.getExpiresAt()).isEqualTo(START.plusMinutes(3));
        assertThat(payment.getClosedAt()).isNull();
        assertThat(payment.getMileageLastSeq()).isNull();
        assertThat(payment.getItems())
                .extracting(PaymentResult.Item::getSourceItemId, PaymentResult.Item::getAmount)
                .containsExactly(tuple("A1", 3000), tuple("A2", 1000));

        assertThat(fixture.payment(payment.getPaymentId()))
                .containsEntry("amount", 4000)
                .containsEntry("card_amount", 4000)
                .containsEntry("mileage_amount", 0)
                .containsEntry("request_seq", 0L)
                .containsEntry("last_hold_seq", null);
        assertThat(fixture.splits(payment.getPaymentId())).containsExactly("-/-", "-/-");
        assertThat(fixture.histories(payment.getPaymentId())).containsExactly(">PENDING BILLING");
        assertThat(fixture.closedEvents()).isEmpty();
    }

    @Test
    @DisplayName("F-PAY-05 흐름 1 같은 원 업무 번호와 같은 내용이면 새로 만들지 않고 지금 상태를 답한다")
    void answersExisting() {
        CreatePaymentResult first = createPayment.execute(arrears("S1", 3000, 1000));

        CreatePaymentResult again = createPayment.execute(arrears("S1", 3000, 1000));

        assertThat(again.isCreated()).isFalse();
        assertThat(again.getPayment()).usingRecursiveComparison().isEqualTo(first.getPayment());
        assertThat(fixture.count("payment")).isOne();
        assertThat(fixture.count("payment_item")).isEqualTo(2);
        assertThat(fixture.count("status_history")).isOne();
    }

    @Test
    @DisplayName("F-PAY-05 흐름 1 결제가 끝났으면 종료 시각과 EV-PAY-01과 같은 항목을 답한다")
    void answersClosed() {
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenReturn(CardApprovalResult.APPROVED);
        String paymentId = fixture.addPending(3000, 1000);
        requestPaymentApproval.execute(PaymentTestConfig.approval(paymentId, 0, MockCard.APPROVE));

        PaymentResult payment = createPayment.execute(arrears("S1", 3000, 1000)).getPayment();

        assertThat(payment.getStatus()).isEqualTo("SUCCEEDED");
        assertThat(payment.getClosedAt()).isEqualTo(START);
        assertThat(payment.getItems())
                .extracting(PaymentResult.Item::getCardAmount)
                .containsExactly(3000, 1000);
        assertThat(payment.getItems())
                .extracting(PaymentResult.Item::getMileageAmount)
                .containsExactly(0, 0);
    }

    @Test
    @DisplayName("F-PAY-05 흐름 1 항목의 순서만 다르면 같은 요청이고 처음 저장한 순서로 답한다")
    void ignoresItemOrder() {
        createPayment.execute(arrears("S1", 3000, 1000));

        CreatePaymentResult again = createPayment.execute(command(
                SourceType.ARREARS_PAYMENT,
                "S1",
                "U1",
                "001",
                List.of(item(ItemType.ARREARS, "A2", 1000), item(ItemType.ARREARS, "A1", 3000))));

        assertThat(again.isCreated()).isFalse();
        assertThat(again.getPayment().getItems())
                .extracting(PaymentResult.Item::getSourceItemId)
                .containsExactly("A1", "A2");
    }

    @ParameterizedTest
    @MethodSource("conflicts")
    @DisplayName("F-PAY-05 E1 같은 원 업무 번호에 회원·지자체·항목·금액이 하나라도 다르면 거절하고 처음 결제를 그대로 둔다")
    void rejectsDifferentContent(CreatePaymentCommand different) {
        String paymentId =
                createPayment.execute(arrears("S1", 3000, 1000)).getPayment().getPaymentId();

        rejected(different, PaymentErrorCode.PAY_SOURCE_CONFLICT);

        assertThat(fixture.count("payment")).isOne();
        assertThat(fixture.payment(paymentId)).containsEntry("amount", 4000).containsEntry("status", "PENDING");
    }

    static Stream<CreatePaymentCommand> conflicts() {
        CreatePaymentCommand same = arrears("S1", 3000, 1000);
        return Stream.of(
                command(SourceType.ARREARS_PAYMENT, "S1", "U2", "001", same.getItems()),
                command(SourceType.ARREARS_PAYMENT, "S1", "U1", "002", same.getItems()),
                arrears("S1", 3000),
                arrears("S1", 3000, 1000, 500),
                // 합은 같다
                arrears("S1", 1000, 3000),
                // 금액이 0원이어도 이미 있는 원 업무와 다른 내용이다
                arrears("S1", 0, 1000),
                command(
                        SourceType.ARREARS_PAYMENT,
                        "S1",
                        "U1",
                        "001",
                        List.of(item(ItemType.ARREARS, "A1", 3000), item(ItemType.ARREARS, "A3", 1000))));
    }

    @Test
    @DisplayName("F-PAY-05 원 업무 종류가 다르면 번호가 같아도 다른 결제다")
    void separatesSourceType() {
        createPayment.execute(arrears("S1", 1000));

        CreatePaymentResult pass = createPayment.execute(
                command(SourceType.PASS_PURCHASE, "S1", "U1", "001", List.of(item(ItemType.PASS, "S1", 1000))));

        assertThat(pass.isCreated()).isTrue();
        assertThat(fixture.count("payment")).isEqualTo(2);
    }

    @Test
    @DisplayName("F-PAY-05 E2 항목 금액이 0원 이하이면 거절하고 아무것도 남기지 않는다")
    void rejectsNotPositive() {
        rejected(arrears("S1", 0), PaymentErrorCode.PAY_AMOUNT_NOT_POSITIVE);
        rejected(arrears("S1", 1000, -1), PaymentErrorCode.PAY_AMOUNT_NOT_POSITIVE);
        rejected(arrears("S1", 1000, 0), PaymentErrorCode.PAY_AMOUNT_NOT_POSITIVE);

        assertThat(fixture.count("payment")).isZero();
        assertThat(fixture.count("status_history")).isZero();
    }

    @ParameterizedTest
    @MethodSource("wrongItems")
    @DisplayName("API-PAY-07 원 업무 종류와 맞지 않는 항목, 겹친 항목, 정수를 넘는 합은 거절한다")
    void rejectsWrongItems(CreatePaymentCommand wrong) {
        rejected(wrong, PaymentErrorCode.PAY_INVALID_INPUT);
        assertThat(fixture.count("payment")).isZero();
    }

    static Stream<CreatePaymentCommand> wrongItems() {
        return Stream.of(
                command(SourceType.PASS_PURCHASE, "S1", "U1", "001", List.of(item(ItemType.ARREARS, "A1", 1000))),
                command(SourceType.ARREARS_PAYMENT, "S1", "U1", "001", List.of(item(ItemType.PASS, "A1", 1000))),
                command(
                        SourceType.PASS_PURCHASE,
                        "S1",
                        "U1",
                        "001",
                        List.of(item(ItemType.PASS, "A1", 1000), item(ItemType.PASS, "A2", 1000))),
                command(
                        SourceType.ARREARS_PAYMENT,
                        "S1",
                        "U1",
                        "001",
                        List.of(item(ItemType.ARREARS, "A1", 1000), item(ItemType.ARREARS, "A1", 1000))),
                command(SourceType.ARREARS_PAYMENT, "S1", "U1", "001", List.of()),
                arrears("S1", Integer.MAX_VALUE, 1));
    }

    private void rejected(CreatePaymentCommand command, PaymentErrorCode expected) {
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> createPayment.execute(command))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
