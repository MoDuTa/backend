package com.moduta.payment.domain.refund;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.moduta.payment.domain.payment.ItemType;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentItem;
import com.moduta.payment.domain.payment.SourceType;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

class RefundSplitTest {

    @ParameterizedTest
    @CsvSource({
        // 원 마일리지, 원 카드, 환불된 마일리지, 환불된 카드, 환불 금액 → 마일리지, 카드
        "900, 2100, 0, 0, 1000, 300, 700",
        "900, 2100, 0, 0, 3000, 900, 2100",
        "900, 2100, 300, 700, 2000, 600, 1400",
        "0, 3000, 0, 0, 1000, 0, 1000",
        "3000, 0, 0, 0, 1000, 1000, 0",
        // 1P보다 작은 마일리지 몫은 버리고 카드로 돌려준다
        "2999, 1, 0, 0, 1, 0, 1",
        // 카드 잔액이 없으면 마일리지로 채운다
        "2999, 1, 0, 1, 1, 1, 0",
        // 비율대로면 1P지만 마일리지 잔액이 없다
        "1000, 1000, 1000, 998, 2, 0, 2",
        // 금액을 곱해도 int를 넘지 않는다
        "1000000000, 1000000000, 0, 0, 2000000000, 1000000000, 1000000000"
    })
    @DisplayName("R-PAY-04 원 항목의 비율로 나누되 마일리지는 버림하고, 수단마다 남은 금액을 넘지 않는다")
    void splits(int itemMileage, int itemCard, int usedMileage, int usedCard, int amount, int mileage, int card) {
        RefundSplit split = RefundSplit.of(item(itemMileage, itemCard, usedMileage, usedCard), amount);

        assertThat(split).isEqualTo(new RefundSplit(card, mileage));
    }

    @Test
    @DisplayName("D-PAY-19 어떤 크기로 나눠 환불해도 모두 환불하면 원 결제의 카드와 마일리지가 그대로 돌아간다")
    void restoresOriginalAmounts() {
        for (int step = 1; step <= 101; step++) {
            int mileage = 0;
            int card = 0;
            while (mileage + card < 101) {
                RefundSplit split = RefundSplit.of(item(37, 64, mileage, card), Math.min(step, 101 - mileage - card));
                mileage += split.mileageRestoreAmount();
                card += split.cardCancelAmount();
            }
            assertThat(mileage).as("%d원씩", step).isEqualTo(37);
            assertThat(card).as("%d원씩", step).isEqualTo(64);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 2001})
    @DisplayName("R-PAY-04 잔액을 넘거나 0원 이하면 나누지 않는다")
    void refusesOutOfBalance(int amount) {
        PaymentItem item = item(900, 2100, 300, 700);

        assertThatIllegalArgumentException().isThrownBy(() -> RefundSplit.of(item, amount));
    }

    private static PaymentItem item(int mileage, int card, int refundedMileage, int refundedCard) {
        Payment payment =
                Payment.create("P1", SourceType.PASS_PURCHASE, "S1", "001", "U1", mileage + card, OffsetDateTime.now());
        PaymentItem item = PaymentItem.create("I1", payment, 1, ItemType.PASS, "S1", mileage + card);
        ReflectionTestUtils.setField(item, "mileageAmount", mileage);
        ReflectionTestUtils.setField(item, "cardAmount", card);
        ReflectionTestUtils.setField(item, "refundedMileageAmount", refundedMileage);
        ReflectionTestUtils.setField(item, "refundedCardAmount", refundedCard);
        return item;
    }
}
