package com.moduta.payment.application.payment;

import static com.moduta.payment.PaymentTestConfig.START;
import static com.moduta.payment.PaymentTestConfig.approval;
import static com.moduta.payment.PaymentTestConfig.arrears;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.moduta.common.core.error.BusinessException;
import com.moduta.payment.PaymentTest;
import com.moduta.payment.PaymentTestConfig.PaymentFixture;
import com.moduta.payment.application.payment.dto.MyPaymentResult;
import com.moduta.payment.application.payment.dto.PaymentStatusResult;
import com.moduta.payment.application.port.CardApprovalResult;
import com.moduta.payment.application.port.MileageHoldResult;
import com.moduta.payment.application.port.MileagePort;
import com.moduta.payment.application.port.SimulatorPort;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.MockCard;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** F-PAY-08 결제 상태 조회의 두 쓰임. */
@PaymentTest
class PaymentQueryTest {

    @Autowired
    GetMyPayment getMyPayment;

    @Autowired
    ListPaymentStatuses listPaymentStatuses;

    @Autowired
    RequestPaymentApproval requestPaymentApproval;

    @Autowired
    CreatePayment createPayment;

    @Autowired
    MileagePort mileage;

    @Autowired
    SimulatorPort simulator;

    @Autowired
    PaymentFixture fixture;

    @Test
    @DisplayName("F-PAY-08 결과 확인 승인 요청 전에는 카드 결제액이 결제 금액이고, 승인 중에는 이번에 나눈 금액을 답한다")
    void getsMine() {
        String paymentId = fixture.addPending(3000, 1000);

        MyPaymentResult before = getMyPayment.execute(paymentId, "U1");
        assertThat(before.getStatus()).isEqualTo("PENDING");
        assertThat(before.getAmount()).isEqualTo(4000);
        assertThat(before.getCardAmount()).isEqualTo(4000);
        assertThat(before.getMileageAmount()).isZero();
        assertThat(before.getExpiresAt()).isEqualTo(START.plusMinutes(3));
        assertThat(before.getClosedAt()).isNull();

        approve(paymentId, CardApprovalResult.UNKNOWN);
        MyPaymentResult approving = getMyPayment.execute(paymentId, "U1");
        assertThat(approving.getStatus()).isEqualTo("APPROVING");
        assertThat(approving.getCardAmount()).isEqualTo(3000);
        assertThat(approving.getMileageAmount()).isEqualTo(1000);
    }

    @Test
    @DisplayName("F-PAY-08 결과 확인 없는 결제와 다른 회원의 결제는 찾을 수 없다고 거절한다")
    void rejectsOthers() {
        String paymentId = fixture.addPending(4000);

        for (List<String> request : List.of(List.of("없는 번호", "U1"), List.of(paymentId, "U2"))) {
            assertThatExceptionOfType(BusinessException.class)
                    .isThrownBy(() -> getMyPayment.execute(request.getFirst(), request.getLast()))
                    .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_PAYMENT_NOT_FOUND));
        }
    }

    @Test
    @DisplayName("F-PAY-08 E1 물은 순서대로 한 번씩 답하고 없는 번호만 '없음'으로 답한다. 마지막 차수는 끝난 결제에만 있다")
    void listsStatuses() {
        String closed = fixture.addPending(3000, 1000);
        approve(closed, CardApprovalResult.APPROVED);
        String approving =
                createPayment.execute(arrears("S2", 3000)).getPayment().getPaymentId();
        approve(approving, CardApprovalResult.UNKNOWN);

        List<PaymentStatusResult> results = listPaymentStatuses.execute(List.of(approving, "없는 번호", closed, approving));

        assertThat(results).extracting(PaymentStatusResult::getPaymentId).containsExactly(approving, "없는 번호", closed);
        assertThat(results).extracting(PaymentStatusResult::isFound).containsExactly(true, false, true);
        assertThat(results).extracting(PaymentStatusResult::getStatus).containsExactly("APPROVING", null, "SUCCEEDED");
        assertThat(results).extracting(PaymentStatusResult::getMileageLastSeq).containsExactly(null, null, 1L);
        assertThat(results.getFirst().getClosedAt()).isNull();
        assertThat(results.getLast().getClosedAt()).isEqualTo(START);
    }

    @Test
    @DisplayName("API-PAY-09 100건까지 답하고 넘으면 겹친 번호가 있어도 거절한다")
    void limitsIds() {
        List<String> hundred =
                IntStream.range(0, 100).mapToObj(number -> "N" + number).toList();
        assertThat(listPaymentStatuses.execute(hundred)).hasSize(100);

        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> listPaymentStatuses.execute(Collections.nCopies(101, "N1")))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(PaymentErrorCode.PAY_TOO_MANY_IDS));
    }

    private void approve(String paymentId, CardApprovalResult result) {
        when(mileage.hold(anyString(), anyLong(), anyString(), anyString(), anyInt()))
                .thenReturn(MileageHoldResult.HELD);
        when(simulator.requestApproval(anyString(), anyInt(), any())).thenReturn(result);
        requestPaymentApproval.execute(approval(paymentId, 1000, MockCard.APPROVE));
    }
}
