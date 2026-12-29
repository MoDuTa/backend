package com.moduta.payment.domain.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class MileageSplitTest {

    @ParameterizedTest(name = "{0}에 {1}P → {2}")
    @MethodSource("examples")
    @DisplayName("R-PAY-02 금액 비율로 나누고 남는 P는 금액이 큰 항목부터, 같으면 받은 순서로 남은 금액까지 채운다")
    void splits(List<Integer> amounts, int mileageAmount, List<Integer> expected) {
        List<PaymentItem> items = items(amounts);

        MileageSplit.apply(items, mileageAmount);

        assertThat(items).extracting(PaymentItem::getMileageAmount).containsExactlyElementsOf(expected);
        assertThat(items).allSatisfy(item -> {
            assertThat(item.getCardAmount()).isNotNegative();
            assertThat(item.getMileageAmount() + item.getCardAmount()).isEqualTo(item.getAmount());
        });
    }

    static Stream<Arguments> examples() {
        return Stream.of(
                Arguments.of(List.of(3000, 1000), 1000, List.of(750, 250)),
                Arguments.of(List.of(1000, 1000, 1000), 2999, List.of(1000, 1000, 999)),
                // 남는 2P를 한 항목이 모두 받는다
                Arguments.of(List.of(1000, 2000, 1000), 999, List.of(249, 501, 249)),
                Arguments.of(List.of(1000, 1000, 1000), 1, List.of(1, 0, 0)),
                Arguments.of(List.of(3000, 1000), 0, List.of(0, 0)),
                Arguments.of(List.of(3000, 1000), 4000, List.of(3000, 1000)),
                // 곱이 int를 넘는다
                Arguments.of(List.of(1_500_000_000, 500_000_000), 2_000_000_000, List.of(1_500_000_000, 500_000_000)));
    }

    @Test
    @DisplayName("R-PAY-02 어떤 금액에서도 항목의 합이 사용액과 같고 카드 결제액이 음수가 되지 않는다")
    void keepsTotal() {
        for (List<Integer> amounts : List.of(List.of(1), List.of(1, 2, 3), List.of(7, 7, 7), List.of(5, 1, 1, 9))) {
            int total = amounts.stream().mapToInt(Integer::intValue).sum();
            for (int mileageAmount = 0; mileageAmount <= total; mileageAmount++) {
                List<PaymentItem> items = items(amounts);
                MileageSplit.apply(items, mileageAmount);
                assertThat(items.stream()
                                .mapToInt(PaymentItem::getMileageAmount)
                                .sum())
                        .isEqualTo(mileageAmount);
                assertThat(items).allMatch(item -> item.getMileageAmount() >= 0 && item.getCardAmount() >= 0);
            }
        }
    }

    @Test
    @DisplayName("R-PAY-02 결제 금액보다 큰 사용액은 나누지 않는다")
    void rejectsOverTotal() {
        assertThatIllegalArgumentException().isThrownBy(() -> MileageSplit.apply(items(List.of(1000)), 1001));
    }

    private static List<PaymentItem> items(List<Integer> amounts) {
        int total = amounts.stream().mapToInt(Integer::intValue).sum();
        Payment payment = Payment.create(
                "P1",
                SourceType.ARREARS_PAYMENT,
                "S1",
                "001",
                "U1",
                total,
                OffsetDateTime.parse("2026-12-19T01:00:00Z"));
        List<PaymentItem> items = new ArrayList<>();
        for (int amount : amounts) {
            int itemSeq = items.size() + 1;
            items.add(PaymentItem.create("I" + itemSeq, payment, itemSeq, ItemType.ARREARS, "A" + itemSeq, amount));
        }
        return items;
    }
}
